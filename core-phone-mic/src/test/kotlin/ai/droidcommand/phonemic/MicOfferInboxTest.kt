package ai.droidcommand.phonemic

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MicOfferInboxTest {
    private val secret = "ab".repeat(32)
    private val pin = "cd".repeat(32)
    private var now = 1_000L
    private fun inbox() = MicOfferInbox { now }
    private fun line(provider: String = "droidcommand", exp: Long = now + 600, sec: String = secret, pc: String = "pc1") =
        listOf("vmic1", "192.168.1.20", "47821", "sess1", sec, pc, "nord1", provider, pin, exp.toString()).joinToString(";")

    @Test fun acceptsTheCoordinatorsOfferAndShowsNoSecret() {
        val i = inbox()
        assertIs<MicOfferInbox.Result.Accepted>(i.onNodeMessage("coordinator", "victor.mic.offer", line()))
        val p = assertNotNull(i.pending())
        assertEquals(MicOfferInbox.Pending("pc1", "nord1", "192.168.1.20", now + 600), p)
        assertFalse(p.toString().contains(secret))
    }

    @Test fun aPeerPhoneCannotInjectAnOfferEvenOnTheSameTopic() {
        val i = inbox()
        val r = i.onNodeMessage("dev-other-phone", "victor.mic.offer", line())
        assertIs<MicOfferInbox.Result.Rejected>(r)
        assertNull(i.pending())
    }

    @Test fun rejectsWrongTopicMalformedExpiredAndOtherAppOffers() {
        val i = inbox()
        for (r in listOf(
            i.onNodeMessage("coordinator", "hint", line()),
            i.onNodeMessage("coordinator", "victor.mic.offer", null),
            i.onNodeMessage("coordinator", "victor.mic.offer", "vmic1;nonsense"),
            i.onNodeMessage("coordinator", "victor.mic.offer", line(exp = now - 1)),
            i.onNodeMessage("coordinator", "victor.mic.offer", line(provider = "keyboard")),
            i.onNodeMessage("coordinator", "victor.mic.offer", line() + ";" + "x".repeat(2000)),
        )) assertIs<MicOfferInbox.Result.Rejected>(r)
        assertNull(i.pending())
    }

    @Test fun takeConsumesOnceAndExpiredOffersVanish() {
        val i = inbox()
        i.onNodeMessage("coordinator", "victor.mic.offer", line())
        assertEquals(line(), i.take())
        assertNull(i.take())
        assertNull(i.pending())
        i.onNodeMessage("coordinator", "victor.mic.offer", line())
        now += 601
        assertNull(i.pending())
        assertNull(i.take())
    }

    @Test fun aNewerOfferReplacesTheOlderAndDismissClears() {
        val i = inbox()
        i.onNodeMessage("coordinator", "victor.mic.offer", line(pc = "old"))
        i.onNodeMessage("coordinator", "victor.mic.offer", line(pc = "new"))
        assertEquals("new", i.pending()?.pcId)
        i.dismiss()
        assertNull(i.pending())
    }

    @Test fun listenersAreToldOnAcceptTakeAndDismiss() {
        val i = inbox()
        var n = 0
        val l = {
            n++
            Unit
        }
        i.addListener(l)
        i.onNodeMessage("coordinator", "victor.mic.offer", line())
        i.take()
        i.dismiss()
        assertEquals(3, n)
        i.removeListener(l)
        i.dismiss()
        assertEquals(3, n)
    }
}
