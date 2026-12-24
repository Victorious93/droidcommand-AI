package ai.droidcommand.fleet.messenger

/**
 * Catalogued EXTERNAL_NODE members the pairing UI can show. Package names match
 * `:app` `FleetCatalog` / the manifest `<queries>` list; live ops are the node's
 * documented parameterless reads (`*.capabilities.get`, `*.status`) plus optional
 * fire-and-forget `*.up`.
 *
 * Nothing here is trusted: pairing still requires an explicit owner action that
 * copies the *observed* package + signing-cert SHA-256 into [MutablePairedNodeStore].
 */
data class ExternalNodeSpec(
    val id: String,
    val displayName: String,
    /** Identity stored as [PairedNode.nodeId] and sent as `target_node_id`. */
    val nodeId: String,
    /** Production package first, then debug / bench aliases the owner may actually have installed. */
    val packages: List<String>,
    val capabilitiesOperation: String,
    val statusOperation: String,
    /** Null when this product has no start/bring-up op (Keyboard, File Manager stub). */
    val upOperation: String? = null,
    /**
     * Intent action to bind when it is not `<package>.action.BRIDGE`.
     * Passed through as [PairedNode.customAction] on pair. Null keeps the default.
     */
    val bridgeAction: String? = null,
    /**
     * Operations that change something on the other app but that the other app itself holds behind an on-device
     * owner approval (VictorSMS `sms.send`). Reachable only through [FleetMessengerController.callApprovalGated],
     * never through the read-only or `*.up` paths. Empty for every member that has no such operation.
     */
    val approvalGatedOperations: Set<String> = emptySet(),
    /**
     * Parameterised **reads** (and, for Victorious Browser, confirmation-free navigate ops) the other app holds behind
     * its own owner-granted gate. They carry a request's parameters, so they are reachable only through
     * [FleetMessengerController.callOwnerGrantedRead], never through the parameterless read-only path or `*.up`.
     * Empty for every member that has none. Must not overlap any other operation list. Interactive mutations that the
     * other app confirmation-gates (`requires_confirm`) belong in [approvalGatedOperations], not here.
     */
    val ownerGrantedReadOperations: Set<String> = emptySet(),
    /**
     * VictorLaunch only: the op that erases its Island work profile for a remote wipe this phone already checked (the
     * coordinator's signature over this phone's id, against the pinned key). Reachable only through
     * [FleetMessengerController.callIslandWipe]; VictorLaunch refuses it unless its owner turned the remote wipe on.
     */
    val islandWipeOperation: String? = null,
    /**
     * VictorLaunch only: the op that factory-resets a rooted phone for a checked remote wipe with scope `phone`. Reachable
     * only through [FleetMessengerController.callPhoneWipe]; VictorLaunch refuses it unless its owner turned the
     * whole-phone wipe on, and erases Island instead when root fails.
     */
    val phoneWipeOperation: String? = null,
    val notes: String = "",
) {
    init {
        require(id.isNotBlank()) { "id must not be blank" }
        require(packages.isNotEmpty()) { "packages must not be empty" }
        require(packages == packages.distinct()) { "duplicate package in $id" }
        require(capabilitiesOperation.isNotBlank() && statusOperation.isNotBlank()) { "read ops must not be blank" }
        upOperation?.let { require(NodeOperations.isFireAndForget(it)) { "upOperation must be a *.up name, not $it" } }
        val others = readOnlyOperations() + approvalGatedOperations + setOfNotNull(upOperation)
        require(ownerGrantedReadOperations.none { it in others }) { "ownerGrantedReadOperations of $id overlap another operation list" }
        require(islandWipeOperation == null || islandWipeOperation !in others + ownerGrantedReadOperations) { "islandWipeOperation of $id overlaps another operation list" }
        require(phoneWipeOperation == null || phoneWipeOperation !in others + ownerGrantedReadOperations + setOfNotNull(islandWipeOperation)) {
            "phoneWipeOperation of $id overlaps another operation list"
        }
    }

    val primaryPackage: String get() = packages.first()

    fun readOnlyOperations(): Set<String> = setOf(capabilitiesOperation, statusOperation)

    fun isReadOnly(operation: String): Boolean = operation in readOnlyOperations()

    fun isLiveAllowed(operation: String): Boolean = isReadOnly(operation) || operation == upOperation
}

object ExternalNodeCatalog {
    const val VICTOR_SMS_DRAFT_FROM_ARCHIVE = "message.draft.from_archive"
    const val VICTOR_SMS_DRAFT_STATUS = "message.draft.status"
    const val VICTOR_SMS_MEDIA_TARGET = "message.draft.media_target"
    const val FILE_MANAGER_GRANT_DISCOVERY = "filemanager.scoped_media.grants.get"
    const val FILE_MANAGER_REVIEW = "filemanager.scoped_media.attachment.review"
    const val FILE_MANAGER_FOLDER_LIST = "filemanager.scoped_media.folder.list"

