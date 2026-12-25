package ai.droidcommand.cli

import ai.droidcommand.agent.AgentMode
import ai.droidcommand.agent.AgentState
import ai.droidcommand.agent.AgentStateMachine
import ai.droidcommand.agent.ConversationContext
import ai.droidcommand.agent.DroidCommandSession
import ai.droidcommand.agent.PermissionCategory
import ai.droidcommand.agent.Tool
import ai.droidcommand.agent.ToolExecutor
import ai.droidcommand.agent.ToolRegistry
import ai.droidcommand.agent.ToolResult
import ai.droidcommand.agent.describe
import ai.droidcommand.build.BuildEnvironmentDetector
import ai.droidcommand.build.BuildPipeline
import ai.droidcommand.build.BuildRequest
import ai.droidcommand.build.BuildSecurityPolicy
import ai.droidcommand.build.BuildTarget
import ai.droidcommand.build.BuildTool
import ai.droidcommand.build.EnvironmentTool
import ai.droidcommand.build.ProjectType
import ai.droidcommand.build.SourceLocation
import ai.droidcommand.build.ToolAvailability
import ai.droidcommand.build.ToolCheckResult
import ai.droidcommand.build.WorkspaceManager
import ai.droidcommand.build.local.LocalProcessBuildExecutor
import ai.droidcommand.config.ConfigSource
import ai.droidcommand.config.EnvConfigSource
import ai.droidcommand.llm.factory.LlmProviderFactory
import ai.droidcommand.metasploit.MetasploitTool
import ai.droidcommand.remote.HttpTransport
import ai.droidcommand.remote.JdkHttpTransport
import ai.droidcommand.root.NullRootExecutor
import ai.droidcommand.root.DetectRootClientTool
import ai.droidcommand.root.RootTool
import ai.droidcommand.security.ApprovalPrompt
import ai.droidcommand.security.KnownFleet
import ai.droidcommand.security.SecureToolExecutor
import ai.droidcommand.security.SecurityPolicy
import ai.droidcommand.security.SecurityPolicyEnforcer
import ai.droidcommand.setoolkit.SetTool
import ai.droidcommand.shell.ProcessBuilderShellExecutor
import ai.droidcommand.shell.ShellSecurityPolicy
import ai.droidcommand.shell.ShellTool
import ai.droidcommand.shizuku.NullPrivilegedShell
import ai.droidcommand.shizuku.ShizukuTool
import ai.droidcommand.skills.FileSkillStateStore
import ai.droidcommand.skills.InstallResult
import ai.droidcommand.skills.SkillBindResult
import ai.droidcommand.skills.SkillDiscovery
import ai.droidcommand.skills.SkillParameterBinder
import ai.droidcommand.skills.SkillPromptAssembler
import ai.droidcommand.skills.SkillRegistry
import ai.droidcommand.skills.SkillStateStore
import ai.droidcommand.termux.TermuxTool
import ai.droidcommand.termux.VictorSuiteBuildReadinessTool
import ai.droidcommand.termux.VictorSuiteCapabilitiesTool
import ai.droidcommand.websearch.WebSearchTool
import java.nio.file.Path
import kotlin.system.exitProcess

/**
 * The device-free CLI entrypoint named in `docs/AUDIT_2026-09-05.md`'s
 * "wiring LlmProviderFactory into ObjectiveEngine/DroidCommandSession"
 * addendum as the only thing left between `core-llm-factory` and a
 * genuinely running Pilot/Forge session: a real [DroidCommandSession],
 * dispatching either a single Pilot instruction or a full Forge objective
 * driven by a [ai.droidcommand.agent.Planner] built straight from process
 * environment configuration via [LlmProviderFactory.createPlanner].
 *
 * Distinct from the PLANNED Android `:app` module (`docs/ARCHITECTURE.md`'s
 * "Android application module (UI shell, DI wiring)" row) — that one stays
 * gated on an Android SDK/device this environment does not have. This
 * module is the "or a future CLI" half of that same gap, and needs neither.
 *
 * The [Planner] is built lazily, only when `forge` actually runs: `pilot`
 * needs no LLM at all, so an unconfigured environment can still dispatch
 * Pilot instructions against [EchoTool] without tripping over a missing
 * `DROIDCOMMAND_LLM_PROVIDER_IDS`.
 */
