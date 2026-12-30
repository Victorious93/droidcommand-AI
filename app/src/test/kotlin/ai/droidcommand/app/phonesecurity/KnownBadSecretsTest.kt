package ai.droidcommand.app.phonesecurity

import ai.droidcommand.config.InMemorySecretsVault
import java.net.InetAddress
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class KnownBadSecretsTest {
    @Test
    fun savesAdGuardLoginOnlyForAnAcceptedAddress() {
        val vault = InMemorySecretsVault()
        assertNotNull(KnownBadSecrets.saveAdGuard(vault, "http://8.8.8.8", "admin", "pw"))
        assertNull(KnownBadSecrets.read(vault, KnownBadSecrets.ADGUARD_ADDRESS))
        assertNull(KnownBadSecrets.saveAdGuard(vault, "192.168.1.2:3000", " admin ", "pw"))
        assertEquals("http://192.168.1.2:3000", KnownBadSecrets.read(vault, KnownBadSecrets.ADGUARD_ADDRESS))
        assertEquals("admin", KnownBadSecrets.read(vault, KnownBadSecrets.ADGUARD_USER))
        KnownBadSecrets.remove(vault, KnownBadSecrets.ADGUARD_ADDRESS, KnownBadSecrets.ADGUARD_USER, KnownBadSecrets.ADGUARD_PASSWORD)
        assertNull(KnownBadSecrets.read(vault, KnownBadSecrets.ADGUARD_PASSWORD))
    }

    @Test
    fun abuseChKeyIsChecked() {
        val vault = InMemorySecretsVault()
        assertNotNull(KnownBadSecrets.saveAbuseChKey(vault, "short"))
        assertNull(KnownBadSecrets.saveAbuseChKey(vault, "f".repeat(48)))
        assertEquals("f".repeat(48), KnownBadSecrets.read(vault, KnownBadSecrets.ABUSE_CH_KEY))
    }

    @Test
    fun fingerprintsAFileAndRefusesWhatItCannotRead() {
        val f = Files.createTempFile("apk", ".apk").toFile()
        f.writeBytes(ByteArray(0))
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", AppFingerprints.sha256(f.path))
        assertNull(AppFingerprints.sha256(f.path + ".missing"))
        assertNull(AppFingerprints.sha256(null))
        f.delete()
    }

    @Test
    fun adGuardRefusesPlainHttpToAPublicNameWithoutConnecting() {
        val client = AdGuardHomeClient("http://pi.example", "a", "b") { listOf(InetAddress.getByName("93.184.216.34")) }
        assertEquals(-2, client.status().status)
        assertNotNull(AdGuardHomeClient.problem(-2))
        assertEquals(0, MalwareBazaarClient("k".repeat(32)).lookup("nope").status)
    }
}
