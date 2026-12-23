package ai.droidcommand.root

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Parser cases plus real subprocess runs against fake `su` shell scripts,
 * matching [MagiskProviderTest]'s fixture style. No real root manager is
 * available here, so on-device detection remains NOT RUNTIME VERIFIED.
 */
class SuClientDetectorTest {
    private lateinit var tempDir: File

    @BeforeTest
    fun setUp() {
        tempDir = createTempDirectory("su-client-detector-test").toFile()
    }

    @AfterTest
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun fakeSu(body: String): String {
        val file = File(tempDir, "su")
        file.writeText("#!/bin/sh\n$body\n")
        file.setExecutable(true)
        return file.absolutePath
    }

    @Test
    fun recognizesEachClientFamilyAndNumericVersion() {
        assertEquals(SuClientReport(SuClientFamily.MAGISK, "27.0"), parseSuClientResponse("27.0:MAGISKSU\n"))
        assertEquals(SuClientReport(SuClientFamily.KERNELSU, "12081"), parseSuClientResponse("12081:KernelSU\n"))
        assertEquals(SuClientReport(SuClientFamily.APATCH, "11039"), parseSuClientResponse("11039:APatch"))
    }

    @Test
    fun recognizedFamilyWithNonNumericPrefixHasNoVersion() {
        assertEquals(SuClientReport(SuClientFamily.KERNELSU, null), parseSuClientResponse("v1.0.5-next:KernelSU\n"))
    }

    @Test
    fun unrecognizedOrMalformedResponsesAreUnknown() {
        listOf(
            "16 com.koushikdutta.superuser",
            "27.0:magisksu",
            ":MAGISKSU",
            " :KernelSU",
            "27.0:MAGISKSU\nextra",
            "27.0:MAGISKSU;rm -rf /",
            "x".repeat(97) + ":APatch",
            "",
        ).forEach { assertEquals(SuClientReport(SuClientFamily.UNKNOWN, null), parseSuClientResponse(it), it) }
    }

    @Test
    fun nullResponseIsUnavailable() {
        assertEquals(SuClientReport(SuClientFamily.UNAVAILABLE, null), parseSuClientResponse(null))
    }

    @Test
    fun detectsClientFromRealSubprocess() {
        val su = fakeSu("[ \"\$1\" = \"-v\" ] && echo '1.0.3:KernelSU' && exit 0\nexit 1")
        assertEquals(SuClientReport(SuClientFamily.KERNELSU, "1.0.3"), SuClientDetector(suExecutable = su).detect())
    }

    @Test
    fun nonzeroExitIsUnavailableEvenWithRecognizedOutput() {
        val su = fakeSu("echo '27.0:MAGISKSU'\nexit 1")
        assertEquals(SuClientFamily.UNAVAILABLE, SuClientDetector(suExecutable = su).detect().family)
    }

    @Test
    fun missingExecutableIsUnavailable() {
        val missing = File(tempDir, "no-such-su").absolutePath
        assertEquals(SuClientFamily.UNAVAILABLE, SuClientDetector(suExecutable = missing).detect().family)
    }

    @Test
    fun timeoutIsUnavailable() {
        val su = fakeSu("sleep 5\necho '27.0:MAGISKSU'")
        assertEquals(SuClientFamily.UNAVAILABLE, SuClientDetector(suExecutable = su, timeoutMillis = 200).detect().family)
    }

    @Test
    fun oversizedResponseIsUnavailable() {
        val su = fakeSu("printf '%0200d:APatch\\n' 1")
        assertEquals(SuClientFamily.UNAVAILABLE, SuClientDetector(suExecutable = su).detect().family)
    }
}