fun main(args: Array<String>) {
    // Forces UTF-8 regardless of the host's default charset/locale (this environment's is POSIX/C,
    // which otherwise mangles non-ASCII output — e.g. `regenerate-prompt`'s em dashes — into '?').
    // A prompt handed to another AI must survive byte-for-byte; the platform default is not a safe bet.
    System.setOut(java.io.PrintStream(java.io.FileOutputStream(java.io.FileDescriptor.out), true, Charsets.UTF_8))
    System.setErr(java.io.PrintStream(java.io.FileOutputStream(java.io.FileDescriptor.err), true, Charsets.UTF_8))

    if (args.isEmpty() || args[0] in setOf("-h", "--help", "help")) {
        printUsage()
        exitProcess(if (args.isEmpty()) 1 else 0)
    }

    val session = buildSession()

    val exitCode = when (val command = args[0]) {
        "list-tools" -> {
            printTools(session.registry)
            0
        }
        "list-fleet" -> {
            print(KnownFleet.formatListing())
            0
        }
        "pilot" -> runPilot(session, args.drop(1))
        "forge" -> runForge(session, args.drop(1))
        "skills" -> runSkills(args.drop(1))
        "regenerate-prompt" -> runRegeneratePrompt(args.drop(1))
        "device-serve" -> runDeviceServe(args.drop(1))
        "device-send" -> runDeviceSend(args.drop(1))
        "device-forge" -> runDeviceForge(args.drop(1))
        "device-discover" -> runDeviceDiscover(args.drop(1))
        "device-terminal" -> runDeviceTerminal(args.drop(1))
        "device-pairings" -> runDevicePairings(args.drop(1))
        else -> {
            System.err.println("Unknown command '$command'")
            printUsage()
            1
        }
    }
    exitProcess(exitCode)
}

/** Wraps the [ToolRegistry] alongside the session so callers (`main`, tests) can inspect it without a second constructor. */
class CliSession(val session: DroidCommandSession, val registry: ToolRegistry)

/**
 * Honest device-free refusal for a fleet member whose only live transport is the Android
 * Messenger bridge (`core-fleet-messenger` + `:app`). Unlike [ai.droidcommand.security.PlannedFleetTool]
 * this does not require the member to be `FleetHonestyStatus.PLANNED` — File Manager and Mesh are
 * `PARTIAL` (real tools exist in `core-fleet-tools`), but that path cannot run from this process.
 * Never binds, never spawns, never claims to have tried.
 */
private fun messengerOnlyNodeTool(
    toolName: String,
    member: ai.droidcommand.security.FleetMemberDescriptor,
): Tool = object : Tool {
    override val spec = ai.droidcommand.agent.ToolSpec(
        name = toolName,
        description = "${member.displayName} is reachable only from the DroidCommand AI Android app, " +
            "not from this device-free CLI: its live transport is Android Messenger IPC " +
            "(core-fleet-tools has real tools for it), and that can only bind from inside :app.",
        securityLevel = ai.droidcommand.agent.SecurityLevel.SENSITIVE,
        requiresConfirmation = true,
    )

    override fun execute(input: Map<String, String>): ToolResult = ToolResult.Failure(
        "${member.displayName} has no device-free path from this CLI (Android Messenger IPC only). " +
            "Use the DroidCommand AI Android app's Tools -> Fleet screen to pair and call it.",
    )
}

