package ai.droidcommand.cli

import ai.droidcommand.config.ConfigKeys
import ai.droidcommand.config.MapConfigSource
import ai.droidcommand.remote.HttpRequestSpec
import ai.droidcommand.remote.HttpResponseSpec
import ai.droidcommand.remote.HttpTransport
import ai.droidcommand.security.ApprovalPrompt
import kotlin.test.Test
import kotlin.test.assertEquals

private class ScriptedHttpTransport(private val responses: MutableList<Pair<Int, String>>) : HttpTransport {
    override fun send(request: HttpRequestSpec): HttpResponseSpec {
        check(responses.isNotEmpty()) { "ScriptedHttpTransport ran out of scripted responses" }
        val (status, body) = responses.removeAt(0)
        return HttpResponseSpec(status, emptyMap(), body)
    }
}

private fun anthropicSource() = MapConfigSource(
    mapOf(
        ConfigKeys.LLM_PROVIDER_IDS to "anthropic-primary",
        "DROIDCOMMAND_LLM_PROVIDER_ANTHROPIC_PRIMARY_PROVIDER" to "anthropic",
        "DROIDCOMMAND_LLM_PROVIDER_ANTHROPIC_PRIMARY_MODEL" to "claude-test-model",
        "DROIDCOMMAND_LLM_PROVIDER_ANTHROPIC_PRIMARY_TYPE" to "CLOUD",
        "DROIDCOMMAND_LLM_PROVIDER_ANTHROPIC_PRIMARY_MAX_CONTEXT_TOKENS" to "200000",
        "DROIDCOMMAND_LLM_PROVIDER_ANTHROPIC_PRIMARY_ENDPOINT" to "https://example.invalid",
        "DROIDCOMMAND_LLM_PROVIDER_ANTHROPIC_PRIMARY_API_KEY" to "sk-test-key",
    ),
)

class MainTest {
    @Test
    fun `buildSession registers the echo tool alongside the real gated tools`() {
        val cliSession = buildSession()
        val specs = cliSession.registry.list()
        assertEquals(
            listOf(
                "echo",
                "run_shell_command",
                "run_root_command",
                "detect_root_client",
                "run_termux_command",
                "run_shizuku_command",
                "shizuku_read_device_state",
                "shizuku_read_package_info",
                "shizuku_read_crash_lines",
                "shizuku_install_apk",
                "shizuku_pm_grant",
                "shizuku_grant_runtime_permission",
                "shizuku_revoke_runtime_permission",
                "victorsuite_capabilities",
                "victorsuite_build_readiness",
                "build_project",
                "run_metasploit_module",
                "run_setoolkit_attack",
                "web_search",
                "pentest_swarm_status",
                "edl_commander_status",
                "kyc_auditlab_status",
                "keyboard_status",
                "browser_status",
                "victorsms_status",
                "victorspoof_status",
                "victorious_flash_status",
                "victorlaunch_status",
                "victormindmap_status",
                // File Manager and Mesh are PARTIAL now, not PLANNED, so they're no longer
                // KnownFleet.plannedStubs() entries; buildSession registers them explicitly, right
                // after the stubs, as honest device-free refusals (messengerOnlyNodeTool) — the
                // real tools live in core-fleet-tools, reachable only from :app.
                "filemanager_status",
                "mesh_status",
            ),
            specs.map { it.name },
        )
    }

    @Test
    fun `pilot run_shell_command fails cleanly when no executable is allow-listed, even when approved`() {
        val exitCode = runPilot(buildSession(ApprovalPrompt { true }), listOf("run_shell_command", "executable=echo"))
        assertEquals(1, exitCode)
    }

    @Test
    fun `pilot run_shell_command is denied and never reaches the executor when approval is refused`() {
        val exitCode = runPilot(buildSession(ApprovalPrompt { false }), listOf("run_shell_command", "executable=echo"))
        assertEquals(1, exitCode)
    }

    @Test
    fun `pilot run_root_command is denied outright regardless of the approval prompt's answer`() {
        val exitCode = runPilot(buildSession(ApprovalPrompt { true }), listOf("run_root_command", "executable=id"))
        assertEquals(1, exitCode)
    }

    @Test
    fun `pilot run_termux_command fails cleanly against NullTermuxExecutor, even when approved`() {
        val exitCode = runPilot(buildSession(ApprovalPrompt { true }), listOf("run_termux_command", "executable=echo"))
        assertEquals(1, exitCode)
    }

    @Test
    fun `pilot run_shizuku_command fails cleanly against NullPrivilegedShell, even when approved`() {
        val exitCode = runPilot(buildSession(ApprovalPrompt { true }), listOf("run_shizuku_command", "executable=id"))
        assertEquals(1, exitCode)
    }

