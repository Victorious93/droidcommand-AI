package ai.droidcommand.screen.supervised

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class StepPlannerTest {
    private val observation = UiDumpParser.parse(
        """
        <hierarchy>
          <node package="com.example.maps" class="android.widget.FrameLayout" bounds="[0,0][1080,2400]">
            <node text="Search" class="android.widget.Button" clickable="true" package="com.example.maps" bounds="[100,200][300,280]"/>
            <node text="Notes" class="android.widget.EditText" clickable="true" package="com.example.maps" bounds="[100,400][800,480]"/>
          </node>
        </hierarchy>
        """.trimIndent(),
    )

    @Test
    fun `parses one tap from JSON`() {
        val result = StepPlanner.parse("""{"action":"tap","element":1,"reason":"Open search"}""", observation)
        val tap = (result as PlanResult.Ok).action as PhoneAction.Tap
        assertEquals(1, tap.elementId)
        assertEquals(200, tap.x)
        assertEquals(240, tap.y)
        assertEquals("Open search", tap.reason)
    }

    @Test
    fun `parses type scroll back home open_app done and hand_back`() {
        assertIs<PhoneAction.Type>(ok("""{"action":"type","text":"hello world","reason":"query"}"""))
        val scroll = ok("""{"action":"scroll","direction":"down"}""") as PhoneAction.Scroll
        assertEquals(ScrollDirection.DOWN, scroll.direction)
        assertIs<PhoneAction.Back>(ok("""{"action":"back","reason":"leave"}"""))
        assertIs<PhoneAction.Home>(ok("""{"action":"home","reason":"go home"}"""))
        val open = ok("""{"action":"open_app","package":"com.android.chrome","reason":"browser"}""") as PhoneAction.OpenApp
        assertEquals("com.android.chrome", open.packageName)
        assertIs<PhoneAction.Done>(ok("""{"action":"done","reason":"finished"}"""))
        assertIs<PhoneAction.HandBack>(ok("""{"action":"hand_back","reason":"login"}"""))
    }

    @Test
    fun `reads the first JSON object out of a fenced reply`() {
        val raw = """
            Sure.
            ```json
            {"action":"tap","element":1,"reason":"ok"}
            ```
        """.trimIndent()
        assertIs<PhoneAction.Tap>((StepPlanner.parse(raw, observation) as PlanResult.Ok).action)
    }

    @Test
    fun `rejects two actions unknown verbs missing element and excluded open`() {
        assertIs<PlanResult.Invalid>(StepPlanner.parse("""{"action":"tap","element":1}{"action":"back"}""", observation))
        assertIs<PlanResult.Invalid>(StepPlanner.parse("""{"action":"explode"}""", observation))
        assertIs<PlanResult.Invalid>(StepPlanner.parse("""{"action":"tap","reason":"x"}""", observation))
        assertIs<PlanResult.Invalid>(StepPlanner.parse("""please tap search""", observation))
        assertIs<PlanResult.Invalid>(
            StepPlanner.parse("""{"action":"open_app","package":"com.victorious.victoryped"}""", observation),
        )
        assertIs<PlanResult.Invalid>(
            StepPlanner.parse("""{"action":"type","text":"4111111111111111","reason":"card"}""", observation),
        )
    }

    @Test
    fun `prompt names the allowed actions and the blocked buttons`() {
        val prompt = StepPlanner.prompt("open maps", observation, 0, 25)
        assertTrue(prompt.contains("ONE on-screen step"))
        assertTrue(prompt.contains("Never tap Approve"))
        assertTrue(prompt.contains("VictoryPed"))
        assertTrue(prompt.contains("#1"))
        assertTrue(prompt.contains("Search"))
    }

    private fun ok(raw: String): PhoneAction = (StepPlanner.parse(raw, observation) as PlanResult.Ok).action
}
