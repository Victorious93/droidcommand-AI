package ai.droidcommand.checkins

/**
 * Read-only tool allow-list for a check-in run. Default deny. The allow-list is
 * empty because read-only tools in this app are not a cleanly separable set
 * (a "read" name can still write, send, or open an IPC path). Check-ins are
 * therefore model-text only: the model is not offered tools, and any name that
 * still arrives is refused without running it.
 */
object CheckInToolPolicy {
    val allowed: Set<String> = emptySet()

    /**
     * Known mutating / acting tool names that a check-in must never run.
     * Kept here so tests fail if one of them is later added to [allowed].
     */
    val mutating: Set<String> = setOf(
        "send_sms",
        "make_call",
        "communications_send_sms",
        "communications_send_mms",
        "communications_send_email",
        "communications_send_voice_message",
        "communications_send_attachment",
        "communications_schedule_message",
        "communications_place_call",
        "communications_create_draft",
        "communications_generate_reply",
        "communications_set_auto_reply",
        "victorsms_send",
        "bot_message_send",
        "write_file",
        "move_file",
        "copy_file",
        "delete_file",
        "run_shell_command",
        "run_termux_command",
        "run_root_command",
        "rootforge_adb_shell",
        "rootforge_adb_reboot",
        "rootforge_fastboot_reboot",
        "fleet_send_command",
        "filemanager_status",
        "mesh_up",
        "send_broadcast",
        "launch_app",
        "navigate_to",
        "tap",
        "swipe",
        "type_text",
        "press_key",
        "tap_element",
        "set_clipboard",
        "set_volume",
        "media_play_pause",
        "create_calendar_event",
        "set_alarm",
        "set_timer",
        "set_reminder",
        "system_settings_change",
        "shizuku_root_system_toolbox",
        "run_metasploit_module",
        "run_setoolkit_attack",
        "run_kali_authorized_scan",
        "pentest_swarm_scan",
        "pentest_swarm_run_chain",
        "pentest_swarm_run_playbook",
        "run_hackerai_agent_task",
        "n8n_run_workflow",
        "ask_ai",
        "build_project",
        "deploy_and_launch",
        "remote_command",
        "remote_screen_control",
        "remote_macro",
        "remote_wipe",
        "remote_power_off",
        "remote_lock",
        "remote_destructive",
        "web_search",
        "approve",
        "request_approval",
    )

    fun isAllowed(toolName: String): Boolean = toolName in allowed

    fun denyMessage(toolName: String): String =
        "Check-ins are notify-only and cannot run '$toolName'."
}
