package ai.droidcommand.app.ui.communications

import ai.droidcommand.app.communications.CommsStores
import ai.droidcommand.communications.OwnerDraftReservations
import ai.droidcommand.communications.OwnerMediaReview
import ai.droidcommand.communications.VictorFilesMediaCheck
import ai.droidcommand.fleet.messenger.ExternalNodeCatalog
import ai.droidcommand.fleet.messenger.FleetMessengerController
import ai.droidcommand.fleet.messenger.LiveCallResult
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import javax.inject.Inject

@HiltViewModel
class VictorFilesBrowserViewModel @Inject constructor(
    private val controller: FleetMessengerController,
    private val stores: CommsStores,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    val stopped: Boolean get() = stores.kill.engaged

    private fun target(conversation: String): CheckedMmsTarget? {
        if (stopped || !Regex("[a-f0-9]{32}").matches(conversation)) return null
        val response = controller.callApprovalGated(
            ExternalNodeCatalog.VICTOR_SMS.id, ExternalNodeCatalog.VICTOR_SMS_MEDIA_TARGET,
            buildJsonObject { put("conversation", conversation) },
        )
        if (stopped || response !is LiveCallResult.Success) return null
        return checkedMmsTarget(conversation, response.payload)
    }

    internal suspend fun checkFile(
        page: FolderPage,
        choice: Pair<String, String>,
        mms: Boolean,
        review: OwnerMediaReview? = null,
    ): Pair<String, OwnerMediaReview?>? =
        withContext(Dispatchers.IO) {
            val grant = page.grant ?: return@withContext null
            if (stopped || !page.selection) return@withContext null
            val before = if (mms) target(page.conversation) ?: return@withContext null else null
            if (stopped) return@withContext null
            val args = buildJsonObject {
                put("botId", page.bot)
                put("conversationId", page.conversation)
                put("grantId", grant)
                put("attachmentHandle", choice.first)
            }
            val result = controller.callOwnerGrantedRead(
                ExternalNodeCatalog.FILE_MANAGER.id, ExternalNodeCatalog.FILE_MANAGER_REVIEW, args,
            )
            if (stopped || result !is LiveCallResult.Success) return@withContext null
            val file = VictorFilesMediaCheck.inspect(result.payload, choice.first, choice.second) ?: return@withContext null
            if (stopped) return@withContext null
            val info = "${file.mime} · ${file.size} bytes"
            if (before == null) return@withContext "$info · Passed local media checks" to null
            if (file.size > before.limit || target(page.conversation) != before || stopped) return@withContext null
            val scope = OwnerMediaReview.Scope(page.bot, page.conversation, grant, choice.first, choice.second, before.recipient, before.limit)
            val reservations = OwnerDraftReservations(context.noBackupFilesDir.resolve("owner-media-attempts"))
            if (review == null) {
                val ticket = OwnerMediaReview.bind(scope, result.payload, android.os.SystemClock::elapsedRealtime) ?: return@withContext null
                if (reservations.pending(ticket)) {
                    val prior = reservations.reserve(ticket, statusOnly = true)
                        ?: return@withContext "Prior draft record unavailable. Check VictorSMS. No draft created." to null
                    currentCoroutineContext().ensureActive()
                    if (stopped || !ticket.isCurrent()) return@withContext null
                    val priorReceipt = controller.callApprovalGated(
                        ExternalNodeCatalog.VICTOR_SMS.id, ExternalNodeCatalog.VICTOR_SMS_DRAFT_STATUS,
                        buildJsonObject { put("draftId", prior.id) },
                    )
                    return@withContext draftFeedback(priorReceipt, prior, reservations, ticket) to null
                }
                return@withContext "$info · VictorSMS recipient ${before.recipient} · Check valid for 60 seconds" to ticket
            }
            val params = review.consume(scope, result.payload) ?: return@withContext null
            currentCoroutineContext().ensureActive()
            if (stopped) return@withContext null
            val attempt = reservations.reserve(review)
                ?: return@withContext "Cannot verify prior drafts. No new draft created." to null
            if (!currentCoroutineContext().isActive || stopped || !review.isCurrent()) {
                if (attempt.create) reservations.release(review, attempt.id)
                return@withContext null
            }
            val receipt = if (attempt.create) {
                controller.callApprovalGated(
                    ExternalNodeCatalog.VICTOR_SMS.id, ExternalNodeCatalog.VICTOR_SMS_DRAFT_FROM_ARCHIVE, params,
                )
            } else {
                controller.callApprovalGated(
                    ExternalNodeCatalog.VICTOR_SMS.id, ExternalNodeCatalog.VICTOR_SMS_DRAFT_STATUS,
                    buildJsonObject { put("draftId", attempt.id) },
                )
            }
            draftFeedback(receipt, attempt, reservations, review) to null
        }

    private fun draftFeedback(
        receipt: LiveCallResult,
        attempt: OwnerDraftReservations.Attempt,
        reservations: OwnerDraftReservations,
        review: OwnerMediaReview,
    ): String {
        val data = (receipt as? LiveCallResult.Success)?.payload
        val state = (data?.get("state") as? JsonPrimitive)?.takeIf { it.isString }?.content
        return when {
            data?.get("draftId") != JsonPrimitive(attempt.id) -> "Status uncertain. Check VictorSMS. Repeat attempts only check status."
            state == "received" -> "Draft already in VictorSMS. Review it there before sending."
            state in setOf("submitted", "declined", "failed") -> {
                reservations.release(review, attempt.id)
                "VictorSMS reports $state. Check its inbox before starting another draft."
            }
            else -> "Draft status uncertain. Check VictorSMS before trying again."
        }
    }


    internal suspend fun read(page: FolderPage): JsonObject? = withContext(Dispatchers.IO) {
        if (stopped) return@withContext null
        val operation = if (page.grant == null) {
            ExternalNodeCatalog.FILE_MANAGER_GRANT_DISCOVERY
        } else {
            ExternalNodeCatalog.FILE_MANAGER_FOLDER_LIST
        }
        val args = buildJsonObject {
            put("botId", page.bot)
            put("conversationId", page.conversation)
            page.grant?.let { put("grantId", it) }
            if (page.selection && page.grant != null) put("selectAttachments", true)
            page.trail.lastOrNull()?.let { put("folderHandle", it.first) }
        }
        val result = controller.callOwnerGrantedRead(ExternalNodeCatalog.FILE_MANAGER.id, operation, args)
        (result as? LiveCallResult.Success)?.payload?.takeUnless { stopped }
    }
}

