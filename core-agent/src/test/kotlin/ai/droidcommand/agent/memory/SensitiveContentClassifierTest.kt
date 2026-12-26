package ai.droidcommand.agent.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SensitiveContentClassifierTest {
    @Test
    fun `redactSecrets strips password token otp card cvv and bank shapes`() {
        val raw = """
            password=SuperSecretPassw0rd!
            Bearer abcdefghijklmnopqrstuv
            sk-abcdefghijklmnopqrstuvwx
            verification code 482193
            4111 1111 1111 1111
            cvv 123
            routing 021000021
            account=987654321
        """.trimIndent()
        val safe = SensitiveContentClassifier.redactSecrets(raw)
        for (secret in listOf(
            "SuperSecretPassw0rd!",
            "abcdefghijklmnopqrstuv",
            "sk-abcdefghijklmnopqrstuvwx",
            "482193",
            "4111 1111 1111 1111",
            "cvv 123",
            "021000021",
            "987654321",
        )) {
            assertFalse(secret in safe, "leaked $secret in: $safe")
        }
        assertTrue(SensitiveContentClassifier.MASK in safe)
    }

    @Test
    fun `classify marks those shapes as SECRET without echoing them`() {
        val c = SensitiveContentClassifier.classify("password=SuperSecretPassw0rd! cvv 999")
        assertEquals(Sensitivity.SECRET, c.sensitivity)
        assertTrue(c.reasons.isNotEmpty())
        assertTrue(c.reasons.none { "SuperSecretPassw0rd!" in it || "999" in it })
    }

    @Test
    fun `protectPayload masks secret-looking keys`() {
        val safe = SensitiveContentClassifier.protectPayload(mapOf("Password" to "hunter2hunter2", "city" to "Austin"))
        assertEquals(SensitiveContentClassifier.MASK, safe["Password"])
        assertEquals("Austin", safe["city"])
    }

    @Test
    fun `a zip code or year is not treated as a card or otp by itself`() {
        val normal = SensitiveContentClassifier.classify("ship to 90210 in 2024")
        assertEquals(Sensitivity.NORMAL, normal.sensitivity)
        assertEquals("ship to 90210 in 2024", SensitiveContentClassifier.redactSecrets("ship to 90210 in 2024"))
    }
}
