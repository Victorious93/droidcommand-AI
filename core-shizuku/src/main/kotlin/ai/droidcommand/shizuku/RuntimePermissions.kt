package ai.droidcommand.shizuku

/**
 * The runtime ("dangerous") permissions that [ShizukuToolKind.PERMISSION_GRANT] and
 * [ShizukuToolKind.PERMISSION_REVOKE] may change. These are the ones Android itself shows an
 * Allow / Don't allow dialog for, so granting or revoking one only does what the owner could do in
 * Settings → Apps → Permissions.
 *
 * Everything else is refused, on purpose: `pm grant` also accepts "development" permissions such as
 * `WRITE_SECURE_SETTINGS`, `READ_LOGS` or `DUMP`, which an app could use to change system settings or read
 * other apps' logs. Those stay a one-time `adb` step the owner takes themselves (see [EmbeddedShizuku]).
 */
object RuntimePermissions {
    val ALLOWED: Set<String> = setOf(
        "READ_CALENDAR", "WRITE_CALENDAR",
        "CAMERA",
        "READ_CONTACTS", "WRITE_CONTACTS", "GET_ACCOUNTS",
        "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "ACCESS_BACKGROUND_LOCATION", "ACCESS_MEDIA_LOCATION",
        "RECORD_AUDIO",
        "READ_PHONE_STATE", "READ_PHONE_NUMBERS", "CALL_PHONE", "ANSWER_PHONE_CALLS", "USE_SIP", "ACCEPT_HANDOVER",
        "READ_CALL_LOG", "WRITE_CALL_LOG",
        "BODY_SENSORS", "BODY_SENSORS_BACKGROUND", "ACTIVITY_RECOGNITION",
        "SEND_SMS", "RECEIVE_SMS", "READ_SMS", "RECEIVE_WAP_PUSH", "RECEIVE_MMS",
        "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE",
        "READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO", "READ_MEDIA_AUDIO", "READ_MEDIA_VISUAL_USER_SELECTED",
        "POST_NOTIFICATIONS",
        "NEARBY_WIFI_DEVICES", "BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "BLUETOOTH_ADVERTISE", "UWB_RANGING",
    ).mapTo(LinkedHashSet()) { "android.permission.$it" }

    fun isAllowed(permission: String): Boolean = permission in ALLOWED
}