/**
 * [approvalPrompt] defaults to the real, interactive [ConsoleApprovalPrompt] but is
 * caller-injectable, mirroring [runForge]'s `configSource`/`transport` parameters, so tests can
 * supply a scripted prompt instead of blocking on real stdin.
 *
 * `run_shell_command`/`run_root_command`/`run_termux_command`/`build_project` are now registered
 * alongside [EchoTool] — each is `SENSITIVE`/`ROOT`, so unlike `EchoTool` (`NORMAL`, auto-approved),
 * all four go through [SecureToolExecutor]'s real policy/approval gate before ever reaching their
 * executor. Every one is denied-by-default until explicitly configured or approved:
 * `run_shell_command` has an empty allowed-executable list unless
 * `DROIDCOMMAND_CLI_SHELL_ALLOWED_EXECUTABLES` is set; `run_root_command` is denied outright
 * ([SecurityPolicy.rootEnabled] is `false` and [PermissionCategory.ROOT] is not granted) regardless
 * of the approval prompt's answer, since this environment has no real root executor
 * ([NullRootExecutor] fails cleanly either way); `run_termux_command` is backed by
 * `ai.droidcommand.termux.NullTermuxExecutor`, failing cleanly, unless [device] is set (from
 * `DROIDCOMMAND_CLI_ADB`, off by default): then it reaches the adb-connected phone's Termux or
 * VictorSuite through `ai.droidcommand.termux.AdbTermuxExecutor` (`IMPLEMENTED — NOT RUNTIME
 * VERIFIED`), still behind the same approval gate ([termuxExecutorFor]);
 * `run_shizuku_command` / `shizuku_read_device_state` / `shizuku_read_package_info` / `shizuku_read_crash_lines` / `shizuku_install_apk` / `shizuku_pm_grant` /
 * `shizuku_grant_runtime_permission` / `shizuku_revoke_runtime_permission` are registered against
 * `NullPrivilegedShell` here (this CLI has no Shizuku binder) and still go through the same
 * `SecureToolExecutor` confirmation gate — Kali/pentest authorization is unchanged;
 * `build_project` uses [LocalProcessBuildExecutor], the same real, allow-listed
 * [ProcessBuilderShellExecutor] [ShellTool] uses — a build command is, at the OS level, just another
 * shell command, so both tools share one allowlist rather than this CLI inventing a second, separate
 * one; with no build command supplied at all it fails via [LocalProcessBuildExecutor]'s own "No
 * build command configured" message.
 *
 * `run_metasploit_module`/`run_setoolkit_attack` (added for the HackerAI-port security-tooling
 * request) are registered the same way — `SENSITIVE`/`PermissionCategory.NETWORK`, always requiring
 * confirmation. [PermissionCategory.NETWORK] is granted below alongside `TERMINAL`, so — like
 * `run_termux_command` — both reach the real approval gate regardless of which executor backs
 * them. As of this wiring, both follow [device]'s exact opt-in pattern rather than staying
 * hard-coded to their `Null*` executors: [metasploitExecutorFor]/[setExecutorFor] read
 * `DROIDCOMMAND_CLI_METASPLOIT`/`DROIDCOMMAND_CLI_SETOOLKIT` (off by default) and return
 * `ai.droidcommand.metasploit.ShellBackedMetasploitExecutor`/`ai.droidcommand.setoolkit.ProcessBackedSetExecutor`
 * only when enabled — otherwise `NullMetasploitExecutor`/`NullSetExecutor`, unchanged from before
 * this wiring. Both real executors reuse [shellSecurityPolicy]'s allowlist (the same
 * `build_project` precedent), so enabling either env var alone still isn't enough to run anything —
 * the configured `msfconsole`/`setoolkit` path must also be added to
 * `DROIDCOMMAND_CLI_SHELL_ALLOWED_EXECUTABLES`. This CLI has no real `msfconsole`/`setoolkit`
 * installation of its own to test against, so enabling either switch here remains
 * `IMPLEMENTED — NOT RUNTIME VERIFIED` in practice, the same honesty label `AdbTermuxExecutor`
 * already carries for the identical reason.
 *
 * `web_search` (the Consumer Roadmap's Phase 4 web-search half,
 * `core-websearch`) is registered the same opt-in way via
 * [webSearchClientFor]: [ai.droidcommand.websearch.NullWebSearchClient] unless
 * `DROIDCOMMAND_CLI_BRAVE_API_KEY`/`DROIDCOMMAND_CLI_SERPAPI_API_KEY` is set, in
 * which case it reaches the real Brave/SerpAPI endpoint over [transport] — still
 * `SENSITIVE`/`PermissionCategory.NETWORK`, so it goes through the same approval
 * gate as every other tool here regardless of which client backs it.
 *
 * `pentest_swarm_status` / `edl_commander_status` / `kyc_auditlab_status` /
 * `keyboard_status` / `browser_status` / `victorsms_status` / `victorspoof_status` /
 * `victorious_flash_status` / `victorlaunch_status`
 * (`KnownFleet.plannedStubs`) are catalog stubs. Pentest and EDL are planned
 * bound companions; KYC is a host-process simulator; Keyboard, Browser, VictorSMS,
 * VictorSpoof, Victorious Flash, and VictorLaunch are planned EXTERNAL_NODE members.
 * All always fail without binding or spawning.
 *
 * `filemanager_status` / `mesh_status` are NOT `plannedStubs()` entries here: File Manager
 * and Mesh are now `FleetHonestyStatus.PARTIAL` (`core-fleet-tools` has real tools calling
 * the Messenger bridge — see `KnownFleet.FILE_MANAGER`/`MESH`'s own `nextStep`). But that
 * live path only exists where `:app` builds a real `FleetMessengerController`; this
 * device-free CLI has no Android bind path, same as RootForge's own Messenger tools stay
 * SSH-only here. [messengerOnlyNodeTool] keeps both names registered with an honest refusal
 * instead of silently dropping them from `list-tools`.
 * See `docs/FLEET_CONTROL.md`.
 *
 * No [ai.droidcommand.security.GrantStore]/[ai.droidcommand.security.AuditLog] is
 * wired: none of these seven tools declares a `grantCapability`, and this CLI is one command per process
 * invocation with no persistence across runs, so an in-memory audit log nobody ever reads back
 * would be inert plumbing — a named follow-up, not silently added.
 */
