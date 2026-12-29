package ai.droidcommand.app.navigation

import ai.droidcommand.app.assistant.JarvisDestination
import ai.droidcommand.app.assistant.JarvisNavInbox
import ai.droidcommand.app.bots.BotMakerScreen
import ai.droidcommand.app.checkins.CheckInNavInbox
import ai.droidcommand.app.checkins.CheckInScreen
import ai.droidcommand.app.clipboard.ClipboardScreen
import ai.droidcommand.app.customassistants.AssistantsScreen
import ai.droidcommand.app.shortcuts.QuickAction
import ai.droidcommand.app.shortcuts.QuickActionInbox
import ai.droidcommand.app.skills.SkillFilesScreen
import ai.droidcommand.app.supervised.SupervisedScreen
import ai.droidcommand.app.triggers.TriggerNavInbox
import ai.droidcommand.app.triggers.TriggerScreen
import ai.droidcommand.app.ui.activity.ActivityScreen
import ai.droidcommand.app.ui.automation.AutomationScreen
import ai.droidcommand.app.ui.chat.ChatScreen
import ai.droidcommand.app.ui.coding.CodingScreen
import ai.droidcommand.app.ui.fleet.ConnectDeviceScreen
import ai.droidcommand.app.ui.fleet.FleetDashboardScreen
import ai.droidcommand.app.ui.fleet.FleetOrchestratorScreen
import ai.droidcommand.app.ui.fleet.FleetScreen
import ai.droidcommand.app.ui.fleet.WhoSharesWhatScreen
import ai.droidcommand.app.ui.help.HelpScreen
import ai.droidcommand.app.ui.logs.LogsScreen
import ai.droidcommand.app.ui.memory.MemoryScreen
import ai.droidcommand.app.ui.mode.PilotScreen
import ai.droidcommand.app.ui.models.ModelsScreen
import ai.droidcommand.app.ui.n8n.N8nScreen
import ai.droidcommand.app.ui.notes.NotesScreen
import ai.droidcommand.app.ui.onboarding.FirstRunScreen
import ai.droidcommand.app.ui.pchost.PcHostScreen
import ai.droidcommand.app.ui.phonesecurity.PhoneSecurityScreen
import ai.droidcommand.app.ui.plan.PlanScreen
import ai.droidcommand.app.ui.settings.AdvancedScreen
import ai.droidcommand.app.ui.settings.SettingsScreen
import ai.droidcommand.app.ui.status.StatusBackupScreen
import ai.droidcommand.app.ui.studio.NotesStudioScreen
import ai.droidcommand.app.ui.systemsettings.SystemSettingsScreen
import ai.droidcommand.app.ui.toolbox.SystemToolboxScreen
import ai.droidcommand.app.ui.tools.ToolsScreen
import ai.droidcommand.app.ui.tools.metasploit.MetasploitScreen
import ai.droidcommand.app.ui.tools.security.SecurityToolsScreen
import ai.droidcommand.app.ui.tools.setoolkit.SetToolScreen
import ai.droidcommand.app.ui.update.ApkDownloadBar
import ai.droidcommand.app.ui.update.rememberInstalledVersionLabel
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.launch

object Routes {
    const val CHAT = "chat"
    const val PILOT = "pilot"
    const val PLAN = "plan"
    const val LOGS = "logs"
    const val TOOLS = "tools"
    const val METASPLOIT = "tools/metasploit"
    const val SETOOLKIT = "tools/setoolkit"
    const val SECURITY = "tools/security"
    const val PHONE_SECURITY = "advanced/phone-security"
    const val SETTINGS = "settings"
    const val ADVANCED = "advanced"
    const val MEMORY = "memory"
    const val CLIPBOARDS = "tools/clipboards"
    const val AUTOMATION = "tools/automation"
    const val CODING = "tools/coding"
    const val NOTES = "tools/notes"
    const val FLEET = "fleet"
    const val FLEET_PAIRING = "fleet/pairing"
    const val FLEET_ORCHESTRATOR = "fleet/orchestrator"
    const val ACTIVITY = "fleet/activity"
    /** Activity opened from one chat: only that chat's row (plan R3 step 3). The actor id is URL-encoded. */
    const val ACTIVITY_FOR_CHAT = "fleet/activity/chat/{actor}"
    const val CONNECT_DEVICE = "fleet/connect"
    const val WHO_SHARES_WHAT = "fleet/continuity"
    const val HELP = "help"
    const val MODELS = "models"
    const val PC_HOSTS = "settings/pc-hosts"
    const val N8N = "advanced/n8n"
    const val SYSTEM_TOOLBOX = "advanced/toolbox"
    const val SYSTEM_SETTINGS = "advanced/system-settings"
    const val COMMUNICATIONS = "advanced/communications"
    const val VOICE_PREVIEW_REVIEW = "advanced/communications/voice-preview/{draftId}"
    const val NOTES_STUDIO = "advanced/notes-studio"
    const val BOT_MAKER = "advanced/bot-maker"
    const val ASSISTANTS = "advanced/custom-assistants"
    const val CHECKINS = "advanced/check-ins"
    const val TRIGGERS = "advanced/event-triggers"
    const val SUPERVISED = "advanced/supervised-phone"
    const val SKILL_FILES = "advanced/skill-files"
    const val STATUS_BACKUP = "advanced/status-backup"
}

