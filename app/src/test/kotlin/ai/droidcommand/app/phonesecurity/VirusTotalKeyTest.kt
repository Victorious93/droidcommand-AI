package ai.droidcommand.app.phonesecurity

import ai.droidcommand.config.InMemorySecretsVault
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class VirusTotalKeyTest {
    @Test
    fun savesTrimsAndRemoves() {
        val vault = InMemorySecretsVault()
        assertNull(VirusTotalKey.read(vault))
        assertNull(VirusTotalKey.save(vault, "  " + "a1".repeat(32) + "\n"))
        assertEquals("a1".repeat(32), VirusTotalKey.read(vault))
        VirusTotalKey.remove(vault)
        assertNull(VirusTotalKey.read(vault))
    }

    @Test
    fun refusesThingsThatAreNotKeys() {
        val vault = InMemorySecretsVault()
        assertNotNull(VirusTotalKey.save(vault, "short"))
        assertNotNull(VirusTotalKey.save(vault, "a".repeat(40) + " " + "b".repeat(40)))
        assertNotNull(VirusTotalKey.save(vault, "é".repeat(40)))
        assertNull(VirusTotalKey.read(vault))
    }

    @Test
    fun clientRefusesABadFingerprintWithoutCallingOut() {
        assertEquals(0, VirusTotalClient("k".repeat(64)).lookupFile("not-a-hash").status)
        assertEquals(413, VirusTotalClient("k".repeat(64)).uploadFile("apk", ByteArray(32 * 1024 * 1024 + 1)).status)
    }
}
