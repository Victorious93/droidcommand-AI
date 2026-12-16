package ai.droidcommand.localapi

import ai.droidcommand.config.EncryptedSecretsVault
import ai.droidcommand.config.InMemorySecretRecordStorage
import ai.droidcommand.config.JceAesGcmCipher
import javax.crypto.KeyGenerator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalShareTokenTest {
    @Test
    fun `plaintext is shown once hashed and never stored`() {
        val store = InMemoryLocalShareTokenStore()
        val created = store.create("Notes")
        assertTrue(created.plaintext.startsWith("dca_"))
        assertEquals(1, store.list().size)
        assertFalse(store.list().single().hashHex.contains(created.plaintext))
        assertEquals(64, store.list().single().hashHex.length)
        assertEquals(created.record, store.authenticate(created.plaintext))
        assertNull(store.authenticate("dca_" + "ab".repeat(32)))
        assertNull(store.authenticate(null))
        assertNull(store.authenticate(""))
        assertNull(store.authenticate("Bearer " + created.plaintext))
        assertTrue(store.revoke(created.record.id))
        assertNull(store.authenticate(created.plaintext))
    }

    @Test
    fun `missing and wrong tokens both fail closed`() {
        val empty = LocalShareTokens.authenticate(null, emptyList())
        assertNull(empty)
        val record = LocalShareTokenRecord("id", "App", 1L, LocalShareTokens.hashHex(LocalShareTokens.newPlaintext()))
        assertNull(LocalShareTokens.authenticate("not-a-token", listOf(record)))
        assertNull(LocalShareTokens.authenticate(null, listOf(record)))
    }

    @Test
    fun `vault store keeps hashes only and a settings backup cannot restore them`() {
        val vault = testVault()
        val store = VaultLocalShareTokenStore(vault)
        val created = store.create("Termux")
        val stored = vault.getSecret(VaultLocalShareTokenStore.SECRET_ID)!!
        assertFalse(stored.contains(created.plaintext))
        assertTrue(stored.contains(created.record.hashHex))
        assertTrue(stored.contains("Termux"))
        val settings = FileLocalShareSettingsStore.encode(LocalShareSettings(enabled = true, port = 9_001))
        assertFalse(settings.contains(created.plaintext))
        assertFalse(settings.contains(created.record.hashHex))
        assertFalse(settings.contains(VaultLocalShareTokenStore.SECRET_ID))
        assertEquals(created.record.appName, store.authenticate(created.plaintext)?.appName)
        store.revoke(created.record.id)
        assertNull(store.authenticate(created.plaintext))
    }

    @Test
    fun `create requires a name`() {
        assertFailsWith<IllegalArgumentException> { InMemoryLocalShareTokenStore().create("  ") }
    }

    @Test
    fun `bearer parser`() {
        assertEquals("dca_abc", LocalShareAuth.bearerFrom("Bearer dca_abc"))
        assertEquals("dca_abc", LocalShareAuth.bearerFrom("bearer dca_abc"))
        assertNull(LocalShareAuth.bearerFrom("Basic dca_abc"))
        assertNull(LocalShareAuth.bearerFrom(null))
        assertNull(LocalShareAuth.bearerFrom("Bearer "))
    }

    @Test
    fun `logs never keep a bearer or dca secret`() {
        val secret = "dca_" + "ab".repeat(32)
        val redacted = LocalShareLog.redact("Authorization: Bearer $secret prompt=hello")
        assertFalse(redacted.contains(secret))
        assertFalse(redacted.contains("Bearer $secret"))
        assertTrue(redacted.contains("[redacted]"))
        assertNotEquals(secret, redacted)
    }

    private fun testVault(): EncryptedSecretsVault {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        return EncryptedSecretsVault(InMemorySecretRecordStorage(), JceAesGcmCipher { key })
    }
}
