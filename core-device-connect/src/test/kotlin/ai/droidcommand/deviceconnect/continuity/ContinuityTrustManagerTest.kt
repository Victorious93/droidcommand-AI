package ai.droidcommand.deviceconnect.continuity

import ai.droidcommand.deviceconnect.DeviceKind
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ContinuityTrustManagerTest {
    @Test
    fun standaloneModeStartsOffAndDeniesAllChecksCleanly() {
        var now = 1_000_000L
        val manager = ContinuityTrustManager(clock = { now })

        assertFalse(manager.isSharingEnabled())
        manager.pairPeer("pc-1", "Linux PC", DeviceKind.PC, reachable = true)
        val granted = manager.grant("pc-1", ContinuityDirection.OUTBOUND, ContinuityCapability.FILES)
        assertTrue(granted.granted)

        // Even with a paired peer and an active grant, sharing OFF fails closed.
        val decision = manager.authorize("pc-1", ContinuityDirection.OUTBOUND, ContinuityCapability.FILES)
        assertFalse(decision.allowed)
        assertEquals(ContinuityDenyReason.SHARING_DISABLED, decision.reason)

        val view = manager.whoSharesWhat()
        assertFalse(view.sharingEnabled)
        val pcRow = view.peers.single { it.peer.peerId == "pc-1" }
        assertTrue(pcRow.isPaired)
        assertTrue(pcRow.isReachable)
        assertFalse(pcRow.isAuthorized)
    }

    @Test
    fun phase1AcceptanceScenario_twoPhonesAndPc_oneWayFiles_denySms_revokeIsolatesAndReconnectStartsClean() {
        var now = 10_000_000L
        val manager = ContinuityTrustManager(clock = { now })

        // 1. Pair two phones and a PC (phone-a is local controller pairing phone-b and pc-1,
        //    plus tracking phone-a as a named peer entry when testing multi-peer tables).
        manager.pairPeer("phone-a", "Phone A", DeviceKind.PHONE, ContinuityTransportMode.DIRECT_LOCAL, reachable = true)
        manager.pairPeer("phone-b", "Phone B", DeviceKind.PHONE, ContinuityTransportMode.DIRECT_LOCAL, reachable = true)
        manager.pairPeer("pc-1", "Workstation PC", DeviceKind.PC, ContinuityTransportMode.DIRECT_LOCAL, reachable = true)

        // 2. Turn sharing on and verify pairing alone grants zero access.
        manager.setSharingEnabled(true)
        for (peerId in listOf("phone-a", "phone-b", "pc-1")) {
            assertTrue(manager.activeGrantsFor(peerId).isEmpty(), "Pairing alone must grant zero capabilities")
            for (dir in ContinuityDirection.entries) {
                for (cap in ContinuityCapability.shareable) {
                    val check = manager.authorize(peerId, dir, cap)
                    assertFalse(check.allowed, "Expected $peerId $dir $cap to be denied before grant")
                    assertEquals(ContinuityDenyReason.NO_GRANT, check.reason)
                }
            }
        }

        // 3. Allow FILES in one direction (phone-a -> pc-1 outbound) and verify reverse direction is denied.
        val filesGrant = manager.grant("pc-1", ContinuityDirection.OUTBOUND, ContinuityCapability.FILES, ttlMs = 60_000L)
        assertTrue(filesGrant.granted)

        val outboundFiles = manager.authorize("pc-1", ContinuityDirection.OUTBOUND, ContinuityCapability.FILES, requireReachable = true)
        assertTrue(outboundFiles.allowed)
        assertNull(outboundFiles.reason)

        val reverseFiles = manager.authorize("pc-1", ContinuityDirection.INBOUND, ContinuityCapability.FILES, requireReachable = true)
        assertFalse(reverseFiles.allowed)
        assertEquals(ContinuityDenyReason.NO_GRANT, reverseFiles.reason)

        // 4. Deny SMS explicitly (never granted, remains denied in both directions).
        val smsOut = manager.authorize("pc-1", ContinuityDirection.OUTBOUND, ContinuityCapability.SMS)
        val smsIn = manager.authorize("pc-1", ContinuityDirection.INBOUND, ContinuityCapability.SMS)
        assertFalse(smsOut.allowed)
        assertEquals(ContinuityDenyReason.NO_GRANT, smsOut.reason)
        assertFalse(smsIn.allowed)
        assertEquals(ContinuityDenyReason.NO_GRANT, smsIn.reason)

        // 5. Grant phone-b clipboard + queue an outstanding request, then revoke phone-b.
        assertTrue(manager.grant("phone-b", ContinuityDirection.OUTBOUND, ContinuityCapability.CLIPBOARD).granted)
        val pendingReq = manager.enqueueRequest(
            requestId = "req-phone-b-1",
            peerId = "phone-b",
            direction = ContinuityDirection.OUTBOUND,
            capability = ContinuityCapability.CLIPBOARD,
            ttlMs = 300_000L,
        )
        assertNotNull(pendingReq)

        val revokeResult = manager.revokePeer("phone-b")
        assertTrue(revokeResult.revoked)
        assertEquals(1, revokeResult.removedGrantCount)
        assertEquals(1, revokeResult.invalidatedRequestCount)

        // Verify phone-b's outstanding request is invalidated and its grants are gone.
        val invalidatedReq = manager.getRequest("req-phone-b-1")
        assertNotNull(invalidatedReq)
        assertEquals(ContinuityRequestStatus.INVALIDATED_BY_REVOCATION, invalidatedReq.status)
        assertTrue(manager.activeGrantsFor("phone-b").isEmpty())

        val deniedAfterRevoke = manager.authorize("phone-b", ContinuityDirection.OUTBOUND, ContinuityCapability.CLIPBOARD)
        assertFalse(deniedAfterRevoke.allowed)
        assertEquals(ContinuityDenyReason.PEER_REVOKED, deniedAfterRevoke.reason)

        // Verify pc-1 keeps its own grants intact.
        val pcStillAllowed = manager.authorize("pc-1", ContinuityDirection.OUTBOUND, ContinuityCapability.FILES, requireReachable = true)
        assertTrue(pcStillAllowed.allowed)
        assertEquals(1, manager.activeGrantsFor("pc-1").size)

        // 6. Reconnect phone-b: starts clean with zero grants and cannot replay the invalidated request.
        now += 5_000L
        manager.pairPeer("phone-b", "Phone B", DeviceKind.PHONE, ContinuityTransportMode.DIRECT_LOCAL, reachable = true)
        assertTrue(manager.activeGrantsFor("phone-b").isEmpty())

        val replayResult = manager.completeRequest("req-phone-b-1")
        assertFalse(replayResult.completed)
        assertEquals(ContinuityDenyReason.REQUEST_INVALIDATED, replayResult.reason)

        val stillNoGrant = manager.authorize("phone-b", ContinuityDirection.OUTBOUND, ContinuityCapability.CLIPBOARD)
        assertFalse(stillNoGrant.allowed)
        assertEquals(ContinuityDenyReason.NO_GRANT, stillNoGrant.reason)

        // 7. Repeat phone-to-phone directly with PC offline (no cloud relay or wireless debugging).
        manager.setPeerReachable("pc-1", reachable = false)
        val pcOffline = manager.authorize("pc-1", ContinuityDirection.OUTBOUND, ContinuityCapability.FILES, requireReachable = true)
        assertFalse(pcOffline.allowed)
        assertEquals(ContinuityDenyReason.PEER_UNREACHABLE, pcOffline.reason)

        assertTrue(manager.grant("phone-b", ContinuityDirection.OUTBOUND, ContinuityCapability.FILES, ttlMs = 60_000L).granted)
        val phoneToPhone = manager.authorize("phone-b", ContinuityDirection.OUTBOUND, ContinuityCapability.FILES, requireReachable = true)
        assertTrue(phoneToPhone.allowed)
        val phoneToPhoneReverse = manager.authorize("phone-b", ContinuityDirection.INBOUND, ContinuityCapability.FILES, requireReachable = true)
        assertFalse(phoneToPhoneReverse.allowed)
        assertEquals(ContinuityDenyReason.NO_GRANT, phoneToPhoneReverse.reason)
    }

    @Test
    fun privilegedCapabilitiesAreNeverGrantedOrInherited() {
        val manager = ContinuityTrustManager(clock = { 1_000L })
        manager.setSharingEnabled(true)
        manager.pairPeer("pc-1", "PC", DeviceKind.PC, reachable = true)

        for (priv in ContinuityCapability.privileged) {
            for (dir in ContinuityDirection.entries) {
                val grantRes = manager.grant("pc-1", dir, priv)
                assertFalse(grantRes.granted, "Privileged capability $priv must never be granted")
                assertEquals(ContinuityDenyReason.PRIVILEGED_CAPABILITY_FORBIDDEN, grantRes.reason)

                val authRes = manager.authorize("pc-1", dir, priv)
                assertFalse(authRes.allowed, "Privileged capability $priv must never be authorized")
                assertEquals(ContinuityDenyReason.PRIVILEGED_CAPABILITY_FORBIDDEN, authRes.reason)

                assertNull(manager.enqueueRequest("req-$priv-$dir", "pc-1", dir, priv))
            }
        }
        assertTrue(manager.activeGrantsFor("pc-1").isEmpty())
    }

    @Test
    fun expiredGrantsFailClosedAndDisappearFromActiveView() {
        var now = 50_000L
        val manager = ContinuityTrustManager(clock = { now })
        manager.setSharingEnabled(true)
        manager.pairPeer("phone-b", "Phone B", DeviceKind.PHONE, reachable = true)

        val granted = manager.grant("phone-b", ContinuityDirection.INBOUND, ContinuityCapability.FILES, ttlMs = 10_000L)
        assertTrue(granted.granted)
        assertEquals(60_000L, granted.grant?.expiresAtMs)

        // Allowed just before expiry.
        now = 59_999L
        assertTrue(manager.authorize("phone-b", ContinuityDirection.INBOUND, ContinuityCapability.FILES).allowed)

        // Fails closed at exact expiry timestamp.
        now = 60_000L
        val expiredDecision = manager.authorize("phone-b", ContinuityDirection.INBOUND, ContinuityCapability.FILES)
        assertFalse(expiredDecision.allowed)
        assertEquals(ContinuityDenyReason.GRANT_EXPIRED, expiredDecision.reason)

        assertTrue(manager.activeGrantsFor("phone-b").isEmpty())
        val row = manager.whoSharesWhat().peers.single { it.peer.peerId == "phone-b" }
        assertTrue(row.isPaired)
        assertTrue(row.isReachable)
        assertFalse(row.isAuthorized)
    }

    @Test
    fun redactedAuditLogContainsNoSensitivePayloadsAndPersistsAcrossReload() {
        val tempDir = Files.createTempDirectory("continuity-test")
        val storePath = tempDir.resolve("continuity.json")
        try {
            var now = 100_000L
            val manager = ContinuityTrustManager(store = FileContinuityStore(storePath), clock = { now })
            manager.setSharingEnabled(true)
            manager.pairPeer("phone-b", "Pixel Peer", DeviceKind.PHONE, reachable = true)
            manager.grant("phone-b", ContinuityDirection.OUTBOUND, ContinuityCapability.FILES)
            manager.authorize("phone-b", ContinuityDirection.OUTBOUND, ContinuityCapability.FILES)
            manager.authorize("phone-b", ContinuityDirection.OUTBOUND, ContinuityCapability.SMS)

            val rawJson = Files.readString(storePath)
            // Audit entries record only peer id/alias, direction, capability, allow/deny, safe reason, timestamp.
            assertTrue(rawJson.contains("CHECK_ALLOWED"))
            assertTrue(rawJson.contains("CHECK_DENIED"))
            assertTrue(rawJson.contains("NO_GRANT"))
            // Reload from disk and confirm state survives intact.
            val reloaded = ContinuityTrustManager(store = FileContinuityStore(storePath), clock = { now })
            assertTrue(reloaded.isSharingEnabled())
            assertTrue(reloaded.authorize("phone-b", ContinuityDirection.OUTBOUND, ContinuityCapability.FILES).allowed)
            assertFalse(reloaded.authorize("phone-b", ContinuityDirection.OUTBOUND, ContinuityCapability.SMS).allowed)

            val entries = reloaded.auditLog()
            assertTrue(entries.isNotEmpty())
            for (entry in entries) {
                assertTrue(entry.reason.length <= 64)
                assertFalse(entry.reason.contains('\n'))
            }
        } finally {
            Files.deleteIfExists(storePath)
            Files.deleteIfExists(tempDir)
        }
    }
}