internal fun buildSession(
    approvalPrompt: ApprovalPrompt = ConsoleApprovalPrompt,
    device: AdbDeviceConfig? = AdbDeviceConfig.fromEnvironment(),
    transport: HttpTransport = JdkHttpTransport(),
    flashTools: List<Tool> = flashNodeTools(),
): CliSession {
    val rootForge = rootForgeTools()
    val registry = ToolRegistry().apply {
        register(EchoTool())
        register(ShellTool(ProcessBuilderShellExecutor(shellSecurityPolicy())))
        register(RootTool(NullRootExecutor()))
        // Read-only root manager label; ROOT is never in this CLI's granted set, so it is refused before `su` runs.
        register(DetectRootClientTool())
        register(TermuxTool(termuxExecutorFor(device)))
        ShizukuTool.all(NullPrivilegedShell()).forEach { register(it) }
        register(VictorSuiteCapabilitiesTool(termuxExecutorFor(device)))
        register(VictorSuiteBuildReadinessTool(termuxExecutorFor(device)))
        register(BuildTool(buildPipeline(), ::buildRequestFromInput))
        register(MetasploitTool(metasploitExecutorFor()))
        register(SetTool(setExecutorFor()))
        register(WebSearchTool(webSearchClientFor(transport)))
        KnownFleet.plannedStubs().forEach { register(it) }
        register(messengerOnlyNodeTool("filemanager_status", KnownFleet.FILE_MANAGER))
        register(messengerOnlyNodeTool("mesh_status", KnownFleet.MESH))
        rootForge.forEach { register(it) }
        flashTools.forEach { register(it) }
    }
    val stateMachine = AgentStateMachine()
    val delegate = ToolExecutor(registry, stateMachine)
    // REMOTE_CONTROL is granted only when the operator explicitly configured RootForge nodes; the
    // tools are still SENSITIVE, so each call also goes through the approval prompt.
    val granted = setOf(PermissionCategory.TERMINAL, PermissionCategory.NETWORK, PermissionCategory.DEVICE_CONTROL) +
        (if (rootForge.isEmpty() && flashTools.isEmpty()) emptySet() else setOf(PermissionCategory.REMOTE_CONTROL))
    val policy = SecurityPolicy(grantedCategories = granted)
    val secure = SecureToolExecutor(registry, delegate, stateMachine, SecurityPolicyEnforcer(policy), approvalPrompt)
    return CliSession(DroidCommandSession(registry, secure, stateMachine), registry)
}

/**
 * Fail-closed by default (empty [ShellSecurityPolicy.allowedExecutables]), matching that type's own
 * documented default — an operator opts specific executables in via
 * `DROIDCOMMAND_CLI_SHELL_ALLOWED_EXECUTABLES` (comma-separated) rather than this CLI inventing an
 * arbitrary "safe commands" allowlist on their behalf. [ShellSecurityPolicy.allowedWorkingDirectories]
 * is fixed to the process's own working directory, matching [buildPipeline]'s identical choice.
 * Shared, unmodified, by [metasploitExecutorFor]/[setExecutorFor] too — one allowlist for every
 * shell-backed tool this CLI has, not a separate one per tool.
 */
internal fun shellSecurityPolicy() = ShellSecurityPolicy(
    allowedExecutables = System.getenv("DROIDCOMMAND_CLI_SHELL_ALLOWED_EXECUTABLES")
        ?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() }?.toSet() ?: emptySet(),
    allowedWorkingDirectories = listOf(System.getProperty("user.dir")),
)

/**
 * Workspace root defaults to the process's current working directory, matching this module's own
 * "no CLI-specific config file, use what the environment already gives you" precedent
 * ([EnvConfigSource]). [LocalProcessBuildExecutor] delegates the actual command spawn to the same
 * allow-listed [ShellSecurityPolicy]/[ProcessBuilderShellExecutor] [ShellTool] uses via
 * [shellSecurityPolicy] — no second, parallel process-execution path.
 */
private fun buildPipeline() = BuildPipeline(
    WorkspaceManager(listOf(Path.of(System.getProperty("user.dir")))),
    LocalProcessBuildExecutor(ProcessBuilderShellExecutor(shellSecurityPolicy())),
    object : BuildEnvironmentDetector {
        override fun check(tool: EnvironmentTool) = ToolCheckResult(tool, ToolAvailability.AVAILABLE)
    },
)

