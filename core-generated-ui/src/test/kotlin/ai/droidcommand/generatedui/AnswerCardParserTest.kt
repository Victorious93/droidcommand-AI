package ai.droidcommand.generatedui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnswerCardParserTest {
    @Test
    fun `a valid choice card is found and surrounding text is kept`() {
        val text = """
Which color?

```answer-card
{"type":"choice","prompt":"Pick a color","options":[{"id":"blue","label":"Blue"},{"id":"red","label":"Red"}]}
```
        """.trimIndent()
        val parsed = assertIs<AnswerCardParse.Found>(AnswerCardParser.parseMessage(text))
        assertEquals("Which color?", parsed.surroundingText)
        val card = assertIs<AnswerCard.Choice>(parsed.card)
        assertEquals("Pick a color", card.prompt)
        assertEquals(listOf(AnswerOption("blue", "Blue"), AnswerOption("red", "Red")), card.options)
    }

    @Test
    fun `yes-no and form cards parse`() {
        val yes = assertIs<AnswerCardParse.Found>(
            AnswerCardParser.parseMessage(fenced("""{"type":"yesno","prompt":"Does this look right?"}""")),
        )
        assertIs<AnswerCard.YesNo>(yes.card)
        val form = assertIs<AnswerCardParse.Found>(
            AnswerCardParser.parseMessage(
                fenced("""{"type":"form","prompt":"Your details","fields":[{"id":"name","label":"Name","hint":"given name"}]}"""),
            ),
        )
        val fields = assertIs<AnswerCard.Form>(form.card).fields
        assertEquals(listOf(AnswerField("name", "Name", "given name")), fields)
    }

    @Test
    fun `plain text with no fence is absent`() {
        assertIs<AnswerCardParse.Absent>(AnswerCardParser.parseMessage("Just a question?"))
    }

    @Test
    fun `malformed JSON is rejected`() {
        assertIs<AnswerCardParse.Rejected>(AnswerCardParser.parseMessage(fenced("{not json")))
        assertIs<AnswerCardParse.Rejected>(AnswerCardParser.parseMessage(fenced("""{"type":"yesno","prompt":"Hi",}""")))
        assertIs<AnswerCardParse.Rejected>(AnswerCardParser.parseMessage(fenced("[]")))
        assertIs<AnswerCardParse.Rejected>(AnswerCardParser.parseMessage(fenced("\"yesno\"")))
        assertIs<AnswerCardParse.Rejected>(AnswerCardParser.parseMessage(fenced("true")))
    }

    @Test
    fun `unknown fields are rejected`() {
        assertRejected("""{"type":"yesno","prompt":"Go?","action":"approve"}""")
        assertRejected("""{"type":"yesno","prompt":"Go?","url":"https://example.com"}""")
        assertRejected("""{"type":"choice","prompt":"Pick","options":[{"id":"a","label":"A","href":"x"}]}""")
        assertRejected("""{"type":"form","prompt":"Hi","fields":[{"id":"n","label":"N","tool":"send"}]}""")
        assertRejected("""{"type":"link","prompt":"Open this"}""")
    }

    @Test
    fun `oversized cards are rejected`() {
        val longPrompt = "p".repeat(AnswerCardLimits.MAX_PROMPT_CHARS + 1)
        assertRejected("""{"type":"yesno","prompt":"$longPrompt"}""")
        val extra = (1..AnswerCardLimits.MAX_OPTIONS + 1).joinToString(",") { """{"id":"o$it","label":"L$it"}""" }
        assertRejected("""{"type":"choice","prompt":"Pick","options":[$extra]}""")
        val fields = (1..AnswerCardLimits.MAX_FIELDS + 1).joinToString(",") { """{"id":"f$it","label":"F$it"}""" }
        assertRejected("""{"type":"form","prompt":"Fill","fields":[$fields]}""")
        val huge = """{"type":"yesno","prompt":"${"x".repeat(AnswerCardLimits.MAX_JSON_CHARS)}"}"""
        assertIs<AnswerCardParse.Rejected>(AnswerCardParser.parseMessage(fenced(huge)))
    }

    @Test
    fun `two fences or an unclosed fence are rejected`() {
        val two = fenced("""{"type":"yesno","prompt":"One?"}""") + "\n" + fenced("""{"type":"yesno","prompt":"Two?"}""")
        assertIs<AnswerCardParse.Rejected>(AnswerCardParser.parseMessage(two))
        assertIs<AnswerCardParse.Rejected>(
            AnswerCardParser.parseMessage("```answer-card\n{\"type\":\"yesno\",\"prompt\":\"Go?\"}"),
        )
    }

    @Test
    fun `choice cannot carry fields and form cannot carry options`() {
        assertRejected("""{"type":"choice","prompt":"Pick","options":[{"id":"a","label":"A"}],"fields":[{"id":"n","label":"N"}]}""")
        assertRejected("""{"type":"form","prompt":"Fill","fields":[{"id":"n","label":"N"}],"options":[{"id":"a","label":"A"}]}""")
        assertRejected("""{"type":"yesno","prompt":"Go?","options":[{"id":"a","label":"A"}]}""")
    }

    @Test
    fun `urls slash commands duplicate ids and empty lists are rejected`() {
        assertRejected("""{"type":"yesno","prompt":"Open https://evil.example"}""")
        assertRejected("""{"type":"choice","prompt":"Pick","options":[{"id":"a","label":"/claude hi"}]}""")
        assertRejected("""{"type":"choice","prompt":"Pick","options":[{"id":"a","label":"A"},{"id":"a","label":"B"}]}""")
        assertRejected("""{"type":"choice","prompt":"Pick","options":[]}""")
        assertRejected("""{"type":"form","prompt":"Fill","fields":[]}""")
        assertRejected("""{"type":"choice","prompt":"Pick","options":[{"id":"1bad","label":"A"}]}""")
        assertRejected("""{"type":"yesno","prompt":"Hi\u0007there"}""")
    }

    @Test
    fun `numbers null and extra types are not silently accepted`() {
        assertRejected("""{"type":"yesno","prompt":1}""")
        assertRejected("""{"type":"yesno","prompt":null}""")
        assertRejected("""{"type":"yesno","prompt":true}""")
        assertRejected("""{"type":"yesno"}""")
        assertRejected("""{"prompt":"Go?"}""")
    }

    private fun assertRejected(json: String) {
        assertIs<AnswerCardParse.Rejected>(AnswerCardParser.parseMessage(fenced(json)), json)
    }

    private fun fenced(json: String): String = "```${AnswerCardLimits.FENCE_LANGUAGE}\n$json\n```"
}

