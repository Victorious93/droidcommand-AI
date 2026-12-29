package ai.droidcommand.app.di

import ai.droidcommand.activity.ActivityActor
import ai.droidcommand.activity.ActivityApprovalPrompt
import ai.droidcommand.activity.ActivityEvent
import ai.droidcommand.activity.ActivityKind
import ai.droidcommand.activity.ActivityLog
import ai.droidcommand.activity.InMemoryActivityLog
import ai.droidcommand.agent.AgentStateMachine
import ai.droidcommand.agent.ConversationStore
import ai.droidcommand.agent.KnowledgeGraph
import ai.droidcommand.agent.PermissionCategory
import ai.droidcommand.agent.ToolExecutor
import ai.droidcommand.agent.ToolRegistry
import ai.droidcommand.agent.ToolRunner
import ai.droidcommand.app.approval.ComposeApprovalPrompt
import ai.droidcommand.app.approval.VoiceApprovalPrompt
import ai.droidcommand.app.automation.AiPromptTool
import ai.droidcommand.app.automation.AllowlistShellExecutor
import ai.droidcommand.app.automation.AutomationShellTool
import ai.droidcommand.app.deviceconnect.VaultContinuityStore
import ai.droidcommand.app.deviceconnect.VaultDeviceConnectStore
import ai.droidcommand.app.fleet.AndroidMessengerChannel
import ai.droidcommand.app.fleet.AndroidPackageIdentityResolver
import ai.droidcommand.app.fleet.SharedPreferencesPairedNodeStore
import ai.droidcommand.app.litert.LiteRtModelRuntime
import ai.droidcommand.app.localmodels.LocalModelRuntime
import ai.droidcommand.app.mode.AdvancedModeStore
import ai.droidcommand.app.mode.AndroidRunStopNotifier
import ai.droidcommand.app.mode.EngineModes
import ai.droidcommand.app.mode.RunStopNotifier
import ai.droidcommand.app.prefs.AdvancedPrefs
import ai.droidcommand.app.prefs.SECURITY_BACKEND_API_KEY_SECRET_ID
import ai.droidcommand.app.prefs.SecurityBackend
import ai.droidcommand.app.prefs.SecurityBackendPrefs
import ai.droidcommand.app.security.createAndroidSecretsVault
import ai.droidcommand.app.shizuku.AndroidShizukuHost
import ai.droidcommand.app.shizuku.BoundPrivilegedShell
import ai.droidcommand.app.shizuku.ToolboxRuntime
import ai.droidcommand.app.shizuku.embedded.EmbeddedShizukuPayload
import ai.droidcommand.app.shizuku.embedded.EmbeddedShizukuStarter
import ai.droidcommand.app.shizuku.embedded.ShizukuStartNotifier
import ai.droidcommand.app.shizuku.embedded.WirelessAdbClient
import ai.droidcommand.app.status.PersistingRemoteStatusTray
import ai.droidcommand.app.supervised.agent.AgentApprovals
import ai.droidcommand.app.systemsettings.SystemSettingsRuntime
import ai.droidcommand.app.termux.AndroidPendingIntentRunCommandClient
import ai.droidcommand.app.theme.DataStoreThemePreferenceStore
import ai.droidcommand.app.widget.StatusWidgetProvider
import ai.droidcommand.assistants.AssistantStore
import ai.droidcommand.assistants.JsonFileAssistantStore
import ai.droidcommand.config.AssistantCapabilitySettingsStore
import ai.droidcommand.config.EncryptedSecretsVault
import ai.droidcommand.config.FileAssistantCapabilitySettingsStore
import ai.droidcommand.config.ThemePreferenceStore
import ai.droidcommand.config.VaultPasswordPairingStore
import ai.droidcommand.conversations.RoomConversationStore
import ai.droidcommand.deviceconnect.DeviceConnectService
import ai.droidcommand.deviceconnect.continuity.ContinuityTrustManager
import ai.droidcommand.fleet.messenger.ExternalNodeTransport
import ai.droidcommand.fleet.messenger.FleetMessengerController
import ai.droidcommand.fleet.messenger.MessengerBridgeClient
import ai.droidcommand.fleet.messenger.MessengerChannel
import ai.droidcommand.fleet.messenger.MutablePairedNodeStore
import ai.droidcommand.fleet.messenger.NodeTrustVerifier
import ai.droidcommand.fleet.messenger.PackageIdentityResolver
import ai.droidcommand.fleet.messenger.PairedNodeGateway
import ai.droidcommand.fleet.messenger.PairedNodeStore
import ai.droidcommand.fleet.tools.BotSmsAccess
import ai.droidcommand.fleet.tools.BrowserPageTools
import ai.droidcommand.fleet.tools.ControllerBrowserBridge
import ai.droidcommand.fleet.tools.ControllerIslandAppBridge
import ai.droidcommand.fleet.tools.ControllerSmsBridge
import ai.droidcommand.fleet.tools.GatedSmsBridge
import ai.droidcommand.fleet.tools.IslandAppTools
import ai.droidcommand.fleet.tools.VictorSmsSendStatusTool
import ai.droidcommand.fleet.tools.VictorSmsSendTool
import ai.droidcommand.hackerai.HackerAiTool
import ai.droidcommand.knowledge.android.RoomKnowledgeGraph
import ai.droidcommand.llm.ProviderType
import ai.droidcommand.llm.factory.CloudPromptClient
import ai.droidcommand.llm.factory.CloudProviderCatalog
import ai.droidcommand.llm.factory.CloudProviderSpec
import ai.droidcommand.llm.litert.OnDeviceEngineSelection
import ai.droidcommand.llm.pchost.FilePcHostSessionDirectory
import ai.droidcommand.llm.pchost.FilePcHostSettingsStore
import ai.droidcommand.llm.pchost.PcHostClient
import ai.droidcommand.llm.pchost.PcHostKind
import ai.droidcommand.llm.pchost.PcHostSessionDirectory
import ai.droidcommand.llm.pchost.PcHostSettingsStore
import ai.droidcommand.llm.routing.CloudChoice
import ai.droidcommand.llm.routing.ExtraDeviceModel
import ai.droidcommand.llm.routing.FileInferenceSettingsStore
import ai.droidcommand.llm.routing.InferenceSettingsStore
import ai.droidcommand.llm.routing.PolicyInference
import ai.droidcommand.llm.routing.RouteResolver
import ai.droidcommand.localapi.FileLocalShareSettingsStore
import ai.droidcommand.localapi.JsonFileLocalShareReceiptStore
import ai.droidcommand.localapi.LocalShareSettingsStore
import ai.droidcommand.localapi.LocalShareTokenStore
import ai.droidcommand.localapi.VaultLocalShareTokenStore
import ai.droidcommand.metasploit.LinuxBackendMetasploitExecutor
import ai.droidcommand.metasploit.MetasploitExecutor
import ai.droidcommand.metasploit.MetasploitTool
import ai.droidcommand.metasploit.NullMetasploitExecutor
import ai.droidcommand.metasploit.TermuxMetasploitExecutor
import ai.droidcommand.n8n.N8nClient
import ai.droidcommand.n8n.N8nListWorkflowsTool
import ai.droidcommand.n8n.N8nRunWorkflowTool
import ai.droidcommand.n8n.N8nSecrets
import ai.droidcommand.pentestswarm.ApprovalPromptStepApprover
import ai.droidcommand.pentestswarm.KaliAuthorizedScanTool
import ai.droidcommand.pentestswarm.LocalKaliPlaybookRunner
import ai.droidcommand.remote.HttpTransport
import ai.droidcommand.remote.HttpUrlConnectionTransport
import ai.droidcommand.remotecontrol.JsonFileRemoteControlStore
import ai.droidcommand.remotecontrol.RemoteActionExecutor
import ai.droidcommand.remotecontrol.RemoteCommandDispatcher
import ai.droidcommand.remotecontrol.RemoteControlSettingsController
import ai.droidcommand.remotecontrol.RemoteControlStore
import ai.droidcommand.remotecontrol.RemoteControlTool
import ai.droidcommand.remotecontrol.RemoteStatusTray
import ai.droidcommand.remotecontrol.ReplayGuard
import ai.droidcommand.remotecontrol.StubRemoteActionExecutor
import ai.droidcommand.remotecontrol.UnifiedLocalBackupStore
import ai.droidcommand.root.DetectRootClientTool
import ai.droidcommand.root.NullRootExecutor
import ai.droidcommand.root.RootTool
import ai.droidcommand.security.ApprovalPrompt
import ai.droidcommand.security.DefaultActionRisks
import ai.droidcommand.security.EmergencyStop
import ai.droidcommand.security.FleetCommandTool
import ai.droidcommand.security.JsonFileAuditLog
import ai.droidcommand.security.PasswordPairingService
import ai.droidcommand.security.SecureToolExecutor
import ai.droidcommand.security.SecurityPolicy
import ai.droidcommand.security.SecurityPolicyEnforcer
import ai.droidcommand.security.VolumeDownEmergencyStop
import ai.droidcommand.securitybackend.SecurityBackendClient
import ai.droidcommand.securitybackend.SecurityBackendConfig
import ai.droidcommand.setoolkit.LinuxBackendSetExecutor
import ai.droidcommand.setoolkit.NullSetExecutor
import ai.droidcommand.setoolkit.SetExecutor
import ai.droidcommand.setoolkit.SetTool
import ai.droidcommand.setoolkit.TermuxSetExecutor
import ai.droidcommand.shizuku.PrivilegedShell
import ai.droidcommand.shizuku.ShizukuHost
import ai.droidcommand.shizuku.ShizukuManager
import ai.droidcommand.shizuku.ShizukuTool
import ai.droidcommand.shizuku.toolbox.SystemToolboxTool
import ai.droidcommand.systemsettings.SystemSettingsChangeTool
import ai.droidcommand.systemsettings.SystemSettingsReadTool
import ai.droidcommand.termux.ClientBackedTermuxExecutor
import ai.droidcommand.termux.TermuxExecutor
import ai.droidcommand.termux.TermuxTool
import ai.droidcommand.termux.VictorSuiteBuildReadinessTool
import ai.droidcommand.voice.android.AndroidSpeechToText
import ai.droidcommand.voice.android.AndroidTextToSpeech
import ai.droidcommand.voice.android.SharedPreferencesVoiceSettingsStore
import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * The Android-native equivalent of `cli.buildSession` — same tools, same
 * fail-closed defaults (every executor is a `Null*` until a real backend is
 * configured), wired through Hilt instead of a plain constructor function
 * so Compose screens can `hiltViewModel()` their way to a shared,
 * singleton [ToolRunner].
 *
 * [MetasploitTool]/[SetTool] on Android are bound to whichever backend
 * [ai.droidcommand.app.prefs.SecurityBackendPrefs.selectedBackend] names (2026-11-19 —
 * see `provideMetasploitExecutor`/`provideSetExecutor` below): PHONE_LOCAL is
 * [TermuxMetasploitExecutor]/[TermuxSetExecutor], running `msfconsole`/`setoolkit` inside
 * VictorSuite Kali through [TermuxExecutor] / `com.termux.RUN_COMMAND` +
 * `RUN_COMMAND_PENDING_INTENT` — **not**
 * [ai.droidcommand.metasploit.ShellBackedMetasploitExecutor] (desktop ProcessBuilder) and
 * **not** the Go pentest-swarm companion; neither a live msfconsole nor a live setoolkit
 * round-trip through this on-device path has been run. LINUX_BACKEND is
 * [ai.droidcommand.metasploit.LinuxBackendMetasploitExecutor]/[ai.droidcommand.setoolkit.LinuxBackendSetExecutor],
 * talking to a configured VictorLinux `secbackend.py` over `core-security-backend`'s
 * `SecurityBackendClient` — that server-side job lifecycle (submit/poll/cancel against a
 * real `msfrpcd` and a real installed `setoolkit`) is real and verified
 * (VictorLinux's `docs/security-backend.md`), but this specific phone-side wiring has not
 * been built or run against a live backend instance, and this module itself has never been
 * compiled in a session with an Android SDK — see `cli`'s/this repo's own stated JVM-only
 * limitation. Unconfigured LINUX_BACKEND falls back to `NullMetasploitExecutor`/
 * `NullSetExecutor`, never silently to PHONE_LOCAL.
 * The shell allowlist starts empty (no executable is allowed) for the same
 * fail-closed reason `cli`'s own default is empty. The owner allows
 * executables on the Automation keys screen; this module never invents a
 * "safe commands" allowlist on the owner's behalf.
 */
@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    private const val CHAT_PREFS = "chat_prefs"

    /**
     * Automation keys are the only callers of the shell and AI tools. Both have empty `allowedModes`, so the Pilot and Forge
     * planners never see them. The shell allowlist is read on every run and starts empty, so nothing runs until the owner
     * allows an executable on the Automation keys screen.
     */
    @Provides
    @Singleton
    fun provideTermuxExecutor(@ApplicationContext context: Context): TermuxExecutor =
        ClientBackedTermuxExecutor(
            client = AndroidPendingIntentRunCommandClient(context),
            probeAvailable = {
                AndroidPendingIntentRunCommandClient.isVictorSuiteInstalled(context) &&
                    AndroidPendingIntentRunCommandClient.hasRunCommandPermission(context)
            },
        )

    /**
     * Explicit backend selection (master-prompt §7): [SecurityBackendPrefs.selectedBackend] decides
     * PHONE_LOCAL ([TermuxMetasploitExecutor]/[TermuxSetExecutor], unchanged) vs LINUX_BACKEND (a configured
     * VictorLinux `secbackend.py` over [LinuxBackendMetasploitExecutor]/[LinuxBackendSetExecutor]). Choosing
     * LINUX_BACKEND without saving a base URL and API key never falls back to the phone-local path silently —
     * it falls back to [NullMetasploitExecutor]/[NullSetExecutor], the same fail-closed default every other
     * unconfigured executor in this module uses, so a misconfigured Linux backend reads as a clear "not
     * configured" refusal rather than a surprise run against the wrong device.
     */
    @Provides
    @Singleton
    fun provideMetasploitExecutor(
        termux: TermuxExecutor,
        prefs: SecurityBackendPrefs,
        vault: EncryptedSecretsVault,
        transport: HttpTransport,
    ): MetasploitExecutor = when (prefs.selectedBackend()) {
        SecurityBackend.PHONE_LOCAL -> TermuxMetasploitExecutor(termux)
        SecurityBackend.LINUX_BACKEND -> securityBackendClient(prefs, vault, transport)
            ?.let { LinuxBackendMetasploitExecutor(it) }
            ?: NullMetasploitExecutor()
    }

    /**
     * [TermuxSetExecutor] shares the same VictorSuite Kali RUN_COMMAND path [provideMetasploitExecutor] does
     * for PHONE_LOCAL, so `isAvailable()` tracks the same two real facts (VictorSuite/Termux installed,
     * RUN_COMMAND granted). [LinuxBackendSetExecutor] shares the same [SecurityBackendClient] configuration for
     * LINUX_BACKEND. Provided on its own, rather than built inside the registry, so the Security tools screens
     * can ask this exact instance instead of keeping a second, hand-written readiness flag that could drift
     * from it.
     */
    @Provides
    @Singleton
    fun provideSetExecutor(
        termux: TermuxExecutor,
        prefs: SecurityBackendPrefs,
        vault: EncryptedSecretsVault,
        transport: HttpTransport,
    ): SetExecutor = when (prefs.selectedBackend()) {
        SecurityBackend.PHONE_LOCAL -> TermuxSetExecutor(termux)
        SecurityBackend.LINUX_BACKEND -> securityBackendClient(prefs, vault, transport)
            ?.let { LinuxBackendSetExecutor(it) }
            ?: NullSetExecutor()
    }

    /** Null only when the owner selected LINUX_BACKEND but has not yet saved a base URL and API key for it. */
    private fun securityBackendClient(
        prefs: SecurityBackendPrefs,
        vault: EncryptedSecretsVault,
        transport: HttpTransport,
    ): SecurityBackendClient? {
        val baseUrl = prefs.linuxBackendBaseUrl() ?: return null
        val apiKey = runCatching { vault.getSecret(SECURITY_BACKEND_API_KEY_SECRET_ID) }.getOrNull() ?: return null
        return SecurityBackendClient(transport, SecurityBackendConfig(baseUrl, apiKey))
    }

    @Provides
    @Singleton
    fun provideKaliPlaybookRunner(
        termux: TermuxExecutor,
        metasploit: MetasploitExecutor,
        approvalPrompt: ApprovalPrompt,
    ): LocalKaliPlaybookRunner = LocalKaliPlaybookRunner(
        termux = termux,
        metasploit = metasploit,
        stepApprover = ApprovalPromptStepApprover(approvalPrompt),
    )

    @Provides
    @Singleton
    fun provideToolRegistry(
        @ApplicationContext context: Context,
        vault: EncryptedSecretsVault,
        transport: HttpTransport,
        advanced: AdvancedPrefs,
        termux: TermuxExecutor,
        metasploit: MetasploitExecutor,
        kaliPlaybookRunner: LocalKaliPlaybookRunner,
        setExecutor: SetExecutor,
        fleetCommandTool: FleetCommandTool,
        privilegedShell: PrivilegedShell,
        remoteControlStore: RemoteControlStore,
        remoteActionExecutor: RemoteActionExecutor,
        toolboxRuntime: ToolboxRuntime,
        approvalPrompt: ApprovalPrompt,
        systemSettings: SystemSettingsRuntime,
        pairedStore: MutablePairedNodeStore,
        identityResolver: PackageIdentityResolver,
        pairedGateway: PairedNodeGateway,
    ): ToolRegistry = ToolRegistry().apply {
        // Routed through VictorSuite (RUN_COMMAND); DroidCommand never spawns a shell itself on a phone.
        register(AutomationShellTool(AllowlistShellExecutor(termux) { advanced.shellAllowlist() }))
        register(
            AiPromptTool(
                CloudPromptClient(vault, transport),
                modelFor = { spec -> chatModelFor(context, spec) },
                // The tool only ever calls a cloud provider, so the owner's inference policy is asked first.
                policyRefusal = { provider -> inferenceSettingsRefusal(context, "Asking ${provider.label}") },
            ),
        )
        register(RootTool(NullRootExecutor()))
        // Which root manager answers `su -v`: VictorSuite runs it after the owner approves (never this process). Root-gated like RootTool.
        register(
            DetectRootClientTool(
                ai.droidcommand.app.root.VictorSuiteSuClientCheck {
                    ai.droidcommand.fleet.worker.BrokerOneShot(ai.droidcommand.app.fleet.VictorSuiteBrokerClient(context))
                },
            ),
        )
        register(TermuxTool(termux))
        register(VictorSuiteBuildReadinessTool(termux))
        // Fixed-purpose Shizuku operations only. The arbitrary-command kind (run_shizuku_command) is not registered: a privileged
        // shell on the phone is VictorSuite's job (its privileged switch and owner approval). scripts/ci/check_app_shell_routes.py
        // fails CI if it comes back.
        // shizuku_install_apk reads only from the COMPANION_EXEC staging folder, which only the owner's own file pick fills.
        ShizukuTool.fixedPurpose(privilegedShell, ai.droidcommand.app.companionexec.ExecApkStaging.dir(context)).forEach { register(it) }
        register(MetasploitTool(metasploit))
        register(KaliAuthorizedScanTool(kaliPlaybookRunner))
        register(SetTool(setExecutor))
        // Always-fail stub: AIDL bind is not started in this module. Registering it keeps the
        // name visible to anything that asks the registry; Pilot as DEVICE_OWNER still hides
        // it because the tool is scoped to Initiator.REMOTE.
        register(HackerAiTool())
        // Fleet Orchestrator action commands. SENSITIVE and always confirmed; hidden from the Pilot and Forge planners.
        register(fleetCommandTool)
        // Remote Control skeleton. Names contain `remote`; destructive variants never YOLO-waive.
        // execute() is a stub — no live wipe / power-off / lock / RustDesk.
        RemoteControlTool.all(remoteActionExecutor, remoteControlStore).forEach { register(it) }
        val n8n = N8nClient(transport) { vault.getSecret(N8nSecrets.API_KEY_ID) }
        register(N8nListWorkflowsTool(n8n, advanced::n8nServerUrl, advanced::n8nAiToolsEnabled))
        register(N8nRunWorkflowTool(n8n, advanced::n8nServerUrl, advanced::n8nAiToolsEnabled))
        // System Toolbox for the assistant: refuses unless the owner turns its gate on (default off), and then still
        // asks through ApprovalPrompt on every call with the exact command. No shell and no reboot for the assistant.
        register(SystemToolboxTool(toolboxRuntime::preferred, advanced::systemToolboxAiEnabled, approvalPrompt))
        // System Settings for the assistant (Victorious Framework): both tools refuse unless the owner turned assistant access on (default off).
        // Reads share only reviewed settings; changes go through the shared engine, which re-checks everything and asks with the exact old and
        // new values at execution time. Remote initiators are excluded by the tool specs.
        // Bots texting through VictorSMS: refuses unless the owner switched it on (default off) and only for numbers on
        // their allow-list. The tools only queue a text; VictorSMS still needs the owner's Approve on the phone for each one.
        val messenger = FleetMessengerController(pairedStore, identityResolver, pairedGateway)
        val smsBridge = GatedSmsBridge(advanced::victorSmsBotsEnabled, ControllerSmsBridge(messenger))
        val smsAccess = BotSmsAccess(advanced::victorSmsBotRecipients)
        register(VictorSmsSendTool(smsBridge, smsAccess))
        register(VictorSmsSendStatusTool(smsBridge, smsAccess))
        // Victorious Browser page-read / page-control. Scoped to Initiator.REMOTE (COMPANION_EXEC).
        // Click/type/submit never auto-confirm: the node returns requires_confirm until the owner Approves in the browser.
        BrowserPageTools.all(ControllerBrowserBridge(messenger)).forEach { register(it) }
        // VictorLaunch Island app control: apps inside Island only, scoped to Initiator.REMOTE (COMPANION_EXEC), and every
        // change waits for Allow on VictorLaunch's screen too. Main-profile app control stays on Shizuku.
        IslandAppTools.all(ControllerIslandAppBridge(messenger)).forEach { register(it) }
        val settingsAiEnabled = { systemSettings.prefs.config().assistantEnabled }
        register(SystemSettingsReadTool(systemSettings.engine, systemSettings::profiles, systemSettings.profileService, systemSettings::device, settingsAiEnabled))
        register(SystemSettingsChangeTool(systemSettings.engine, systemSettings::profiles, systemSettings.profileService, systemSettings::device, settingsAiEnabled))
    }

    @Provides
    @Singleton
    fun provideRemoteControlStore(@ApplicationContext context: Context): RemoteControlStore =
        JsonFileRemoteControlStore(context.filesDir.toPath().resolve("remote-control").resolve("config.json"))

    @Provides
    @Singleton
    fun provideReplayGuard(): ReplayGuard = ReplayGuard()

    @Provides
    @Singleton
    fun provideRemoteStatusTray(@ApplicationContext context: Context): RemoteStatusTray =
        PersistingRemoteStatusTray(
            context.filesDir.toPath().resolve("status-tray.json"),
            onPersisted = { StatusWidgetProvider.refreshAll(context) },
        )

    @Provides
    @Singleton
    fun provideUnifiedLocalBackupStore(@ApplicationContext context: Context): UnifiedLocalBackupStore =
        UnifiedLocalBackupStore(context.filesDir.toPath().resolve("remote-control").resolve("backup.json"))

    @Provides
    @Singleton
    fun provideRemoteActionExecutor(): RemoteActionExecutor = StubRemoteActionExecutor()

    @Provides
    @Singleton
    fun provideRemoteCommandDispatcher(
        store: RemoteControlStore,
        replayGuard: ReplayGuard,
        statusTray: RemoteStatusTray,
        passwordPairing: PasswordPairingService,
    ): RemoteCommandDispatcher = RemoteCommandDispatcher(
        store,
        replayGuard,
        statusTray,
        passwordPairing = passwordPairing,
    )

    @Provides
    @Singleton
    fun providePasswordPairingService(vault: EncryptedSecretsVault): PasswordPairingService =
        PasswordPairingService(VaultPasswordPairingStore(vault))

    @Provides
    @Singleton
    fun provideRemoteControlSettingsController(
        store: RemoteControlStore,
        dispatcher: RemoteCommandDispatcher,
        statusTray: RemoteStatusTray,
        backupStore: UnifiedLocalBackupStore,
    ): RemoteControlSettingsController = RemoteControlSettingsController(store, dispatcher, statusTray, backupStore)

    private const val INFERENCE_SETTINGS_FILE = "inference-policy.properties"

    /** The model chat uses for [spec], read from the same preference chat writes. Falls back to the provider's suggestion. */
    private fun chatModelFor(context: Context, spec: CloudProviderSpec): String =
        context.getSharedPreferences(CHAT_PREFS, Context.MODE_PRIVATE).getString("model.${spec.id}", null) ?: spec.defaultModel

    /** Phase 1: Keystore-backed secrets (API keys). UNBUILT — see security/AndroidSecretsVault.kt. */
    @Provides
    @Singleton
    fun provideAssistantCapabilitySettingsStore(@ApplicationContext context: Context): AssistantCapabilitySettingsStore =
        FileAssistantCapabilitySettingsStore(context.filesDir.toPath().resolve("assistant-capabilities.settings"))

    @Provides
    @Singleton
    fun provideAssistantStore(@ApplicationContext context: Context): AssistantStore =
        JsonFileAssistantStore(context.filesDir.toPath().resolve("custom-assistants").resolve("assistants.json"))

    @Provides
    @Singleton
    fun provideLocalShareSettingsStore(@ApplicationContext context: Context): LocalShareSettingsStore =
        FileLocalShareSettingsStore(context.filesDir.toPath().resolve("local-share.settings"))

    @Provides
    @Singleton
    fun provideLocalShareTokenStore(vault: EncryptedSecretsVault): LocalShareTokenStore =
        VaultLocalShareTokenStore(vault)

    @Provides
    @Singleton
    fun provideLocalShareReceiptStore(@ApplicationContext context: Context): JsonFileLocalShareReceiptStore =
        JsonFileLocalShareReceiptStore(context.filesDir.toPath().resolve("local-share-receipts.jsonl"))

    /**
     * The owner's inference policy ("this device only", "my PC only", ...). A missing file is an install from before
     * policies existed and keeps the old behaviour; see [FileInferenceSettingsStore] for the migration rules.
     */
    @Provides
    @Singleton
    fun provideInferenceSettingsStore(@ApplicationContext context: Context): InferenceSettingsStore = inferenceSettingsStore(context)

    private fun inferenceSettingsStore(context: Context): InferenceSettingsStore =
        FileInferenceSettingsStore(context.filesDir.toPath().resolve(INFERENCE_SETTINGS_FILE))

    /** For the tool registry, which is built before the resolver: the same file, the same rule. */
    private fun inferenceSettingsRefusal(context: Context, feature: String): String? {
        val policy = runCatching { inferenceSettingsStore(context).load().effective }
            .getOrDefault(ai.droidcommand.llm.routing.InferencePolicy.DEVICE_ONLY)
        if (policy.permits(ProviderType.CLOUD)) return null
        return "$feature uses an internet service, which the policy \"${policy.label}\" does not allow. Nothing was sent. " +
            "Change it in Chat, Options, Where replies come from."
    }

    /**
     * Turns the policy and the saved choices into the places a request may go. Chat, Plan, the assist pop-ups and
     * remembering all use this one resolver, so they all obey the same policy.
     */
    @Provides
    @Singleton
    fun provideRouteResolver(
        @ApplicationContext context: Context,
        vault: EncryptedSecretsVault,
        settings: InferenceSettingsStore,
        pcHosts: PcHostSettingsStore,
        localModels: LocalModelRuntime,
        liteRtModels: LiteRtModelRuntime,
        capabilities: AssistantCapabilitySettingsStore,
        transport: HttpTransport,
    ): RouteResolver {
        val prefs = context.getSharedPreferences(CHAT_PREFS, Context.MODE_PRIVATE)
        return RouteResolver(
            vault = vault,
            settings = settings,
            pcHosts = pcHosts,
            deviceModels = {
                // list() registers the imported models with the repository, which is what makes them selectable.
                runCatching { localModels.list() }
                localModels.repository
            },
            cloudChoice = {
                val spec = CloudProviderCatalog.byId(prefs.getString("provider", null).orEmpty()) ?: CloudProviderCatalog.all.first()
                CloudChoice(spec, chatModelFor(context, spec))
            },
            inspectPc = { target, key -> PcHostClient(transport, connectTimeoutMillis = 4_000, requestTimeoutMillis = 8_000).inspect(target, key) },
            fallbackDeviceModelId = { prefs.getString("local_model_id", null)?.takeIf { it.isNotBlank() } },
            fallbackPcKind = { PcHostKind.byId(prefs.getString("pc_host_kind", null)) },
            extraDevice = extraDevice@{ id ->
                val record = runCatching { liteRtModels.list() }.getOrDefault(emptyList()).firstOrNull { it.id == id }
                    ?: return@extraDevice null
                ExtraDeviceModel(
                    label = record.displayName,
                    contextTokens = record.contextTokens,
                    unavailable = if (capabilities.load().fasterEngineEnabled) null else OnDeviceEngineSelection.GATE_OFF_MESSAGE,
                )
            },
            backupCloud = backupCloud@{
                // Off unless the owner turned the capability on and picked a provider; the resolver only asks under cloud fallback.
                if (!capabilities.load().cloudBackupProviderEnabled) return@backupCloud null
                val spec = runCatching { settings.load() }.getOrNull()?.backupCloudId?.let(CloudProviderCatalog::byId)
                    ?: return@backupCloud null
                CloudChoice(spec, chatModelFor(context, spec))
            },
        )
    }

    @Provides
    @Singleton
    fun providePolicyInference(
        resolver: RouteResolver,
        vault: EncryptedSecretsVault,
        transport: HttpTransport,
        localModels: LocalModelRuntime,
        liteRtModels: LiteRtModelRuntime,
    ): PolicyInference = PolicyInference(
        resolver,
        vault,
        transport,
        local = { localModels.resources },
        liteRt = { liteRtModels.resources },
    )

    /** Saved PC model servers (address and model; not secret). The optional key is in the vault. */
    @Provides
    @Singleton
    fun providePcHostSettingsStore(@ApplicationContext context: Context): PcHostSettingsStore =
        FilePcHostSettingsStore(context.filesDir.toPath().resolve("pc-hosts.properties"))

    /** Last-known authorized Talk to PC sessions. Host, model, status and last update only — no keys. */
    @Provides
    @Singleton
    fun providePcHostSessionDirectory(@ApplicationContext context: Context): PcHostSessionDirectory =
        FilePcHostSessionDirectory(context.filesDir.toPath().resolve("pc-sessions.properties"))

    @Provides
    @Singleton
    fun provideSecretsVault(@ApplicationContext context: Context): EncryptedSecretsVault = createAndroidSecretsVault(context)

    @Provides
    @Singleton
    fun provideThemePreferenceStore(store: DataStoreThemePreferenceStore): ThemePreferenceStore = store

    @Provides
    @Singleton
    fun provideDeviceConnectService(vault: EncryptedSecretsVault): DeviceConnectService =
        DeviceConnectService(VaultDeviceConnectStore(vault))

    @Provides
    @Singleton
    fun provideContinuityTrustManager(vault: EncryptedSecretsVault): ContinuityTrustManager =
        ContinuityTrustManager(VaultContinuityStore(vault))

    @Provides
    @Singleton
    fun provideConversationStore(@ApplicationContext context: Context): ConversationStore = RoomConversationStore.create(context)

    /** Knowledge-graph phase K1 storage. Backs K2 (retrieval), K3 (extraction) and K4 (the Memory screen) — see docs/KNOWLEDGE_GRAPH_PHASE_SCOPE.md. */
    @Provides
    @Singleton
    fun provideKnowledgeGraph(@ApplicationContext context: Context): KnowledgeGraph = RoomKnowledgeGraph.open(context)

    /** java.net.http (JdkHttpTransport) does not exist on Android; HttpURLConnection does. */
    @Provides
    @Singleton
    fun provideHttpTransport(): HttpTransport = HttpUrlConnectionTransport()

    @Provides
    @Singleton
    fun provideAgentStateMachine(): AgentStateMachine = AgentStateMachine()

    @Provides
    @Singleton
    fun provideSecurityPolicy(): SecurityPolicy = SecurityPolicy(
        grantedCategories = setOf(
            PermissionCategory.TERMINAL,
            PermissionCategory.NETWORK,
            PermissionCategory.DEVICE_CONTROL,
            PermissionCategory.REMOTE_CONTROL,
        ),
        // READ_ONLY catalog only. YOLO stays off ([YoloMode.ENABLED_DEFAULT]); turning it on
        // auto-approves shell/root/fleet/Shizuku/non-destructive remote but never Kali/pentest
        // authorization and never destructive remote actions (WIPE/POWER_OFF/LOCK). See [YoloMode.WARNING].
        autoApprovalPolicy = DefaultActionRisks.policy(),
    )

    /**
     * The gate every approval-requiring tool goes through. Voice approvals are off by default, in which case
     * this is exactly the on-screen dialog; when the user turns them on, voice can read the request aloud and
     * refuse it, but never approve it (see [VoiceApprovalPrompt]). The speech engines are created on first voice use
     * and the setting is re-read on every request, so toggling it takes effect immediately.
     */
    @Provides
    @Singleton
    fun provideApprovalPrompt(
        composePrompt: ComposeApprovalPrompt,
        auditLog: JsonFileAuditLog,
        activityLog: ActivityLog,
        @ApplicationContext context: Context,
    ): ApprovalPrompt {
        val store = SharedPreferencesVoiceSettingsStore(context)
        // Created on the first approval that actually uses voice, then reused (a TextToSpeech binding per approval would leak).
        val io by lazy { VoiceApprovalPrompt.engineIo(AndroidSpeechToText(context), AndroidTextToSpeech(context)) }
        // The activity decorator only records "this bot is waiting for you"; the answer is still the dialog's.
        return ActivityApprovalPrompt(
            VoiceApprovalPrompt(
                screen = composePrompt,
                io = { io },
                auditLog = auditLog,
                settings = { store.load().approval },
            ),
            activityLog,
        )
    }

    /**
     * The live "what is each bot / fleet app doing" feed the Activity screen reads. In memory, bounded, drops its
     * oldest entries; deliberately not the audit log, which fails closed when full.
     */
    @Provides
    @Singleton
    fun provideActivityLog(): ActivityLog = InMemoryActivityLog()

    /**
     * The on-device audit trail the Logs screen reads. Append-only JSON Lines under app-private storage;
     * fails closed at its default capacity (10,000 events) — once full, further sensitive actions are
     * refused rather than run unaudited, and there is deliberately no way to clear it from the app.
     */
    @Provides
    @Singleton
    fun provideEngineModes(prefs: AdvancedPrefs): EngineModes = EngineModes(AdvancedModeStore(prefs))

    @Provides
    @Singleton
    fun provideAuditLog(@ApplicationContext context: Context): JsonFileAuditLog =
        JsonFileAuditLog(context.filesDir.toPath().resolve("audit").resolve("audit.jsonl"))

    /**
     * Single cancellation path for Pilot, supervised phone control, MCP phone-control steps,
     * notification Stop, floating Stop, optional local voice stop, and the opt-in double Volume Down
     * gesture. Stop reasons are control labels only — never screen text.
     */
    @Provides
    @Singleton
    fun provideEmergencyStop(
        auditLog: JsonFileAuditLog,
        activityLog: ActivityLog,
        approvalPrompt: ComposeApprovalPrompt,
    ): EmergencyStop {
        val stop = EmergencyStop(
            auditLog = auditLog,
            activity = { record ->
                activityLog.append(
                    ActivityEvent(
                        actor = ActivityActor("dc:stop", "Emergency stop"),
                        runId = record.runId,
                        kind = ActivityKind.RUN_CANCELLED,
                        summary = record.reason,
                        detail = record.outstandingRemote.size.takeIf { it > 0 }?.let { "$it remote item(s) still listed" },
                        atMillis = System.currentTimeMillis(),
                    ),
                )
            },
        )
        stop.addCancelHook { approvalPrompt.cancelCurrent() }
        stop.addCancelHook { AgentApprovals.cancelAll() }
        return stop
    }

    @Provides
    @Singleton
    fun provideVolumeDownEmergencyStop(): VolumeDownEmergencyStop = VolumeDownEmergencyStop()

    @Provides
    @Singleton
    fun provideRunStopNotifier(@ApplicationContext context: Context): RunStopNotifier =
        AndroidRunStopNotifier(context)

    /**
     * EXTERNAL_NODE Messenger transport (`core-fleet-messenger`). The pairing store starts empty.
     * Tools → Fleet can pair a node (package + observed cert) and then run read-only
     * `*.capabilities.get` / `*.status` (and fire-and-forget `*.up` + poll). No tool is registered
     * against the gateway, so Pilot/Forge/Kali/pentest paths are unchanged. Write/control ops other
     * than documented `*.up` are refused by [ai.droidcommand.fleet.messenger.FleetMessengerController].
     * No AIDL, no DependencyGuard, no shared signing key. Not run on a device yet.
     */
    @Provides
    @Singleton
    fun provideMutablePairedNodeStore(@ApplicationContext context: Context): MutablePairedNodeStore =
        SharedPreferencesPairedNodeStore(context)

    @Provides
    @Singleton
    fun providePairedNodeStore(store: MutablePairedNodeStore): PairedNodeStore = store

    @Provides
    @Singleton
    fun providePackageIdentityResolver(@ApplicationContext context: Context): PackageIdentityResolver = AndroidPackageIdentityResolver(context)

    @Provides
    @Singleton
    fun provideMessengerChannel(@ApplicationContext context: Context): MessengerChannel = AndroidMessengerChannel(context)

    @Provides
    @Singleton
    fun provideExternalNodeTransport(resolver: PackageIdentityResolver, channel: MessengerChannel): ExternalNodeTransport =
        MessengerBridgeClient(NodeTrustVerifier(resolver), channel)

    @Provides
    @Singleton
    fun providePairedNodeGateway(store: PairedNodeStore, transport: ExternalNodeTransport): PairedNodeGateway =
        PairedNodeGateway(store, transport)

    @Provides
    @Singleton
    fun provideEmbeddedShizukuPayload(@ApplicationContext context: Context): EmbeddedShizukuPayload =
        EmbeddedShizukuPayload(context)

    @Provides
    @Singleton
    fun provideWirelessAdbClient(@ApplicationContext context: Context): WirelessAdbClient = WirelessAdbClient(context)

    @Provides
    @Singleton
    fun provideShizukuStartNotifier(@ApplicationContext context: Context): ShizukuStartNotifier =
        ShizukuStartNotifier(context)

    @Provides
    @Singleton
    fun provideEmbeddedShizukuStarter(
        @ApplicationContext context: Context,
        prefs: AdvancedPrefs,
        payload: EmbeddedShizukuPayload,
        wireless: WirelessAdbClient,
        manager: ShizukuManager,
    ): EmbeddedShizukuStarter = EmbeddedShizukuStarter(context, prefs, payload, wireless, manager)

    @Provides
    @Singleton
    fun provideShizukuHost(
        @ApplicationContext context: Context,
        payload: EmbeddedShizukuPayload,
    ): ShizukuHost = AndroidShizukuHost(context, payload)

    @Provides
    @Singleton
    fun provideShizukuManager(host: ShizukuHost): ShizukuManager = ShizukuManager(host)

    /**
     * Binds the Shizuku UserService lazily on the first *approved* privileged op.
     * Unprivileged until then; missing/not-running Shizuku never crashes the app.
     */
    @Provides
    @Singleton
    fun providePrivilegedShell(
        @ApplicationContext context: Context,
        manager: ShizukuManager,
    ): PrivilegedShell = BoundPrivilegedShell(context, manager)

    @Provides
    @Singleton
    fun provideToolRunner(
        registry: ToolRegistry,
        stateMachine: AgentStateMachine,
        policy: SecurityPolicy,
        approvalPrompt: ApprovalPrompt,
        auditLog: JsonFileAuditLog,
    ): ToolRunner {
        val delegate = ToolExecutor(registry, stateMachine)
        return SecureToolExecutor(registry, delegate, stateMachine, SecurityPolicyEnforcer(policy), approvalPrompt, auditLog = auditLog)
    }
}
