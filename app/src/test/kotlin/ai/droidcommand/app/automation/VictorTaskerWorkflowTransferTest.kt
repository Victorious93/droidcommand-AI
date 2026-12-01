package ai.droidcommand.app.automation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class VictorTaskerWorkflowTransferTest {
    private val list = AutomationKey("k1", "List", AutomationAction.Shell("ls", "-la"))
    private val ask = AutomationKey("k2", "Ask", AutomationAction.Ai("anthropic", "Summarise my day"))
    private val flow = VictorTaskerWorkflow("wf1", "Morning", listOf("k1", "k2"))

    private fun parsed(text: String) = assertIs<VictorTaskerWorkflowTransfer.ParseResult.Parsed>(VictorTaskerWorkflowTransfer.parse(text))

    private fun rejected(text: String) = assertIs<VictorTaskerWorkflowTransfer.ParseResult.Rejected>(VictorTaskerWorkflowTransfer.parse(text))

    private fun doc(workflows: String, version: String = "1", extra: String = "") =
        """{"format":"victortasker.workflows","version":$version,"workflows":[$workflows]$extra}"""

    private val okStep = """{"label":"List","action":"shell","executable":"ls","args":"-la"}"""

    @Test fun exportRoundTripsThroughImport() {
        val exported = assertIs<VictorTaskerWorkflowTransfer.ExportResult.Exported>(
            VictorTaskerWorkflowTransfer.export(listOf(flow), listOf(list, ask)),
        )
        assertEquals(1, exported.workflowCount)
        val specs = parsed(exported.json).workflows
        assertEquals(1, specs.size)
        assertEquals("Morning", specs[0].label)
        assertEquals(listOf(list.action, ask.action), specs[0].steps.map { it.action })
        assertEquals(listOf("List", "Ask"), specs[0].steps.map { it.label })
    }

    @Test fun exportContainsNoInternalIdsVaultIdsOrSchedules() {
        val json = (VictorTaskerWorkflowTransfer.export(listOf(flow), listOf(list, ask)) as VictorTaskerWorkflowTransfer.ExportResult.Exported).json
        assertFalse(json.contains("wf1"))
        assertFalse(json.contains("\"k1\""))
        assertFalse(json.contains("api_key"))
        assertFalse(json.contains("interval"))
        assertTrue(json.contains("\"version\": 2"))
    }

    @Test fun exportRefusesSecretsAndDeletedKeys() {
        val leaky = AutomationKey("k3", "Call", AutomationAction.Shell("curl", "-H Authorization: Bearer abcdefghijklmnopqrstuvwxyz123456"))
        assertIs<VictorTaskerWorkflowTransfer.ExportResult.Refused>(
            VictorTaskerWorkflowTransfer.export(listOf(VictorTaskerWorkflow("w", "Leak", listOf("k3"))), listOf(leaky)),
        )
        val prompt = AutomationKey("k4", "Ask", AutomationAction.Ai("openai", "use key sk-proj-abcdefghijklmnopqrstuvwxyz"))
        assertIs<VictorTaskerWorkflowTransfer.ExportResult.Refused>(
            VictorTaskerWorkflowTransfer.export(listOf(VictorTaskerWorkflow("w", "Leak", listOf("k4"))), listOf(prompt)),
        )
        assertIs<VictorTaskerWorkflowTransfer.ExportResult.Refused>(VictorTaskerWorkflowTransfer.export(listOf(flow), listOf(list)))
        assertIs<VictorTaskerWorkflowTransfer.ExportResult.Refused>(VictorTaskerWorkflowTransfer.export(emptyList(), listOf(list)))
    }

    @Test fun acceptsMinimalValidDocument() {
        assertEquals(1, parsed(doc("""{"label":"A","steps":[$okStep]}""")).workflows.size)
    }

    @Test fun rejectsWrongFormatOrVersion() {
        rejected("""{"format":"other","version":1,"workflows":[{"label":"A","steps":[$okStep]}]}""")
        rejected(doc("""{"label":"A","steps":[$okStep]}""", version = "3"))
        rejected(doc("""{"label":"A","steps":[$okStep]}""", version = "0"))
        rejected(doc("""{"label":"A","steps":[$okStep]}""", version = "\"1\""))
        rejected(doc("""{"label":"A","steps":[$okStep]}""", version = "1.5"))
        rejected("""{"format":"victortasker.workflows","workflows":[{"label":"A","steps":[$okStep]}]}""")
        rejected("not json")
        rejected("[]")
        rejected("")
    }

    @Test fun newerVersionSaysUpdateTheApp() {
        val reason = rejected(doc("""{"label":"A","steps":[$okStep]}""", version = "9")).reason
        assertTrue(reason.contains("newer"))
    }

    @Test fun rejectsUnknownFieldsAtEveryLevel() {
        rejected(doc("""{"label":"A","steps":[$okStep]}""", extra = ""","autorun":true"""))
        rejected(doc("""{"label":"A","steps":[$okStep],"schedule":60}"""))
        rejected(doc("""{"label":"A","steps":[{"label":"L","action":"shell","executable":"ls","args":"","root":true}]}"""))
        rejected(doc("""{"label":"A","steps":[{"label":"L","action":"ai","provider":"openai","prompt":"hi","model":"x"}]}"""))
    }

    @Test fun rejectsUnknownActionsAndProviders() {
        rejected(doc("""{"label":"A","steps":[{"label":"L","action":"intent","target":"x"}]}"""))
        rejected(doc("""{"label":"A","steps":[{"label":"L","action":"ai","provider":"evil","prompt":"hi"}]}"""))
        rejected(doc("""{"label":"A","steps":[{"label":"L","executable":"ls","args":""}]}"""))
    }

    @Test fun enforcesStepAndSizeLimits() {
        rejected(doc("""{"label":"A","steps":[]}"""))
        val tooMany = List(VictorTaskerWorkflowCodec.MAX_STEPS + 1) { okStep }.joinToString(",")
        rejected(doc("""{"label":"A","steps":[$tooMany]}"""))
        val max = List(VictorTaskerWorkflowCodec.MAX_STEPS) { okStep }.joinToString(",")
        assertEquals(32, parsed(doc("""{"label":"A","steps":[$max]}""")).workflows[0].steps.size)
        rejected(doc("""{"label":"${"x".repeat(101)}","steps":[$okStep]}"""))
        rejected(doc("""{"label":"A\nB","steps":[$okStep]}"""))
        rejected(doc("""{"label":"A","steps":[{"label":"L","action":"shell","executable":"rm -rf","args":""}]}"""))
        val tooManyFlows = List(VictorTaskerWorkflowTransfer.MAX_WORKFLOWS + 1) { """{"label":"A","steps":[$okStep]}""" }.joinToString(",")
        rejected(doc(tooManyFlows))
        rejected(doc("""{"label":"A","steps":[{"label":"L","action":"ai","provider":"openai","prompt":"${"p".repeat(VictorTaskerWorkflowTransfer.MAX_BYTES)}"}]}"""))
        rejected(doc("""{"label":"A","steps":[$okStep]}""", extra = "") + " ".repeat(VictorTaskerWorkflowTransfer.MAX_BYTES))
    }

    @Test fun rejectsWrongTypes() {
        rejected(doc("""{"label":5,"steps":[$okStep]}"""))
        rejected(doc("""{"label":"A","steps":{"0":$okStep}}"""))
        rejected(doc("""{"label":"A","steps":[{"label":"L","action":"shell","executable":["ls"],"args":""}]}"""))
        rejected("""{"format":"victortasker.workflows","version":1,"workflows":{}}""")
    }

    @Test fun rejectsImportsThatCarrySecrets() {
        rejected(doc("""{"label":"A","steps":[{"label":"L","action":"shell","executable":"echo","args":"ghp_abcdefghijklmnopqrstuvwxyz0123456789"}]}"""))
        rejected(doc("""{"label":"A","steps":[{"label":"L","action":"ai","provider":"openai","prompt":"password=hunter2hunter2"}]}"""))
        assertFalse(VictorTaskerWorkflowTransfer.looksLikeSecret("Summarise my notes about passwords"))
    }
}
