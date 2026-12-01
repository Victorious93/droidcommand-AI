package ai.droidcommand.app.automation

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VictorTaskerStepOptionsTest {
    private val rich = VictorTaskerWorkflow(
        "wf", "Rich", listOf("a", "b", "c"),
        listOf(
            VictorTaskerStepOptions(maxAttempts = 3, timeoutSeconds = 30, onFailure = VictorTaskerRoute.GoTo(2)),
            VictorTaskerStepOptions(condition = VictorTaskerCondition.PreviousOutputContains("ok; =done"), onSuccess = VictorTaskerRoute.Stop),
            VictorTaskerStepOptions(condition = VictorTaskerCondition.PreviousFailed, onFailure = VictorTaskerRoute.Next),
        ),
        totalTimeoutSeconds = 600,
    )

    @Test fun v2RoundTripsAndPlainWorkflowsStayV1() {
        val line = VictorTaskerWorkflowCodec.encode(rich)
        assertTrue(line.startsWith("v2\t"))
        assertEquals(rich, VictorTaskerWorkflowCodec.decode(line))
        val plain = VictorTaskerWorkflow("p", "Plain", listOf("a"))
        assertTrue(VictorTaskerWorkflowCodec.encode(plain).startsWith("v1\t"))
        val allDefault = plain.copy(stepOptions = listOf(VictorTaskerStepOptions()))
        assertEquals(plain, VictorTaskerWorkflowCodec.decode(VictorTaskerWorkflowCodec.encode(allDefault)))
    }

    @Test fun registryPersistsOptions() {
        val dir: File = Files.createTempDirectory("victortasker-options").toFile()
        try {
            val store = VictorTaskerWorkflowRegistry(dir)
            store.save(listOf(rich))
            assertEquals(listOf(rich), store.load())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun rejectsUnsafeOptions() {
        fun bad(options: VictorTaskerStepOptions, index: Int = 1, count: Int = 3) = assertNotNull(VictorTaskerStepOptions.problem(options, index, count))
        bad(VictorTaskerStepOptions(maxAttempts = 4))
        bad(VictorTaskerStepOptions(maxAttempts = 0))
        bad(VictorTaskerStepOptions(timeoutSeconds = 1))
        bad(VictorTaskerStepOptions(timeoutSeconds = 10_000))
        bad(VictorTaskerStepOptions(onFailure = VictorTaskerRoute.GoTo(1)))
        bad(VictorTaskerStepOptions(onSuccess = VictorTaskerRoute.GoTo(0)))
        bad(VictorTaskerStepOptions(onFailure = VictorTaskerRoute.GoTo(3)))
        bad(VictorTaskerStepOptions(condition = VictorTaskerCondition.PreviousFailed), index = 0)
        bad(VictorTaskerStepOptions(condition = VictorTaskerCondition.PreviousOutputContains("")))
        assertNull(VictorTaskerStepOptions.problem(VictorTaskerStepOptions(onFailure = VictorTaskerRoute.GoTo(2)), 1, 3))
        assertFalse(VictorTaskerWorkflowCodec.valid(rich.copy(totalTimeoutSeconds = 5)))
        assertFalse(VictorTaskerWorkflowCodec.valid(rich.copy(stepOptions = rich.stepOptions.take(2))))
    }

    @Test fun malformedV2LinesAreDropped() {
        assertNull(VictorTaskerWorkflowCodec.decode("v2\twf\tname\t600\t1\ta\twhen=sometimes;text=;tries=1;timeout=300;ok=next;fail=stop"))
        assertNull(VictorTaskerWorkflowCodec.decode("v2\twf\tname\t600\t1\ta\twhen=always;tries=1;timeout=300;ok=next;fail=stop"))
        assertNull(VictorTaskerWorkflowCodec.decode("v2\twf\tname\t600\t2\ta\twhen=always;text=;tries=1;timeout=300;ok=next;fail=stop"))
        assertNull(VictorTaskerWorkflowCodec.decode("v2\twf\tname\t600\t1\ta\twhen=always;text=;tries=9;timeout=300;ok=next;fail=stop"))
    }

    @Test fun aiStepsCannotAskForRetries() {
        val keys = listOf(AutomationKey("ai", "Ask", AutomationAction.Ai("anthropic", "hi")))
        val flow = VictorTaskerWorkflow("w", "W", listOf("ai"), listOf(VictorTaskerStepOptions(maxAttempts = 2)))
        assertNotNull(VictorTaskerWorkflowEditing.problem(flow, keys))
        assertNull(VictorTaskerWorkflowEditing.problem(flow.copy(stepOptions = emptyList()), keys))
    }

    @Test fun movingStepsCarriesTheirOptions() {
        val (steps, options) = VictorTaskerWorkflowEditing.moveStep(rich.stepIds, rich.stepOptions, 2, 0)
        assertEquals(listOf("c", "a", "b"), steps)
        assertEquals(rich.stepOptions[2], options[0])
    }

    @Test fun exportAndImportCarryOptions() {
        val keys = listOf("a", "b", "c").map { AutomationKey(it, it.uppercase(), AutomationAction.Shell("ls", it)) }
        val exported = assertIs<VictorTaskerWorkflowTransfer.ExportResult.Exported>(VictorTaskerWorkflowTransfer.export(listOf(rich), keys))
        assertTrue(exported.json.contains("\"onFailure\": \"step:3\""))
        val spec = assertIs<VictorTaskerWorkflowTransfer.ParseResult.Parsed>(VictorTaskerWorkflowTransfer.parse(exported.json)).workflows.single()
        assertEquals(rich.stepOptions, spec.stepOptions)
        assertEquals(600, spec.totalTimeoutSeconds)
        val plan = VictorTaskerWorkflowImport.plan(listOf(spec), keys, emptyList(), emptySet(), false) { "n" }
        assertEquals(rich.stepOptions, plan.workflows.single().stepOptions)
    }

    @Test fun importRejectsOptionsInV1AndUnsafeOptionsInV2() {
        val step = """{"label":"L","action":"shell","executable":"ls","args":"","maxAttempts":2}"""
        assertIs<VictorTaskerWorkflowTransfer.ParseResult.Rejected>(
            VictorTaskerWorkflowTransfer.parse("""{"format":"victortasker.workflows","version":1,"workflows":[{"label":"A","steps":[$step]}]}"""),
        )
        assertIs<VictorTaskerWorkflowTransfer.ParseResult.Parsed>(
            VictorTaskerWorkflowTransfer.parse("""{"format":"victortasker.workflows","version":2,"workflows":[{"label":"A","steps":[$step]}]}"""),
        )
        fun v2(stepJson: String) = VictorTaskerWorkflowTransfer.parse(
            """{"format":"victortasker.workflows","version":2,"workflows":[{"label":"A","steps":[{"label":"F","action":"shell","executable":"ls","args":""},$stepJson]}]}""",
        )
        assertIs<VictorTaskerWorkflowTransfer.ParseResult.Rejected>(v2("""{"label":"L","action":"shell","executable":"ls","args":"","maxAttempts":5}"""))
        assertIs<VictorTaskerWorkflowTransfer.ParseResult.Rejected>(v2("""{"label":"L","action":"shell","executable":"ls","args":"","onFailure":"step:1"}"""))
        assertIs<VictorTaskerWorkflowTransfer.ParseResult.Rejected>(v2("""{"label":"L","action":"shell","executable":"ls","args":"","when":"sometimes"}"""))
        assertIs<VictorTaskerWorkflowTransfer.ParseResult.Rejected>(v2("""{"label":"L","action":"shell","executable":"ls","args":"","outputContains":"x"}"""))
        assertIs<VictorTaskerWorkflowTransfer.ParseResult.Rejected>(v2("""{"label":"L","action":"ai","provider":"openai","prompt":"hi","maxAttempts":2}"""))
        assertIs<VictorTaskerWorkflowTransfer.ParseResult.Parsed>(
            v2("""{"label":"L","action":"shell","executable":"ls","args":"","when":"previous_output_contains","outputContains":"ok"}"""),
        )
    }

    @Test fun fileLedgerAndAuditPersistAndStayBounded() {
        val dir: File = Files.createTempDirectory("victortasker-ledger").toFile()
        try {
            val ledger = FileRunLedger(dir, maxEntries = 3)
            (1..5).forEach { ledger.record("run:$it", VictorTaskerStepState.SUCCEEDED) }
            assertNull(FileRunLedger(dir).state("run:1"))
            assertEquals(VictorTaskerStepState.SUCCEEDED, FileRunLedger(dir).state("run:5"))
            val audit = FileAuditSink(dir, maxEntries = 2)
            (1..4).forEach { audit.record(VictorTaskerStepAudit(it.toLong(), "r", "w", it, "S\tep", 1, VictorTaskerStepAudit.Event.STARTED)) }
            val recent = FileAuditSink(dir).recent()
            assertEquals(listOf(3, 4), recent.map { it.stepNumber })
            assertEquals("S\tep", recent.first().stepLabel)
        } finally {
            dir.deleteRecursively()
        }
    }
}