/**
 * [BuildRequest.securityConstraints.allowedWorkspaceRoots][BuildSecurityPolicy.allowedWorkspaceRoots]
 * must match [buildPipeline]'s [WorkspaceManager.authorizedRoots] exactly (as strings), or every
 * request is denied with `SecurityDenied` regardless of approval. [LocalProcessBuildExecutor] never
 * invents a build command from [ProjectType] — it reads `metadata["command.executable"]`
 * (required)/`metadata["command.args"]`/`metadata["artifact.paths"]` verbatim, so those three tool
 * input keys are threaded straight through to [BuildRequest.metadata] unchanged rather than this CLI
 * inventing a second naming scheme for the same thing.
 *
 * `sourceDir` is a **required** input, not defaulted to [buildPipeline]'s own working directory —
 * found the hard way (a real, approved `build_project` invocation) that a build's source directory
 * defaulting to the same directory a workspace gets created *under* makes `WorkspaceManager.create`'s
 * fresh workspace subdirectory itself part of the tree `WorkspaceManager.importSource` then tries to
 * copy, recursing until the filesystem refuses ("File name too long"). Requiring an explicit,
 * distinct `sourceDir` avoids ever constructing that self-referential request in the first place;
 * `WorkspaceManager`/`BuildPipeline` themselves behave exactly as documented (copy source into a new
 * workspace) — the hazard is only in *this CLI* ever defaulting the two to the same path, so the fix
 * belongs here, not in `core-build`.
 */
private fun buildRequestFromInput(input: Map<String, String>): BuildRequest {
    val sourceDir = input["sourceDir"] ?: throw IllegalArgumentException("Missing required input 'sourceDir'")
    val root = System.getProperty("user.dir")
    return BuildRequest(
        sourceLocation = SourceLocation.LocalDirectory(sourceDir),
        projectType = input["projectType"]?.let { ProjectType.valueOf(it.uppercase()) } ?: ProjectType.JVM,
        target = input["target"]?.let { BuildTarget.valueOf(it.uppercase()) } ?: BuildTarget.DEBUG,
        securityConstraints = BuildSecurityPolicy(allowedWorkspaceRoots = listOf(root)),
        metadata = input.filterKeys { it == "command.executable" || it == "command.args" || it == "artifact.paths" },
    )
}

