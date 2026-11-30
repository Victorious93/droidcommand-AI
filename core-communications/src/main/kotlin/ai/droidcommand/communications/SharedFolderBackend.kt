package ai.droidcommand.communications

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** A bounded metadata-only view of owner-picked folders. No file bytes, recursive search or raw paths. */
class SharedFolderBackend(
    private val inner: CommsBackend,
    private val handoff: ArchiveChannel,
    private val shares: FileShareEngine,
    private val gateway: MediaGateway,
) : CommsBackend by inner {
    override fun availability(capability: String): String? =
        if (capability == CAPABILITY) inner.availability("communications.send_mms") else inner.availability(capability)

    override fun call(capability: String, args: Map<String, String>, ctx: BackendContext): BackendResult {
        if (capability != CAPABILITY) return inner.call(capability, args, ctx)
        if (ctx.autonomy != "approved") return BackendResult.Refused("approval_required", "Owner approval is required to list shared files.")
        val conversation = args["conversation"]?.takeIf { UID.matches(it) }
            ?: return BackendResult.Refused("invalid_conversation", "Choose a shared conversation.")
        val limit = args["limit"]?.toIntOrNull()?.takeIf { it in 1..MAX_ENTRIES }
            ?: if ("limit" in args) return BackendResult.Refused("invalid_limit", "Choose a limit from 1 to $MAX_ENTRIES.") else MAX_ENTRIES
        val target = (handoff.call("message.draft.media_target", buildJsonObject { put("conversation", conversation) }) as? ArchiveAnswer.Ok)?.result
            ?: return BackendResult.Refused("recipient_unavailable", "VictorSMS could not verify the shared conversation.")
        val recipient = (target["recipient"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            ?.takeIf { it.isNotBlank() && it.length <= 64 && it.none(Char::isISOControl) }
        if (recipient == null || (target["conversation"] as? JsonPrimitive)?.contentOrNull != conversation) {
            return BackendResult.Refused("recipient_unavailable", "VictorSMS did not verify this conversation.")
        }
        val subject = ShareSubject(conversation, ctx.botId, recipient)

        fun allowed(ref: String): Boolean {
            val decision = shares.decide(ShareRequest(subject, FileOp.BROWSE, ref, recipient))
            val id = when (decision) {
                is ShareDecision.Allow -> decision.grantId
                is ShareDecision.NeedsApproval -> decision.grantId
                is ShareDecision.Deny -> return false
            }
            val grant = shares.grants().firstOrNull { it.id == id && !it.revoked } ?: return false
            return grant.allowedRecipients?.contains(recipient) ?: true
        }

        fun supportedTree(ref: String): Boolean {
            val parsed = ContentRefs.parse(ref) ?: return false
            return parsed.authority == TREE_AUTHORITY && parsed.treeId != null && parsed.docId == null && !ContentRefs.isRoot(parsed)
        }

        // Filter grants by subject BEFORE looking at scopes. Every returned ref is also checked by the share engine.
        fun scopes() = shares.grants()
            .filter {
                !it.revoked && it.subject.conversation == conversation &&
                    (it.subject.botId == null || it.subject.botId == ctx.botId) &&
                    (it.subject.contact == null || it.subject.contact == recipient) &&
                    it.subject.account == null && FileOp.BROWSE in it.ops &&
                    (it.allowedRecipients?.contains(recipient) ?: true)
            }
            .flatMap { it.scopes.filterIsInstance<ShareScope.Tree>() }
            .filter { supportedTree(it.uri) }
        val roots = scopes().map { it.uri }
            .distinct()
            .sorted()
        val folder = args["folder_ref"]
        if (folder == null) {
            val visible = roots.asSequence().filter(::allowed).take(limit + 1).toList()
            val entries = visible.take(limit).map { ref ->
                buildJsonObject {
                    put("ref", ref)
                    put("directory", true)
                }
            }
            val result = buildJsonObject {
                put("conversation", conversation)
                put("entries", JsonArray(entries))
                put("truncated", visible.size > limit)
            }
            return BackendResult.Ok(result.toString())
        }
        val current = ContentRefs.parse(folder)
            ?: return BackendResult.Refused("folder_not_shared", "Use a shared Android storage folder.")
        val tree = ContentRefs.treeOf(current.canonical)
            ?: return BackendResult.Refused("folder_not_shared", "Use a folder in an original owner-picked tree.")
        val ref = current.canonical
        fun folderAllowed(): Boolean {
            if (!supportedTree(tree.canonical) || !ContentRefs.within(current, tree, subfolders = true)) return false
            if (current.docId == tree.treeId) return false // use the bare tree for its root
            return scopes().any { it.uri == tree.canonical && (current.docId == null || it.subfolders) } && allowed(ref)
        }
        if (!folderAllowed()) {
            return BackendResult.Refused("folder_not_shared", "Nested browsing requires an active share that includes subfolders.")
        }
        val listing = gateway.listChildren(ref, limit)
            ?: return BackendResult.Refused("folder_unavailable", "The shared folder could not be listed.")
        if (listing.entries.size > limit) return BackendResult.Failed("Folder provider exceeded its result limit.")
        val entries = listing.entries.mapNotNull { entry ->
            val child = ContentRefs.parse(entry.ref) ?: return@mapNotNull null
            if (!ContentRefs.directChild(child, current)) return@mapNotNull null
            if (!allowed(child.canonical)) return@mapNotNull null
            buildJsonObject {
                put("ref", child.canonical)
                put("name", entry.name.filterNot(Char::isISOControl).take(100))
                put("directory", entry.directory)
                entry.mime?.take(100)?.let { put("mime", it) }
                entry.size?.takeIf { it >= 0 }?.let { put("size", it) }
            }
        }.distinctBy { it["ref"] }
        if (!folderAllowed()) return BackendResult.Refused("file_not_shared", "Folder access changed during listing.")
        val result = buildJsonObject {
            put("conversation", conversation)
            put("folder_ref", ref)
            put("entries", JsonArray(entries))
            put("truncated", listing.truncated || entries.size != listing.entries.size)
        }
        return BackendResult.Ok(result.toString())
    }

    private companion object {
        const val CAPABILITY = "communications.list_shared_files"
        const val TREE_AUTHORITY = "com.android.externalstorage.documents"
        const val MAX_ENTRIES = 20
        val UID = Regex("[a-f0-9]{32}")
    }
}
