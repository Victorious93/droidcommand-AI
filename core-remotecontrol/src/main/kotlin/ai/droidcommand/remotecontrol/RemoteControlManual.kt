package ai.droidcommand.remotecontrol

/**
 * In-app Help copy. Same facts as `docs/MANUAL.md`. Not a substitute for
 * the spec (`docs/specs/REMOTE_CONTROL.md`).
 */
object RemoteControlManual {
    const val TITLE = "DroidCommand AI — user manual"

    val BODY: String = """
        DroidCommand AI is the controller. It authorizes remote actions on
        fleet apps. Live wipe, power-off, lock, flash, bootloader, and
        RustDesk are not implemented in this skeleton.

        TRUST MODEL
        An inbound command is an UNTRUSTED REQUEST. A VictorSMS whitelist
        plus code word is not authorization — it only delivers the request.
        The controller is the sole authorizer. It re-applies, in order:
        (1) caller-id = package+cert pairing of the source node;
        (2) external-control switch, OFF by default, on both node ops and
        the controller inbound surface;
        (3) envelope/replay check (top-level nonce/timestampMs/ttlMs);
        (4) the controller's own policy gates.
        Destructive ops always stay behind device-admin/root/Shizuku and
        explicit approval. A remote trigger never auto-approves and never
        auto-sends on behalf of a remote caller.

        Triggers (four kinds)
        • SMS: VictorSMS (com.victorious.sms) on the paired device.
          Status [planned/pending-merge]. Inbound op
          sms.remote_command.forward. VictorSMS owns whitelist + code
          word. After those gates it forwards a ratified envelope. That
          is delivery, not authorization. DCA owns only the
          commandId→action mapping. Isolated from destructive paths
          (a forwarded wipe commandId is still classified independently).
          Debug cert is documented (alias androiddebugkey) but not
          pinned yet (fail-open). Release cert TBD.
        • Voice: an exact phrase you configure here (local, not inbound).
        • Schedule: stored expression only; live scheduler is a stub.
        • Manual: Run on a mapping or macro (still asks first).

        Frozen envelope (top-level v1)
        Anti-replay fields are top-level (not nested under auth):
        nonce, timestampMs, ttlMs.
        Plus requestId (BridgeRequest request_id), targetNodeRef, actionRef,
        args, destructive (advisory only). Replay is keyed by
        (sourceNodeRef, nonce). Past timestampMs + ttlMs is expired; a
        timestamp more than 120s in the future is expired. The 120s
        window is future-skew only — past validity is TTL-only.
        targetNodeRef blank/malformed → invalid_parameters; unknown →
        not_found; known but unpaired → not_paired. Envelope fields
        inside parameters are camelCase; the outer BridgeRequest wrapper
        is snake_case. Authorization is package+cert (sendingUid), never
        a payload field. trigger extras are informational only.

        Generic command surface
        capabilities.get advertises protocol minor 1 and per-op descriptors
        (name, kind read|action|destructive, remoteAllowed, requiresConfirm).
        macro.step { op, params } and macro.run { steps, dryRun } run only
        advertised ops, sequentially. abort = stop-on-first-error + report
        partial; no rollback. dryRun validates params + gates without
        executing.

        Destructive actions
        WIPE, POWER_OFF, LOCK, flash, and bootloader always prompt on this
        device (SecureToolExecutor → ApprovalPrompt). A forged
        destructive:false does not bypass that. YOLO may waive
        non-destructive remote commands the same way it waives shell; it
        cannot waive destructive remote actions or Kali/pentest
        authorization (the phrase "I confirm these targets are authorized").

        Shizuku
        Privileged ADB-shell ops never auto-run. Missing Shizuku degrades
        to unprivileged use; it does not skip confirmation.

        Fleet control
        Tools → Fleet opens the home list of HackerAI plus fourteen
        KnownFleet members (including VictorSMS, VictorSpoof, Victorious
        Flash, VictorLaunch, and VictorMindMap). Live status from the phone is not
        wired. Pair and manage nodes still opens pairing. None is LIVE.
        Pairing is package + observed cert. EXTERNAL_NODE members never
        get DependencyGuard or a shared signing key.

        VictorLaunch
        Package com.victorious.launch, EXTERNAL_NODE, status-tray consumer
        and bridge node. Planned action com.victorious.launch.action.BRIDGE.
        Node-id prefix victorlaunch-<32 hex>. config.export/import.
        Envelope v1.1; ACTION OPS OFF BY DEFAULT. Debug cert is enforced
        (node PR #6 merged; rotated key in CI secrets only). Release cert TBD.

        Victorious Flash
        Package com.victorious.flash.android, EXTERNAL_NODE. Messenger
        action com.victorious.flash.android.FLEET_BRIDGE. Node-id prefix
        vfa-<32 hex>. gadget.expose is DESTRUCTIVE (always confirmation
        plus on-phone ERASE). Debug cert is enforced. Release cert TBD.

        VictorSpoof
        Package com.victorious.spoof, EXTERNAL_NODE, novelty/prank
        caller-ID. Isolated from wipe/power-off/lock/flash/bootloader.
        Certs are not pinned yet (fail-open). TODO: pin later.

        VictorMindMap
        Package com.victorious.mindmap, EXTERNAL_NODE, standalone mind maps
        and outlines. Works without this controller. Planned action
        com.victorious.mindmap.action.BRIDGE (peer service ships disabled).
        Node-id prefix victormindmap-<32 hex>. External control default OFF.
        v1 defines no remote actions. Debug cert is enforced (committed
        keystore; VictorMindMap PR #1 merged). Release cert TBD.


        KYC-AuditLab companion
        Package com.identityshield.companion, remote.command EXTERNAL_NODE
        [provisional/pending-stable-cert]. The active debug cert is from
        a per-machine default debug.keystore and is NOT stable across
        machines — documented, not enforced (fail-open). The pending
        permanent cert (committed debug keystore, reproducible) is in
        KYC PR #29, not merged yet — recorded, not enforced; swap the
        active pin once #29 merges. Do not enforce either. remote.command
        is OFF by default. All PII ops are remoteAllowed:false; the
        controller never remote-allows them either. Isolated from
        wipe/power-off/lock/flash/bootloader. The localhost simulator
        remains a host-process slot; the hub must not call /scope admin.

        Status tray
        Consumes and publishes last health rows per node (mesh / VPN /
        browser / SMS / node health), shared with VictorLaunch. Frozen
        op node.status.get; schema docs/specs/STATUS_TRAY.md. No live bind.

        Local backup
        Settings can export versioned JSON of this controller's macros,
        mappings, and device pairings (plus targets and status tray) to a
        file on this device. That JSON is one entry in the frozen
        unified bundle (docs/specs/UNIFIED_BACKUP.md). API keys, signing
        keys, passwords, and VictorSMS secrets are not included. Restore
        never auto-enables remote.command.

        Controller inbound (named, not exported here)
        Action ai.droidcommand.app.action.BRIDGE, op remote.command.
    """.trimIndent()
}