    val ROOTFORGE = ExternalNodeSpec(
        id = "rootforge",
        displayName = "RootForge OS",
        nodeId = "rootforge",
        packages = listOf("ai.rootforge.os", "ai.rootforge.os.debug"),
        capabilitiesOperation = "rootforge.capabilities.get",
        statusOperation = "rootforge.status",
        upOperation = "rootforge.up",
        notes = "First P1 candidate. Hub Messenger client is live (MessengerFleetTransport). Hardware proof pending. EXTERNAL_NODE. Messenger action ai.rootforge.os.action.BRIDGE. Never DependencyGuard. SSH is CLI/ISO fallback only.",
    )

    val FILE_MANAGER = ExternalNodeSpec(
        id = "file-manager",
        displayName = "Victorious File Manager",
        nodeId = "file-manager",
        packages = listOf("ai.victorious.filemanager", "ai.victorious.filemanager.debug"),
        capabilitiesOperation = "filemanager.capabilities.get",
        statusOperation = "filemanager.status",
        ownerGrantedReadOperations = setOf(FILE_MANAGER_GRANT_DISCOVERY, FILE_MANAGER_FOLDER_LIST, FILE_MANAGER_REVIEW),
        notes = "EXTERNAL_NODE. Messenger action ai.victorious.filemanager.action.BRIDGE. Never DependencyGuard. Never AIDL.",
    )

    val KEYBOARD = ExternalNodeSpec(
        id = "keyboard",
        displayName = "Victorious Keyboard",
        nodeId = "keyboard",
        packages = listOf("com.victorious.keyboard", "com.victorious.keyboard.debug", "com.victorious.keyboard.bench"),
        capabilitiesOperation = "keyboard.capabilities.get",
        statusOperation = "keyboard.status",
        notes = "EXTERNAL_NODE. Planned action com.victorious.keyboard.action.BRIDGE. Never DependencyGuard. Never forwards typed text or keystrokes.",
    )

    val MESH = ExternalNodeSpec(
        id = "mesh",
        displayName = "Victorious Mesh",
        nodeId = "mesh",
        packages = listOf("com.victorious.mesh"),
        capabilitiesOperation = "mesh.capabilities.get",
        statusOperation = "mesh.status",
        upOperation = "mesh.up",
        notes = "EXTERNAL_NODE. Planned action com.victorious.mesh.action.BRIDGE. Never DependencyGuard. " +
            "Mesh keeps its own release key. Node-id prefix ^mesh-[0-9a-f]{32}$.",
    )

    val BROWSER = ExternalNodeSpec(
        id = "browser",
        displayName = "Victorious Browser",
        nodeId = "browser",
        packages = listOf("com.victorious.browser"),
        capabilitiesOperation = "browser.capabilities.get",
        statusOperation = "browser.proxy.status",
        ownerGrantedReadOperations = BrowserBridgeOps.READ_AND_NAVIGATE,
        approvalGatedOperations = BrowserBridgeOps.CONFIRM_GATED,
        notes = "EXTERNAL_NODE. Action com.victorious.browser.action.BRIDGE. Never DependencyGuard. " +
            "Browser keeps its own release key (CI-only; [planned/unverified]). " +
            "Caller identity = Message.sendingUid. Node-id prefix ^browser-[0-9a-f]{32}$. " +
            "Page-read/navigate ops (browser.tab.list / browser.page.read / browser.page.navigate / " +
            "browser.page.scroll / browser.page.back) are parameterised and confirmation-free on the node. " +
            "browser.page.click / type / submit are approval-gated: the node returns requires_confirm with " +
            "confirmId and this controller never auto-confirms. Page text is untrustedContent.",
    )

