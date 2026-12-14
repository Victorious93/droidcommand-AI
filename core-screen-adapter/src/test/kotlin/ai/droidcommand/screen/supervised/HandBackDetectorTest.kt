package ai.droidcommand.screen.supervised

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HandBackDetectorTest {
    @Test
    fun `password field hands back`() {
        val finding = HandBackDetector.inspect(dump("com.example.mail", password = true, text = "Password"))
        assertNotNull(finding)
        assertTrue(finding.reason.contains("password", ignoreCase = true))
    }

    @Test
    fun `otp captcha payment permission and settings screens hand back`() {
        assertNotNull(HandBackDetector.inspect(dump("com.example.bank", text = "Enter verification code")))
        assertNotNull(HandBackDetector.inspect(dump("com.example.web", text = "I'm not a robot")))
        assertNotNull(HandBackDetector.inspect(dump("com.example.shop", text = "Checkout  Pay now")))
        assertNotNull(
            HandBackDetector.inspect(
                dump("com.google.android.permissioncontroller", text = "Allow once", clickable = true),
            ),
        )
        assertNotNull(HandBackDetector.inspect(dump("com.android.settings", text = "Display")))
    }

    @Test
    fun `excluded apps and this app hand back`() {
        assertNotNull(HandBackDetector.inspect(dump("com.victorious.victoryped", text = "Hello")))
        assertNotNull(HandBackDetector.inspect(dump("org.victoriousframework.victorlink64", text = "Play")))
        assertNotNull(HandBackDetector.inspect(dump("com.victorious.match", text = "Match")))
        assertNotNull(HandBackDetector.inspect(dump("com.victorious.zombie", text = "Start")))
        assertNotNull(HandBackDetector.inspect(dump("ai.droidcommand.app", text = "Approve this step")))
        assertNull(HandBackDetector.inspect(dump("ai.droidcommand.app", text = "Goal")))
        val tapOwn = HandBackDetector.inspectAction(
            PhoneAction.Tap(1, 10, 10, "tap start"),
            dump("ai.droidcommand.app", text = "Goal", clickable = true),
        )
        assertNotNull(tapOwn)
    }

    @Test
    fun `ordinary screen is allowed`() {
        assertNull(HandBackDetector.inspect(dump("com.example.maps", text = "Search", clickable = true)))
    }

    @Test
    fun `proposed tap on a blocked button or type of a card number hands back`() {
        val send = dump("com.example.chat", text = "Send", clickable = true)
        val tap = PhoneAction.Tap(1, 10, 10, "send it")
        val tapFinding = HandBackDetector.inspectAction(tap, send)
        assertNotNull(tapFinding)
        assertTrue(tapFinding.reason.contains("send", ignoreCase = true))

        val typeFinding = HandBackDetector.inspectAction(
            PhoneAction.Type("4111 1111 1111 1111", "pay"),
            dump("com.example.maps", text = "Search"),
        )
        assertNotNull(typeFinding)
        assertTrue(typeFinding.reason.contains("card", ignoreCase = true) || typeFinding.reason.contains("password", ignoreCase = true))
    }

    @Test
    fun `open excluded package is refused`() {
        val finding = HandBackDetector.inspectAction(
            PhoneAction.OpenApp("com.victorious.match", "open"),
            dump("com.example.launcher", text = "Apps"),
        )
        assertNotNull(finding)
        assertEquals(true, finding.reason.contains("excluded", ignoreCase = true))
    }

    private fun dump(
        packageName: String,
        text: String = "",
        password: Boolean = false,
        clickable: Boolean = false,
    ): ScreenObservation {
        val pwd = if (password) "true" else "false"
        val click = if (clickable) "true" else "false"
        val xml = """
            <hierarchy>
              <node package="$packageName" class="android.widget.FrameLayout" bounds="[0,0][100,100]">
                <node text="$text" password="$pwd" clickable="$click" class="android.widget.Button" package="$packageName" bounds="[0,0][80,40]"/>
              </node>
            </hierarchy>
        """.trimIndent()
        return UiDumpParser.parse(xml)
    }
}
