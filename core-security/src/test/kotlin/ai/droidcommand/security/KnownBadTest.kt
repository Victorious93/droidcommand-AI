package ai.droidcommand.security

import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KnownBadTest {
    @Test
    fun readsMalwareBazaar() {
        assertEquals(BazaarMatch.Known("Hydra"), KnownBad.readBazaar(200, """{"query_status":"ok","data":[{"sha256_hash":"ab","signature":"Hydra"}]}"""))
        assertEquals(BazaarMatch.Known(null), KnownBad.readBazaar(200, """{"query_status":"ok","data":[{"signature":null}]}"""))
        assertEquals(BazaarMatch.NotListed, KnownBad.readBazaar(200, """{"query_status":"hash_not_found"}"""))
        assertTrue((KnownBad.readBazaar(200, """{"query_status":"unknown_auth_key"}""") as BazaarMatch.Problem).reason.contains("key"))
        assertTrue((KnownBad.readBazaar(401, "") as BazaarMatch.Problem).reason.contains("key"))
        assertTrue(KnownBad.readBazaar(-1, "") is BazaarMatch.Problem)
        assertTrue(KnownBad.readBazaar(200, "<html>") is BazaarMatch.Problem)
    }

    @Test
    fun reviewNamesKnownBadApps() {
        val f = KnownBad.review(mapOf("Flashlight" to BazaarMatch.Known("Joker"), "Maps" to BazaarMatch.NotListed), unread = 2)
        assertEquals(CheckResult.RISK, f.single { it.id == "bad_known" }.result)
        assertTrue(f.single { it.id == "bad_known" }.detail.contains("Flashlight (Joker)"))
        assertEquals(CheckResult.UNKNOWN, f.single { it.id == "bad_unread" }.result)
        val clean = KnownBad.review(mapOf("Maps" to BazaarMatch.NotListed, "Mail" to BazaarMatch.NotListed), unread = 0)
        assertEquals(listOf(CheckResult.GOOD), clean.map { it.result })
        assertTrue(clean.single().detail.contains("2 apps"))
        val failed = KnownBad.review(mapOf("Maps" to BazaarMatch.Problem("Couldn't reach MalwareBazaar.")), unread = 0)
        assertEquals(listOf("bad_problem"), failed.map { it.id })
    }

    @Test
    fun adGuardAddressRules() {
        assertEquals("http://192.168.1.2:3000", KnownBad.adGuardBase("192.168.1.2:3000/").getOrThrow())
        assertEquals("https://adguard.example.net", KnownBad.adGuardBase("https://adguard.example.net").getOrThrow())
        assertEquals("http://pi.local", KnownBad.adGuardBase("pi.local").getOrThrow())
        assertEquals("http://100.70.1.2", KnownBad.adGuardBase("http://100.70.1.2").getOrThrow())
        assertTrue(KnownBad.adGuardBase("http://8.8.8.8").isFailure)
        assertTrue(KnownBad.adGuardBase("http://admin:pw@192.168.1.2").isFailure)
        assertTrue(KnownBad.adGuardBase("ftp://192.168.1.2").isFailure)
        assertTrue(KnownBad.adGuardBase("http://169.254.169.254").isFailure)
        assertTrue(KnownBad.adGuardBase("").isFailure)
    }

    @Test
    fun cleartextOnlyStaysHome() {
        val home = { _: String -> listOf(InetAddress.getByName("192.168.1.2")) }
        val public = { _: String -> listOf(InetAddress.getByName("93.184.216.34")) }
        assertTrue(KnownBad.cleartextAllowed("http://pi.local", home))
        assertFalse(KnownBad.cleartextAllowed("http://pi.local", public))
        assertTrue(KnownBad.cleartextAllowed("https://anything.example", public))
        assertFalse(KnownBad.cleartextAllowed("http://pi.local") { throw java.net.UnknownHostException() })
    }

    @Test
    fun readsAdGuardStats() {
        val stats = """{"num_dns_queries":2000,"num_blocked_filtering":300,"top_blocked_domains":[{"ads.example":120},{"track.example":180}]}"""
        val f = KnownBad.adGuardReview("""{"protection_enabled":true}""", stats, null)
        assertEquals("AdGuard Home blocked 300 of 2000 lookups (15%) in its stats period.", f.single { it.id == "adguard_blocked" }.detail)
        assertEquals("track.example (180), ads.example (120).", f.single { it.id == "adguard_top" }.detail)
        assertFalse(f.any { it.id == "adguard_off" })
        val off = KnownBad.adGuardReview("""{"protection_enabled":false}""", stats, null)
        assertEquals(CheckResult.ATTENTION, off.single { it.id == "adguard_off" }.result)
        assertEquals(CheckResult.UNKNOWN, KnownBad.adGuardReview(null, null, "AdGuard Home didn't accept the user name or password.").single().result)
        assertEquals(CheckResult.UNKNOWN, KnownBad.adGuardReview(null, "nope", null).single().result)
    }
}