private data class Tab(val route: String, val label: String, val icon: ImageVector)

/**
 * App shell. Five tabs: Fleet, AI Chat, Models, Settings, Advanced.
 * First-run setup covers the whole window until it is finished or skipped.
 * The top bar provides history-based Back navigation and the APK download chip.
 * Pilot, plans, memory, logs, and extra tools live on Advanced.
 */
@Composable
fun DroidCommandNavHost(
    navController: NavHostController = rememberNavController(),
    shell: AppShellViewModel = hiltViewModel(),
) {
    val showFirstRun by shell.showFirstRun.collectAsState()
    if (showFirstRun) {
        FirstRunScreen(onFinished = shell::onFirstRunFinished)
        return
    }

    val backStack by navController.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val versionLabel = rememberInstalledVersionLabel()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                ),
            ) {
                IconButton(
                    enabled = backStack != null && navController.previousBackStackEntry != null,
                    onClick = {
                        if (navController.previousBackStackEntry != null) navController.popBackStack()
                    },
                    modifier = Modifier.testTag("nav_back"),
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                ApkDownloadBar(
                    modifier = Modifier.weight(1f),
                    versionLabel = versionLabel,
                    onCopied = { scope.launch { snackbar.showSnackbar("Link copied") } },
                )
            }
        },
        bottomBar = { DroidBottomBar(route, navController) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { innerPadding ->
        LaunchedEffect(Unit) {
            if (shell.consumeOpenModels()) {
                navController.navigate(Routes.MODELS) { launchSingleTop = true }
            }
        }
        val quickAction by QuickActionInbox.state.collectAsState()
        LaunchedEffect(quickAction) {
            when (QuickActionInbox.consume()) {
                QuickAction.CHAT -> navController.navigate(Routes.CHAT) { launchSingleTop = true }
                QuickAction.TOOLBOX -> navController.navigate(Routes.SYSTEM_TOOLBOX) { launchSingleTop = true }
                QuickAction.NOTES -> navController.navigate(Routes.NOTES) { launchSingleTop = true }
                QuickAction.AUTOMATION -> navController.navigate(Routes.AUTOMATION) { launchSingleTop = true }
                null -> Unit
            }
        }
        val jarvisDest by JarvisNavInbox.state.collectAsState()
        LaunchedEffect(jarvisDest) {
            when (JarvisNavInbox.consume()) {
                JarvisDestination.NOTES -> navController.navigate(Routes.NOTES) { launchSingleTop = true }
                JarvisDestination.TOOLBOX -> navController.navigate(Routes.SYSTEM_TOOLBOX) { launchSingleTop = true }
                JarvisDestination.BOTS -> navController.navigate(Routes.BOT_MAKER) { launchSingleTop = true }
                JarvisDestination.STATUS -> navController.navigate(Routes.STATUS_BACKUP) { launchSingleTop = true }
                JarvisDestination.CHAT -> navController.navigate(Routes.CHAT) { launchSingleTop = true }
                null -> Unit
            }
        }
        val checkInNote by CheckInNavInbox.state.collectAsState()
        LaunchedEffect(checkInNote) {
            if (checkInNote != null) {
                navController.navigate(Routes.CHECKINS) { launchSingleTop = true }
            }
        }
        val triggerTarget by TriggerNavInbox.state.collectAsState()
        LaunchedEffect(triggerTarget) {
            when (triggerTarget) {
                is TriggerNavInbox.Target.PhoneTask -> {
                    TriggerNavInbox.consume()
                    navController.navigate(Routes.SUPERVISED) { launchSingleTop = true }
                }
                TriggerNavInbox.Target.Triggers -> {
                    TriggerNavInbox.consume()
                    navController.navigate(Routes.TRIGGERS) { launchSingleTop = true }
                }
                null -> Unit
            }
        }
        NavHost(
            navController = navController,
            startDestination = Routes.FLEET,
            modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding).imePadding(),
        ) {
            composable(Routes.CHAT) {
                ChatScreen(
                    onOpenModels = { navController.navigate(Routes.MODELS) },
                    onOpenPcHosts = { navController.navigate(Routes.PC_HOSTS) },
                    onOpenActivity = { actor -> navController.navigate("fleet/activity/chat/" + android.net.Uri.encode(actor)) },
                )
            }
            composable(Routes.PILOT) { PilotScreen() }
            composable(Routes.PLAN) { PlanScreen() }
            composable(Routes.LOGS) { LogsScreen() }
            composable(Routes.TOOLS) { ToolsScreen(navController) }
            composable(Routes.METASPLOIT) { MetasploitScreen() }
            composable(Routes.SETOOLKIT) { SetToolScreen() }
            composable(Routes.SECURITY) {
                SecurityToolsScreen(
                    onOpenMetasploit = { navController.navigate(Routes.METASPLOIT) },
                    onOpenSet = { navController.navigate(Routes.SETOOLKIT) },
                    onOpenLogs = { navController.navigate(Routes.LOGS) },
                )
            }
            composable(Routes.PHONE_SECURITY) { PhoneSecurityScreen() }
            composable(Routes.SETTINGS) {
                SettingsScreen(
                    onOpenHelp = { navController.navigate(Routes.HELP) },
                    onOpenModels = { navController.navigate(Routes.MODELS) },
                    onOpenPcHosts = { navController.navigate(Routes.PC_HOSTS) },
                    onOpenAdvanced = { navController.navigate(Routes.ADVANCED) },
                    onReplaySetup = shell::replayFirstRun,
                )
            }
            composable(Routes.ADVANCED) {
                AdvancedScreen(
                    onOpenPilot = { navController.navigate(Routes.PILOT) },
                    onOpenPlan = { navController.navigate(Routes.PLAN) },
                    onOpenMemory = { navController.navigate(Routes.MEMORY) },
                    onOpenBrain = { navController.navigate(Routes.NOTES) },
                    onOpenTools = { navController.navigate(Routes.TOOLS) },
                    onOpenSecurity = { navController.navigate(Routes.SECURITY) },
                    onOpenPhoneSecurity = { navController.navigate(Routes.PHONE_SECURITY) },
                    onOpenLogs = { navController.navigate(Routes.LOGS) },
                    onOpenN8n = { navController.navigate(Routes.N8N) },
                    onOpenToolbox = { navController.navigate(Routes.SYSTEM_TOOLBOX) },
                    onOpenSystemSettings = { navController.navigate(Routes.SYSTEM_SETTINGS) },
                    onOpenCommunications = { navController.navigate(Routes.COMMUNICATIONS) },
                    onOpenStudio = { navController.navigate(Routes.NOTES_STUDIO) },
                    onOpenBotMaker = { navController.navigate(Routes.BOT_MAKER) },
                    onOpenAssistants = { navController.navigate(Routes.ASSISTANTS) },
                    onOpenCheckIns = { navController.navigate(Routes.CHECKINS) },
                    onOpenTriggers = { navController.navigate(Routes.TRIGGERS) },
                    onOpenSupervised = { navController.navigate(Routes.SUPERVISED) },
                    onOpenSkillFiles = { navController.navigate(Routes.SKILL_FILES) },
                    onOpenStatus = { navController.navigate(Routes.STATUS_BACKUP) },
                    onOpenFleet = { navController.navigate(Routes.FLEET) { launchSingleTop = true } },
                    onCopiedLink = { scope.launch { snackbar.showSnackbar("Link copied") } },
                )
            }
            composable(Routes.N8N) { N8nScreen() }
            composable(Routes.SYSTEM_TOOLBOX) { SystemToolboxScreen() }
            composable(Routes.SYSTEM_SETTINGS) { SystemSettingsScreen() }
            composable(Routes.COMMUNICATIONS) {
                ai.droidcommand.app.ui.communications.CommunicationsScreen(
                    onReviewVoicePreview = { id -> navController.navigate("advanced/communications/voice-preview/" + android.net.Uri.encode(id)) },
                )
            }
            composable(
                Routes.VOICE_PREVIEW_REVIEW,
                arguments = listOf(androidx.navigation.navArgument("draftId") { type = androidx.navigation.NavType.StringType }),
            ) { entry ->
                ai.droidcommand.app.ui.voicepreview.VoicePreviewReviewScreen(
                    draftId = entry.arguments?.getString("draftId").orEmpty(),
                    onBack = { navController.popBackStack() },
                )
            }
            composable(Routes.NOTES_STUDIO) { NotesStudioScreen() }
            composable(Routes.BOT_MAKER) {
                BotMakerScreen(onRunInChat = {
                    navController.navigate(Routes.CHAT) { launchSingleTop = true }
                })
            }
            composable(Routes.ASSISTANTS) { AssistantsScreen() }
            composable(Routes.CHECKINS) { CheckInScreen() }
            composable(Routes.TRIGGERS) { TriggerScreen() }
            composable(Routes.SUPERVISED) { SupervisedScreen() }
            composable(Routes.SKILL_FILES) { SkillFilesScreen() }
            composable(Routes.STATUS_BACKUP) { StatusBackupScreen() }
            composable(Routes.HELP) { HelpScreen() }
            composable(Routes.MODELS) { ModelsScreen() }
            composable(Routes.PC_HOSTS) { PcHostScreen(onOpenModels = { navController.navigate(Routes.MODELS) }) }
            composable(Routes.MEMORY) { MemoryScreen() }
            composable(Routes.CLIPBOARDS) { ClipboardScreen() }
            composable(Routes.AUTOMATION) { AutomationScreen() }
            composable(Routes.CODING) { CodingScreen() }
            composable(Routes.NOTES) { NotesScreen() }
            composable(Routes.FLEET) {
                FleetDashboardScreen(
                    onOpenPairing = { navController.navigate(Routes.FLEET_PAIRING) },
                    onOpenOrchestrator = { navController.navigate(Routes.FLEET_ORCHESTRATOR) },
                    onOpenConnectDevice = { navController.navigate(Routes.CONNECT_DEVICE) },
                    onOpenWhoSharesWhat = { navController.navigate(Routes.WHO_SHARES_WHAT) },
                    onOpenPasswordPairing = { navController.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                    onOpenActivity = { navController.navigate(Routes.ACTIVITY) },
                )
            }
            composable(Routes.ACTIVITY) { ActivityScreen() }
            composable(
                Routes.ACTIVITY_FOR_CHAT,
                arguments = listOf(androidx.navigation.navArgument("actor") { type = androidx.navigation.NavType.StringType }),
            ) { entry -> ActivityScreen(initialActorId = entry.arguments?.getString("actor")?.takeIf { it.isNotBlank() }) }
            composable(Routes.FLEET_PAIRING) { FleetScreen() }
            composable(Routes.FLEET_ORCHESTRATOR) { FleetOrchestratorScreen() }
            composable(Routes.CONNECT_DEVICE) { ConnectDeviceScreen() }
            composable(Routes.WHO_SHARES_WHAT) { WhoSharesWhatScreen() }
        }
    }
}

