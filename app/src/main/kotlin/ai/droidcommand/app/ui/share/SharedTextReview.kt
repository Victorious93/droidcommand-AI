package ai.droidcommand.app.ui.share

/** Ephemeral review state. Each new offer starts hidden and cannot inherit a previous disclosure. */
internal class SharedTextReview private constructor(
    private val offered: String?,
    private val revealed: Boolean,
) {
    constructor(offered: String?) : this(offered, false)

    val hasText: Boolean get() = offered != null
    val visibleText: String? get() = offered.takeIf { revealed }

    fun reveal(): SharedTextReview = if (hasText) SharedTextReview(offered, true) else this
}
