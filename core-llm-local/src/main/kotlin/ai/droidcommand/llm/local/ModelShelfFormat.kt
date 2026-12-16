package ai.droidcommand.llm.local

/**
 * File kinds the Model shelf can show. GGUF is what this app downloads and runs today.
 * [LITERTLM] is reserved so a later Faster-engine slice can list `.litertlm` files on the
 * same shelf without a second catalog. This module does not download or run LiteRT-LM.
 */
enum class ModelShelfFormat(val extension: String) {
    GGUF(".gguf"),
    LITERTLM(".litertlm"),
    ;

    companion object {
        fun fromFileName(path: String): ModelShelfFormat? {
            val name = path.substringAfterLast('/').lowercase()
            return entries.firstOrNull { name.endsWith(it.extension) }
        }
    }
}
