package ai.droidcommand.app.shizuku

import ai.droidcommand.security.ExecCatalog
import ai.droidcommand.security.RiskTier
import ai.droidcommand.shizuku.ShizukuToolKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * COMPANION_EXEC's Shizuku capabilities name tools in core-shizuku by string (core-security does not depend on it).
 * This pins that each one names a fixed-purpose tool the app registers, never the arbitrary-command kind.
 */
class ExecShizukuCatalogTest {
    @Test
    fun `device state capability maps to the registered fixed-purpose Shizuku tool`() {
        val cap = assertNotNull(ExecCatalog.DEFAULT.get("shizuku.device.state"))
        assertEquals(ShizukuToolKind.DEVICE_STATE.toolName, cap.toolName)
        assertEquals(RiskTier.READ_ONLY, cap.risk)
        assertTrue(cap.allowedArgs.isEmpty())
    }

    @Test
    fun `package info capability maps to the registered fixed-purpose Shizuku tool`() {
        val cap = assertNotNull(ExecCatalog.DEFAULT.get("shizuku.package.info"))
        assertEquals(ShizukuToolKind.PACKAGE_INFO.toolName, cap.toolName)
        assertEquals(RiskTier.READ_ONLY, cap.risk)
        assertEquals(setOf("package"), cap.allowedArgs)
    }

    @Test
    fun `crash lines capability maps to the registered fixed-purpose Shizuku tool`() {
        val cap = assertNotNull(ExecCatalog.DEFAULT.get("shizuku.crash.lines"))
        assertEquals(ShizukuToolKind.CRASH_LINES.toolName, cap.toolName)
        assertEquals(RiskTier.READ_ONLY, cap.risk)
        assertEquals(setOf("package"), cap.allowedArgs)
    }

    @Test
    fun `apk install capability maps to the registered Shizuku install tool`() {
        val cap = assertNotNull(ExecCatalog.DEFAULT.get("shizuku.apk.install"))
        assertEquals(ShizukuToolKind.APK_INSTALL.toolName, cap.toolName)
        assertEquals(RiskTier.REVERSIBLE, cap.risk)
        assertEquals(setOf("package", "sha256"), cap.allowedArgs)
        assertEquals(setOf("apk_path"), cap.internalInputs)
    }

    @Test
    fun `runtime permission capabilities map to the allowlisted grant and revoke tools, not pm grant`() {
        val grant = assertNotNull(ExecCatalog.DEFAULT.get("shizuku.permission.grant"))
        val revoke = assertNotNull(ExecCatalog.DEFAULT.get("shizuku.permission.revoke"))
        assertEquals(ShizukuToolKind.PERMISSION_GRANT.toolName, grant.toolName)
        assertEquals(ShizukuToolKind.PERMISSION_REVOKE.toolName, revoke.toolName)
        listOf(grant, revoke).forEach {
            assertEquals(RiskTier.REVERSIBLE, it.risk)
            assertEquals(setOf("package", "permission"), it.allowedArgs)
            assertTrue(it.internalInputs.isEmpty())
        }
    }

    @Test
    fun `no COMPANION_EXEC capability reaches the arbitrary Shizuku command or pm grant`() {
        val tools = ExecCatalog.DEFAULT.all().map { it.toolName }
        assertTrue(ShizukuToolKind.EXEC.toolName !in tools)
        assertTrue(ShizukuToolKind.PM_GRANT.toolName !in tools)
    }
}
