package ai.droidcommand.config

import javax.crypto.KeyGenerator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AssistantMemoryTest {
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val storage = InMemorySecretRecordStorage()
    private fun open(records: SecretRecordStorage = storage) = AssistantMemory(EncryptedSecretsVault(records, JceAesGcmCipher { key }))
    private val memory = open()
    private val topic = MemoryTopic.STYLE

    @Test
    fun reopensAcrossSessionsAndKeepsTopicsIndependent() {
        for (item in MemoryTopic.entries) {
            assertNull(memory.read(item))
            assertEquals(item.title, memory.save(item, null, "  ${item.title}  "))
        }
        val reopened = open()
        for (item in MemoryTopic.entries) assertEquals(item.title, reopened.read(item))
        assertTrue(storage.keys().none { storage.read(it).orEmpty().contains(topic.title) })
        val value = reopened.save(topic, topic.title, "Short replies\n✓")
        assertEquals("Short replies\n✓", memory.reviewedNote(topic, value))
        memory.forget(topic, value)
        assertNull(open().read(topic))
        assertEquals(MemoryTopic.LESSON.title, memory.read(MemoryTopic.LESSON))
    }

    @Test
    fun invalidInputsNeverOverwriteExistingNotes() {
        val full = "x".repeat(AssistantMemory.LIMIT)
        memory.save(topic, null, full)
        for (bad in listOf("", "\n ", "x\u0000", full + "x")) {
            assertFalse(AssistantMemory.valid(bad))
            assertFailsWith<IllegalArgumentException> { memory.save(topic, full, bad) }
        }
        assertEquals(full, memory.read(topic))
    }

    @Test
    fun staleEditsDeletionAndReuseFailClosed() {
        memory.save(topic, null, "first")
        open().save(topic, "first", "second")
        assertFailsWith<IllegalStateException> { memory.save(topic, "first", "overwrite") }
        assertFailsWith<IllegalStateException> { memory.forget(topic, "first") }
        assertFailsWith<IllegalStateException> { memory.reviewedNote(topic, "first") }
        memory.forget(topic, "second")
        assertFailsWith<IllegalStateException> { memory.reviewedNote(topic, "second") }
    }

    @Test
    fun unreadableDataIsNeverTreatedAsAnEmptySlot() {
        memory.save(topic, null, "private")
        val otherKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val unavailable = AssistantMemory(EncryptedSecretsVault(storage, JceAesGcmCipher { otherKey }))
        assertFailsWith<IllegalStateException> { unavailable.read(topic) }
        assertFailsWith<IllegalStateException> { unavailable.save(topic, null, "replacement") }
        assertEquals("private", memory.read(topic))
    }

    @Test
    fun writeOrDeleteFailureNeverReportsSuccess() {
        memory.save(topic, null, "saved")
        val broken = open(
            object : SecretRecordStorage by storage {
                override fun write(key: String, value: String) = false
                override fun remove(key: String) = false
            },
        )
        assertFailsWith<SecretStorageException> { broken.save(topic, "saved", "changed") }
        assertFailsWith<SecretStorageException> { broken.forget(topic, "saved") }
        assertEquals("saved", memory.read(topic))
    }
}
