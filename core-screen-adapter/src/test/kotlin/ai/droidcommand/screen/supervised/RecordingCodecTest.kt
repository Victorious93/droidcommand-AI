package ai.droidcommand.screen.supervised

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RecordingCodecTest {
    private val sample = PhoneRecording(
        id = "rec-1",
        name = "Open search",
        goal = "open search",
        createdAtMs = 1_700_000_000_000L,
        sourceRunId = "run-1",
        enabled = true,
        imported = false,
        steps = listOf(
            RecordedStep(
                index = 1,
                kind = RecordedKind.TAP,
                reason = "search",
                target = RecordedTarget(
                    label = "Search",
                    text = "Search",
                    contentDescription = "",
                    resourceId = "com.example.maps:id/search",
                    className = "android.widget.Button",
                    packageName = "com.example.maps",
                    bounds = "[10,10][90,40]",
                ),
                beforeThumb = "1-before.png",
                afterThumb = "1-after.png",
            ),
            RecordedStep(
                index = 2,
                kind = RecordedKind.TYPE,
                reason = "query",
                text = "coffee",
            ),
            RecordedStep(
                index = 3,
                kind = RecordedKind.HOME,
                reason = "done",
            ),
        ),
    )

    @Test
    fun `serialize then parse keeps version and steps`() {
        val json = RecordingCodec.encode(sample)
        assertTrue(json.contains("\"format\": \"droidcommand.recording\""))
        assertTrue(json.contains("\"version\": 1"))
        assertFalse(json.contains("password"))
        assertFalse(json.contains("api_key"))
        assertFalse(json.contains("token="))
        val parsed = RecordingCodec.parse(json)
        val recording = (parsed as RecordingCodec.ParseResult.Ok).recording
        assertEquals(1, recording.version)
        assertEquals(sample.id, recording.id)
        assertEquals(sample.name, recording.name)
        assertEquals(sample.goal, recording.goal)
        assertEquals(sample.enabled, recording.enabled)
        assertEquals(3, recording.steps.size)
        assertEquals(RecordedKind.TAP, recording.steps[0].kind)
        assertEquals("com.example.maps:id/search", recording.steps[0].target?.resourceId)
        assertEquals("Search", recording.steps[0].target?.text)
        assertEquals("[10,10][90,40]", recording.steps[0].target?.bounds)
        assertEquals("coffee", recording.steps[1].text)
        assertEquals(RecordedKind.HOME, recording.steps[2].kind)
    }

    @Test
    fun `unknown version is rejected`() {
        val json = RecordingCodec.encode(sample).replace("\"version\": 1", "\"version\": 2")
        val parsed = RecordingCodec.parse(json)
        val rejected = parsed as RecordingCodec.ParseResult.Rejected
        assertTrue(rejected.reason.contains("version", ignoreCase = true))
    }

    @Test
    fun `missing version is rejected`() {
        val json = """{"format":"droidcommand.recording","id":"x","name":"n","steps":[{"index":1,"kind":"home","reason":"x"}]}"""
        val parsed = RecordingCodec.parse(json)
        assertIs<RecordingCodec.ParseResult.Rejected>(parsed)
    }

    @Test
    fun `wrong format is rejected`() {
        val json = """{"format":"other","version":1,"name":"n","steps":[{"index":1,"kind":"home","reason":"x"}]}"""
        assertIs<RecordingCodec.ParseResult.Rejected>(RecordingCodec.parse(json))
    }

    @Test
    fun `tap without identity fields is rejected`() {
        val json = """
            {"format":"droidcommand.recording","version":1,"name":"n","steps":[
              {"index":1,"kind":"tap","reason":"x","target":{"bounds":"[0,0][10,10]"}}
            ]}
        """.trimIndent()
        val parsed = RecordingCodec.parse(json)
        val rejected = parsed as RecordingCodec.ParseResult.Rejected
        assertTrue(rejected.reason.contains("label", ignoreCase = true) || rejected.reason.contains("text", ignoreCase = true))
    }

    @Test
    fun `import forces the recording off even if the file said on`() {
        val json = RecordingCodec.encode(sample)
        val parsed = RecordingCodec.parseForImport(json, "rec-imported")
        val recording = (parsed as RecordingCodec.ParseResult.Ok).recording
        assertEquals("rec-imported", recording.id)
        assertFalse(recording.enabled)
        assertTrue(recording.imported)
        assertEquals(3, recording.steps.size)
    }
}