internal fun printUsage() {
    println(
        """
        DroidCommand AI — device-free CLI entrypoint

        Usage:
          list-tools                     List every registered tool and its spec
          list-fleet                     List the fourteen room-fleet members and their honest status
          pilot <tool> [key=value ...]   Run a single Pilot Mode tool invocation
          forge <objective text...>      Run a Forge Mode objective via an LLM planner
                                          [--finalization-steps <n>]
          skills list                    List discovered skills and their enabled/disabled state
          skills enable <name>           Approve (enable) a discovered skill
          skills disable <name>          Disable a discovered skill
          regenerate-prompt <input...>   Turn a vague request into an optimized prompt for another AI
                                          [--target claude|codex|gpt|gemini|local|general]
                                          [--repo <path>] [--previous-response-file <path>]
                                          [--shorter|--more-detailed|--more-technical]
                                          [--adapt claude|codex|gpt|gemini|local]
          device-serve                   Listen for a paired controller and run its Pilot requests
                                          [--bind host:port] [--name <controller name>]
                                          [--ttl-minutes <n>] [--discoverable]
                                          [--device-name <name>] [--new-pairing]
                                          [--pairings <path> | --no-persist]
          device-send <host:port> <controller id> <tool> [key=value ...]
                                         Send one Pilot request to a device-serve instance
                                         (reads the secret from DROIDCOMMAND_PAIRING_SECRET)
          device-forge <host:port> <controller id> <objective...>
                                         Run a Forge objective on a device-serve instance,
                                         planned by the device's own LLM configuration
          device-pairings [revoke <id>]  List saved pairings, or revoke one
                                          [--pairings <path>]
          device-terminal                Show which terminal (Termux, VictorSuite or none)
                                          an adb-connected phone would run commands in
                                          [--adb <path>] [--serial <serial>]
          device-discover                List device-serve --discoverable instances on the
                                          local network [--timeout-ms <n>] [--target host:port]

        Forge Mode reads its LLM configuration from the process environment
        (ai.droidcommand.config.EnvConfigSource), using the same
        DROIDCOMMAND_LLM_PROVIDER_IDS / DROIDCOMMAND_LLM_PROVIDER_<ID>_* keys
        core-config.MultiLlmConfigLoader defines — see its doc comment for the
        full list. At least one provider must be configured or 'forge' fails
        with a clear error instead of a stack trace.

        --finalization-steps <n> reserves the last N iterations of a Forge run
        as a "step budget nudge": the engine adds a system-prompt reminder that
        the budget is nearly exhausted so the planner attempts to produce a
        final answer rather than continuing to use tools. This is a prompting-
        only mechanism — the engine never fabricates an AgentState.Completed
        on the planner's behalf. Default is 0 (no nudge). See
        core-agent.ObjectiveEngine's doc comment for the exact semantics.

        device-serve binds to loopback unless --bind says otherwise. It prints a
        controller id and a one-time pairing secret; every request it receives
        still goes through this machine's tool policy and approval prompt.
        With --discoverable it also answers device-discover on UDP port 7101,
        revealing only its name and port, never the controller id or secret.
        Pairings are saved to ~/.droidcommand/pairings (readable only by you),
        so a restart keeps them; a new secret is shown only when no saved
        pairing is active, or with --new-pairing.

        run_termux_command reaches an adb-connected phone only when
        DROIDCOMMAND_CLI_ADB=1 is set (optionally DROIDCOMMAND_CLI_ADB_SERIAL and
        DROIDCOMMAND_CLI_ADB_PATH); otherwise it fails without touching any device.

        run_metasploit_module/run_setoolkit_attack reach a real msfconsole/setoolkit
        only when DROIDCOMMAND_CLI_METASPLOIT=1 / DROIDCOMMAND_CLI_SETOOLKIT=1 is set
        (optionally DROIDCOMMAND_CLI_METASPLOIT_PATH / DROIDCOMMAND_CLI_SETOOLKIT_PATH,
        default msfconsole/setoolkit) AND that exact path is also listed in
        DROIDCOMMAND_CLI_SHELL_ALLOWED_EXECUTABLES; otherwise both fail without running
        anything. Every call still needs explicit approval regardless of either switch.

        skills list/enable/disable read DROIDCOMMAND_SKILLS_DIR (a directory of
        SKILL.md files) and persist each skill's enabled/disabled decision to
        DROIDCOMMAND_SKILLS_STATE_FILE (default <dir>/enabled-skills.txt), the same
        files 'forge' reads. A newly discovered skill starts disabled; 'skills
        enable <name>' approves one (only a skill actually discovered on disk can be
        enabled), and only enabled skills contribute to a Forge run's system prompt.

        A skill may declare parameters (a SKILL.md 'parameters:' block) whose {{name}}
        slots are filled before the Forge run. 'forge' reads each value from
        DROIDCOMMAND_SKILL_<SKILL>_<PARAM> (both names upper-cased, '.'/'-' -> '_'),
        falling back to the parameter's declared default. An enabled skill with a
        required parameter that has neither a value nor a default is skipped for that
        run (a note on stderr names the exact keys to set); a skill with no parameters
        is unaffected.

        web_search reaches a real Brave Search/SerpAPI endpoint only when
        DROIDCOMMAND_CLI_BRAVE_API_KEY and/or DROIDCOMMAND_CLI_SERPAPI_API_KEY is set
        (both set tries Brave first, falling back to SerpAPI on failure); with neither
        set it fails without making any network call. Still requires approval either way.

        list-fleet prints the fourteen room-fleet members from core-security.KnownFleet.
        None is LIVE. Wiring order: Pentest (when repo exists) → RootForge Messenger
        → VictorSuite RUN_COMMAND → EDL companion → KYC last → File Manager
        (when their identity/default-off PR lands) → Keyboard (catalog only;
        direction of hub-query vs keyboard slash-commands is open) → Mesh
        (catalog only; own signing keys) → Browser (catalog only; own signing keys)
        → VictorSMS (EXTERNAL_NODE, SMS remote-command source, debug cert documented [planned/pending-merge] unenforced) → VictorSpoof (EXTERNAL_NODE, isolated from destructive, certs TBD) → Flash (EXTERNAL_NODE, Messenger FLEET_BRIDGE; gadget.expose destructive always confirmation_required + on-phone ERASE; debug cert enforced; release TBD) → VictorLaunch (EXTERNAL_NODE, status-tray consumer + bridge node; config.export/import; envelope v1.1; ACTION OPS OFF BY DEFAULT; debug cert enforced; release TBD).
        pentest_swarm_status / edl_commander_status / kyc_auditlab_status /
        filemanager_status / keyboard_status / mesh_status / browser_status / victorsms_status / victorspoof_status / victorious_flash_status / victorlaunch_status are planned stubs
        and always fail.
        See docs/FLEET_CONTROL.md.

        Examples:
          pilot echo text=hello
          pilot web_search query="droidcommand ai" count=5
          forge "Echo the word hello"
          skills list
          skills enable summarize
          regenerate-prompt "fix the login bug" --target claude
          device-serve --bind 0.0.0.0:7100 --name "My laptop" --discoverable
          device-discover
          device-send 192.168.1.20:7100 <controller id> echo text=hello
        """.trimIndent(),
    )
}

internal fun printTools(registry: ToolRegistry) {
    val specs = registry.list()
    if (specs.isEmpty()) {
        println("No tools registered.")
        return
    }
    for (spec in specs) {
        println("${spec.name} (${spec.securityLevel}, modes=${spec.allowedModes}): ${spec.description}")
    }
}

