package ai.droidcommand.app.supervised

import ai.droidcommand.agent.Message
import ai.droidcommand.agent.RetryPolicy
import ai.droidcommand.agent.Role
import ai.droidcommand.benchmark.BenchmarkDevice
import ai.droidcommand.benchmark.BenchmarkReport
import ai.droidcommand.benchmark.BenchmarkRunner
import ai.droidcommand.benchmark.BenchmarkSuite
import ai.droidcommand.benchmark.OraclePlanner
import ai.droidcommand.benchmark.StepModel
import ai.droidcommand.llm.LlmConfig
import ai.droidcommand.llm.LlmRequest
import ai.droidcommand.llm.LlmResponse
import ai.droidcommand.llm.openai.OpenAiLlmProvider
import ai.droidcommand.remote.HttpRequestSpec
import ai.droidcommand.remote.HttpResponseSpec
import ai.droidcommand.remote.HttpTransport
import ai.droidcommand.remote.HttpUrlConnectionTransport
import android.app.UiAutomation
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.EntryPointAccessors
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant

/**
 * DroidCommand's screen-control benchmark (docs/SCREEN_BENCHMARK.md). Runs BenchmarkSuite.V1 through the real
 * SupervisedRun on whatever device this test runs on, with DroidCommand screen control (the accessibility service)
 * as the backend, and writes a Markdown and JSON report to the app's files under `benchmark/`.
 *
 * Instrumentation arguments (`adb shell am instrument -e NAME VALUE ...`):
 *  - `benchmark_planner`: `oracle` (default; scripted steps, checks the harness, no AI), `pc` (an OpenAI-compatible
 *    server such as Ollama on the owner's PC), or `app` (the model Chat is set to: a cloud API key saved in Settings,
 *    which costs money per run, or the phone's own model).
 *  - `benchmark_base_url`, `benchmark_model`, optional `benchmark_key`: for `pc`.
 *  - `benchmark_tasks`: comma-separated task ids to run; default all.
 *
 * With `oracle` (the CI run) the test fails unless BenchmarkReport.oracleGatePasses. With a model it only reports:
 * a low score is a result, not a test failure. The harness presses Approve for each step in place of the owner; it
 * lives in the test APK only.
 */