    val VICTOR_SMS = ExternalNodeSpec(
        id = "victorsms",
        displayName = "VictorSMS",
        nodeId = "victorsms",
        packages = listOf("com.victorious.sms"),
        capabilitiesOperation = "sms.capabilities.get",
        statusOperation = "sms.status",
        approvalGatedOperations = setOf("sms.send", "sms.send.status", VICTOR_SMS_DRAFT_FROM_ARCHIVE, VICTOR_SMS_DRAFT_STATUS, VICTOR_SMS_MEDIA_TARGET),
        ownerGrantedReadOperations = setOf(
            "comms.capabilities", "comms.conversations.list", "comms.conversation.read", "comms.messages.search", "comms.context.retrieve",
        ),
        notes = "EXTERNAL_NODE. Confirmed action com.victorious.sms.action.BRIDGE, protocol_major 1, " +
            "what=1, inbound op sms.remote_command.forward (controller op remote.command). " +
            "debug==release package com.victorious.sms. Node-id prefix ^victorsms-[0-9a-f]{32}$. " +
            "Never DependencyGuard. Isolated from wipe/power-off/lock/flash/bootloader. " +
            "VictorSMS owns whitelist + code word; DCA owns commandId→action. trigger{} is " +
            "informational. Debug SHA-256 documented (alias androiddebugkey) but " +
            "[planned/pending-merge] unenforced — catalogue fail-open/unpinned. Release cert TBD. " +
            "TODO: enforce debug pin after scaffold merge. Fleet-messenger read ops " +
            "sms.capabilities.get / sms.status stay placeholders. The frozen remote-control op for " +
            "protocol minor 1 is capabilities.get (not a per-class field name). " +
            "comms.* are read-only archive ops behind VictorSMS's own Archive read group and per-conversation switch.",
    )

    val VICTOR_SPOOF = ExternalNodeSpec(
        id = "victorspoof",
        displayName = "VictorSpoof",
        nodeId = "victorspoof",
        packages = listOf("com.victorious.spoof"),
        capabilitiesOperation = "spoof.capabilities.get",
        statusOperation = "spoof.status",
        notes = "EXTERNAL_NODE. Planned action com.victorious.spoof.action.BRIDGE. Novelty/prank " +
            "caller-ID. Isolated from wipe/power-off/lock/flash/bootloader. Never DependencyGuard. " +
            "Signing certs TBD — catalogue fail-open/unpinned. TODO: pin debug+release SHA-256.",
    )

    val VICTORIOUS_FLASH = ExternalNodeSpec(
        id = "victorious-flash",
        displayName = "Victorious Flash",
        nodeId = "victorious-flash",
        packages = listOf("com.victorious.flash.android"),
        capabilitiesOperation = "capabilities.get",
        statusOperation = "status.get",
        bridgeAction = "com.victorious.flash.android.FLEET_BRIDGE",
        notes = "EXTERNAL_NODE. Confirmed action com.victorious.flash.android.FLEET_BRIDGE " +
            "(exported service; Message what=1 json envelope + replyTo, reply what=2). " +
            "Node-id prefix ^vfa-[0-9a-f]{32}$. Read ops status.get / capabilities.get. " +
            "Action ops netboot.serve.start / netboot.serve.stop / otg.write{deviceName}. " +
            "gadget.expose is DESTRUCTIVE (always confirmation_required + on-phone ERASE). " +
            "Debug cert enforced. Release cert TBD. Never DependencyGuard. Distinct from " +
            "the Linux SSH core-flash node (vf- prefix).",
    )

    /** VictorLaunch: read the Island inactivity wipe's settings and countdown. */
    const val VICTOR_LAUNCH_WIPE_TIMER_GET = "island.wipe_timer.get"

    /** VictorLaunch: turn the Island inactivity wipe on or off, or change its length. Waits for Allow on the phone. */
    const val VICTOR_LAUNCH_WIPE_TIMER_SET = "island.wipe_timer.set"

    /** VictorLaunch: turn the Island remote wipe on or off. Waits for Allow on the phone. */
    const val VICTOR_LAUNCH_REMOTE_WIPE_SET = "island.remote_wipe.set"

    /** VictorLaunch: erase Island now, for a checked remote wipe. No prompt; refused while the remote wipe is off. */
    const val VICTOR_LAUNCH_ISLAND_WIPE = "island.wipe"

    /** VictorLaunch: turn the rooted whole-phone wipe on or off (`enabled`, optional `timer`). Waits for Allow on the phone. */
    const val VICTOR_LAUNCH_PHONE_WIPE_SET = "phone.wipe.set"

    /** VictorLaunch: factory-reset the phone for a checked remote wipe. No prompt; refused while the whole-phone wipe is off. */
    const val VICTOR_LAUNCH_PHONE_WIPE = "phone.wipe"

    /** VictorLaunch: list Island's launchable apps and whether each is frozen. Pinned controller only. */
    const val VICTOR_LAUNCH_ISLAND_APPS_LIST = "island.apps.list"

    /** VictorLaunch: freeze, unfreeze, hide or unhide one app inside Island. Waits for Allow on the phone. */
    const val VICTOR_LAUNCH_ISLAND_APP_SET = "island.app.set"

    /** VictorLaunch: set one runtime permission of one app inside Island. Waits for Allow on the phone. */
    const val VICTOR_LAUNCH_ISLAND_APP_PERMISSION = "island.app.permission"