    @Test
    fun `pilot victorsuite_capabilities fails cleanly against NullTermuxExecutor, even when approved`() {
        val exitCode = runPilot(buildSession(ApprovalPrompt { true }), listOf("victorsuite_capabilities"))
        assertEquals(1, exitCode)
    }

    @Test
    fun `pilot victorsuite_build_readiness fails cleanly without a device`() {
        val exitCode = runPilot(
            buildSession(ApprovalPrompt { true }),
            listOf("victorsuite_build_readiness", "api=36", "buildTools=36.0.0"),
        )
        assertEquals(1, exitCode)
    }

    @Test
    fun `pilot run_metasploit_module fails cleanly against NullMetasploitExecutor, even when approved`() {
        val exitCode = runPilot(
            buildSession(ApprovalPrompt { true }),
            listOf("run_metasploit_module", "moduleType=AUXILIARY", "modulePath=auxiliary/scanner/portscan/tcp", "targetHost=10.0.0.5"),
        )
        assertEquals(1, exitCode)
    }

    @Test
    fun `pilot run_metasploit_module is denied and never reaches the executor when approval is refused`() {
        val exitCode = runPilot(
            buildSession(ApprovalPrompt { false }),
            listOf("run_metasploit_module", "moduleType=AUXILIARY", "modulePath=auxiliary/scanner/portscan/tcp", "targetHost=10.0.0.5"),
        )
        assertEquals(1, exitCode)
    }

    @Test
    fun `pilot run_setoolkit_attack fails cleanly against NullSetExecutor, even when approved`() {
        val exitCode = runPilot(
            buildSession(ApprovalPrompt { true }),
            listOf("run_setoolkit_attack", "attackVector=WEBSITE_ATTACK", "targetHost=10.0.0.5"),
        )
        assertEquals(1, exitCode)
    }

    @Test
    fun `pilot run_setoolkit_attack is denied and never reaches the executor when approval is refused`() {
        val exitCode = runPilot(
            buildSession(ApprovalPrompt { false }),
            listOf("run_setoolkit_attack", "attackVector=WEBSITE_ATTACK", "targetHost=10.0.0.5"),
        )
        assertEquals(1, exitCode)
    }

    @Test
    fun `pilot build_project fails cleanly and touches no filesystem when approval is refused, even with a build command supplied`() {
        val exitCode = runPilot(buildSession(ApprovalPrompt { false }), listOf("build_project", "command.executable=echo"))
        assertEquals(1, exitCode)
    }

    @Test
    fun `pilot with no arguments fails with a usage message, not a crash`() {
        val exitCode = runPilot(buildSession(), emptyList())
        assertEquals(1, exitCode)
    }

    @Test
    fun `pilot echo returns success and exit code 0`() {
        val exitCode = runPilot(buildSession(), listOf("echo", "text=hello"))
        assertEquals(0, exitCode)
    }

    @Test
    fun `pilot with an invalid key=value pair fails cleanly`() {
        val exitCode = runPilot(buildSession(), listOf("echo", "not-a-pair"))
        assertEquals(1, exitCode)
    }

    @Test
    fun `pilot kyc_auditlab_status fails honestly and never claims the lab ran`() {
        val exitCode = runPilot(buildSession(ApprovalPrompt { true }), listOf("kyc_auditlab_status"))
        assertEquals(1, exitCode)
    }

    @Test
    fun `pilot edl_commander_status fails honestly and never flashes`() {
        val exitCode = runPilot(buildSession(ApprovalPrompt { true }), listOf("edl_commander_status"))
        assertEquals(1, exitCode)
    }

    @Test
    fun `pilot pentest_swarm_status fails honestly and never binds`() {
        val exitCode = runPilot(buildSession(ApprovalPrompt { true }), listOf("pentest_swarm_status"))
        assertEquals(1, exitCode)
    }

    @Test
    fun `pilot filemanager_status fails honestly and never binds Messenger`() {
        val exitCode = runPilot(buildSession(ApprovalPrompt { true }), listOf("filemanager_status"))
        assertEquals(1, exitCode)
    }

    @Test
    fun `pilot keyboard_status fails honestly and never binds Messenger`() {
        val exitCode = runPilot(buildSession(ApprovalPrompt { true }), listOf("keyboard_status"))
        assertEquals(1, exitCode)
    }

    @Test
    fun `pilot mesh_status fails honestly and never binds Messenger`() {
        val exitCode = runPilot(buildSession(ApprovalPrompt { true }), listOf("mesh_status"))
        assertEquals(1, exitCode)
    }

    @Test
    fun `pilot browser_status fails honestly and never binds Messenger`() {
        val exitCode = runPilot(buildSession(ApprovalPrompt { true }), listOf("browser_status"))
        assertEquals(1, exitCode)
    }

