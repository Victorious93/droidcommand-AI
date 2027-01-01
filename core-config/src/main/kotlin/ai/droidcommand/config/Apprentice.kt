package ai.droidcommand.config

import ai.droidcommand.agent.memory.SensitiveContentClassifier
import java.util.UUID

/** Owner-supplied teaching material. There are deliberately no executable actions or grant IDs here. */
data class Demonstration(
    val name: String = "",
    val inputs: String = "",
    val steps: String = "",
    val expected: String = "",
    val askWhen: String = "",
    val access: String = "",
) {
    fun orderedSteps(): List<String> = steps.lines().map { it.trim() }.filter { it.isNotEmpty() }

    internal fun fields(): List<String> =
        listOf(name.trim(), inputs.trim(), expected.trim(), askWhen.trim(), access.trim()) + orderedSteps()

    /** Return a clarification instead of inventing steps, expected results or authority. */
    fun clarification(): String? {
        val tooLong = name.length > 60 || inputs.length > 240 || steps.length > 960 ||
            expected.length > 240 || askWhen.length > 240 || access.length > 160
        if (tooLong) {
            return "Shorten the highlighted fields."
        }
        val lines = orderedSteps()
        return when {
            name.isBlank() -> "What should Victor call this lesson?"
            inputs.isBlank() -> "What information should Victor start with?"
            lines.isEmpty() -> "What should Victor do first?"
            lines.size > 8 -> "Use at most eight steps."
            lines.any { it.length > 180 } -> "Keep each step to 180 characters or fewer."
            expected.isBlank() -> "What would a correct result look like?"
            askWhen.isBlank() -> "When should Victor stop and ask you?"
            access.isBlank() -> "What access would this need? Enter None if it needs no permissions."
            fields().any { !safeText(it) } -> "Remove sensitive values or hidden characters. Use sample data."
            fields().any { it.lowercase() in placeholders } -> "Replace the placeholder with a specific decision."
            else -> null
        }
    }

    internal fun normalized(): Demonstration {
        require(clarification() == null) { "Incomplete or unsafe lesson" }
        return copy(
            name = name.trim(),
            inputs = inputs.trim(),
            steps = orderedSteps().joinToString("\n"),
            expected = expected.trim(),
            askWhen = askWhen.trim(),
            access = access.trim(),
        )
    }

    override fun toString(): String = "Demonstration(private)"

    companion object {
        private val placeholders = setOf("?", "tbd", "todo", "it depends", "not sure", "you decide", "whatever")

        fun safeText(text: String): Boolean =
            text.isNotBlank() &&
                text.none { it.isISOControl() || it == '\u2028' || it == '\u2029' || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' } &&
                text.toByteArray().toString(Charsets.UTF_8) == text &&
                SensitiveContentClassifier.redactSecrets(text) == text
    }
}

data class ApprenticeLesson internal constructor(val id: UUID, val revision: Int, val example: Demonstration) {
    override fun toString(): String = "ApprenticeLesson(revision=$revision)"
}

/** Compact, bounded snapshot under one vault key. The snapshot never contains rehearsal questions or replies. */
class ApprenticeBook(private val vault: EncryptedSecretsVault) {
    companion object {
        const val LIMIT = 12
        internal const val KEY = "victor.apprentice.v1"
        private const val FORMAT = "victor-lessons/1"
    }

    fun list(): List<ApprenticeLesson> = synchronized(vault) {
        val raw = vault.getSecret(KEY)
        if (raw == null) {
            check(vault.inspect(KEY) == SecretState.Absent) { "Lessons unavailable" }
            return@synchronized emptyList()
        }
        check(raw.length <= 32000)
        val rows = raw.split('\n')
        check(rows.first() == FORMAT && rows.size in 2..(LIMIT + 1))
        val items = rows.drop(1).map { row ->
            // Fields are single lines with no control characters. Each step occupies one field.
            val f = row.split('\t')
            check(f.size in 8..15)
            val id = UUID.fromString(f[0])
            val version = f[1].toInt()
            check(version > 0)
            val example = Demonstration(f[2], f[3], f.drop(7).joinToString("\n"), f[4], f[5], f[6]).normalized()
            val item = ApprenticeLesson(id, version, example)
            check(encode(item) == row)
            item
        }
        check(items.distinctBy { it.id }.size == items.size)
        items
    }

    private fun encode(item: ApprenticeLesson): String =
        (listOf(item.id.toString(), item.revision.toString()) + item.example.fields()).joinToString("\t")

    private fun persist(items: List<ApprenticeLesson>) {
        if (items.isEmpty()) {
            vault.revokeSecret(KEY)
        } else {
            vault.putSecret(KEY, items.joinToString("\n", prefix = "$FORMAT\n") { encode(it) })
        }
    }

    /** The confirmation screen passes the exact example it displayed. Editing requires reviewing again. */
    fun approve(example: Demonstration, previous: ApprenticeLesson? = null): ApprenticeLesson = synchronized(vault) {
        val checked = example.normalized()
        val items = list()
        if (previous == null) {
            check(items.size < LIMIT)
        } else {
            check(previous in items && previous.revision < Int.MAX_VALUE) { "Lesson changed" }
        }
        val item = ApprenticeLesson(previous?.id ?: UUID.randomUUID(), (previous?.revision ?: 0) + 1, checked)
        persist(listOf(item) + items.filterNot { it.id == item.id })
        item
    }

    fun forget(shown: ApprenticeLesson) = synchronized(vault) {
        val items = list()
        check(shown in items) { "Lesson changed" }
        persist(items - shown)
    }

    fun forRehearsal(shown: ApprenticeLesson): Demonstration = synchronized(vault) {
        check(shown in list()) { "Lesson changed" }
        shown.example
    }
}
