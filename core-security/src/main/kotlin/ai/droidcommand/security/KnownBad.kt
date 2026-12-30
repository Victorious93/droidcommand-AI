package ai.droidcommand.security

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.net.InetAddress
import java.net.URI

/** One installed app's result against MalwareBazaar's list of known malware fingerprints. */
sealed interface BazaarMatch {
    data class Known(val family: String?) : BazaarMatch

    data object NotListed : BazaarMatch

    data class Problem(val reason: String) : BazaarMatch
}

/**
 * Known-bad app checks (MalwareBazaar, by abuse.ch) and the AdGuard Home blocked view, for the Phone security page.
 * Pure and device-free so it is tested on the JVM. A match means the exact app file is on a public malware list; no
 * match only means it isn't listed, not that it's safe.
 */
object KnownBad {
    private val json = Json { ignoreUnknownKeys = true }

    /** Reads MalwareBazaar's answer to `query=get_info`. [status] is the HTTP status code; -1 means no answer. */
    fun readBazaar(status: Int, body: String): BazaarMatch {
        if (status == -1) return BazaarMatch.Problem("Couldn't reach MalwareBazaar.")
        if (status == 401 || status == 403) return BazaarMatch.Problem("MalwareBazaar didn't accept your abuse.ch key.")
        if (status == 429) return BazaarMatch.Problem("MalwareBazaar's limit was reached. Try again later.")
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return BazaarMatch.Problem("MalwareBazaar answered with an error ($status).")
        return when (val q = root["query_status"]?.jsonPrimitive?.content) {
            "ok" -> {
                val first = runCatching { root["data"]?.jsonArray?.firstOrNull()?.jsonObject }.getOrNull()
                BazaarMatch.Known(first?.get("signature")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() && it != "null" }?.take(60))
            }
            "hash_not_found", "no_results" -> BazaarMatch.NotListed
            else -> if (q != null && "auth" in q.lowercase()) {
                BazaarMatch.Problem("MalwareBazaar didn't accept your abuse.ch key.")
            } else {
                BazaarMatch.Problem("MalwareBazaar answered with an error (${q ?: status}).")
            }
        }
    }

    /** One finding for the whole check. [results] maps an app's label to its match; [unread] counts apps not hashed. */
    fun review(results: Map<String, BazaarMatch>, unread: Int): List<PhoneSecurityFinding> {
        val known = results.filterValues { it is BazaarMatch.Known }
        val problems = results.values.filterIsInstance<BazaarMatch.Problem>()
        val checked = results.size - problems.size
        val out = mutableListOf<PhoneSecurityFinding>()
        if (known.isNotEmpty()) {
            val names = known.entries.sortedBy { it.key.lowercase() }.joinToString(", ") { (app, m) ->
                val family = (m as BazaarMatch.Known).family
                if (family == null) app else "$app ($family)"
            }
            out += PhoneSecurityFinding("bad_known", "Known malware (${known.size})", CheckResult.RISK, "These exact app files are on MalwareBazaar's malware list: $names. Uninstall them.")
        } else if (checked > 0) {
            out += PhoneSecurityFinding("bad_known", "Known malware", CheckResult.GOOD, "None of the $checked apps checked is on MalwareBazaar's list. That isn't proof they're safe.")
        }
        if (problems.isNotEmpty()) {
            out += PhoneSecurityFinding("bad_problem", "Not checked (${problems.size})", CheckResult.UNKNOWN, problems.first().reason)
        }
        if (unread > 0) {
            out += PhoneSecurityFinding("bad_unread", "Couldn't read ($unread)", CheckResult.UNKNOWN, "Android didn't let this app read $unread app files, so they weren't checked.")
        }
        return out
    }

    /**
     * The AdGuard Home address the owner typed, as `scheme://host[:port]` with no trailing slash, or the reason it was
     * refused. https is always allowed. Plain http is allowed only for a number on the owner's own network or VPN, or a
     * name, which [cleartextAllowed] checks right before each request.
     */
    fun adGuardBase(input: String): Result<String> {
        val t = input.trim().trimEnd('/')
        if (t.isEmpty()) return Result.failure(IllegalArgumentException("Enter your AdGuard Home address, for example 192.168.1.2:3000."))
        val uri = runCatching { URI(if ("://" in t) t else "http://$t") }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("That doesn't look like an address."))
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.trim('[', ']')?.lowercase()
        when {
            scheme != "http" && scheme != "https" -> return Result.failure(IllegalArgumentException("Only http:// and https:// addresses work here."))
            host.isNullOrEmpty() -> return Result.failure(IllegalArgumentException("The address is missing the Pi's name or number."))
            uri.rawUserInfo != null -> return Result.failure(IllegalArgumentException("Leave the user name and password out of the address."))
            uri.rawQuery != null || uri.rawFragment != null -> return Result.failure(IllegalArgumentException("Leave out everything after ? or #."))
            host == "169.254.169.254" || host.startsWith("metadata") -> return Result.failure(IllegalArgumentException("That address belongs to cloud machines."))
        }
        val literal = literal(host)
        if (scheme == "http" && literal != null && !isPrivate(literal)) {
            return Result.failure(IllegalArgumentException("Plain http:// is only allowed for an address on your own network or VPN. Use https:// for a public address."))
        }
        val hostPart = if (':' in host) "[$host]" else host
        val port = if (uri.port == -1) "" else ":${uri.port}"
        val path = uri.rawPath.orEmpty().trimEnd('/')
        return Result.success("$scheme://$hostPart$port$path")
    }

    /** True when a request to [base] may go out: https, or http whose host is (or resolves only to) a private address. */
    fun cleartextAllowed(base: String, resolve: (String) -> List<InetAddress>): Boolean {
        val uri = runCatching { URI(base) }.getOrNull() ?: return false
        if (uri.scheme == "https") return true
        val host = uri.host?.trim('[', ']') ?: return false
        literal(host)?.let { return isPrivate(it) }
        val addresses = runCatching { resolve(host) }.getOrNull() ?: return false
        return addresses.isNotEmpty() && addresses.all(::isPrivate)
    }

    /** Turns AdGuard Home's `/control/status` and `/control/stats` replies into findings. Null replies mean the call failed. */
    fun adGuardReview(statusBody: String?, statsBody: String?, httpProblem: String?): List<PhoneSecurityFinding> {
        if (httpProblem != null) return listOf(PhoneSecurityFinding("adguard", "AdGuard Home", CheckResult.UNKNOWN, httpProblem))
        val status = parse(statusBody)
        val stats = parse(statsBody)
            ?: return listOf(PhoneSecurityFinding("adguard", "AdGuard Home", CheckResult.UNKNOWN, "AdGuard Home's answer couldn't be read."))
        val out = mutableListOf<PhoneSecurityFinding>()
        if (status?.get("protection_enabled")?.jsonPrimitive?.booleanOrNull == false) {
            out += PhoneSecurityFinding("adguard_off", "Protection is off", CheckResult.ATTENTION, "AdGuard Home is running but isn't blocking anything right now.")
        }
        val total = stats.long("num_dns_queries")
        val blocked = stats.long("num_blocked_filtering")
        val pct = if (total > 0) " (${blocked * 100 / total}%)" else ""
        out += PhoneSecurityFinding("adguard_blocked", "Blocked lookups", CheckResult.INFO, "AdGuard Home blocked $blocked of $total lookups$pct in its stats period.")
        val top = topList(stats["top_blocked_domains"])
        if (top.isNotEmpty()) {
            out += PhoneSecurityFinding("adguard_top", "Most blocked", CheckResult.INFO, top.take(TOP).joinToString(", ") { (d, n) -> "$d ($n)" } + ".")
        }
        return out
    }

    private fun topList(element: JsonElement?): List<Pair<String, Long>> = runCatching {
        (element as JsonArray).flatMap { item -> item.jsonObject.entries.map { it.key.take(80) to (it.value.jsonPrimitive.longOrNull ?: 0L) } }
            .sortedByDescending { it.second }
    }.getOrDefault(emptyList())

    private const val TOP = 8

    private fun parse(body: String?): JsonObject? = body?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }

    private fun JsonObject.long(key: String): Long = runCatching { this[key]?.jsonPrimitive?.longOrNull ?: 0L }.getOrDefault(0L)

    private val IPV4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

    private fun literal(host: String): InetAddress? =
        if (!IPV4.matches(host) && ':' !in host) null else runCatching { InetAddress.getByName(host) }.getOrNull()

    private fun isPrivate(a: InetAddress): Boolean {
        val b = a.address
        if (a.hostAddress == "169.254.169.254") return false
        if (a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress) return true
        val first = b[0].toInt() and 0xff
        if (b.size == 4) return first == 100 && (b[1].toInt() and 0xc0) == 0x40
        return (first and 0xfe) == 0xfc
    }
}
