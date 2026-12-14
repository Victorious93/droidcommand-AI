package ai.droidcommand.llm.local

import java.net.URI

/**
 * Where Model-shelf traffic may go. Search and file lists stay on huggingface.co.
 * Downloads start there and may follow HTTPS redirects only onto Hugging Face CDN hosts.
 * Anything else is refused. HTTPS only; credentials in the URL are refused.
 */
object HuggingFaceHostPolicy {
    const val API_HOST = "huggingface.co"

    fun isAllowedApiUrl(url: String): Boolean = allowed(url, apiOnly = true)

    fun isAllowedDownloadUrl(url: String): Boolean = allowed(url, apiOnly = false)

    fun isAllowedApiHost(host: String?): Boolean {
        val h = host?.lowercase()?.trim('.') ?: return false
        return h == API_HOST
    }

    fun isAllowedDownloadHost(host: String?): Boolean {
        val h = host?.lowercase()?.trim('.') ?: return false
        if (h == API_HOST || h.endsWith(".$API_HOST")) return true
        // CDN hops used by Hub file URLs (cdn.hf.co, us.aws.cdn.hf.co, cas-bridge.xethub.hf.co, …).
        if (h == "hf.co" || h.endsWith(".hf.co")) return true
        return false
    }

    private fun allowed(url: String, apiOnly: Boolean): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.userInfo != null) return false
        return if (apiOnly) isAllowedApiHost(uri.host) else isAllowedDownloadHost(uri.host)
    }
}
