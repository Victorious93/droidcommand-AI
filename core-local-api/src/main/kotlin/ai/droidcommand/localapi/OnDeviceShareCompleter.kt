package ai.droidcommand.localapi

import ai.droidcommand.llm.litert.OnDeviceEnginePick

/**
 * Picks GGUF or LiteRT-LM the same way Chat does. A LiteRT-LM id with Faster engine off fails
 * out loud. A missing or cloud-only selection never falls through to a cloud provider; a loaded
 * GGUF may still answer. Custom-assistant tools and personality are never applied.
 */
class OnDeviceShareCompleter(
    private val gguf: LocalShareCompleter,
    private val liteRt: LocalShareCompleter,
    private val pick: () -> OnDeviceEnginePick,
) : LocalShareCompleter {
    override fun loadedModel(): LocalShareModel? = when (val chosen = pick()) {
        is OnDeviceEnginePick.Gguf -> gguf.loadedModel()
        is OnDeviceEnginePick.LiteRt, is OnDeviceEnginePick.LiteRtOff -> liteRt.loadedModel()
        is OnDeviceEnginePick.Missing, OnDeviceEnginePick.None -> gguf.loadedModel()
    }

    override fun complete(
        turn: LocalShareTurn,
        cancelled: () -> Boolean,
        onDelta: (String) -> Unit,
    ): LocalShareCompletion = when (val chosen = pick()) {
        is OnDeviceEnginePick.Gguf -> gguf.complete(turn, cancelled, onDelta)
        is OnDeviceEnginePick.LiteRt -> liteRt.complete(turn, cancelled, onDelta)
        is OnDeviceEnginePick.LiteRtOff -> LocalShareCompletion.Failed(chosen.message)
        is OnDeviceEnginePick.Missing ->
            if (gguf.loadedModel() != null) {
                gguf.complete(turn, cancelled, onDelta)
            } else {
                LocalShareCompletion.Failed(chosen.message)
            }
        OnDeviceEnginePick.None ->
            if (gguf.loadedModel() != null) {
                gguf.complete(turn, cancelled, onDelta)
            } else {
                LocalShareCompletion.NoModel
            }
    }
}
