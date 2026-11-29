// Victorious Framework: turns what the owner types on the "Share files" form into a validated ShareGrant. Pure JVM so it can be tested.
package ai.droidcommand.communications

enum class ShareKind {
    FILE,
    FOLDER,
    FOLDER_WITH_SUBFOLDERS,

    /** One or more folders chosen with Android's folder picker; [ShareForm.path] holds tree references, one per line. */
    TREE,
    TREE_WITH_SUBFOLDERS,

    /** One or more files chosen with Android's file picker; [ShareForm.path] holds their content:// references, one per line. */
    PICKED,
}

data class ShareForm(
    val conversation: String,
    val botId: String = "",
    val kind: ShareKind = ShareKind.FOLDER,
    val path: String = "",
    val ops: Set<FileOp> = emptySet(),
    /** Null means no expiry (permanent until revoked). */
    val ttlHours: Long? = 24,
    /** Comma, space or newline separated. Blank means: only the conversation's own contact. */
    val recipients: String = "",
    val requireApproval: Boolean = true,
    /** Owner-facing verified recipient snapshot, not inferred from a later send request. */
    val verifiedRecipient: String? = null,
)

object ShareForms {
    const val MAX_TTL_HOURS = 24L * 365
    const val MAX_RECIPIENTS = 20
    const val MAX_PICKED = 200
    const val MAX_FOLDERS = 32

    /**
     * Read-only is derived, never typed: a grant is read-only exactly when none of its operations changes storage, so the form
     * cannot produce a "read-only" grant that can write. Unsafe paths and empty choices are refused with a plain reason.
     */
    fun build(form: ShareForm, now: Long, newId: () -> String): Result<ShareGrant> {
        if (form.conversation.isBlank()) return fail("Choose the conversation this is for.")
        if (form.ops.isEmpty()) return fail("Choose at least one thing the bot may do.")
        val picked = form.kind == ShareKind.TREE || form.kind == ShareKind.TREE_WITH_SUBFOLDERS || form.kind == ShareKind.PICKED
        // The system pickers give this app READ access only, so a picked scope must not promise a write it cannot perform.
        if (picked && form.ops.any { it in WRITING_OPS }) return fail("Folders and files chosen with the Android picker are read-only. Remove upload, save and modify.")
        val paths = if (picked) {
            emptyList()
        } else {
            form.path.lines().map { it.trim() }.filter { it.isNotEmpty() }
                .map { SharePaths.normalize(it) ?: return fail("Enter full paths starting with /, with no “..”.") }.distinct()
        }
        if (!picked && paths.isEmpty()) return fail("Choose at least one path.")
        if (paths.size > MAX_FOLDERS) return fail("At most $MAX_FOLDERS folders at once.")
        if ("/" in paths) return fail("Sharing the whole storage root is not allowed. Pick a folder.")
        if (form.kind == ShareKind.FILE && paths.size != 1) return fail("Choose exactly one file.")
        val ttl = form.ttlHours
        if (ttl != null && (ttl < 1 || ttl > MAX_TTL_HOURS)) return fail("Expiry must be between 1 hour and one year, or none.")
        val verified = form.verifiedRecipient
        if (verified != null && (verified.isBlank() || verified.length > 64 || verified.any(Char::isISOControl))) return fail("The verified recipient is invalid.")
        val recipients = form.recipients.split(',', ' ', '\n', '\t').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        if (recipients.size > MAX_RECIPIENTS) return fail("At most $MAX_RECIPIENTS recipients.")
        if (recipients.any { it.length > 40 }) return fail("A recipient is too long.")
        if (FileOp.SEND in form.ops && verified != null && recipients.isNotEmpty() && verified !in recipients) return fail("The verified contact is not in the allowed recipients.")
        val scopes: List<ShareScope> = when (form.kind) {
            ShareKind.FILE -> listOf(ShareScope.File(paths.single()))
            ShareKind.FOLDER, ShareKind.FOLDER_WITH_SUBFOLDERS -> paths.map { ShareScope.Folder(it, subfolders = form.kind == ShareKind.FOLDER_WITH_SUBFOLDERS) }
            ShareKind.TREE, ShareKind.TREE_WITH_SUBFOLDERS -> {
                val trees = form.path.lines().map { it.trim() }.filter { it.isNotEmpty() }.map {
                    val tree = ContentRefs.treeOf(it) ?: return fail("One entry is not a folder the Android folder picker returned.")
                    if (ContentRefs.isRoot(tree)) return fail("Sharing a whole storage root is not allowed. Pick a folder inside it.")
                    ShareScope.Tree(tree.canonical, subfolders = form.kind == ShareKind.TREE_WITH_SUBFOLDERS)
                }.distinct()
                if (trees.isEmpty()) return fail("Pick at least one folder.")
                if (trees.size > MAX_FOLDERS) return fail("At most $MAX_FOLDERS folders at once.")
                trees
            }
            ShareKind.PICKED -> {
                val refs = form.path.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { ContentRefs.canonical(it) ?: return fail("One of the picked files is not an allowed content reference.") }.toSet()
                if (refs.isEmpty()) return fail("Pick at least one file.")
                if (refs.size > MAX_PICKED) return fail("At most $MAX_PICKED files at once.")
                listOf(if (refs.size == 1) ShareScope.Item(refs.single()) else ShareScope.Collection("picked-" + now, refs))
            }
        }
        val grant = ShareGrant(
            id = newId(),
            subject = ShareSubject(form.conversation.trim(), form.botId.trim().ifEmpty { null }),
            scopes = scopes,
            ops = form.ops,
            readOnly = form.ops.none { it in WRITING_OPS },
            requireApproval = form.requireApproval,
            expiresAtMs = ttl?.let { now + it * 3_600_000L },
            allowedRecipients = if (FileOp.SEND in form.ops && verified != null) setOf(verified) else recipients.takeIf { it.isNotEmpty() },
            createdAtMs = now,
        )
        return Result.success(grant)
    }

    private fun fail(m: String) = Result.failure<ShareGrant>(IllegalArgumentException(m))
}