internal fun runPilot(cliSession: CliSession, rest: List<String>): Int {
    if (rest.isEmpty()) {
        System.err.println("Usage: pilot <tool> [key=value ...]")
        return 1
    }
    val toolName = rest[0]
    val input = parseInputPairs(rest.drop(1)) ?: return 1

    val result = try {
        cliSession.session.runPilotInstruction(toolName, input)
    } catch (e: Exception) {
        System.err.println("Error running tool '$toolName': ${e.message}")
        return 1
    }
    println(result.describe())
    return if (result is ToolResult.Failure) 1 else 0
}

/**
 * [configSource]/[transport] default to real, process-wide implementations
 * but are caller-injectable so tests can supply the same
 * `MapConfigSource`/scripted-`HttpTransport` fixtures
 * `LlmProviderFactoryPlannerIntegrationTest` already established, without
 * touching real environment variables or the network.
 */
internal fun runForge(
    cliSession: CliSession,
    rest: List<String>,
    configSource: ConfigSource = EnvConfigSource(),
    transport: HttpTransport = JdkHttpTransport(),
): Int {
    // Parse optional flags before the objective text.
    // Flags must appear before the first non-flag token; everything after the
    // flags is joined as the objective string.
    var finalizationSteps = 0
    var i = 0
    while (i < rest.size && rest[i].startsWith("--")) {
        when (rest[i]) {
            "--finalization-steps" -> {
                finalizationSteps = rest.getOrNull(++i)?.toIntOrNull()?.takeIf { it >= 0 }
                    ?: run {
                        System.err.println("--finalization-steps requires a non-negative integer")
                        return 1
                    }
            }
            else -> {
                System.err.println("Unknown forge flag '${rest[i]}'")
                System.err.println("Usage: forge [--finalization-steps <n>] <objective text...>")
                return 1
            }
        }
        i++
    }

    val objectiveTokens = rest.drop(i)
    if (objectiveTokens.isEmpty()) {
        System.err.println("Usage: forge [--finalization-steps <n>] <objective text...>")
        return 1
    }
    val objective = objectiveTokens.joinToString(" ")

    val planner = try {
        LlmProviderFactory.createPlanner(configSource, transport)
    } catch (e: Exception) {
        System.err.println("Could not build an LLM planner from configuration: ${e.message}")
        System.err.println(
            "Set DROIDCOMMAND_LLM_PROVIDER_IDS and the matching DROIDCOMMAND_LLM_PROVIDER_<ID>_* keys " +
                "(see core-config.MultiLlmConfigLoader's doc comment for the full list).",
        )
        return 1
    }

    val skillPrompt = buildSkillSystemPrompt(configSource)

    cliSession.session.switchMode(AgentMode.FORGE)
    val outcome = cliSession.session.runForgeObjective(
        objective,
        planner,
        context = ConversationContext(systemPrompt = skillPrompt),
        reservedFinalizationIterations = finalizationSteps,
    )
    println("Final state: ${outcome.finalState}")
    println("Iterations: ${outcome.iterations}")
    return if (outcome.finalState is AgentState.Completed) 0 else 1
}

/**
 * An in-memory [SkillRegistry] hydrated from the configured skills directory, paired with the
 * [SkillStateStore] (and the enable/disable decisions it last held) that persists the user's
 * approvals. Produced by [resolveSkillEnvironment] and consumed by both the Forge prompt builder and
 * the `skills` subcommand, so the discover → install (disabled) → re-apply-persisted-state pipeline
 * lives in exactly one place.
 */
internal class SkillEnvironment(
    val registry: SkillRegistry,
    val stateStore: SkillStateStore,
    val stateFilePath: Path,
    /** The decisions [stateStore] held at load time — the base a `skills enable/disable` write merges into,
     * so an entry for a skill not currently on disk is preserved rather than pruned. */
    val persistedState: Map<String, Boolean>,
)

/**
 * Resolves the configured skills environment, or `null` when no skills directory is configured
 * (`DROIDCOMMAND_SKILLS_DIR` unset/blank) — the opt-in boundary, so an environment that never set it
 * is untouched.
 *
 * Otherwise it discovers every `SKILL.md` under that directory ([SkillDiscovery]), installs each into
 * a fresh [SkillRegistry] (which leaves them **disabled** — "disabled until the user approves it"),
 * and re-applies the persisted enable/disable decisions from `DROIDCOMMAND_SKILLS_STATE_FILE` (default
 * `<dir>/enabled-skills.txt`, a [FileSkillStateStore]). Discovery/parse problems and duplicate-name
 * conflicts are reported to stderr and skipped, never fatal. A caller that needs the assembled prompt
 * uses [buildSkillSystemPrompt]; a caller that manages state (`skills list/enable/disable`) uses the
 * registry and store directly. [configSource] is the same injectable [ConfigSource] [runForge] uses,
 * so this is testable without touching real env or disk layout.
 */
