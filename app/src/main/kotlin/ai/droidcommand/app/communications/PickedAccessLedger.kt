package ai.droidcommand.app.communications

import ai.droidcommand.communications.ContentRefs
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.edit

/**
 * Victorious Framework: remembers exactly which Android read grants the share dialog took, so that stopping a share releases
 * those and ONLY those. Other features of this app (chat attachments, model import, first-run, the brain) also hold persisted
 * grants of their own and must never be released from here.
 *
 * Limit: Android keeps one persisted grant per URI. If the owner picked the very same folder or file for another feature as well,
 * releasing it here releases it for that feature too; the ledger cannot tell. Unverified on a device. COMPILES; NEVER RUN.
 */
class PickedAccessLedger(context: Context) {
    private val resolver = context.applicationContext.contentResolver
    private val prefs = context.applicationContext.getSharedPreferences("picked_access", Context.MODE_PRIVATE)

    /** All picks must have persisted read access. Return only newly acquired references for rollback. */
    fun keepAll(uris: List<Uri>): Result<Set<String>> = synchronized(lock) {
        val acquired = linkedSetOf<String>()
        try {
            for (uri in uris) {
                val ref = requireNotNull(ContentRefs.canonical(uri.toString()))
                if (hasRead(ref)) continue
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                acquired.add(ref)
                prefs.edit { putStringSet(KEY, taken() + ref) }
                check(hasRead(ref)) { "The provider did not persist read access." }
            }
            Result.success(acquired.toSet())
        } catch (e: Exception) {
            release(acquired)
            Result.failure(e)
        }
    }

    private fun hasRead(ref: String): Boolean =
        resolver.persistedUriPermissions.any { it.isReadPermission && ContentRefs.canonical(it.uri.toString()) == ref }

    /** Releases the recorded grants among [refs] (canonical references no active share covers). Anything not recorded is left alone. */
    fun release(refs: Set<String>) = synchronized(lock) {
        val mine = taken().intersect(refs)
        if (mine.isEmpty()) return@synchronized
        runCatching {
            resolver.persistedUriPermissions.forEach { p ->
                if (ContentRefs.canonical(p.uri.toString()) in mine) {
                    runCatching { resolver.releasePersistableUriPermission(p.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                }
            }
        }
        val remaining = mine.filter { runCatching { hasRead(it) }.getOrDefault(true) }.toSet()
        prefs.edit { putStringSet(KEY, (taken() - mine) + remaining) }
    }

    // A fresh copy every time: a set returned by SharedPreferences must never be modified or stored back as-is.
    private fun taken(): Set<String> = prefs.getStringSet(KEY, emptySet()).orEmpty().toSet()

    private companion object {
        const val KEY = "taken"
        val lock = Any()
    }
}
