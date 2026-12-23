package ai.droidcommand.shizuku

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PackageInfoSummaryTest {
    private val dump = """
        Activity Resolver Table:
          Non-Data Actions:
              android.intent.action.MAIN:
                1a2b3c ai.droidcommand.app/.MainActivity filter 4d5e
        Permissions:
          Permission [ai.droidcommand.app.SECRET] (77):
            sourcePackage=ai.droidcommand.app
        Packages:
          Package [ai.droidcommand.app] (9f8e7d):
            userId=10234
            codePath=/data/app/~~abc==/ai.droidcommand.app-xyz==
            versionCode=4211 minSdk=26 targetSdk=35
            versionName=0.42.1
            signatures=PackageSignatures{1234 version:3, signatures:[deadbeef], past signatures:[]}
            firstInstallTime=2026-12-01 10:00:00
            lastUpdateTime=2026-12-22 09:30:00
            installerPackageName=com.android.vending
            install permissions:
              android.permission.INTERNET: granted=true
            User 0: ceDataInode=555 installed=true hidden=false suspended=false distractionFlags=0 stopped=false notLaunched=false enabled=0 instant=false virtual=false
              runtime permissions:
                android.permission.POST_NOTIFICATIONS: granted=true
            User 10: ceDataInode=0 installed=false hidden=false suspended=false stopped=true enabled=0
        Hidden system packages:
          Package [ai.droidcommand.app] (1111):
            versionCode=1 minSdk=26 targetSdk=35
    """.trimIndent()

    @Test
    fun `keeps only named fields from the package's own block`() {
        val summary = PackageInfoSummary.from("ai.droidcommand.app", dump)!!
        assertEquals(
            listOf(
                "package=ai.droidcommand.app",
                "versionCode=4211 minSdk=26 targetSdk=35",
                "versionName=0.42.1",
                "firstInstallTime=2026-12-01 10:00:00",
                "lastUpdateTime=2026-12-22 09:30:00",
                "installerPackageName=com.android.vending",
                "user 0: installed=true hidden=false suspended=false stopped=false enabled=0",
                "user 10: installed=false hidden=false suspended=false stopped=true enabled=0",
            ),
            summary.lines(),
        )
        listOf("codePath", "signatures", "userId", "permission", "ceDataInode", "MainActivity", "versionCode=1 ").forEach {
            assertFalse(summary.contains(it), "summary leaked $it")
        }
    }

    @Test
    fun `missing package block is null and other packages do not match`() {
        assertNull(PackageInfoSummary.from("com.example.absent", dump))
        assertNull(PackageInfoSummary.from("ai.droidcommand", dump))
        assertNull(PackageInfoSummary.from("ai.droidcommand.app", "Unable to find package: ai.droidcommand.app"))
    }

    @Test
    fun `long values are clipped`() {
        val long = "Packages:\n  Package [a.b] (1):\n    versionName=" + "x".repeat(500) + "\n"
        val line = PackageInfoSummary.from("a.b", long)!!.lines()[1]
        assertTrue(line.length <= PackageInfoSummary.MAX_LINE_CHARS + 1)
    }

    @Test
    fun `runner refuses an unsafe package name before spawning`() {
        val bad = assertIs<PrivilegedResult.Failure>(PrivilegedProcessRunner.readPackageInfo("a.b; id"))
        assertEquals("Invalid package name", bad.reason)
        assertIs<PrivilegedResult.Failure>(PrivilegedProcessRunner.readPackageInfo("id"))
    }
}
