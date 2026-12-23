package ai.droidcommand.app.ui.chat

import ai.droidcommand.llm.factory.ChatResult
import ai.droidcommand.llm.factory.SavedChat

/**
 * The state after one send finished, as a pure function so it runs in a JVM test and so [ChatViewModel] can run its side
 * effects (speaking the reply) after the state is published. `MutableStateFlow.update` may call its lambda more than once,
 * so nothing with a side effect belongs inside it.
 *
 * A failed turn changes nothing in the stored conversation (see `ChatSession.send`: "so the caller can retry with the same
 * text"). The input box was already cleared when the user tapped send, so the text goes back through
 * [ChatUiState.pendingInput] and lands in the box again, ready to retry or edit.
 *
 * [sentText] is what the user typed. [refreshedChats] is the saved-chat list re-read after a reply, or null to keep the old one.
 */
internal fun ChatUiState.afterTurn(
    result: ChatResult,
    sentText: String,
    localNotice: String?,
    refreshedChats: List<SavedChat>?,
    sourceEpoch: Long = documentSourceEpoch,
    notDone: List<String> = emptyList(),
): ChatUiState = when (result) {
    is ChatResult.Reply -> copy(
        lines = lines + ChatLine(true, sentText.trim()) + ChatLine(
            false,
            result.text,
            if (sourceEpoch == documentSourceEpoch && documentRemovalsInProgress == 0) result.documentPassages else emptyList(),
            reasoning = result.reasoning,
            notDone = notDone,
        ),
        streaming = "",
        streamingReasoning = "",
        sending = false,
        localStage = null,
        notice = result.notice ?: localNotice,
        savedChats = refreshedChats ?: savedChats,
    )
    is ChatResult.Failure -> copy(streaming = "", streamingReasoning = "", sending = false, localStage = null, error = result.message, pendingInput = sentText)
}

/** Folded Thinking row label: word count when there is more than one word, otherwise characters. */
internal fun thinkingRowLabel(reasoning: String): String {
    val words = reasoning.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val amount = if (words.size <= 1) "${reasoning.length} characters" else "${words.size} words"
    return "Thinking · $amount"
}

/** Clear the visible snapshots immediately and block replies overlapping this removal from restoring them. */
internal fun ChatUiState.beginDocumentRemoval(): ChatUiState = copy(
    lines = lines.map { if (it.documentPassages.isEmpty()) it else it.copy(documentPassages = emptyList()) },
    documentRemovalsInProgress = documentRemovalsInProgress + 1,
    documentSourceEpoch = documentSourceEpoch + 1,
)
