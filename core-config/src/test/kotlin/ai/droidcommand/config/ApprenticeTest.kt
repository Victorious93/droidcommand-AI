package ai.droidcommand.config

import javax.crypto.KeyGenerator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ApprenticeTest {
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val records = InMemorySecretRecordStorage()
    private fun open(store: SecretRecordStorage = records) = EncryptedSecretsVault(store, JceAesGcmCipher { key })
    private val book = ApprenticeBook(open())
    private val example = Demonstration(
        "Review a change",
        "A sample change and CI results",
        "Inspect the diff\nCheck the tests",
        "List blockers ✓",
        "The head changed",
        "Read only",
    )

    @Test
    fun asksForMissingOrUnclearDecisionsWithoutRecording() {
        for (draft in listOf(
            Demonstration(),
            example.copy(inputs = ""),
            example.copy(steps = "  \n "),
            example.copy(expected = ""),
            example.copy(askWhen = "TBD"),
            example.copy(access = ""),
            example.copy(steps = "line\n".repeat(9)),
            example.copy(steps = "a".repeat(181)),
            example.copy(name = "x".repeat(61)),
        )) {
            assertNotNull(draft.clarification())
            assertFailsWith<IllegalArgumentException> { book.approve(draft) }
        }
        assertTrue(records.keys().isEmpty())
    }

    @Test
    fun secretsAndInvalidFieldsAreBlockedBeforePersistence() {
        for (text in listOf("password=" + "fake-example", "Bearer " + "X".repeat(18), "x\u0000y", "a\tb", "a\u202eb")) {
            val draft = example.copy(access = text)
            assertNotNull(draft.clarification())
            assertFails { book.approve(draft) }
        }
        assertTrue(records.keys().isEmpty())
    }

    @Test
    fun keepsOrderAndReopensOnlyReviewedData() {
        val draft = example.copy(steps = "  Inspect the diff\r\n\n Check the tests  ")
        assertNull(draft.clarification())
        assertTrue(book.list().isEmpty())
        val approved = book.approve(draft)
        val reopened = ApprenticeBook(open())
        assertEquals(example, reopened.forRehearsal(approved))
        assertEquals(1, approved.revision)
        assertEquals(listOf(approved), reopened.list())
        assertFalse(approved.toString().contains(example.name))
        assertFalse(records.keys().any { records.read(it).orEmpty().contains(example.name) })
    }

    @Test
    fun correctionsAndDeletesInvalidateOldReviews() {
        val first = book.approve(example)
        val next = book.approve(example.copy(askWhen = "A test failed"), first)
        assertEquals(first.id, next.id)
        assertEquals(2, next.revision)
        assertFails { book.forRehearsal(first) }
        assertFails { book.approve(example, first) }
        assertFails { book.forget(first) }
        book.forget(next)
        assertTrue(records.keys().isEmpty())
        assertFails { book.forRehearsal(next) }
        assertFails { book.approve(example, next) }
    }

    @Test
    fun capacityNeverEvictsAnotherLessonOrTouchesNotes() {
        val memory = AssistantMemory(open())
        memory.save(MemoryTopic.LESSON, null, "separate note")
        val saved = (1..ApprenticeBook.LIMIT).map { book.approve(example.copy(name = "Task $it")) }
        assertFails { book.approve(example) }
        val updated = book.approve(example, saved.first())
        assertEquals(ApprenticeBook.LIMIT, book.list().size)
        book.forget(updated)
        assertEquals(saved.drop(1).reversed(), book.list())
        assertEquals("separate note", memory.read(MemoryTopic.LESSON))
    }

    @Test
    fun malformedOrUnreadableRecordsBlockReplacement() {
        val otherKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val wrong = ApprenticeBook(EncryptedSecretsVault(records, JceAesGcmCipher { otherKey }))
        val original = book.approve(example)
        assertFails { wrong.approve(example) }
        assertEquals(original, book.list().single())
        for (invalid in listOf("unknown", "victor-lessons/1\n", "victor-lessons/1\nwrong\tfields")) {
            open().putSecret(ApprenticeBook.KEY, invalid)
            assertFails { book.approve(example) }
            assertEquals(invalid, open().getSecret(ApprenticeBook.KEY))
        }
    }

    @Test
    fun failedWritesOrDeletionDoNotAcknowledgeSuccess() {
        val original = book.approve(example)
        val failed = ApprenticeBook(
            open(
                object : SecretRecordStorage by records {
                    override fun write(key: String, value: String) = false
                    override fun remove(key: String) = false
                },
            ),
        )
        assertFailsWith<SecretStorageException> { failed.approve(example, original) }
        assertFailsWith<SecretStorageException> { failed.forget(original) }
        assertEquals(listOf(original), book.list())
    }
}
