package ai.droidcommand.app.phonesecurity

import ai.droidcommand.security.CheckThis
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.OpenableColumns
import android.system.Os
import android.system.OsConstants
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** One thing shared to "Check this": a link from text, or one file the sender granted read access to. */
sealed interface SharedForCheck {
    data class Link(val link: String) : SharedForCheck

    data class File(val uri: Uri, val mime: String?) : SharedForCheck

    data object Nothing : SharedForCheck

    companion object {
        private const val MAX_TEXT = 4_000

        @Suppress("DEPRECATION")
        fun from(intent: Intent): SharedForCheck = try {
            if (intent.action != Intent.ACTION_SEND) return Nothing
            val stream = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            if (stream != null) return file(intent, stream)
            val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.take(MAX_TEXT) ?: return Nothing
            CheckThis.firstLink(text)?.let { Link(it) } ?: Nothing
        } catch (_: RuntimeException) {
            Nothing
        }

        private fun file(intent: Intent, uri: Uri): SharedForCheck {
            val forbidden = Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            if (intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0 || intent.flags and forbidden != 0) return Nothing
            val authority = uri.encodedAuthority ?: return Nothing
            // Content from another app's provider only: no file paths, no user-qualified or cross-profile authorities.
            if (uri.scheme != "content" || !authority.matches(Regex("[A-Za-z0-9_.-]+")) || uri.fragment != null) return Nothing
            return File(uri, intent.type)
        }
    }
}

/** Reads a shared file once, up to [CheckThis.MAX_FILE_BYTES]. Refuses pipes and sockets so a share can't stream. */
object SharedFileReader {
    sealed interface Result {
        class Read(val name: String?, val bytes: ByteArray) : Result

        data object TooLarge : Result

        data object Unreadable : Result
    }

    fun read(context: Context, file: SharedForCheck.File): Result = try {
        if (!granted(context, file.uri)) {
            Result.Unreadable
        } else {
            val name = runCatching {
                context.contentResolver.query(file.uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0)?.take(200) else null
                }
            }.getOrNull()
            context.contentResolver.openAssetFileDescriptor(file.uri, "r")?.use { asset ->
                if (!OsConstants.S_ISREG(Os.fstat(asset.fileDescriptor).st_mode)) return Result.Unreadable
                asset.createInputStream().use { input ->
                    val bytes = readUpTo(input, CheckThis.MAX_FILE_BYTES)
                    if (bytes == null) Result.TooLarge else Result.Read(name, bytes)
                }
            } ?: Result.Unreadable
        }
    } catch (_: Exception) {
        Result.Unreadable
    }

    /** Null when the stream holds more than [limit] bytes. (readNBytes needs API 33; this app supports 28.) */
    private fun readUpTo(input: InputStream, limit: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            out.write(buffer, 0, n)
            if (out.size() > limit) return null
        }
    }

    private fun granted(context: Context, uri: Uri): Boolean =
        context.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED
}