    val VICTOR_LAUNCH = ExternalNodeSpec(
        id = "victorlaunch",
        displayName = "VictorLaunch",
        nodeId = "victorlaunch",
        packages = listOf("com.victorious.launch"),
        capabilitiesOperation = "capabilities.get",
        statusOperation = "node.status.get",
        // The Island inactivity wipe: VictorLaunch answers these for DroidCommand's pinned certificate only, and every
        // change waits for Allow on VictorLaunch's own screen (VictorLaunch docs/INACTIVITY_WIPE.md).
        // Island app control (apps inside Island only) uses the same pinned-certificate channel; every change waits for Allow.
        approvalGatedOperations = setOf(
            VICTOR_LAUNCH_WIPE_TIMER_SET,
            VICTOR_LAUNCH_REMOTE_WIPE_SET,
            VICTOR_LAUNCH_ISLAND_APP_SET,
            VICTOR_LAUNCH_ISLAND_APP_PERMISSION,
            VICTOR_LAUNCH_PHONE_WIPE_SET,
        ),
        ownerGrantedReadOperations = setOf(VICTOR_LAUNCH_WIPE_TIMER_GET, VICTOR_LAUNCH_ISLAND_APPS_LIST),
        islandWipeOperation = VICTOR_LAUNCH_ISLAND_WIPE,
        phoneWipeOperation = VICTOR_LAUNCH_PHONE_WIPE,
        notes = "EXTERNAL_NODE. Planned action com.victorious.launch.action.BRIDGE, " +
            "protocol_major 1, what=1 request / what=2 reply. Package com.victorious.launch. " +
            "Node-id prefix ^victorlaunch-[0-9a-f]{32}$. Status-tray consumer AND bridge node. " +
            "config.export/import supported. Envelope v1.1 dispatcher; ACTION OPS OFF BY DEFAULT " +
            "(external control default OFF). MANUAL + in-app Help. Never DependencyGuard. " +
            "Caller identity = Message.sendingUid. Debug cert enforced (node PR #6 merged; " +
            "rotated key in CI secrets only). Release cert TBD.",
    )

    val VICTOR_MINDMAP = ExternalNodeSpec(
        id = "victormindmap",
        displayName = "VictorMindMap",
        nodeId = "victormindmap",
        packages = listOf("com.victorious.mindmap"),
        capabilitiesOperation = "mindmap.capabilities.get",
        statusOperation = "mindmap.status",
        notes = "EXTERNAL_NODE. Planned action com.victorious.mindmap.action.BRIDGE, " +
            "protocol_major 1, what=1 request / what=2 reply. Package com.victorious.mindmap " +
            "(debug==release). Node-id prefix ^victormindmap-[0-9a-f]{32}$. Standalone mind " +
            "maps and outlines; works without the controller. External control default OFF. " +
            "The v1 peer scaffold defines no remote actions (unsupported_operation even " +
            "after pairing). Never DependencyGuard. Caller identity = Message.sendingUid. " +
            "Debug cert enforced (committed keystore; VictorMindMap PR #1 merged). " +
            "Release cert TBD.",
    )

    val KYC_AUDITLAB = ExternalNodeSpec(
        id = "kyc-auditlab",
        displayName = "KYC-AuditLab",
        nodeId = "kyc-auditlab",
        packages = listOf("com.identityshield.companion"),
        capabilitiesOperation = "kyc.capabilities.get",
        statusOperation = "kyc.status",
        notes = "EXTERNAL_NODE companion APK. Planned action com.identityshield.companion.action.BRIDGE. " +
            "remote.command OFF-by-default. All PII ops remoteAllowed:false; controller never " +
            "remote-allows them. Isolated from wipe/power-off/lock/flash/bootloader. Never " +
            "DependencyGuard, never AIDL. Active fail-open debug SHA-256 is per-machine default " +
            "debug.keystore — [provisional/pending-stable-cert] unenforced. Pending permanent " +
            "22:4F:C1:64:D6:8A:28:88:B9:FE:8F:10:C7:B6:B5:E5:78:67:2B:D2:F8:97:05:06:68:4B:23:A9:43:FA:44:1D " +
            "(KYC PR #29, unmerged) recorded not enforced; swap once #29 merges. " +
            "Hub must not call /scope admin.",
    )

    val all: List<ExternalNodeSpec> = listOf(
        ROOTFORGE,
        FILE_MANAGER,
        KEYBOARD,
        MESH,
        BROWSER,
        VICTOR_SMS,
        VICTOR_SPOOF,
        VICTORIOUS_FLASH,
        VICTOR_LAUNCH,
        VICTOR_MINDMAP,
        KYC_AUDITLAB,
    )

    fun byId(id: String): ExternalNodeSpec? = all.find { it.id == id }
}
