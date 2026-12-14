package ai.droidcommand.quickcommands

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalFunctionCallParserTest {
    @Test
    fun `parses a json object and a tool_call wrapper`() {
        val json = LocalFunctionCallParser.parse("""{"name":"flashlight_on"}""", "torch")
        assertEquals(QuickActions.FLASHLIGHT_ON.id, json?.action?.id)
        assertEquals(QuickMatchSource.LOCAL_MODEL, json?.source)
        val wrapped = LocalFunctionCallParser.parse(
            """prefix <tool_call>{"name":"volume_down"}</tool_call>""",
            "quieter please",
        )
        assertEquals(QuickActions.VOLUME_DOWN.id, wrapped?.action?.id)
    }

    @Test
    fun `parses a set_alarm with hour and minute`() {
        val match = LocalFunctionCallParser.parse(
            """{"name":"set_alarm","arguments":{"hour":"7","minute":"30"}}""",
            "seven thirty",
        )
        assertEquals(QuickActions.SET_ALARM.id, match?.action?.id)
        assertEquals("7", match?.arguments?.get("hour"))
        assertEquals("30", match?.arguments?.get("minute"))
        val numeric = LocalFunctionCallParser.parse(
            """{"name":"set_alarm","arguments":{"hour":19,"minute":0}}""",
            "seven pm",
        )
        assertEquals("19", numeric?.arguments?.get("hour"))
        assertEquals("0", numeric?.arguments?.get("minute"))
    }

    @Test
    fun `refuses unknown names invented tools and bad alarm times`() {
        assertNull(LocalFunctionCallParser.parse("""{"name":"send_sms"}""", "text"))
        assertNull(LocalFunctionCallParser.parse("""{"name":"call"}""", "call"))
        assertNull(LocalFunctionCallParser.parse("""{"name":"open_victoryped"}""", "ped"))
        assertNull(LocalFunctionCallParser.parse("""{"name":"none"}""", "x"))
        assertNull(LocalFunctionCallParser.parse("""{"name":"not_a_real_action"}""", "x"))
        assertNull(LocalFunctionCallParser.parse("""{"name":"set_alarm"}""", "x"))
        assertNull(LocalFunctionCallParser.parse("""{"name":"set_alarm","arguments":{"hour":"99"}}""", "x"))
        assertNull(LocalFunctionCallParser.parse("""{"name":"flashlight_on","arguments":{"extra":"1"}}""", "x"))
        assertNull(LocalFunctionCallParser.parse("", "x"))
        assertNull(LocalFunctionCallParser.parse(null, "x"))
    }

    @Test
    fun `system prompt lists only allow-listed ids`() {
        val prompt = LocalFunctionCallParser.systemPrompt()
        QuickActions.all.forEach { spec ->
            assertTrue(spec.id in prompt, spec.id)
        }
        QuickActions.neverAllowedNames.forEach { name ->
            assertTrue("- $name:" !in prompt, name)
        }
    }
}
