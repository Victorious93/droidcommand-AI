package ai.droidcommand.app.supervised.agent

import ai.droidcommand.app.supervised.DcaAccessibilityService
import ai.droidcommand.config.AssistantCapabilitySettings
import ai.droidcommand.screen.agentbridge.PhoneMcpHttpServer
import android.app.UiAutomation
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dagger.hilt.android.EntryPointAccessors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

/**
 * Phone control for coding agents, on a real Android runtime (the CI emulator, emulator-smoke.sh step 1b): an MCP
 * client speaks to DroidCommand's loopback endpoint exactly as Claude Code does (HTTP POST of JSON-RPC with the bearer
 * token), and the owner's Allow / Deny is tapped on DroidCommand's own approval screen with UiAutomator.
 *
 * Checks: wrong token and browser Origin are refused; the first read waits for the owner's session Allow; a step the
 * owner denies runs nothing and ends the session; the next read asks again; an allowed open_app step really opens
 * Contacts through the accessibility backend. Runs in its own instrumentation process, with UiAutomation told not to
 * suppress accessibility services, because DroidCommand screen control must stay connected.
 */
@RunWith(AndroidJUnit4::class)
class PhoneAgentControlTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private lateinit var device: UiDevice
    private val automation: UiAutomation by lazy { instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES) }
    private val entry = EntryPointAccessors.fromApplication(context.applicationContext, PhoneAgentHostEntryPoint::class.java)
    private val host = entry.phoneAgentHost()
    private val store = entry.capabilitySettings()
    private val component = "${context.packageName}/${DcaAccessibilityService::class.java.name}"
    private val pool = Executors.newSingleThreadExecutor()
    private lateinit var savedCapabilities: AssistantCapabilitySettings
    private var previousServices = ""
    private var previousEnabled = ""
    private var nextId = 1

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).bufferedReader().use { it.readText() }.trim()

    private fun waitFor(timeoutMs: Long, check: () -> Boolean): Boolean {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < end) {
            if (check()) return true
            SystemClock.sleep(250)
        }
        return check()
    }

    @Before
    fun turnOn() {
        Configurator.getInstance().uiAutomationFlags = UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES
        device = UiDevice.getInstance(instrumentation)
        previousServices = shell("settings get secure enabled_accessibility_services")
        previousEnabled = shell("settings get secure accessibility_enabled")
        shell("settings put secure enabled_accessibility_services $component")
        shell("settings put secure accessibility_enabled 1")
        assertTrue("DroidCommand screen control never connected", waitFor(20_000) { DcaAccessibilityService.current != null })
        for (p in listOf("READ_CONTACTS", "WRITE_CONTACTS", "GET_ACCOUNTS")) shell("pm grant com.android.contacts android.permission.$p")
        savedCapabilities = store.load()
        store.save(savedCapabilities.copy(supervisedPhoneControlEnabled = true, agentPhoneControlEnabled = true))
        host.sync()
        assertTrue("the endpoint did not start: ${host.lastError}", waitFor(5_000) { host.running() })
    }

    @After
    fun putBack() {
        pool.shutdownNow()
        store.save(savedCapabilities)
        host.sync()
        if (previousServices.isBlank() || previousServices == "null") shell("settings delete secure enabled_accessibility_services") else shell("settings put secure enabled_accessibility_services $previousServices")
        if (previousEnabled.isBlank() || previousEnabled == "null") shell("settings delete secure accessibility_enabled") else shell("settings put secure accessibility_enabled $previousEnabled")
    }

    private data class Http(val status: Int, val body: String)

    private fun post(body: String, token: String? = host.token(), origin: String? = null): Http {
        val c = URL("http://127.0.0.1:${PhoneMcpHttpServer.DEFAULT_PORT}/mcp").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.connectTimeout = 5_000
        c.readTimeout = 90_000
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("Accept", "application/json, text/event-stream")
        token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
        origin?.let { c.setRequestProperty("Origin", it) }
        c.outputStream.use { it.write(body.toByteArray()) }
        val status = c.responseCode
        val text = (if (status < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        c.disconnect()
        return Http(status, text)
    }

    private fun call(tool: String, args: String = "{}"): Future<JsonObject> = pool.submit<JsonObject> {
        val r = post("""{"jsonrpc":"2.0","id":${nextId++},"method":"tools/call","params":{"name":"$tool","arguments":$args}}""")
        assertEquals(r.body, 200, r.status)
        Json.parseToJsonElement(r.body).jsonObject["result"]!!.jsonObject
    }

    private fun JsonObject.text() = this["content"]!!.jsonArray.first().jsonObject["text"]!!.jsonPrimitive.content
    private fun JsonObject.isError() = this["isError"]!!.jsonPrimitive.content.toBoolean()

    private fun answer(titleStart: String, label: String) {
        assertTrue("DroidCommand's approval screen '$titleStart' did not appear", device.wait(Until.hasObject(By.textStartsWith(titleStart)), 20_000))
        val button = device.wait(Until.findObject(By.text(Pattern.compile("(?i)" + Pattern.quote(label)))), 5_000)
        assertTrue("no $label button", button != null)
        button.click()
    }

    @Test
    fun ownerAllowsTheSessionDeniesAStepAndAllowsTheNextOne() {
        // Who may call.
        assertEquals(401, post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", token = "0".repeat(64)).status)
        assertEquals(403, post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", origin = "https://example.com").status)
        val init = post("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"ci-agent","version":"1"}}}""")
        assertEquals(200, init.status)
        assertTrue(init.body.contains("droidcommand-phone"))
        assertEquals(202, post("""{"jsonrpc":"2.0","method":"notifications/initialized"}""").status)

        device.pressHome()
        assertTrue(waitFor(10_000) { device.currentPackageName != context.packageName })

        // 1. The first read waits for the owner's session Allow.
        val firstRead = call("phone_read_screen")
        answer("Let ci-agent use your screen", "Allow")
        val read = firstRead.get(60, TimeUnit.SECONDS)
        assertFalse(read.text(), read.isError())
        assertTrue(read.text().contains("Foreground app:"))
        Log.i(TAG, "first read:\n${read.text().take(800)}")

        // 2. A step the owner denies runs nothing and ends the session.
        val denied = call("phone_act", """{"action":"open_app","package":"com.android.contacts","reason":"ci: denied step"}""")
        answer("Let ci-agent do this step", "Deny")
        val deniedResult = denied.get(60, TimeUnit.SECONDS)
        assertTrue(deniedResult.isError())
        assertTrue(deniedResult.text().contains("Deny"))
        SystemClock.sleep(1_500)
        assertFalse("Contacts opened although the owner tapped Deny", device.currentPackageName == "com.android.contacts")

        // 3. The next read asks the owner again; an allowed step runs through the accessibility backend.
        val secondRead = call("phone_read_screen")
        answer("Let ci-agent use your screen", "Allow")
        assertFalse(secondRead.get(60, TimeUnit.SECONDS).isError())
        val allowed = call("phone_act", """{"action":"open_app","package":"com.android.contacts","reason":"ci: allowed step"}""")
        answer("Let ci-agent do this step", "Allow")
        val allowedResult = allowed.get(60, TimeUnit.SECONDS)
        assertFalse(allowedResult.text(), allowedResult.isError())
        assertTrue(
            "Contacts did not open after the owner's Allow (front: ${device.currentPackageName})",
            waitFor(10_000) { device.currentPackageName == "com.android.contacts" },
        )

        val end = call("phone_end").get(10, TimeUnit.SECONDS)
        assertTrue(end.text().contains("ended"))
        device.pressHome()
    }

    private companion object {
        const val TAG = "AGENTCONTROL"
    }
}
