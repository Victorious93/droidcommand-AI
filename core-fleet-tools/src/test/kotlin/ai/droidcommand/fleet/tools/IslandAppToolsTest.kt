package ai.droidcommand.fleet.tools

import ai.droidcommand.agent.Initiator
import ai.droidcommand.agent.SecurityLevel
import ai.droidcommand.agent.ToolResult
import ai.droidcommand.fleet.messenger.ExternalNodeCatalog
import ai.droidcommand.fleet.messenger.LiveCallResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

private class FakeIslandBridge : IslandAppBridge {
    var lists = 0
    val changes = mutableListOf<Pair<String, JsonObject>>()
    var listResult: LiveCallResult = LiveCallResult.Success("island.apps.list", buildJsonObject { put("available", JsonPrimitive(true)) })
    var changeResult: LiveCallResult = LiveCallResult.Success("island.app.set", buildJsonObject { put("state", JsonPrimitive("sent")) })

    override fun list(): LiveCallResult = listResult.also { lists++ }

    override fun change(operation: String, params: JsonObject): LiveCallResult = changeResult.also { changes += operation to params }
}

class IslandAppToolsTest {
    private val bridge = FakeIslandBridge()
    private val tools = IslandAppTools.all(bridge).associateBy { it.spec.name }
    private val set = tools.getValue("island_app_set")
    private val permission = tools.getValue("island_app_permission")

    @Test
    fun `three tools, all remote-only and SENSITIVE, named as the COMPANION_EXEC catalog names them`() {
        assertEquals(setOf("island_apps_list", "island_app_set", "island_app_permission"), tools.keys)
        for (tool in tools.values) {
            assertEquals(setOf(Initiator.REMOTE), tool.spec.requiredInitiator, tool.spec.name)
            assertEquals(SecurityLevel.SENSITIVE, tool.spec.securityLevel, tool.spec.name)
        }
    }

    @Test
    fun `a freeze goes as package and action only, and sent is not reported as done`() {
        val result = set.execute(mapOf("package" to "com.example.chat", "action" to "freeze"))
        val ok = assertIs<ToolResult.Success>(result)
        assertTrue(ok.output.contains("check with island_apps_list"))
        val (op, params) = bridge.changes.single()
        assertEquals(ExternalNodeCatalog.VICTOR_LAUNCH_ISLAND_APP_SET, op)
        assertEquals(setOf("package", "action"), params.keys)
    }

    @Test
    fun `bad arguments never reach VictorLaunch`() {
        val refused = listOf(
            set to mapOf("package" to "com.example.chat", "action" to "clone"),
            set to mapOf("package" to "not a package", "action" to "freeze"),
            set to mapOf("package" to "com.victorious.launch", "action" to "hide"),
            permission to mapOf("package" to "com.example.chat", "permission" to "CAMERA", "state" to "granted"),
            permission to mapOf("package" to "com.example.chat", "permission" to "android.permission.CAMERA", "state" to "on"),
            permission to mapOf("package" to "com.example.chat", "permission" to "android.permission.camera; rm", "state" to "denied"),
        )
        for ((tool, input) in refused) assertIs<ToolResult.Failure>(tool.execute(input), input.toString())
        assertTrue(bridge.changes.isEmpty())
    }

    @Test
    fun `a permission change carries exactly package, permission and state`() {
        assertIs<ToolResult.Success>(
            permission.execute(mapOf("package" to "com.example.chat", "permission" to "android.permission.CAMERA", "state" to "denied")),
        )
        val (op, params) = bridge.changes.single()
        assertEquals(ExternalNodeCatalog.VICTOR_LAUNCH_ISLAND_APP_PERMISSION, op)
        assertEquals("android.permission.CAMERA", (params["permission"] as JsonPrimitive).content)
        assertEquals(setOf("package", "permission", "state"), params.keys)
    }

    @Test
    fun `a denied Allow, a paused Island and an odd reply all fail and say nothing changed`() {
        bridge.changeResult = LiveCallResult.RemoteError("island.app.set", "denied", "confirmation_required", null)
        val denied = assertIs<ToolResult.Failure>(set.execute(mapOf("package" to "com.example.chat", "action" to "hide")))
        assertTrue(denied.reason.contains("didn't allow"))
        bridge.changeResult = LiveCallResult.RemoteError("island.app.set", "paused", "not_available", null)
        assertTrue(assertIs<ToolResult.Failure>(set.execute(mapOf("package" to "com.example.chat", "action" to "hide"))).reason.contains("paused"))
        bridge.changeResult = LiveCallResult.Success("island.app.set", JsonObject(emptyMap()))
        assertIs<ToolResult.Failure>(set.execute(mapOf("package" to "com.example.chat", "action" to "hide")))
    }

    @Test
    fun `the list takes no input and passes VictorLaunch's reply through`() {
        val list = tools.getValue("island_apps_list")
        assertIs<ToolResult.Failure>(list.execute(mapOf("package" to "x")))
        assertEquals(0, bridge.lists)
        val ok = assertIs<ToolResult.Success>(list.execute(emptyMap()))
        assertTrue(ok.output.contains("available"))
        assertFalse(bridge.changes.isNotEmpty())
    }
}