internal fun resolveSkillEnvironment(configSource: ConfigSource): SkillEnvironment? {
    val dir = configSource.get("DROIDCOMMAND_SKILLS_DIR")?.takeIf { it.isNotBlank() } ?: return null
    val root = Path.of(dir)
    val report = SkillDiscovery().discover(root)
    report.failures.forEach { System.err.println("Skill discovery: skipped ${it.sourcePath}: ${it.reason}") }

    val registry = SkillRegistry()
    for (discovered in report.discovered) {
        if (registry.install(discovered.manifest) is InstallResult.Conflict) {
            System.err.println(
                "Skill discovery: duplicate skill name '${discovered.manifest.name}' at ${discovered.sourcePath} ignored",
            )
        }
    }

    val stateFile = configSource.get("DROIDCOMMAND_SKILLS_STATE_FILE")?.takeIf { it.isNotBlank() }
        ?.let { Path.of(it) }
        ?: root.resolve("enabled-skills.txt")
    val stateStore = FileSkillStateStore(stateFile)
    val persistedState = stateStore.load()
    registry.applyEnabledState(persistedState)
    return SkillEnvironment(registry, stateStore, stateFile, persistedState)
}

/**
 * Builds the system-prompt contribution of the user's enabled skills, or `null` when no skills are
 * configured or enabled (so the Forge run is byte-for-byte unchanged for anyone who hasn't opted in).
 *
 * Only skills marked enabled in the persisted state file contribute ([SkillPromptAssembler] consults
 * nothing else); a skill on disk but not approved stays silent — the "disabled until the user approves
 * it" rule. See [resolveSkillEnvironment] for how the directory and state file are read.
 *
 * Each enabled skill's declared parameters ([SkillParameter]) are bound before assembly
 * ([SkillParameterBinder]): a `{{name}}` slot in the body is filled from
 * [skillParameterConfigKey]'s config key, else the parameter's default, else (optional) an empty
 * string. A skill with a **required** parameter that has neither a configured value nor a default is
 * skipped (with a stderr note naming the exact keys to set) rather than contributing a half-filled
 * prompt — the same fail-safe-not-silent posture the rest of the pipeline takes. A skill with no
 * parameters binds to its body unchanged, so this is byte-for-byte identical for any skill that never
 * declared one.
 */
internal fun buildSkillSystemPrompt(configSource: ConfigSource): String? {
    val env = resolveSkillEnvironment(configSource) ?: return null
    val installed = env.registry.list()
    if (installed.isEmpty()) return null

    val binder = SkillParameterBinder()
    val contributing = installed.mapNotNull { skill ->
        // Only enabled skills reach the prompt; leave the disabled ones untouched (the assembler drops
        // them anyway) so no spurious "missing parameter" note fires for a skill the user hasn't enabled.
        if (!skill.enabled) return@mapNotNull skill
        val name = skill.manifest.name
        when (val bound = binder.bind(skill.manifest) { param -> configSource.get(skillParameterConfigKey(name, param)) }) {
            is SkillBindResult.Bound ->
                skill.copy(manifest = skill.manifest.copy(instructions = bound.instructions))
            is SkillBindResult.MissingRequired -> {
                val keys = bound.missing.joinToString(", ") { skillParameterConfigKey(name, it) }
                System.err.println(
                    "Skill '$name' skipped: missing required parameter(s) ${bound.missing.joinToString(", ")} " +
                        "(set $keys)",
                )
                null
            }
        }
    }
    return SkillPromptAssembler().assemble(contributing)
}

/**
 * The [ConfigSource] key a skill parameter's value is read from: `DROIDCOMMAND_SKILL_<SKILL>_<PARAM>`,
 * with each name upper-cased and its slug punctuation (`.`/`-`) mapped to `_` for environment-variable
 * compatibility (a skill/parameter name is a slug that may contain `.`/`-`, neither valid in an env var
 * name). Named limitation: that mapping is not injective, so skills/parameters whose names differ only
 * by `.` vs `-` vs `_` (e.g. `a-b` and `a.b`) would collide on one key — an accepted edge for keeping
 * the keys plain environment variables rather than inventing an escaping scheme.
 */
internal fun skillParameterConfigKey(skillName: String, parameterName: String): String {
    fun normalize(part: String) = part.uppercase().replace('.', '_').replace('-', '_')
    return "DROIDCOMMAND_SKILL_${normalize(skillName)}_${normalize(parameterName)}"
}
