package ai.droidcommand.shizuku

import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ApkInstallTest {
    private val dir: File = createTempDirectory("apk-install").toFile()
    private val apk = byteArrayOf(0x50, 0x4B, 0x03, 0x04) + ByteArray(5000) { (it % 251).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private val calls = mutableListOf<List<String>>()

    @AfterTest
    fun cleanup() {
        dir.deleteRecursively()
    }

    private fun install(
        bytes: ByteArray = apk,
        expected: String = sha,
        pkg: String = "com.example.app",
        maxBytes: Long = ApkInstallCheck.MAX_APK_BYTES,
        pm: PrivilegedResult = PrivilegedResult.Success(0, "Success\n", "", false),
    ): PrivilegedResult = PrivilegedProcessRunner.installApk(ByteArrayInputStream(bytes), expected, pkg, dir, maxBytes) { argv ->
        calls += argv
        assertTrue(File(argv.last()).isFile, "the staged copy exists while pm runs")
        assertTrue(argv.last().startsWith(dir.path))
        pm
    }

    private fun staged() = dir.listFiles().orEmpty().toList()

    @Test
    fun `a matching apk is installed once and the staged copy is removed`() {
        val ok = assertIs<PrivilegedResult.Success>(install())
        assertTrue(ok.stdout.contains("com.example.app"))
        assertEquals(1, calls.size)
        assertEquals(listOf("pm", "install"), calls[0].take(2))
        assertEquals(3, calls[0].size)
        assertTrue(staged().isEmpty())
    }

    @Test
    fun `a checksum mismatch installs nothing`() {
        val other = "b".repeat(64)
        val bad = assertIs<PrivilegedResult.Failure>(install(expected = other))
        assertTrue(bad.reason.contains("does not match"))
        assertTrue(bad.reason.contains("Nothing was installed"))
        assertTrue(calls.isEmpty())
        assertTrue(staged().isEmpty())
        // One changed byte after the hash was taken is also a mismatch.
        val tampered = apk.copyOf().also { it[100] = (it[100] + 1).toByte() }
        assertIs<PrivilegedResult.Failure>(install(bytes = tampered))
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `bad names, hashes, sizes and formats install nothing`() {
        assertEquals("Invalid package name", assertIs<PrivilegedResult.Failure>(install(pkg = "a.b; id")).reason)
        assertEquals("Invalid SHA-256", assertIs<PrivilegedResult.Failure>(install(expected = sha.uppercase())).reason)
        assertEquals("Invalid SHA-256", assertIs<PrivilegedResult.Failure>(install(expected = "abc")).reason)
        assertTrue(assertIs<PrivilegedResult.Failure>(install(maxBytes = 100)).reason.contains("larger than"))
        assertTrue(assertIs<PrivilegedResult.Failure>(install(bytes = ByteArray(0))).reason.contains("empty"))
        val notZip = "not an apk at all".toByteArray()
        val notZipSha = MessageDigest.getInstance("SHA-256").digest(notZip).joinToString("") { "%02x".format(it) }
        assertTrue(assertIs<PrivilegedResult.Failure>(install(bytes = notZip, expected = notZipSha)).reason.contains("not an APK"))
        assertTrue(calls.isEmpty())
        assertTrue(staged().isEmpty())
    }

    @Test
    fun `pm failures are reported and still clean up`() {
        val refused = assertIs<PrivilegedResult.Failure>(install(pm = PrivilegedResult.Success(1, "", "Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]", false)))
        assertTrue(refused.reason.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE"))
        assertIs<PrivilegedResult.Failure>(install(pm = PrivilegedResult.Success(0, "Failure [x]", "", false)))
        assertIs<PrivilegedResult.Failure>(install(pm = PrivilegedResult.Success(143, "", "", true)))
        assertIs<PrivilegedResult.Failure>(install(pm = PrivilegedResult.Failure("binder died")))
        assertTrue(staged().isEmpty())
    }

    @Test
    fun `sha256 format and apk magic`() {
        assertTrue(ApkInstallCheck.isSha256Hex(sha))
        assertFalse(ApkInstallCheck.isSha256Hex(sha.uppercase()))
        assertFalse(ApkInstallCheck.isSha256Hex(sha + "0"))
        assertTrue(ApkInstallCheck.looksLikeApk(apk))
        assertFalse(ApkInstallCheck.looksLikeApk(byteArrayOf(0x50, 0x4B)))
    }
}