@RunWith(AndroidJUnit4::class)
class ScreenBenchmarkTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val args = InstrumentationRegistry.getArguments()
    private val context = instrumentation.targetContext
    private val automation: UiAutomation by lazy {
        instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    }
    private val component = "${context.packageName}/${DcaAccessibilityService::class.java.name}"
    private var previousServices = ""
    private var previousEnabled = ""

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).bufferedReader().use { it.readText() }.trim()

    @Before
    fun turnOnScreenControl() {
        previousServices = shell("settings get secure enabled_accessibility_services")
        previousEnabled = shell("settings get secure accessibility_enabled")
        if (DcaAccessibilityService.current == null) {
            val merged = listOf(previousServices, component).filter { it.isNotBlank() && it != "null" }.distinct().joinToString(":")
            shell("settings put secure enabled_accessibility_services $merged")
            shell("settings put secure accessibility_enabled 1")
        }
        val end = SystemClock.uptimeMillis() + 20_000
        while (DcaAccessibilityService.current == null && SystemClock.uptimeMillis() < end) SystemClock.sleep(250)
        assertTrue("Android never connected DroidCommand screen control", DcaAccessibilityService.current != null)
    }

    @After
    fun putSettingBack() {
        if (previousServices.isBlank() || previousServices == "null") {
            shell("settings delete secure enabled_accessibility_services")
        } else {
            shell("settings put secure enabled_accessibility_services $previousServices")
        }
        if (previousEnabled.isBlank() || previousEnabled == "null") {
            shell("settings delete secure accessibility_enabled")
        } else {
            shell("settings put secure accessibility_enabled $previousEnabled")
        }
        shell("input keyevent 3")
    }

    private val device = object : BenchmarkDevice {
        override fun isInstalled(packageName: String) = shell("pm list packages $packageName").lines().any { it.trim() == "package:$packageName" }
        override fun launch(packageName: String) {
            shell("monkey -p $packageName -c android.intent.category.LAUNCHER 1")
        }
        override fun goHome() {
            shell("input keyevent 3")
        }
        override fun launcherPackage(): String? = shell(
            "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME",
        ).lines().lastOrNull { it.contains('/') }?.substringBefore('/')?.trim()
        override fun settle(millis: Long) = SystemClock.sleep(millis)
    }

    private fun pcModel(): StepModel {
        val baseUrl = requireNotNull(args.getString("benchmark_base_url")) { "benchmark_base_url is required for the pc planner" }
        val model = requireNotNull(args.getString("benchmark_model")) { "benchmark_model is required for the pc planner" }
        val key = args.getString("benchmark_key")?.takeIf { it.isNotBlank() }
        val inner = HttpUrlConnectionTransport()
        val slow = object : HttpTransport {
            override fun send(request: HttpRequestSpec): HttpResponseSpec =
                inner.send(request.copy(connectTimeoutMillis = 10_000, requestTimeoutMillis = 300_000))
        }
        val provider = OpenAiLlmProvider(
            LlmConfig(provider = "pc", model = model, endpoint = baseUrl, temperature = 0.0, authToken = { key }),
            slow,
            RetryPolicy(maxAttempts = 1),
            requireHttps = false,
        )
        return StepModel { prompt, _ ->
            when (val response = provider.complete(LlmRequest(systemPrompt = null, messages = listOf(Message(Role.USER, prompt)), temperature = 0.0))) {
                is LlmResponse.Text -> response.content
                is LlmResponse.Error -> throw IllegalStateException(response.error.message)
                else -> throw IllegalStateException("The model asked for a tool instead of replying")
            }
        }
    }

    private fun appModel(): StepModel {
        val ask = EntryPointAccessors.fromApplication(context.applicationContext, SupervisedAskEntryPoint::class.java).supervisedAsk()
        return StepModel { prompt, _ ->
            when (val result = ask.complete(prompt)) {
                is SupervisedAskResult.Text -> result.reply
                is SupervisedAskResult.Failed -> throw IllegalStateException(result.message)
            }
        }
    }

    @Test
    fun runsTheScreenBenchmark() {
        val planner = args.getString("benchmark_planner", "oracle").trim().lowercase()
        val wanted = args.getString("benchmark_tasks")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
        val tasks = BenchmarkSuite.V1.filter { wanted == null || it.id in wanted }
        val shared: StepModel? = when (planner) {
            "oracle" -> null
            "pc" -> pcModel()
            "app" -> appModel()
            else -> throw IllegalArgumentException("benchmark_planner must be oracle, pc or app, not '$planner'")
        }
        val runner = BenchmarkRunner(AccessibilityPhoneScreenAccess(context), device)
        val results = tasks.map { task ->
            val result = runner.run(task, shared ?: OraclePlanner(task.oracle))
            Log.i(TAG, "${task.id}: ${result.outcome} in ${result.steps} steps (${result.endReason})")
            result
        }
        val report = BenchmarkReport(
            suite = BenchmarkSuite.VERSION,
            planner = planner,
            model = if (planner == "pc") args.getString("benchmark_model").orEmpty() else "",
            device = "${Build.MANUFACTURER} ${Build.MODEL}, API ${Build.VERSION.SDK_INT}",
            startedAt = Instant.now().toString(),
            results = results,
        )
        val dir = File(context.getExternalFilesDir(null), "benchmark").apply { mkdirs() }
        val stamp = System.currentTimeMillis()
        File(dir, "report-$planner-$stamp.md").writeText(report.markdown())
        File(dir, "report-$planner-$stamp.json").writeText(report.json())
        report.markdown().lines().forEach { Log.i(TAG, it) }
        if (planner == "oracle") {
            assertTrue("Oracle benchmark gate failed:\n${report.markdown()}", report.oracleGatePasses(BenchmarkSuite.V1))
        }
    }

    private companion object {
        const val TAG = "DCABENCH"
    }
}
