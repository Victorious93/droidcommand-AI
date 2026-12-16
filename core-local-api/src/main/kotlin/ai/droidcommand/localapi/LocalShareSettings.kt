package ai.droidcommand.localapi

/**
 * Owner switch for sharing the loaded on-phone GGUF with other apps on this phone through a loopback
 * OpenAI-compatible HTTP server. Every flag defaults off. This is not remote control
 * (`externalControlEnabled` stays on its own store and is not read here).
 *
 * [port] `0` means "pick a random high port when the server starts". Any other value must be
 * 1024–65535. Tokens never live on this object.
 */
data class LocalShareSettings(
    val enabled: Boolean = false,
    val port: Int = 0,
) {
    companion object {
        val DISABLED = LocalShareSettings()
    }
}
