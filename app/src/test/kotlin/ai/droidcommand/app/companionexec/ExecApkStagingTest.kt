package ai.droidcommand.app.companionexec

import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ExecApkStagingTest {
    private val dir: File = File(createTempDirectory("exec-apk-test").toFile(), "exec-apk")
    private val apk = byteArrayOf(0x50, 0x4B, 0x03, 0x04) + ByteArray(2048) { it.toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }

    @AfterTest
    fun cleanup() {
        dir.parentFile.deleteRecursively()
    }

    private fun stage(bytes: ByteArray = apk, expected: String = sha, readPackage: String? = "com.example.app") =
        ExecApkStaging.stage(ByteArrayInputStream(bytes), dir, expected, "com.example.app", { readPackage })

    @Test
    fun `a matching pick is staged and ready`() {
        val ready = assertIs<ExecApkStaging.Pick.Ready>(stage())
        assertEquals(sha, ready.sha256)
        assertEquals("com.example.app", ready.packageName)
        assertEquals(apk.size.toLong(), ready.bytes)
        assertEquals(dir.canonicalFile, ready.file.canonicalFile.parentFile)
        assertTrue(ready.file.readBytes().contentEquals(apk))
    }

    @Test
    fun `a checksum mismatch is refused and leaves nothing staged`() {
        val refused = assertIs<ExecApkStaging.Pick.Refused>(stage(expected = "b".repeat(64)))
        assertTrue(refused.reason.contains("SHA-256"))
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `another package, an unreadable apk or a non-apk is refused`() {
        assertTrue(assertIs<ExecApkStaging.Pick.Refused>(stage(readPackage = "com.other.app")).reason.contains("com.other.app"))
        assertIs<ExecApkStaging.Pick.Refused>(stage(readPackage = null))
        val text = "hello".toByteArray()
        val textSha = MessageDigest.getInstance("SHA-256").digest(text).joinToString("") { "%02x".format(it) }
        assertIs<ExecApkStaging.Pick.Refused>(stage(bytes = text, expected = textSha))
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `a new pick replaces the old one and clear empties the folder`() {
        assertIs<ExecApkStaging.Pick.Ready>(stage())
        assertIs<ExecApkStaging.Pick.Ready>(stage())
        assertEquals(1, dir.listFiles().orEmpty().size)
        ExecApkStaging.clear(dir)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }
}