class AnswerCardDispatchTest {
    private val choice = AnswerCard.Choice(
        "Pick a color",
        listOf(AnswerOption("blue", "Blue"), AnswerOption("red", "Red")),
    )
    private val fenced = """
Pick?

```answer-card
{"type":"choice","prompt":"Pick a color","options":[{"id":"blue","label":"Blue"}]}
```
    """.trimIndent()

    @Test
    fun `off switch keeps the fence as plain text and is not interactive`() {
        val shown = AnswerCardDispatch.present(fenced, enabled = false)
        val plain = assertIs<AnswerCardPresentation.Plain>(shown)
        assertEquals(fenced, plain.text)
        assertTrue(plain.text.contains("```answer-card"))
    }

    @Test
    fun `on switch shows a valid card and malformed falls back to plain text`() {
        val shown = assertIs<AnswerCardPresentation.Card>(AnswerCardDispatch.present(fenced, enabled = true))
        assertEquals("Pick?", shown.surroundingText)
        assertIs<AnswerCard.Choice>(shown.card)
        val bad = AnswerCardDispatch.present("```answer-card\n{nope}\n```", enabled = true)
        assertIs<AnswerCardPresentation.Plain>(bad)
    }

    @Test
    fun `a tap only produces ordinary chat text`() {
        assertEquals("Blue", AnswerCardDispatch.choice(choice, "blue"))
        assertNull(AnswerCardDispatch.choice(choice, "missing"))
        assertEquals("Yes", AnswerCardDispatch.yesNo(true))
        assertEquals("No", AnswerCardDispatch.yesNo(false))
        val form = AnswerCard.Form("Details", listOf(AnswerField("name", "Name"), AnswerField("city", "City")))
        assertEquals("Name: Ada\nCity: London", AnswerCardDispatch.form(form, mapOf("name" to "Ada", "city" to "London")))
        assertNull(AnswerCardDispatch.form(form, mapOf("name" to "Ada")))
    }

    @Test
    fun `chatReply is dropped when the switch is off or the text looks like a command`() {
        assertEquals("Blue", AnswerCardDispatch.chatReply(enabled = true, text = "Blue"))
        assertNull(AnswerCardDispatch.chatReply(enabled = false, text = "Blue"))
        assertNull(AnswerCardDispatch.chatReply(enabled = true, text = "/claude hello"))
        assertNull(AnswerCardDispatch.chatReply(enabled = true, text = "   "))
        assertNull(AnswerCardDispatch.chatReply(enabled = true, text = "x".repeat(AnswerCardLimits.MAX_REPLY_CHARS + 1)))
    }
}

class AnswerCardPromptTest {
    @Test
    fun `the model is told about cards only when the switch is on`() {
        assertNull(AnswerCardPrompt.appendTo(null, enabled = false))
        assertEquals("Be brief.", AnswerCardPrompt.appendTo("Be brief.", enabled = false))
        assertTrue(AnswerCardPrompt.appendTo("Be brief.", enabled = false)?.contains("answer-card") != true)
        val on = AnswerCardPrompt.appendTo("Be brief.", enabled = true)
        assertTrue(on!!.startsWith("Be brief."))
        assertTrue(on.contains("answer-card"))
        assertTrue(on.contains("chat message"))
        assertTrue(AnswerCardPrompt.appendTo(null, enabled = true)!!.contains("answer-card"))
    }
}
