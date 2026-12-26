package ai.droidcommand.app.ui.fleet

import ai.droidcommand.deviceconnect.DeviceKind
import ai.droidcommand.deviceconnect.continuity.ContinuityCapability
import ai.droidcommand.deviceconnect.continuity.ContinuityDirection
import ai.droidcommand.deviceconnect.continuity.ContinuityTrustManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ContinuityPresentationTest {
    @Test
    fun viewModelStartsOffAndTogglesOneWayGrantsAndRevokesCleanly() {
        val now = 1_000_000L
        val manager = ContinuityTrustManager(clock = { now })
        manager.pairPeer("pc-1", "Linux PC", DeviceKind.PC, reachable = true)
        manager.pairPeer("phone-b", "Phone B", DeviceKind.PHONE, reachable = true)

        val vm = ContinuityViewModel(manager)
        assertFalse(vm.state.value.snapshot.sharingEnabled)
        assertEquals(2, vm.state.value.snapshot.peers.size)

        // Turn sharing on and allow outbound FILES to pc-1 only.
        vm.setSharingEnabled(true)
        assertTrue(vm.state.value.snapshot.sharingEnabled)

        vm.toggleGrant("pc-1", ContinuityDirection.OUTBOUND, ContinuityCapability.FILES, ttlMs = 3_600_000L)
        val pcRow = vm.state.value.snapshot.peers.single { it.peer.peerId == "pc-1" }
        assertTrue(pcRow.isAuthorized)
        assertEquals(listOf("Paired", "Reachable", "Authorized"), ContinuityPresentation.statusBadges(pcRow))
        assertEquals("Expires in 1h", ContinuityPresentation.expiryLabel(pcRow.activeGrants.single(), now))

        // Revoking phone-b leaves pc-1 authorized.
        vm.revokePeer("phone-b")
        val afterRevoke = vm.state.value.snapshot
        val phoneBRow = afterRevoke.peers.single { it.peer.peerId == "phone-b" }
        val pcRowAfter = afterRevoke.peers.single { it.peer.peerId == "pc-1" }
        assertFalse(phoneBRow.isPaired)
        assertEquals(listOf("Revoked"), ContinuityPresentation.statusBadges(phoneBRow))
        assertTrue(pcRowAfter.isAuthorized)
    }
}
