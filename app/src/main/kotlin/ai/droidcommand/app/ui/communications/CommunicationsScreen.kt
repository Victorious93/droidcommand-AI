package ai.droidcommand.app.ui.communications

import ai.droidcommand.app.communications.PickedAccessLedger
import ai.droidcommand.communications.CommsPermission
import ai.droidcommand.communications.ContentRefs
import ai.droidcommand.communications.FileOp
import ai.droidcommand.communications.ShareForm
import ai.droidcommand.communications.ShareForms
import ai.droidcommand.communications.ShareKind
import ai.droidcommand.communications.ShareScope
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import kotlinx.coroutines.delay

private val APPS = listOf("com.victorious.bots" to "VictorBots", "com.victorious.sms" to "VictorSMS")

/**
 * Victorious Framework: who may ask droidcommand-AI to read, draft, send or call through VictorSMS. Nothing is allowed by
 * default. A send always asks you each time unless you also allow automatic replies for one bot.
 */
@Composable
fun CommunicationsScreen(vm: CommunicationsViewModel = hiltViewModel(), onReviewVoicePreview: ((String) -> Unit)? = null) {
    val ui by vm.ui.collectAsState()
    val reviewing by vm.reviewing.collectAsState()
    val checking by vm.checking.collectAsState()
    var conversationSearch by remember { mutableStateOf("") }
    var selectedDraftConversation by remember { mutableStateOf<String?>(null) }
    val titles = ui.sharedConversations.toMap()
    val queues = ui.conversationQueues.associateBy { it.conversation }
    val draftGroups = ui.drafts.groupBy { it.conversation }
    val visibleIds = (titles.keys + ui.draftsOn + queues.keys + draftGroups.keys).filter { id ->
        id.contains(conversationSearch, ignoreCase = true) || titles[id].orEmpty().contains(conversationSearch, ignoreCase = true)
    }.sortedBy { titles[it].orEmpty().lowercase() }
    val visibleDrafts = ui.drafts.filter { selectedDraftConversation == null || it.conversation == selectedDraftConversation }
    var adding by remember { mutableStateOf(false) }
    var browsing by remember { mutableStateOf(false) }
    if (browsing && !ui.stopped) VictorFilesBrowser(onClose = { browsing = false })
    LaunchedEffect(ui.stopped) {
        if (ui.stopped) browsing = false
    }
    var sharing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        vm.refresh()
        while (true) {
            vm.refreshQueueStatus()
            delay(1_500)
        }
    }
    LazyColumn(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Text("Communications", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
        item {
            Text(
                "Lets VictorBots and VictorSMS ask this app for AI help and for texts and calls through VictorSMS. Every send waits for you unless you allow automatic replies for one bot.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        ui.message?.let { m -> item { Text(m, color = MaterialTheme.colorScheme.primary) } }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Switch(checked = ui.stopped, onCheckedChange = vm::setStopped)
                Column {
                    Text("Emergency stop", fontWeight = FontWeight.Bold)
                    Text("Blocks every send, call and automatic reply until you turn it off. Reading and pausing still work.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Switch(checked = ui.agentTools, onCheckedChange = vm::setAgentTools)
                Column {
                    Text("Let the assistant use these tools", fontWeight = FontWeight.Bold)
                    Text(
                        "Off by default. When on, Chat, Plan, Pilot and Forge can list, read and search the conversations you shared in VictorSMS, and draft or summarise replies. " +
                            "These tools cannot send, call or change anything. Whatever they read is sent to the model your inference policy picks, which may be a PC or a cloud service.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (ui.agentTools) Text("${ui.agentToolCount} tools offered right now.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            Text(
                "Connection: ${ui.available} of ${ui.total} abilities available" + (ui.firstReason?.let { " ($it)" } ?: ""),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        item { Text("Waiting for you", fontWeight = FontWeight.Bold) }
        if (ui.pending.isEmpty()) item { Text("Nothing is waiting.", style = MaterialTheme.typography.bodySmall) }
        items(ui.pending, key = { it.id }) { a ->
            Column(Modifier.fillMaxWidth()) {
                Text("${APPS.firstOrNull { it.first == a.caller }?.second ?: a.caller} asks to: ${a.summary}")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.approve(a.id) }) { Text("Allow once") }
                    OutlinedButton(onClick = { vm.deny(a.id) }) { Text("Deny") }
                }
            }
        }
        item { Text("Files requested by a conversation", fontWeight = FontWeight.Bold) }
        if (ui.fileRequests.isEmpty()) item { Text("No file requests.", style = MaterialTheme.typography.bodySmall) }
        items(ui.fileRequests, key = { it.id }) { r ->
            Column(Modifier.fillMaxWidth()) {
                Text("Conversation ${r.subject.conversation} wants to ${r.op.name.lowercase().replace('_', ' ')}: ${r.path}")
                if (r.triggeredByIncomingMessage) Text("Prompted by a received message. That message cannot grant access; only you can.", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.approveFileRequest(r.id) }) { Text("Share this file (24 h)") }
                    OutlinedButton(onClick = { vm.denyFileRequest(r.id) }) { Text("Deny") }
                }
            }
        }
        item { Text("Files you shared", fontWeight = FontWeight.Bold) }
        item {
            OutlinedButton(onClick = { browsing = true }, enabled = !ui.stopped) { Text("Browse VictorFiles shares") }
        }
        item {
            Button(onClick = {
                sharing = true
                vm.loadConversations()
            }) { Text("Share files with a conversation…") }
        }
        if (ui.shares.isEmpty()) item { Text("No files are shared with any conversation.", style = MaterialTheme.typography.bodySmall) }
        items(ui.shares, key = { it.id }) { g ->
            Column(Modifier.fillMaxWidth()) {
                val name = ui.sharedConversations.firstOrNull { it.first == g.subject.conversation }?.second
                Text(name?.takeIf { it.isNotBlank() } ?: "Conversation ${g.subject.conversation}", fontWeight = FontWeight.Bold)
                if (!name.isNullOrBlank()) Text("ID: ${g.subject.conversation}", style = MaterialTheme.typography.bodySmall)
                g.subject.botId?.let { Text("Bot: $it", style = MaterialTheme.typography.bodySmall) }
                Text(g.scopes.joinToString { sc -> shareScopeLabel(sc) }, style = MaterialTheme.typography.bodySmall)
                Text(
                    g.ops.joinToString { it.name.lowercase().replace('_', ' ') } + (if (g.readOnly) " · read-only" else "") + (if (g.requireApproval) " · asks each time" else "") +
                        (g.expiresAtMs?.let { " · expires" } ?: " · no expiry"),
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = { vm.revokeShare(g.id) }) { Text("Stop sharing") }
            }
        }
        item { Text("Reply drafts", fontWeight = FontWeight.Bold) }
        item {
            Text(
                "For conversations you switch on, this writes a suggested reply to each NEW message. It never sends anything: you read it and decide. Messages that were already there, and imported history, are never answered. It checks when you press the button, or automatically if you turn that on below.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = vm::loadConversations) { Text("Choose conversations") }
                Button(onClick = vm::checkNow, enabled = ui.draftsOn.isNotEmpty() && !checking && !ui.stopped) { Text(if (checking) "Checking…" else "Check now") }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Switch(checked = ui.autoCheck, onCheckedChange = vm::setAutoCheck)
                Column {
                    Text("Check automatically", fontWeight = FontWeight.Bold)
                    Text("About every 15 minutes or more; Android may delay it to save battery. Only when the battery is not low. Still drafts only.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            Text("Conversation control center", fontWeight = FontWeight.Bold)
            Text(
                "${ui.draftsOn.size} enabled · ${ui.conversationQueues.sumOf { it.queued }} queued · " +
                    "${ui.conversationQueues.count { it.processing }} generating · ${ui.drafts.count { it.state == "pending" }} for review",
                style = MaterialTheme.typography.bodySmall,
            )
            Text("Local draft activity only; this does not confirm live provider connections or delivery.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = conversationSearch,
                onValueChange = { conversationSearch = it },
                label = { Text("Find conversation") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        items(visibleIds, key = { "c" + it }) { id ->
            val q = queues[id]
            val entries = draftGroups[id].orEmpty()
            Column(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Switch(checked = id in ui.draftsOn, enabled = id in titles || id in ui.draftsOn, onCheckedChange = { vm.setDrafts(id, it) })
                    Column {
                        Text(titles[id].orEmpty().ifBlank { id }, fontWeight = FontWeight.Bold)
                        Text(id, style = MaterialTheme.typography.bodySmall)
                        Text(
                            when {
                                ui.stopped -> "Emergency stop"
                                id !in ui.draftsOn -> "Drafting disabled"
                                q?.processing == true -> "Generating draft"
                                q?.paused == true -> "Paused"
                                q != null && q.queued > 0 -> "Queued"
                                else -> "Waiting for new messages"
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Text(
                    "${q?.queued ?: 0} queued · ${entries.count { it.state == "pending" }} for review · ${entries.count { it.state == "failed" }} failed",
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = { selectedDraftConversation = id }) { Text("Show this conversation's drafts") }
            }
        }
        item {
            Text(if (selectedDraftConversation == null) "All retained drafts" else "Drafts: " + (selectedDraftConversation?.let { titles[it] }.orEmpty().ifBlank { selectedDraftConversation.orEmpty() }), fontWeight = FontWeight.Bold)
            if (selectedDraftConversation != null) TextButton(onClick = { selectedDraftConversation = null }) { Text("Show all drafts") }
        }
        if (visibleDrafts.isEmpty()) item { Text("No drafts yet.", style = MaterialTheme.typography.bodySmall) }
        items(visibleDrafts, key = { it.id }) { d ->
            Column(Modifier.fillMaxWidth()) {
                val conversation = ui.sharedConversations.firstOrNull { it.first == d.conversation }?.second
                val title = if (d.state == "failed") "No draft" else "Suggested reply"
                val subtitle = conversation?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                Text(title + subtitle, fontWeight = FontWeight.Bold)
                Text(d.text.ifBlank { "(needs more information)" })
                d.needsInfo?.let { Text("It needs to know: $it", style = MaterialTheme.typography.bodySmall) }
                if (d.state == "pending" && d.text.isNotBlank()) {
                    OutlinedButton(enabled = !ui.stopped && !reviewing, onClick = { vm.reviewDraft(d.id) }) {
                        Text("Review in VictorSMS")
                    }
                    if (onReviewVoicePreview != null) {
                        OutlinedButton(onClick = { onReviewVoicePreview(d.id) }) {
                            Text("Review voice preview")
                        }
                    }
                    Row {
                        TextButton(enabled = !reviewing, onClick = { vm.reviewDraft(d.id, statusOnly = true) }) { Text("Check review status") }
                        TextButton(onClick = { vm.dismissDraft(d.id) }) { Text("Dismiss") }
                    }
                } else {
                    TextButton(onClick = { vm.dismissDraft(d.id) }) { Text("Dismiss") }
                }
            }
        }
        item { Text("File access history", fontWeight = FontWeight.Bold) }
        if (ui.fileHistory.isEmpty()) item { Text("No file access has been tried yet.", style = MaterialTheme.typography.bodySmall) }
        items(ui.fileHistory.size) { i ->
            val h = ui.fileHistory[i]
            Text(
                "${h.outcome.replace('_', ' ')} · ${h.op.name.lowercase().replace('_', ' ')} · conversation ${h.conversation} · ${h.path}" + (if (h.outcome == "deny") " (${h.reason})" else ""),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        item { Text("Apps you allowed", fontWeight = FontWeight.Bold) }
        item { Button(onClick = { adding = true }) { Text("Allow an app…") } }
        if (ui.grants.none { !it.revoked }) item { Text("No app is allowed.", style = MaterialTheme.typography.bodySmall) }
        items(ui.grants.filter { !it.revoked }, key = { it.id }) { g ->
            Column(Modifier.fillMaxWidth()) {
                Text(APPS.firstOrNull { it.first == g.caller }?.second ?: g.caller, fontWeight = FontWeight.Bold)
                Text(g.permissions.joinToString { it.name.lowercase().replace('_', ' ') }, style = MaterialTheme.typography.bodySmall)
                Text(
                    listOfNotNull(g.botId?.let { "bot $it" }, if (g.oneTime) "one use" else null, g.expiresAtMs?.let { "expires" }).joinToString(" · ").ifBlank { "no expiry" },
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = { vm.revoke(g.id) }) { Text("Remove") }
            }
        }
    }
    if (sharing) {
        ShareDialog(
            conversations = ui.sharedConversations,
            onRefresh = vm::loadConversations,
            verifyRecipient = vm::verifiedMediaRecipient,
            onDismiss = { sharing = false },
            onShare = { f ->
                val saved = vm.createShare(f)
                if (saved) sharing = false
                saved
            },
        )
    }
    if (adding) {
        AllowDialog(onDismiss = { adding = false }, onAllow = { app, perms, bot, hours, once ->
            vm.allow(app, perms, bot, hours, once)
            adding = false
        })
    }
}

@Composable
private fun AllowDialog(onDismiss: () -> Unit, onAllow: (String, Set<CommsPermission>, String, Long?, Boolean) -> Unit) {
    var app by remember { mutableStateOf(APPS.first().first) }
    var perms by remember { mutableStateOf(setOf(CommsPermission.READ_MESSAGES, CommsPermission.READ_IMPORTED)) }
    var bot by remember { mutableStateOf("") }
    var hours by remember { mutableStateOf<Long?>(24) }
    var once by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Allow an app") },
        text = {
            LazyColumn {
                item {
                    APPS.forEach { (pkg, label) ->
                        TextButton(onClick = { app = pkg }) { Text((if (app == pkg) "● " else "○ ") + label) }
                    }
                }
                item { OutlinedTextField(bot, { bot = it }, label = { Text("Only for this bot id (optional)") }, singleLine = true) }
                item { Text("It may:", fontWeight = FontWeight.Bold) }
                items(CommsPermission.entries.toList()) { p ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = p in perms, onCheckedChange = { on -> perms = if (on) perms + p else perms - p })
                        Text(p.name.lowercase().replace('_', ' '))
                    }
                }
                item {
                    Text("For how long:", fontWeight = FontWeight.Bold)
                    listOf<Pair<String, Long?>>("1 hour" to 1L, "1 day" to 24L, "1 week" to 168L, "Until I remove it" to null).forEach { (label, h) ->
                        TextButton(onClick = { hours = h }) { Text((if (hours == h) "● " else "○ ") + label) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(once, { once = it })
                        Text("One use only")
                    }
                    Text(
                        "Sending a text or placing a call still asks you each time. Only “enable auto reply” lets one bot reply without asking, and VictorSMS keeps its own limits.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = { TextButton(enabled = perms.isNotEmpty(), onClick = { onAllow(app, perms, bot, hours, once) }) { Text("Allow") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun shareScopeLabel(sc: ShareScope): String = when (sc) {
    is ShareScope.Folder -> "folder ${sc.path}" + if (sc.subfolders) " (with subfolders)" else ""
    is ShareScope.File -> "file ${sc.path}"
    is ShareScope.Collection -> "collection ${sc.id} (${sc.files.size} files)"
    is ShareScope.Tree -> "picked folder ${pickedName(sc.uri)}" + if (sc.subfolders) " (with subfolders)" else ""
    is ShareScope.Item -> "picked file ${pickedName(sc.uri)}"
}

/** The last part of a picked reference's document id, for display only ("primary:DCIM/Cats" shows as "Cats"). */
private fun pickedName(uri: String): String =
    ContentRefs.parse(uri)?.let { (it.docId ?: it.treeId)?.substringAfterLast('/')?.substringAfterLast(':') }?.takeIf { it.isNotBlank() } ?: "(chosen with the picker)"

private val KIND_LABELS = listOf(
    ShareKind.FOLDER to "This folder only",
    ShareKind.FOLDER_WITH_SUBFOLDERS to "This folder and its subfolders",
    ShareKind.FILE to "One file",
)

@Composable
private fun ShareDialog(
    conversations: List<Pair<String, String>>,
    onRefresh: () -> Unit,
    verifyRecipient: suspend (String) -> String?,
    onDismiss: () -> Unit,
    onShare: (ShareForm) -> Boolean,
) {
    var conversation by remember { mutableStateOf("") }
    var searchConversation by remember { mutableStateOf("") }
    val selected = conversations.singleOrNull { it.first == conversation }
    var verifiedRecipient by remember(conversation) { mutableStateOf<String?>(null) }
    var verifying by remember(conversation) { mutableStateOf(false) }
    var verifyAttempt by remember(conversation) { mutableStateOf(0) }
    LaunchedEffect(selected?.first, verifyAttempt) {
        verifiedRecipient = null
        val id = selected?.first ?: return@LaunchedEffect
        verifying = true
        try {
            verifiedRecipient = verifyRecipient(id)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            verifiedRecipient = null
        } finally {
            verifying = false
        }
    }
    var bot by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(ShareKind.FOLDER) }
    var path by remember { mutableStateOf("") }
    var pickedLabel by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val ledger = remember { PickedAccessLedger(context) }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val alreadyPickingFolders = kind == ShareKind.TREE || kind == ShareKind.TREE_WITH_SUBFOLDERS
            val folders = (if (alreadyPickingFolders) path.lines() else emptyList()) + uri.toString()
            if (!alreadyPickingFolders) kind = ShareKind.TREE
            path = folders.distinct().joinToString("\n")
            pickedLabel = "${folders.distinct().size} folder(s) chosen with the Android folder picker"
        }
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            kind = ShareKind.PICKED
            path = uris.joinToString("\n") { it.toString() }
            pickedLabel = "${uris.size} file(s) chosen with the Android file picker"
        }
    }
    val picked = kind == ShareKind.TREE || kind == ShareKind.TREE_WITH_SUBFOLDERS || kind == ShareKind.PICKED
    var ops by remember { mutableStateOf(setOf(FileOp.SEARCH, FileOp.PREVIEW, FileOp.SEND)) }
    var hours by remember { mutableStateOf<Long?>(24) }
    var approval by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Share files with one conversation") },
        text = {
            LazyColumn {
                item { Text("Nothing else is shared. Other conversations never inherit this.", style = MaterialTheme.typography.bodySmall) }
                error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
                item {
                    Text("Choose one conversation from VictorSMS", fontWeight = FontWeight.Bold)
                    TextButton(onClick = onRefresh) { Text("Refresh shared conversations") }
                    if (conversations.isEmpty()) {
                        Text("No shared conversations available. Enable assistant access in VictorSMS, then refresh.")
                    }
                    if (selected != null) {
                        Text("Selected: " + selected.second.ifBlank { "(untitled)" })
                        Text(selected.first, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { conversation = "" }) { Text("Change conversation") }
                    } else {
                        OutlinedTextField(
                            searchConversation,
                            { searchConversation = it },
                            label = { Text("Search by name or conversation ID") },
                            singleLine = true,
                        )
                    }
                }
                if (selected == null) {
                    val matches = conversations.filter { (id, name) ->
                        id.contains(searchConversation, ignoreCase = true) || name.contains(searchConversation, ignoreCase = true)
                    }.distinctBy { it.first }
                    items(matches, key = { "share-target-" + it.first }) { (id, name) ->
                        TextButton(onClick = { conversation = id }) {
                            Column {
                                Text(name.ifBlank { "(untitled)" })
                                Text(id, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                item { OutlinedTextField(bot, { bot = it }, label = { Text("Only for this bot id (optional)") }, singleLine = true) }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { folderPicker.launch(null) }) { Text("Add a folder…") }
                        OutlinedButton(onClick = { filePicker.launch(arrayOf("*/*")) }) { Text("Pick files…") }
                    }
                    Text("The system picker lets this app read only what you choose. No storage permission is requested.", style = MaterialTheme.typography.bodySmall)
                }
                if (picked) {
                    item {
                        pickedLabel?.let { Text(it, fontWeight = FontWeight.Bold) }
                        if (kind != ShareKind.PICKED) {
                            path.lines().forEach { selected ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(pickedName(selected), modifier = Modifier.weight(1f))
                                    TextButton(onClick = {
                                        val remaining = path.lines().filter { it != selected }
                                        path = remaining.joinToString("\n")
                                        pickedLabel = "${remaining.size} folder(s) chosen with the Android folder picker"
                                    }) { Text("Remove") }
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(kind == ShareKind.TREE_WITH_SUBFOLDERS, { on -> kind = if (on) ShareKind.TREE_WITH_SUBFOLDERS else ShareKind.TREE })
                                Text("Include subfolders of all selected folders")
                            }
                        }
                        TextButton(onClick = {
                            kind = ShareKind.FOLDER
                            path = ""
                            pickedLabel = null
                        }) { Text("Type a path instead") }
                    }
                } else {
                    item {
                        KIND_LABELS.filter { it.first == ShareKind.FOLDER || it.first == ShareKind.FOLDER_WITH_SUBFOLDERS || it.first == ShareKind.FILE }
                            .forEach { (k, label) -> TextButton(onClick = { kind = k }) { Text((if (kind == k) "● " else "○ ") + label) } }
                    }
                    item { OutlinedTextField(path, { path = it }, label = { Text("Full paths, one folder per line") }, singleLine = kind == ShareKind.FILE) }
                }
                item { Text("The bot may:", fontWeight = FontWeight.Bold) }
                items(FileOp.entries.toList()) { op ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = op in ops, onCheckedChange = { on -> ops = if (on) ops + op else ops - op })
                        Text(op.name.lowercase().replace('_', ' '))
                    }
                }
                if (FileOp.SEND in ops) {
                    item {
                        Text("Verified MMS recipient", fontWeight = FontWeight.Bold)
                        Text(
                            when {
                                verifying -> "Checking VictorSMS…"
                                verifiedRecipient != null -> verifiedRecipient.orEmpty()
                                else -> "Recipient unavailable. Update and pair VictorSMS, share the conversation, then verify again."
                            },
                        )
                        TextButton(enabled = selected != null && !verifying, onClick = { verifyAttempt++ }) { Text("Verify again") }
                        Text("Send access is pinned to this exact recipient. A changed recipient needs a new grant.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                item {
                    Text("For how long:", fontWeight = FontWeight.Bold)
                    listOf<Pair<String, Long?>>("1 hour" to 1L, "1 day" to 24L, "1 week" to 168L, "Until I remove it" to null).forEach { (label, h) ->
                        TextButton(onClick = { hours = h }) { Text((if (hours == h) "● " else "○ ") + label) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(approval, { approval = it })
                        Text("Ask me before each send")
                    }
                    Text("Upload, save and modify can change your files; they are never read-only.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selected != null && path.isNotBlank() && ops.isNotEmpty() && (FileOp.SEND !in ops || (!verifying && verifiedRecipient != null)),
                onClick = {
                    val target = selected ?: return@TextButton
                    val form = ShareForm(target.first, bot, kind, path, ops, hours, requireApproval = approval, verifiedRecipient = verifiedRecipient)
                    val validation = ShareForms.build(form, System.currentTimeMillis()) { "preview" }
                    if (validation.isFailure) {
                        error = validation.exceptionOrNull()?.message ?: "Invalid sharing selection."
                    } else {
                        val access = if (picked) {
                            ledger.keepAll(path.lines().filter { it.isNotBlank() }.map { android.net.Uri.parse(it) })
                        } else {
                            Result.success(emptySet<String>())
                        }
                        if (access.isFailure) {
                            error = "Could not retain read permission for every selected file or folder. Choose them again."
                        } else if (!onShare(form)) {
                            ledger.release(access.getOrThrow())
                            error = "Could not create sharing permission. Refresh the conversation and try again."
                        }
                    }
                },
            ) { Text("Share") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
