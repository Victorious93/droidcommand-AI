package ai.droidcommand.app

import ai.droidcommand.app.fleet.FleetCatalog
import ai.droidcommand.app.fleet.FleetNodes
import ai.droidcommand.remotepc.PcProfileContract
import ai.droidcommand.security.InboundEntryPointCatalog
import ai.droidcommand.shizuku.ShizukuPackages
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Pins manifest facts that are easy to break by editing one file and forgetting another, and that no compile step
 * checks. It reads the source manifest and the network security config, so it runs on the JVM without a device.
 */
class ManifestPolicyTest {
    private val androidNs = "http://schemas.android.com/apk/res/android"

    // Gradle runs unit tests from the module directory; the fallback covers a run from the repository root.
    private val moduleDir: File = listOf(File("."), File("app")).first { File(it, "src/main/AndroidManifest.xml").isFile }

    private fun xml(path: String): Element =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File(moduleDir, path)).documentElement

    private val manifest = xml("src/main/AndroidManifest.xml")
    private val application = manifest.children("application").single()

    private fun Element.children(tag: String): List<Element> =
        (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>().filter { it.tagName == tag }

    private fun Element.androidAttr(name: String): String? = getAttributeNS(androidNs, name).ifEmpty { null }

    @Test
    fun `every package the fleet screen probes is named in queries`() {
        val declared = manifest.children("queries").single().children("package").map { it.androidAttr("name") }.toSet()
        val probed = FleetCatalog.all.mapNotNull { it.packageName }.toSet()
        // Without an entry, Android 11+ throws NameNotFoundException for an installed app and the screen says "not installed".
        assertTrue(declared.containsAll(probed), "Missing from <queries>: ${probed - declared}")
    }

    @Test
    fun `every package the fleet orchestrator binds or probes is named in queries`() {
        val declared = manifest.children("queries").single().children("package").map { it.androidAttr("name") }.toSet()
        val used = FleetNodes.nodes().mapNotNull { it.packageName }.toSet() + FleetNodes.BOUND_COMPANION_PACKAGES
        assertTrue(declared.containsAll(used), "Missing from <queries>: ${used - declared}")
    }

    @Test
    fun `queries cover included inbound packages and omit the four excluded apps`() {
        val declared = manifest.children("queries").single().children("package").map { it.androidAttr("name") }.toSet()
        val included = InboundEntryPointCatalog.INCLUDED.flatMap { it.packages }.toSet()
        val excluded = InboundEntryPointCatalog.EXCLUDED.flatMap { it.packages }.toSet()
        assertTrue(declared.containsAll(included), "Missing inbound <queries>: ${included - declared}")
        assertTrue(declared.containsAll(FleetCatalog.INBOUND_VISIBILITY_PACKAGES))
        assertTrue(excluded.none { it in declared }, "Excluded inbound packages must stay out of <queries>: ${excluded.intersect(declared)}")
        assertEquals(14, InboundEntryPointCatalog.INCLUDED.size)
        assertEquals(4, InboundEntryPointCatalog.EXCLUDED.size)
    }

    @Test
    fun `queries name only catalogued fleet packages besides the speech and TTS intents and Shizuku`() {
        val declared = manifest.children("queries").single().children("package").map { it.androidAttr("name") }.toSet()
        val catalogued = FleetCatalog.queryPackages + ShizukuPackages.queryPackages
        assertEquals(catalogued, declared)
    }

    @Test
    fun `My PC tile can see VictorSuite, its PC provider and the OPEN_PC and consent actions`() {
        val queries = manifest.children("queries").single()
        val packages = queries.children("package").map { it.androidAttr("name") }
        assertTrue(PcProfileContract.VICTORSUITE_PACKAGE in packages)
        val authorities = queries.children("provider").map { it.androidAttr("authorities") }
        assertTrue(PcProfileContract.AUTHORITY in authorities)
        val actions = queries.children("intent").flatMap { it.children("action") }.map { it.androidAttr("name") }
        assertTrue(PcProfileContract.ACTION_OPEN_PC in actions)
        assertTrue(PcProfileContract.ACTION_PC_CONSENT in actions)
    }

    @Test
    fun `only the Phone security risky-apps check lists every installed package`() {
        // The owner chose QUERY_ALL_PACKAGES on 2026-12-30 for this one check. Every other screen keeps using named
        // <queries> packages, so no other source file may call the list-everything APIs.
        val permissions = manifest.children("uses-permission").map { it.androidAttr("name") }
        assertTrue("android.permission.QUERY_ALL_PACKAGES" in permissions)
        val listApis = listOf("getInstalledApplications(", "getInstalledPackages(", "getChangedPackages(")
        val users = File(moduleDir, "src/main/kotlin").walkTopDown().filter { it.isFile && it.extension == "kt" }
            .filter { f -> f.readText().let { t -> listApis.any { it in t } } }.map { it.name }.toSet()
        assertEquals(setOf("AndroidRiskyApps.kt"), users)
        val reader = File(moduleDir, "src/main/kotlin/ai/droidcommand/app/phonesecurity/AndroidRiskyApps.kt").readText()
        for (bad in listOf("java.net", "HttpURLConnection", "OkHttp", "startActivity", "setApplicationEnabledSetting", "deletePackage", "ProcessBuilder", "Runtime.getRuntime")) {
            assertFalse(bad in reader, "AndroidRiskyApps only reads: found $bad")
        }
    }

    @Test
    fun `VictorSuite RUN_COMMAND permission is declared`() {
        val permissions = manifest.children("uses-permission").map { it.androidAttr("name") }
        assertTrue("com.termux.permission.RUN_COMMAND" in permissions)
    }

    @Test
    fun `EDL companion bind permission is used not invented as BIND_EDLCOMMANDER`() {
        val uses = manifest.children("uses-permission").map { it.androidAttr("name") }
        val defined = manifest.children("permission").map { it.androidAttr("name") }
        assertTrue(FleetCatalog.EDLCOMMANDER_BIND_PERMISSION in uses)
        assertEquals("ai.edlcommander.companion.permission.BIND_COMPANION", FleetCatalog.EDLCOMMANDER_BIND_PERMISSION)
        assertEquals("ai.edlcommander.companion.BIND", FleetCatalog.EDLCOMMANDER_BIND_ACTION)
        assertEquals("ai.edlcommander.companion", FleetCatalog.EDLCOMMANDER_PACKAGE)
        assertFalse("ai.droidcommand.permission.BIND_EDLCOMMANDER" in uses)
        assertFalse("ai.droidcommand.permission.BIND_EDLCOMMANDER" in defined)
        assertFalse(defined.any { it?.contains("edl", ignoreCase = true) == true })
    }

    @Test
    fun `built-in Shizuku boot receiver is not exported and start-on-boot permissions are declared`() {
        val permissions = manifest.children("uses-permission").map { it.androidAttr("name") }
        assertTrue("android.permission.RECEIVE_BOOT_COMPLETED" in permissions)
        assertTrue("android.permission.WRITE_SECURE_SETTINGS" in permissions)
        val receiver = application.children("receiver").single {
            it.androidAttr("name") == ".shizuku.embedded.ShizukuBootReceiver"
        }
        assertEquals("false", receiver.androidAttr("exported"))
        val actions = receiver.children("intent-filter").single().children("action").map { it.androidAttr("name") }
        assertEquals(
            listOf("android.intent.action.BOOT_COMPLETED", "android.intent.action.QUICKBOOT_POWERON"),
            actions,
        )
        val service = application.children("service").single {
            it.androidAttr("name") == ".shizuku.embedded.EmbeddedShizukuStartService"
        }
        assertEquals("false", service.androidAttr("exported"))
    }

    @Test
    fun `the optional fleet worker service is private, has no intent filter, is specialUse with its subtype, and nothing starts it at boot`() {
        val permissions = manifest.children("uses-permission").map { it.androidAttr("name") }
        assertTrue("android.permission.FOREGROUND_SERVICE_SPECIAL_USE" in permissions)
        val service = application.children("service").single { it.androidAttr("name") == ".fleetworker.FleetWorkerService" }
        assertEquals("false", service.androidAttr("exported"))
        assertEquals("specialUse", service.androidAttr("foregroundServiceType"))
        assertTrue(service.children("intent-filter").isEmpty(), "only the app itself starts it")
        val subtype = service.children("property").single { it.androidAttr("name") == "android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" }
        assertTrue(!subtype.androidAttr("value").isNullOrBlank(), "Play reviews this text")
        val bootReceivers = application.children("receiver")
            .filter { r -> r.children("intent-filter").any { f -> f.children("action").any { it.androidAttr("name") == "android.intent.action.BOOT_COMPLETED" } } }
            .map { it.androidAttr("name") }
        assertEquals(setOf(".shizuku.embedded.ShizukuBootReceiver", ".systemsettings.SystemSettingsBootReceiver"), bootReceivers.toSet(), "the worker does not restart itself at boot")
    }

    @Test
    fun `the on-phone model share service is private, specialUse, has no intent filter, and is not started at boot`() {
        val permissions = manifest.children("uses-permission").map { it.androidAttr("name") }
        assertTrue("android.permission.FOREGROUND_SERVICE_SPECIAL_USE" in permissions)
        val service = application.children("service").single { it.androidAttr("name") == ".localshare.LocalShareService" }
        assertEquals("false", service.androidAttr("exported"))
        assertEquals("specialUse", service.androidAttr("foregroundServiceType"))
        assertTrue(service.children("intent-filter").isEmpty(), "only the app itself starts it")
        val subtype = service.children("property").single { it.androidAttr("name") == "android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" }
        assertTrue(!subtype.androidAttr("value").isNullOrBlank(), "Play reviews this text")
        val bootReceivers = application.children("receiver")
            .filter { r -> r.children("intent-filter").any { f -> f.children("action").any { it.androidAttr("name") == "android.intent.action.BOOT_COMPLETED" } } }
            .map { it.androidAttr("name") }
        assertFalse(".localshare.LocalShareService" in bootReceivers)
        assertFalse(bootReceivers.any { it?.contains("LocalShare") == true })
    }

    @Test
    fun `Shizuku provider permission and queries are declared`() {
        val permissions = manifest.children("uses-permission").map { it.androidAttr("name") }
        assertTrue(ShizukuPackages.API_PERMISSION in permissions)
        val declared = manifest.children("queries").single().children("package").map { it.androidAttr("name") }.toSet()
        assertTrue(declared.containsAll(ShizukuPackages.queryPackages))
        val provider = application.children("provider").single { it.androidAttr("name") == "rikka.shizuku.ShizukuProvider" }
        assertEquals("true", provider.androidAttr("exported"))
        assertEquals("false", provider.androidAttr("multiprocess"))
        assertEquals("\${applicationId}.shizuku", provider.androidAttr("authorities"))
        assertEquals("android.permission.INTERACT_ACROSS_USERS_FULL", provider.androidAttr("permission"))
    }

    @Test
    fun `a missing microphone does not hide the app`() {
        val microphone = manifest.children("uses-feature").single { it.androidAttr("name") == "android.hardware.microphone" }
        assertEquals("false", microphone.androidAttr("required"))
    }

    @Test
    fun `a missing camera or flash does not hide the app`() {
        val camera = manifest.children("uses-feature").single { it.androidAttr("name") == "android.hardware.camera" }
        val flash = manifest.children("uses-feature").single { it.androidAttr("name") == "android.hardware.camera.flash" }
        assertEquals("false", camera.androidAttr("required"))
        assertEquals("false", flash.androidAttr("required"))
    }

    @Test
    fun `quick command tile is exported only to the system tile host`() {
        val service = application.children("service").single {
            it.androidAttr("name") == ".quickcommands.QuickCommandTileService"
        }
        assertEquals("true", service.androidAttr("exported"))
        assertEquals("android.permission.BIND_QUICK_SETTINGS_TILE", service.androidAttr("permission"))
        val actions = service.children("intent-filter").single().children("action").map { it.androidAttr("name") }
        assertEquals(listOf("android.service.quicksettings.action.QS_TILE"), actions)
    }

    @Test
    fun `event trigger listener is exported only to the system notification host`() {
        val service = application.children("service").single {
            it.androidAttr("name") == ".triggers.TriggerListenerService"
        }
        assertEquals("true", service.androidAttr("exported"))
        assertEquals("android.permission.BIND_NOTIFICATION_LISTENER_SERVICE", service.androidAttr("permission"))
        val actions = service.children("intent-filter").single().children("action").map { it.androidAttr("name") }
        assertEquals(listOf("android.service.notification.NotificationListenerService"), actions)
        val doIt = application.children("receiver").single {
            it.androidAttr("name") == ".triggers.TriggerActionReceiver"
        }
        assertEquals("false", doIt.androidAttr("exported"))
    }

    @Test
    fun `screen control accessibility service is private, system-bound, and asks for no more than supervised control needs`() {
        val service = application.children("service").single { it.androidAttr("name") == ".supervised.DcaAccessibilityService" }
        assertEquals("false", service.androidAttr("exported"))
        assertEquals("android.permission.BIND_ACCESSIBILITY_SERVICE", service.androidAttr("permission"))
        val actions = service.children("intent-filter").single().children("action").map { it.androidAttr("name") }
        assertEquals(listOf("android.accessibilityservice.AccessibilityService"), actions)
        val meta = service.children("meta-data").single()
        assertEquals("android.accessibilityservice", meta.androidAttr("name"))
        assertEquals("@xml/screen_control_service", meta.androidAttr("resource"))

        val config = xml("src/main/res/xml/screen_control_service.xml")
        // Window changes only, and the service ignores them; it acts only when supervised control calls it.
        assertEquals("typeWindowStateChanged", config.androidAttr("accessibilityEventTypes"))
        assertEquals("false", config.androidAttr("isAccessibilityTool"))
        assertEquals("true", config.androidAttr("canRetrieveWindowContent"))
        assertEquals("true", config.androidAttr("canPerformGestures"))
        assertEquals("true", config.androidAttr("canRequestFilterKeyEvents"))
        listOf(
            "canRequestTouchExplorationMode",
            "canRequestFingerprintGestures",
            "canControlMagnification",
            "canRequestEnhancedWebAccessibility",
        ).forEach { assertEquals(null, config.androidAttr(it), "$it must not be requested") }
        val flags = config.androidAttr("accessibilityFlags").orEmpty().split('|')
        assertTrue("flagRequestFilterKeyEvents" in flags)
        assertFalse("flagRequestTouchExplorationMode" in flags)
        assertFalse("flagRequestAccessibilityButton" in flags)
    }

    @Test
    fun `run-stop notification receiver is private to this app`() {
        val receiver = application.children("receiver").single {
            it.androidAttr("name") == ".mode.RunStopReceiver"
        }
        assertEquals("false", receiver.androidAttr("exported"))
    }

    @Test
    fun `cloud backup and device transfer are off`() {
        assertEquals("false", application.androidAttr("allowBackup"))
        // Android 9 to 11 read fullBackupContent instead of the extraction rules; the minSdk is 28.
        assertEquals("false", application.androidAttr("fullBackupContent"))
        val rules = xml("src/main/res/xml/data_extraction_rules.xml")
        val domains = listOf("root", "file", "database", "sharedpref", "external")
        for (section in listOf("cloud-backup", "device-transfer")) {
            val excluded = rules.children(section).single().children("exclude").map { it.getAttribute("domain") }
            assertEquals(domains, excluded, "$section must exclude every domain")
            assertTrue(rules.children(section).single().children("include").isEmpty(), "$section must not include anything")
        }
    }

    @Test
    fun `assistant panel advertises only assist and stays out of recents`() {
        val panel = application.children("activity").single {
            it.androidAttr("name") == ".ui.chat.AssistantPanelActivity"
        }
        assertEquals("true", panel.androidAttr("excludeFromRecents"))
        assertTrue(panel.hasAttributeNS(androidNs, "taskAffinity"))
        assertEquals("", panel.getAttributeNS(androidNs, "taskAffinity"))
        val filter = panel.children("intent-filter").single()
        assertEquals("android.intent.action.ASSIST", filter.children("action").single().androidAttr("name"))
        assertEquals("android.intent.category.DEFAULT", filter.children("category").single().androidAttr("name"))
        assertTrue(filter.children("data").isEmpty())
    }

    @Test
    fun `exported components match the reviewed security inventory including VictorTasker requests`() {
        val exported = listOf("activity", "service", "receiver", "provider")
            .flatMap { application.children(it) }
            .filter { it.androidAttr("exported") == "true" }
            .map { it.androidAttr("name") }
        assertEquals(
            listOf(
                ".automation.VictorTaskerPluginEditorActivity",
                ".ui.chat.AssistantPanelActivity",
                ".MainActivity",
                ".ui.share.SharedTextPreviewActivity",
                ".ui.phonesecurity.CheckThisActivity",
                ".codeassist.CodeAssistActivity",
                ".companionassist.CompanionAssistActivity",
                ".companionexec.CompanionExecActivity",
                ".communications.CompanionCommsService",
                ".fleet.ControllerBridgeService",
                ".triggers.TriggerListenerService",
                ".quickcommands.QuickCommandTileService",
                ".automation.VictorTaskerPluginReceiver",
                ".widget.StatusWidgetProvider",
                ".fleet.FleetThemeChangedReceiver",
                "rikka.shizuku.ShizukuProvider",
            ),
            exported,
        )
        val receiver = application.children("receiver").single {
            it.androidAttr("name") == ".fleet.FleetThemeChangedReceiver"
        }
        val actions = receiver.children("intent-filter").single().children("action").map { it.androidAttr("name") }
        assertEquals(listOf("com.victorious.launch.action.FLEET_THEME_CHANGED"), actions)
    }

    @Test
    fun `explicit share exposes only one bounded preview in its own process`() {
        val activity = application.children("activity").single {
            it.androidAttr("name") == ".ui.share.SharedTextPreviewActivity"
        }
        assertEquals("true", activity.androidAttr("exported"))
        assertEquals(":share_preview", activity.androidAttr("process"))
        assertEquals("true", activity.androidAttr("noHistory"))
        assertEquals("true", activity.androidAttr("excludeFromRecents"))
        assertTrue(activity.hasAttributeNS(androidNs, "taskAffinity"))
        assertEquals("", activity.getAttributeNS(androidNs, "taskAffinity"))

        val filters = activity.children("intent-filter")
        val expectedTypes = listOf(listOf("text/plain"), listOf("image/png", "image/jpeg"))
        assertEquals(expectedTypes.size, filters.size)
        filters.zip(expectedTypes).forEach { (filter, types) ->
            val entries = (0 until filter.childNodes.length)
                .map { filter.childNodes.item(it) }
                .filterIsInstance<Element>()
            assertEquals(listOf("action", "category") + types.map { "data" }, entries.map { it.tagName })
            assertEquals("android.intent.action.SEND", entries[0].androidAttr("name"))
            assertEquals("android.intent.category.DEFAULT", entries[1].androidAttr("name"))
            assertEquals(types, entries.drop(2).map { it.androidAttr("mimeType") })
            assertTrue(entries.all { it.attributes.length == 1 }, "No extra schemes, hosts, or filters")
        }
        assertEquals(
            listOf(".ui.share.SharedTextPreviewActivity"),
            listOf("activity", "service", "receiver", "provider")
                .flatMap { application.children(it) }
                .filter { it.androidAttr("process") == ":share_preview" }
                .map { it.androidAttr("name") },
        )
    }

    @Test
    fun `Check this takes only one shared link, app, PDF or picture and talks only to VirusTotal`() {
        val activity = application.children("activity").single {
            it.androidAttr("name") == ".ui.phonesecurity.CheckThisActivity"
        }
        assertEquals("true", activity.androidAttr("exported"))
        assertEquals("true", activity.androidAttr("excludeFromRecents"))
        assertEquals("", activity.getAttributeNS(androidNs, "taskAffinity"))
        val expectedTypes = listOf(listOf("text/plain"), listOf("application/vnd.android.package-archive", "application/pdf", "image/*"))
        val filters = activity.children("intent-filter")
        assertEquals(expectedTypes.size, filters.size)
        filters.zip(expectedTypes).forEach { (filter, types) ->
            val entries = (0 until filter.childNodes.length).map { filter.childNodes.item(it) }.filterIsInstance<Element>()
            assertEquals(listOf("action", "category") + types.map { "data" }, entries.map { it.tagName })
            assertEquals("android.intent.action.SEND", entries[0].androidAttr("name"))
            assertEquals(types, entries.drop(2).map { it.androidAttr("mimeType") })
            assertTrue(entries.all { it.attributes.length == 1 }, "No extra schemes, hosts, or filters")
        }
        val client = File(moduleDir, "src/main/kotlin/ai/droidcommand/app/phonesecurity/VirusTotalClient.kt").readText()
        assertEquals(listOf("https://www.virustotal.com/api/v3/"), Regex("\"https?://[^\"]*\"").findAll(client).map { it.value.trim('"') }.toList())
        assertTrue("instanceFollowRedirects = false" in client)
        // Only the owner's tap sends a whole file: uploadFile is called from exactly one place, uploadOrScan.
        val callers = File(moduleDir, "src/main/kotlin").walkTopDown().filter { it.isFile && it.extension == "kt" }
            .filter { "uploadFile(" in it.readText() }.map { it.name }.toSet()
        assertEquals(setOf("VirusTotalClient.kt", "CheckThisViewModel.kt"), callers)
        val vm = File(moduleDir, "src/main/kotlin/ai/droidcommand/app/ui/phonesecurity/CheckThisViewModel.kt").readText()
        assertEquals(1, Regex("uploadFile\\(").findAll(vm).count())
        assertTrue(vm.substringAfter("fun uploadOrScan()").contains("uploadFile("))
    }

    @Test
    fun `known-bad and AdGuard checks talk only to MalwareBazaar and to AdGuard Home`() {
        val clients = File(moduleDir, "src/main/kotlin/ai/droidcommand/app/phonesecurity/KnownBadClients.kt").readText()
        assertEquals(listOf("https://mb-api.abuse.ch/api/v1/"), Regex("\"https?://[^\"]*\"").findAll(clients).map { it.value.trim('"') }.toList())
        assertEquals(2, Regex("instanceFollowRedirects = false").findAll(clients).count())
        // AdGuard Home is only read: no POST, PUT or DELETE to the owner's Pi.
        val adGuard = clients.substringAfter("class AdGuardHomeClient").substringBefore("companion object")
        assertEquals(listOf("\"GET\""), Regex("requestMethod = (\"[A-Z]+\")").findAll(adGuard).map { it.groupValues[1] }.toList())
        assertTrue("KnownBad.cleartextAllowed(base, resolve)" in adGuard)
    }

    @Test
    fun `VictorTasker exposes only the Locale review trigger`() {
        val editor = application.children("activity").single {
            it.androidAttr("name") == ".automation.VictorTaskerPluginEditorActivity"
        }
        val receiver = application.children("receiver").single {
            it.androidAttr("name") == ".automation.VictorTaskerPluginReceiver"
        }
        assertEquals("true", editor.androidAttr("exported"))
        assertEquals("true", receiver.androidAttr("exported"))
        assertEquals(
            listOf("com.twofortyfouram.locale.intent.action.EDIT_SETTING"),
            editor.children("intent-filter").flatMap { it.children("action") }.map { it.androidAttr("name") },
        )
        assertEquals(
            listOf("android.intent.category.DEFAULT"),
            editor.children("intent-filter").flatMap { it.children("category") }.map { it.androidAttr("name") },
        )
        assertEquals(
            listOf("com.twofortyfouram.locale.intent.action.FIRE_SETTING"),
            receiver.children("intent-filter").flatMap { it.children("action") }.map { it.androidAttr("name") },
        )
        // A Locale/Tasker intent is not authenticated. Keep execution out of the exported receiver.
        val source = File(moduleDir, "src/main/kotlin/ai/droidcommand/app/automation/VictorTaskerPluginReceiver.kt").readText()
        assertFalse(source.contains("AutomationRunner("))
        assertFalse(source.contains("VictorTaskerWorkflowRunner("))
        assertFalse(source.contains("SecureToolExecutor("))
    }

    @Test
    fun `CODE_ASSIST activity is exported with the Phase 17 action`() {
        val activity = application.children("activity").single {
            it.androidAttr("name") == ".codeassist.CodeAssistActivity"
        }
        assertEquals("true", activity.androidAttr("exported"))
        val filter = activity.children("intent-filter").single()
        assertEquals(
            "ai.droidcommand.action.CODE_ASSIST",
            filter.children("action").single().androidAttr("name"),
        )
        assertEquals(
            "android.intent.category.DEFAULT",
            filter.children("category").single().androidAttr("name"),
        )
    }

    @Test
    fun `COMPANION_ASSIST activity is exported with the inbound action`() {
        val activity = application.children("activity").single {
            it.androidAttr("name") == ".companionassist.CompanionAssistActivity"
        }
        assertEquals("true", activity.androidAttr("exported"))
        val filter = activity.children("intent-filter").single()
        assertEquals(
            "ai.droidcommand.action.COMPANION_ASSIST",
            filter.children("action").single().androidAttr("name"),
        )
        assertEquals(
            "android.intent.category.DEFAULT",
            filter.children("category").single().androidAttr("name"),
        )
    }

    @Test
    fun `COMPANION_EXEC activity is exported with its own action and is not the text-only assist action`() {
        val activity = application.children("activity").single {
            it.androidAttr("name") == ".companionexec.CompanionExecActivity"
        }
        assertEquals("true", activity.androidAttr("exported"))
        val filter = activity.children("intent-filter").single()
        assertEquals(
            "ai.droidcommand.action.COMPANION_EXEC",
            filter.children("action").single().androidAttr("name"),
        )
    }

    @Test
    fun `COMPANION_COMMS is a bound service with exactly its own action, no foreground type and no other filter`() {
        val service = application.children("service").single { it.androidAttr("name") == ".communications.CompanionCommsService" }
        assertEquals("true", service.androidAttr("exported"))
        assertTrue(service.androidAttr("foregroundServiceType").isNullOrEmpty(), "a bound service, never a foreground one")
        val filter = service.children("intent-filter").single()
        assertEquals(listOf("ai.droidcommand.action.COMPANION_COMMS"), filter.children("action").map { it.androidAttr("name") })
        assertTrue(filter.children("data").isEmpty() && filter.children("category").isEmpty())
    }

    @Test
    fun `controller BRIDGE is a bound service with exactly its own action, no foreground type and no other filter`() {
        val service = application.children("service").single { it.androidAttr("name") == ".fleet.ControllerBridgeService" }
        assertEquals("true", service.androidAttr("exported"))
        assertTrue(service.androidAttr("foregroundServiceType").isNullOrEmpty(), "a bound service, never a foreground one")
        val filter = service.children("intent-filter").single()
        assertEquals(listOf("ai.droidcommand.app.action.BRIDGE"), filter.children("action").map { it.androidAttr("name") })
        assertTrue(filter.children("data").isEmpty() && filter.children("category").isEmpty())
    }

    @Test
    fun `cleartext is OS-permitted for LAN n8n and only the system certificate store is trusted`() {
        assertEquals("@xml/network_security_config", application.androidAttr("networkSecurityConfig"))
        assertTrue(application.androidAttr("usesCleartextTraffic") != "true")
        val config = xml("src/main/res/xml/network_security_config.xml")
        val base = config.children("base-config").single()
        // Android cannot express RFC1918 as domain-config CIDR. The app refuses HTTP except LAN
        // (core-n8n N8nServerUrl). Keep system CAs only; do not add user CAs or a domain-config
        // without review.
        assertEquals("true", base.getAttribute("cleartextTrafficPermitted"))
        val sources = base.children("trust-anchors").single().children("certificates").map { it.getAttribute("src") }
        assertEquals(listOf("system"), sources)
        assertTrue(config.children("domain-config").isEmpty(), "domain-config entries must be reviewed against docs/SECURITY.md")
    }

    @Test
    fun `System Settings reapply receiver is not exported, listens for BOOT_COMPLETED only, and its write permissions are declared`() {
        val permissions = manifest.children("uses-permission").map { it.androidAttr("name") }
        assertTrue("android.permission.WRITE_SETTINGS" in permissions)
        assertTrue("android.permission.WRITE_SECURE_SETTINGS" in permissions)
        val receiver = application.children("receiver").single {
            it.androidAttr("name") == ".systemsettings.SystemSettingsBootReceiver"
        }
        assertEquals("false", receiver.androidAttr("exported"))
        val actions = receiver.children("intent-filter").single().children("action").map { it.androidAttr("name") }
        assertEquals(listOf("android.intent.action.BOOT_COMPLETED"), actions)
    }
}