internal data class CheckedMmsTarget(val recipient: String, val limit: Int)

internal fun checkedMmsTarget(conversation: String, payload: JsonObject): CheckedMmsTarget? {
    if (payload["conversation"] != JsonPrimitive(conversation)) return null
    val recipient = (payload["recipient"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    if (recipient.isBlank() || recipient.length > 64) return null
    if (recipient.any { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }) return null
    val limit = (payload["max_inline_bytes"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: return null
    if (limit <= 0) return null
    return CheckedMmsTarget(recipient, limit)
}

internal data class FolderPage(
    val bot: String,
    val conversation: String,
    val grant: String? = null,
    val selection: Boolean = false,
    val trail: List<Pair<String, String>> = emptyList(),
) {
    fun parent(): FolderPage? = when {
        trail.isNotEmpty() -> copy(trail = trail.dropLast(1))
        grant != null -> copy(grant = null, selection = false)
        else -> null
    }
}

// Keep names and opaque handles only in the open dialog. Every navigation rechecks the peer.
@Composable
internal fun VictorFilesBrowser(onClose: () -> Unit, vm: VictorFilesBrowserViewModel = hiltViewModel()) {
    var bot by remember { mutableStateOf("") }
    var conversation by remember { mutableStateOf("") }
    var page by remember { mutableStateOf<FolderPage?>(null) }
    var refresh by remember { mutableStateOf(0) }
    LaunchedEffect(vm) {
        while (!vm.stopped) delay(500)
        onClose()
    }
    val current = page
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(current?.trail?.lastOrNull()?.second ?: "VictorFiles", maxLines = 2) },
        confirmButton = {
            if (current == null) {
                TextButton(
                    enabled = listOf(bot, conversation).all { id ->
                        id.isNotBlank() && id.none { it.isWhitespace() || it.isISOControl() }
                    },
                    onClick = { page = FolderPage(bot, conversation) },
                ) { Text("Find folders") }
            } else {
                TextButton(onClick = { page = current.parent() }) { Text("Back") }
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } },
        text = {
            key(current, refresh) {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (current == null) {
                        Text("Enter the IDs used when sharing in VictorFiles. You can select a file for local review if allowed. Nothing is sent.")
                        OutlinedTextField(bot, { if (it.length <= 128) bot = it }, label = { Text("Bot ID") }, singleLine = true)
                        OutlinedTextField(conversation, { if (it.length <= 128) conversation = it }, label = { Text("Conversation ID") }, singleLine = true)
                    } else {
                        var data by remember { mutableStateOf<JsonObject?>(null) }
                        var loading by remember { mutableStateOf(true) }
                        LaunchedEffect(current, refresh) {
                            data = try {
                                vm.read(current)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                null
                            }
                            loading = false
                        }
                        val result = data
                        var picked by remember { mutableStateOf<Pair<String, String>?>(null) }
                        Text("Bot $bot · Conversation $conversation")
                        if (current.grant != null) {
                            TextButton(onClick = { page = current.copy(selection = !current.selection) }) {
                                Text(if (current.selection) "Return to browsing" else "Choose an attachment")
                            }
                            if (current.selection) Text("Requires selection permission in VictorFiles. Your choice clears when you leave or refresh.")
                        }
                        picked?.let { choice ->
                            Text("Selected for review · ${choice.second}")
                            key(choice) {
                                var ticket by remember { mutableStateOf<OwnerMediaReview?>(null) }
                                var creating by remember { mutableStateOf(false) }
                                var mms by remember { mutableStateOf(false) }
                                var checking by remember { mutableStateOf(false) }
                                var feedback by remember { mutableStateOf<String?>(null) }
                                if (checking) {
                                    LaunchedEffect(choice) {
                                        val attempt = if (creating) ticket else null
                                        ticket = null
                                        val summary = try {
                                            vm.checkFile(current, choice, mms, attempt)
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (_: Exception) {
                                            null
                                        }
                                        ticket = summary?.second
                                        feedback = summary?.first ?: if (creating) {
                                            "Draft unconfirmed. Check VictorSMS before checking the file again."
                                        } else if (mms) {
                                            "Could not verify a stable VictorSMS recipient and compatible file."
                                        } else {
                                            "Check access in VictorFiles, reselect the file and verify its type and size."
                                        }
                                        creating = false
                                        checking = false
                                    }
                                }
                                Text("Checks read up to 128 KiB. Creating a draft copies this file to VictorSMS for review.")
                                TextButton(
                                    enabled = !checking,
                                    onClick = {
                                        mms = false
                                        feedback = null
                                        checking = true
                                    },
                                ) { Text(if (checking) "Checking…" else "Check file") }
                                TextButton(
                                    enabled = !checking,
                                    onClick = {
                                        mms = true
                                        feedback = null
                                        checking = true
                                    },
                                ) { Text("Check MMS recipient") }
                                feedback?.let { Text(it) }
                                if (ticket != null && !checking) {
                                    TextButton(onClick = {
                                        creating = true
                                        checking = true
                                    }) { Text("Create MMS draft in VictorSMS") }
                                }
                            }
                            TextButton(onClick = { picked = null }) { Text("Clear selection") }
                        }
                        when {
                            loading -> Text("Checking access…")
                            result == null -> Text("Could not load folders. Check pairing, external control and sharing in VictorFiles.")
                            current.grant == null -> {
                                val ids = result.getValue("grantIds").jsonArray
                                if (ids.isEmpty()) Text("No active shares for these IDs.")
                                ids.forEach { id ->
                                    val grant = id.jsonPrimitive.content
                                    TextButton(onClick = { page = current.copy(grant = grant) }) { Text("Share $grant") }
                                }
                            }
                            else -> {
                                val entries = result.getValue("entries").jsonArray
                                if (result.getValue("limited").jsonPrimitive.content == "true") Text("Only part of this folder is shown.")
                                if (entries.isEmpty()) Text("No visible entries.")
                                entries.forEach { entry ->
                                    val row = entry.jsonObject
                                    val name = row.getValue("displayName").jsonPrimitive.content
                                    val handle = row["folderHandle"]?.jsonPrimitive?.content
                                    val file = row["attachmentHandle"]?.jsonPrimitive?.content
                                    if (file != null) {
                                        TextButton(onClick = { picked = file to name }) {
                                            Text(if (picked?.first == file) "Selected · $name" else "Select · $name")
                                        }
                                    } else if (handle == null) {
                                        Text("File · $name")
                                    } else {
                                        TextButton(onClick = { page = current.copy(trail = current.trail + (handle to name)) }) {
                                            Text("Open folder · $name")
                                        }
                                    }
                                }
                            }
                        }
                        if (!loading) TextButton(onClick = { refresh++ }) { Text("Refresh") }
                    }
                }
            }
        },
    )
}