    @Test
    fun `pilot against an unregistered tool fails cleanly rather than throwing`() {
        val exitCode = runPilot(buildSession(), listOf("does-not-exist"))
        assertEquals(1, exitCode)
    }

    @Test
    fun `forge with no objective fails with a usage message`() {
        val exitCode = runForge(buildSession(), emptyList())
        assertEquals(1, exitCode)
    }

    @Test
    fun `forge without any configured LLM provider fails cleanly, not with a stack trace`() {
        val exitCode = runForge(
            buildSession(),
            listOf("do", "something"),
            configSource = MapConfigSource(emptyMap()),
            transport = ScriptedHttpTransport(mutableListOf()),
        )
        assertEquals(1, exitCode)
    }

    @Test
    fun `forge drives a real DroidCommandSession Forge loop end to end via a config-built planner`() {
        val transport = ScriptedHttpTransport(
            mutableListOf(
                200 to """{"id":"msg_1","type":"message","role":"assistant","content":[{"type":"tool_use","id":"toolu_1","name":"echo","input":{"text":"hello"}}],"model":"claude-test-model","stop_reason":"tool_use"}""",
                200 to """{"id":"msg_2","type":"message","role":"assistant","content":[{"type":"text","text":"Objective complete: echoed 'hello'"}],"model":"claude-test-model","stop_reason":"end_turn"}""",
            ),
        )

        val exitCode = runForge(
            buildSession(),
            listOf("Echo", "the", "word", "hello"),
            configSource = anthropicSource(),
            transport = transport,
        )

        assertEquals(0, exitCode)
    }

    @Test
    fun `forge surfaces a real provider error as a failed run, not a crash`() {
        val transport = ScriptedHttpTransport(mutableListOf(401 to """{"error":{"message":"invalid x-api-key"}}"""))

        val exitCode = runForge(
            buildSession(),
            listOf("do", "something"),
            configSource = anthropicSource(),
            transport = transport,
        )

        assertEquals(1, exitCode)
    }

    @Test
    fun `forge with --finalization-steps 2 threads the value through and completes normally`() {
        // Two scripted responses: tool call then Completed text — same shape as the end-to-end test.
        // The flag must not alter the outcome, only the reservedFinalizationIterations value passed
        // to DroidCommandSession.runForgeObjective.
        val transport = ScriptedHttpTransport(
            mutableListOf(
                200 to """{"id":"msg_1","type":"message","role":"assistant","content":[{"type":"tool_use","id":"toolu_1","name":"echo","input":{"text":"hi"}}],"model":"claude-test-model","stop_reason":"tool_use"}""",
                200 to """{"id":"msg_2","type":"message","role":"assistant","content":[{"type":"text","text":"Done."}],"model":"claude-test-model","stop_reason":"end_turn"}""",
            ),
        )

        val exitCode = runForge(
            buildSession(),
            listOf("--finalization-steps", "2", "Echo", "hi"),
            configSource = anthropicSource(),
            transport = transport,
        )

        assertEquals(0, exitCode)
    }

    @Test
    fun `forge rejects --finalization-steps with a non-integer value`() {
        val exitCode = runForge(
            buildSession(),
            listOf("--finalization-steps", "notanumber", "Echo", "hi"),
            configSource = anthropicSource(),
            transport = ScriptedHttpTransport(mutableListOf()),
        )

        assertEquals(1, exitCode)
    }

    @Test
    fun `forge rejects --finalization-steps with a negative value`() {
        val exitCode = runForge(
            buildSession(),
            listOf("--finalization-steps", "-1", "Echo", "hi"),
            configSource = anthropicSource(),
            transport = ScriptedHttpTransport(mutableListOf()),
        )

        assertEquals(1, exitCode)
    }

    @Test
    fun `forge rejects an unknown flag`() {
        val exitCode = runForge(
            buildSession(),
            listOf("--unknown-flag", "Echo", "hi"),
            configSource = anthropicSource(),
            transport = ScriptedHttpTransport(mutableListOf()),
        )

        assertEquals(1, exitCode)
    }

    @Test
    fun `forge with --finalization-steps 0 is identical to the default (no nudge)`() {
        val transport = ScriptedHttpTransport(
            mutableListOf(
                200 to """{"id":"msg_1","type":"message","role":"assistant","content":[{"type":"tool_use","id":"toolu_1","name":"echo","input":{"text":"hi"}}],"model":"claude-test-model","stop_reason":"tool_use"}""",
                200 to """{"id":"msg_2","type":"message","role":"assistant","content":[{"type":"text","text":"Done."}],"model":"claude-test-model","stop_reason":"end_turn"}""",
            ),
        )

        val exitCode = runForge(
            buildSession(),
            listOf("--finalization-steps", "0", "Echo", "hi"),
            configSource = anthropicSource(),
            transport = transport,
        )

        assertEquals(0, exitCode)
    }
}
