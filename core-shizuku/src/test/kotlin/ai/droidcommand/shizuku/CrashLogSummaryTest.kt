package ai.droidcommand.shizuku

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CrashLogSummaryTest {
    private fun crash(time: String, pid: Int, process: String, cause: String, extra: Int = 2): String {
        val p = pid.toString().padStart(5)
        val lines = mutableListOf(
            "12-22 $time $p $p E AndroidRuntime: FATAL EXCEPTION: main",
            "12-22 $time $p $p E AndroidRuntime: Process: $process, PID: $pid",
            "12-22 $time $p $p E AndroidRuntime: $cause",
        )
        repeat(extra) { lines += "12-22 $time $p $p E AndroidRuntime: \tat com.example.Foo.bar(Foo.kt:${it + 1})" }
        return lines.joinToString("\n")
    }

    private val log = listOf(
        "--------- beginning of crash",
        crash("10:00:00.001", 1111, "com.example.app", "java.lang.IllegalStateException: one"),
        crash("10:01:00.001", 2222, "com.other.app", "java.lang.RuntimeException: secret of another app"),
        "12-22 10:01:30.000  3333  3333 F DEBUG   : >>> com.example.app <<<",
        crash("10:02:00.001", 4444, "com.example.app:remote", "java.lang.NullPointerException: two"),
        "12-22 10:02:00.002  9999  9999 E AndroidRuntime: unrelated line from another pid",
        "not a logcat line at all",
    ).joinToString("\n")

    @Test
    fun `keeps only the named package's java crashes`() {
        val out = CrashLogSummary.from("com.example.app", log)
        val lines = out.lines()
        assertEquals("package=com.example.app", lines[0])
        assertEquals("crashes=2", lines[1])
        assertTrue(out.contains("--- 12-22 10:00:00.001"))
        assertTrue(out.contains("IllegalStateException: one"))
        assertTrue(out.contains("NullPointerException: two"))
        assertFalse(out.contains("another app"))
        assertFalse(out.contains("DEBUG"))
        assertFalse(out.contains("unrelated line"))
        assertFalse(out.contains("not a logcat line"))
    }

    @Test
    fun `no crashes is an answer, and a prefix of a package does not match`() {
        assertEquals("package=com.absent.app\ncrashes=0", CrashLogSummary.from("com.absent.app", log))
        assertTrue(CrashLogSummary.from("com.example", log).endsWith("crashes=0"))
        assertEquals("package=a.b\ncrashes=0", CrashLogSummary.from("a.b", ""))
    }

    @Test
    fun `crashes and lines are bounded`() {
        val many = (1..5).joinToString("\n") { crash("10:0$it:00.000", 1000 + it, "a.b", "E$it", extra = 60) }
        val out = CrashLogSummary.from("a.b", many)
        assertTrue(out.lines()[1].startsWith("crashes=5 (showing the last 3)"))
        assertFalse(out.contains("E1\n") || out.contains("E2\n"))
        assertTrue(out.contains("E5"))
        assertEquals(3, out.lines().count { it.startsWith("(") && it.endsWith("more lines not shown)") })
        val long = crash("10:00:00.000", 7, "a.b", "x".repeat(1000), extra = 0)
        assertTrue(CrashLogSummary.from("a.b", long).lines().all { it.length <= CrashLogSummary.MAX_LINE_CHARS + 1 })
    }

    @Test
    fun `runner refuses an unsafe package name before spawning`() {
        val bad = assertIs<PrivilegedResult.Failure>(PrivilegedProcessRunner.readCrashLines("a.b && id"))
        assertEquals("Invalid package name", bad.reason)
    }
}
