package ai.droidcommand.skills.importing

import ai.droidcommand.skills.SkillManifest

/**
 * Caps for a local skill-file import. These are safety bounds, not a quality
 * rating: a skill over any of them is refused rather than half-applied.
 *
 * Nothing here is an execution budget. Imported files are stored as text and
 * never run.
 */
data class SkillImportLimits(
    val maxFiles: Int = 50,
    val maxTotalBytes: Long = 1_048_576,
    val maxFileBytes: Long = 1_048_576,
    val maxNameLength: Int = 64,
    val maxDescriptionLength: Int = 500,
) {
    companion object {
        val DEFAULT = SkillImportLimits()
    }
}

/** How the bytes were recognized before parsing. */
enum class SkillImportSource {
    MARKDOWN,
    ZIP,
}

/**
 * One file that would be stored under the skill folder if the owner taps
 * "Add skill". [flagged] means the file looks like a script or similar; it is
 * kept as inert UTF-8 text only and must never be executed.
 */
data class SkillImportFile(
    val relativePath: String,
    val text: String,
    val flagged: Boolean = false,
    val flagReason: String? = null,
)

/**
 * A parsed, safety-checked package ready for the preview screen. [commit] is
 * the only way it becomes files on disk, and even then the skill starts
 * disabled. [declaredTools] is copied from frontmatter for display; it is not
 * a grant.
 */
data class SkillImportPreview(
    val manifest: SkillManifest,
    val source: SkillImportSource,
    val files: List<SkillImportFile>,
    val warnings: List<String>,
    val nameConflict: Boolean,
)

sealed class SkillImportResult {
    data class Ready(val preview: SkillImportPreview) : SkillImportResult()

    data class Failure(val reason: String) : SkillImportResult()
}

sealed class SkillCommitAction {
    data object Create : SkillCommitAction()

    data object Replace : SkillCommitAction()

    data class Rename(val newName: String) : SkillCommitAction()
}

sealed class SkillCommitResult {
    data class Written(val folderName: String, val manifest: SkillManifest) : SkillCommitResult()

    data class Failure(val reason: String) : SkillCommitResult()
}

sealed class SkillExportResult {
    data class Markdown(val fileName: String, val utf8: ByteArray) : SkillExportResult() {
        override fun equals(other: Any?): Boolean = other is Markdown && fileName == other.fileName && utf8.contentEquals(other.utf8)

        override fun hashCode(): Int = 31 * fileName.hashCode() + utf8.contentHashCode()
    }

    data class Zip(val fileName: String, val bytes: ByteArray) : SkillExportResult() {
        override fun equals(other: Any?): Boolean = other is Zip && fileName == other.fileName && bytes.contentEquals(other.bytes)

        override fun hashCode(): Int = 31 * fileName.hashCode() + bytes.contentHashCode()
    }

    data class Failure(val reason: String) : SkillExportResult()
}

/**
 * Visibility for the Import button. The Advanced → Built-in features switch
 * is the only gate; a settings restore must force that switch off.
 */
object SkillImportGate {
    fun importVisible(importEnabled: Boolean): Boolean = importEnabled
}
