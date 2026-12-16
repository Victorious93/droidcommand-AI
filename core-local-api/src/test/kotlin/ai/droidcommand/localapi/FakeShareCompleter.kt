package ai.droidcommand.localapi

internal class FakeShareCompleter(
    var model: LocalShareModel? = LocalShareModel("phone-gguf", "Phone model"),
    var reply: String = "hello from the phone",
    var holdMs: Long = 0,
    var failWith: String? = null,
    var entered: () -> Unit = {},
) : LocalShareCompleter {
    var lastTurn: LocalShareTurn? = null
    var completeCalls = 0
    var cloudFallbackUsed = false

    override fun loadedModel(): LocalShareModel? = model

    override fun complete(
        turn: LocalShareTurn,
        cancelled: () -> Boolean,
        onDelta: (String) -> Unit,
    ): LocalShareCompletion {
        entered()
        completeCalls++
        lastTurn = turn
        if (holdMs > 0) Thread.sleep(holdMs)
        failWith?.let { return LocalShareCompletion.Failed(it) }
        val loaded = model ?: return LocalShareCompletion.NoModel
        onDelta(reply)
        return LocalShareCompletion.Text(
            content = reply,
            promptTokens = turn.messages.sumOf { it.content.length / 4 }.coerceAtLeast(1),
            completionTokens = (reply.length / 4).coerceAtLeast(1),
        ).also { require(loaded.id.isNotBlank()) }
    }
}