@Composable
private fun DroidBottomBar(
    currentRoute: String?,
    navController: NavHostController,
) {
    val tabs = listOf(
        Tab(Routes.FLEET, "Fleet", Icons.Filled.Apps),
        Tab(Routes.CHAT, "AI Chat", Icons.AutoMirrored.Filled.Chat),
        Tab(Routes.MODELS, "Models", Icons.Filled.Storage),
        Tab(Routes.SETTINGS, "Settings", Icons.Filled.Settings),
        Tab(Routes.ADVANCED, "Advanced", Icons.Filled.Tune),
    )
    val shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.clip(shape).border(1.dp, MaterialTheme.colorScheme.outline, shape),
    ) {
        tabs.forEach { tab ->
            val selected = currentRoute == tab.route ||
                (tab.route == Routes.FLEET && currentRoute?.startsWith("fleet") == true) ||
                (tab.route == Routes.ADVANCED && currentRoute in advancedChildRoutes)
            NavigationBarItem(
                selected = selected,
                onClick = {
                    // Re-tapping a tab you are already inside (e.g. Advanced while on Brain) must return to that
                    // tab's root. Plain navigate()+restoreState would restore the saved child screen instead, so
                    // the tab appeared to do nothing.
                    if (selected && currentRoute != tab.route &&
                        navController.popBackStack(tab.route, inclusive = false)
                    ) {
                        return@NavigationBarItem
                    }
                    navController.navigate(tab.route) {
                        popUpTo(Routes.FLEET) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
                icon = {
                    Icon(
                        tab.icon,
                        contentDescription = null,
                        modifier = Modifier.testTag("nav_${tab.route.substringBefore('/')}"),
                    )
                },
                label = {
                    Text(
                        tab.label,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.onPrimary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primary,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            )
        }
    }
}

private val advancedChildRoutes = setOf(
    Routes.PILOT,
    Routes.PLAN,
    Routes.MEMORY,
    Routes.LOGS,
    Routes.TOOLS,
    Routes.METASPLOIT,
    Routes.SETOOLKIT,
    Routes.SECURITY,
    Routes.CLIPBOARDS,
    Routes.AUTOMATION,
    Routes.CODING,
    Routes.NOTES,
    Routes.N8N,
    Routes.SYSTEM_TOOLBOX,
    Routes.SYSTEM_SETTINGS,
    Routes.COMMUNICATIONS,
    Routes.VOICE_PREVIEW_REVIEW,
    Routes.NOTES_STUDIO,
    Routes.BOT_MAKER,
    Routes.ASSISTANTS,
    Routes.CHECKINS,
    Routes.TRIGGERS,
    Routes.SUPERVISED,
    Routes.SKILL_FILES,
    Routes.STATUS_BACKUP,
)
