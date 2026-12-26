package ai.droidcommand.screen.supervised

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SecretRedactionTest {
    private val maps = UiDumpParser.parse(
        """
        <hierarchy>
          <node package="com.example.maps" class="android.widget.FrameLayout" bounds="[0,0][100,100]">
            <node text="Search" clickable="true" class="android.widget.EditText" package="com.example.maps" bounds="[10,10][90,40]"/>
          </node>
        </hierarchy>
        """.trimIndent(),
    )

    private val passwordScreen = UiDumpParser.parse(
        """
        <hierarchy>
          <node package="com.example.mail" class="android.widget.FrameLayout" bounds="[0,0][100,100]">
            <node text="Password" password="true" class="android.widget.EditText" package="com.example.mail" bounds="[0,0][80,40]"/>
          </node>
        </hierarchy>
        """.trimIndent(),
    )

    @Test
    fun `ordinary typed text is kept`() {
        assertFalse(SecretRedaction.mustOmit("coffee shops", maps))
        val pending = PendingStep(
            id = "step-1",
            index = 1,
            action = PhoneAction.Type("coffee shops", "query"),
            observation = maps,
            proposedAtMs = 1L,
        )
        val step = RecordingCapture.fromApproved(pending, "b", "a")
        assertEquals("coffee shops", step?.text)
    }

    @Test
    fun `card numbers are never recorded`() {
        assertTrue(SecretRedaction.mustOmitText("4111 1111 1111 1111"))
        val pending = PendingStep(
            id = "step-1",
            index = 1,
            action = PhoneAction.Type("4111111111111111", "pay"),
            observation = maps,
            proposedAtMs = 1L,
        )
        assertNull(RecordingCapture.fromApproved(pending, "b", "a"))
    }

    @Test
    fun `short numeric OTPs are never recorded`() {
        assertTrue(SecretRedaction.looksLikeOtp("123456"))
        assertTrue(SecretRedaction.mustOmitText("847291"))
        assertFalse(SecretRedaction.looksLikeOtp("coffee"))
        val pending = PendingStep(
            id = "step-1",
            index = 1,
            action = PhoneAction.Type("123456", "code"),
            observation = maps,
            proposedAtMs = 1L,
        )
        assertNull(RecordingCapture.fromApproved(pending, "b", "a"))
    }

    @Test
    fun `typed text on a password field is never recorded even if the text looks ordinary`() {
        assertTrue(SecretRedaction.mustOmit("hello", passwordScreen))
        val pending = PendingStep(
            id = "step-1",
            index = 1,
            action = PhoneAction.Type("hello", "login"),
            observation = passwordScreen,
            proposedAtMs = 1L,
        )
        assertNull(RecordingCapture.fromApproved(pending, "b", "a"))
    }

    @Test
    fun `parse refuses a type step that looks like a password`() {
        val json = """
            {"format":"droidcommand.recording","version":1,"name":"n","steps":[
              {"index":1,"kind":"type","reason":"x","text":"password=hunter2"}
            ]}
        """.trimIndent()
        val parsed = RecordingCodec.parse(json)
        assertTrue(parsed is RecordingCodec.ParseResult.Rejected)
    }

    @Test
    fun `unsafe screenshots are omitted with a plain-English notice`() {
        val withShot = passwordScreen.copy(screenshotPath = "/tmp/login.png")
        assertTrue(SecretRedaction.mustOmitScreenshot(withShot))
        val safe = SecretRedaction.protectObservation(withShot)
        assertNull(safe.screenshotPath)
        assertEquals(SecretRedaction.SCREENSHOT_OMITTED_NOTICE, safe.screenshotOmittedNotice)
        assertEquals(passwordScreen.elements, safe.elements)
    }

    @Test
    fun `labelledForModel redacts tokens otps and card numbers and never includes a screenshot path`() {
        val dirty = UiDumpParser.parse(
            """
            <hierarchy>
              <node package="com.example.notes" class="android.widget.FrameLayout" bounds="[0,0][100,100]">
                <node text="Bearer abcdefghijklmnopqrstuv" clickable="true" class="android.widget.TextView" package="com.example.notes" bounds="[0,0][80,20]"/>
                <node text="4111111111111111" clickable="false" class="android.widget.TextView" package="com.example.notes" bounds="[0,20][80,40]"/>
                <node text="verification code 482193" clickable="false" class="android.widget.TextView" package="com.example.notes" bounds="[0,40][80,60]"/>
              </node>
            </hierarchy>
            """.trimIndent(),
        ).copy(screenshotPath = "/tmp/pay.png")
        val label = dirty.labelledForModel()
        for (secret in listOf("abcdefghijklmnopqrstuv", "4111111111111111", "482193", "/tmp/pay.png")) {
            assertFalse(secret in label, "leaked $secret in: $label")
        }
        assertTrue(SecretRedaction.SCREENSHOT_OMITTED_NOTICE in label)
        assertTrue("[private]" in label || SecretRedaction.MASK in label)
    }

    @Test
    fun `an ordinary maps screen keeps its screenshot path`() {
        val withShot = maps.copy(screenshotPath = "/tmp/maps.png")
        assertFalse(SecretRedaction.mustOmitScreenshot(withShot))
        assertEquals("/tmp/maps.png", SecretRedaction.protectObservation(withShot).screenshotPath)
        assertNull(SecretRedaction.protectObservation(withShot).screenshotOmittedNotice)
    }
}
