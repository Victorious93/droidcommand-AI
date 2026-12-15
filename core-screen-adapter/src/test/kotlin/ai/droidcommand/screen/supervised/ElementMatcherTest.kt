package ai.droidcommand.screen.supervised

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ElementMatcherTest {
    private val search = RecordedTarget(
        label = "Search",
        text = "Search",
        contentDescription = "",
        resourceId = "com.example.maps:id/search",
        className = "android.widget.Button",
        packageName = "com.example.maps",
        bounds = "[10,10][90,40]",
    )

    @Test
    fun `matching resource-id and text is a hit at the live center not stored coordinates`() {
        val obs = dump(
            """
            <node text="Search" resource-id="com.example.maps:id/search" clickable="true"
                  class="android.widget.Button" package="com.example.maps" bounds="[100,200][180,240]"/>
            """.trimIndent(),
        )
        val hit = ElementMatcher.match(search, obs) as ElementMatcher.Result.Hit
        assertEquals("Search", hit.element.text)
        assertEquals(140, hit.element.centerX)
        assertEquals(220, hit.element.centerY)
        val action = RecordedStep(1, RecordedKind.TAP, "search", target = search).toAction(hit.element)
        val tap = action as PhoneAction.Tap
        assertEquals(140, tap.x)
        assertEquals(220, tap.y)
        assertEquals(hit.element.id, tap.elementId)
    }

    @Test
    fun `different resource-id is a mismatch even if the text matches`() {
        val obs = dump(
            """
            <node text="Search" resource-id="com.example.maps:id/other" clickable="true"
                  class="android.widget.Button" package="com.example.maps" bounds="[10,10][90,40]"/>
            """.trimIndent(),
        )
        val miss = ElementMatcher.match(search, obs)
        assertIs<ElementMatcher.Result.Miss>(miss)
        assertTrue(miss.reason.contains("not on this screen"))
    }

    @Test
    fun `missing element stops replay`() {
        val obs = dump(
            """
            <node text="Menu" clickable="true" class="android.widget.Button"
                  package="com.example.maps" bounds="[10,10][90,40]"/>
            """.trimIndent(),
        )
        assertIs<ElementMatcher.Result.Miss>(ElementMatcher.match(search, obs))
    }

    @Test
    fun `bounds alone never match`() {
        val target = RecordedTarget(
            label = "",
            text = "",
            contentDescription = "",
            resourceId = "",
            className = "android.widget.Button",
            packageName = "com.example.maps",
            bounds = "[10,10][90,40]",
        )
        val obs = dump(
            """
            <node text="Search" clickable="true" class="android.widget.Button"
                  package="com.example.maps" bounds="[10,10][90,40]"/>
            """.trimIndent(),
        )
        val miss = ElementMatcher.match(target, obs) as ElementMatcher.Result.Miss
        assertTrue(miss.reason.contains("coordinates", ignoreCase = true) || miss.reason.contains("raw"))
    }

    @Test
    fun `two matching labels without a unique bounds tie-break is ambiguous and stops`() {
        val loose = search.copy(resourceId = "", bounds = "")
        val obs = dump(
            """
            <node text="Search" clickable="true" class="android.widget.Button"
                  package="com.example.maps" bounds="[10,10][90,40]"/>
            <node text="Search" clickable="true" class="android.widget.Button"
                  package="com.example.maps" bounds="[10,50][90,80]"/>
            """.trimIndent(),
        )
        val result = ElementMatcher.match(loose, obs)
        assertIs<ElementMatcher.Result.Ambiguous>(result)
    }

    @Test
    fun `bounds may break a tie only after identity already matched`() {
        val obs = dump(
            """
            <node text="Search" clickable="true" class="android.widget.Button"
                  package="com.example.maps" bounds="[10,10][90,40]"/>
            <node text="Search" clickable="true" class="android.widget.Button"
                  package="com.example.maps" bounds="[10,50][90,80]"/>
            """.trimIndent(),
        )
        val loose = search.copy(resourceId = "")
        val hit = ElementMatcher.match(loose, obs) as ElementMatcher.Result.Hit
        assertEquals("[10,10][90,40]", hit.element.bounds)
    }

    private fun dump(inner: String): ScreenObservation = UiDumpParser.parse(
        """
        <hierarchy>
          <node package="com.example.maps" class="android.widget.FrameLayout" bounds="[0,0][400,800]">
            $inner
          </node>
        </hierarchy>
        """.trimIndent(),
    )
}
