package ai.droidcommand.checkins

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CheckInToolPolicyTest {
    @Test
    fun `the allow-list is empty so a check-in is model-text only`() {
        assertEquals(emptySet(), CheckInToolPolicy.allowed)
        assertFalse(CheckInToolPolicy.isAllowed("web_search"))
        assertFalse(CheckInToolPolicy.isAllowed("list_directory"))
        assertFalse(CheckInToolPolicy.isAllowed("system_settings_read"))
        assertFalse(CheckInToolPolicy.isAllowed("anything"))
    }

    @Test
    fun `every mutating tool is denied`() {
        assertTrue(CheckInToolPolicy.mutating.isNotEmpty())
        for (name in CheckInToolPolicy.mutating) {
            assertFalse(CheckInToolPolicy.isAllowed(name), name)
            assertFalse(name in CheckInToolPolicy.allowed, name)
            assertTrue(CheckInToolPolicy.denyMessage(name).contains(name), name)
        }
    }

    @Test
    fun `sms email shell termux fleet intents and kali tools stay denied`() {
        val names = listOf(
            "send_sms",
            "communications_send_email",
            "write_file",
            "run_shell_command",
            "run_termux_command",
            "fleet_send_command",
            "tap",
            "send_broadcast",
            "run_kali_authorized_scan",
            "run_metasploit_module",
            "remote_command",
            "ask_ai",
            "approve",
        )
        names.forEach { assertFalse(CheckInToolPolicy.isAllowed(it), it) }
    }
}
