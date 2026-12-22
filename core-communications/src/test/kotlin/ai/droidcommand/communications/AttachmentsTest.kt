package ai.droidcommand.communications

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AttachmentsTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private fun ascii(s: String) = s.toByteArray(Charsets.ISO_8859_1)
    private val mms = ProviderMedia.limits("mms")!!

    @Test fun `sniff recognises each supported container by its magic bytes`() {
        val cases = mapOf(
            "image/jpeg" to bytes(0xFF, 0xD8, 0xFF, 0xE0),
            "image/png" to bytes(0x89) + ascii("PNG") + bytes(0x0D, 0x0A),
            "image/gif" to ascii("GIF89a"),
            "image/webp" to ascii("RIFF") + ByteArray(4) + ascii("WEBP"),
            "audio/wav" to ascii("RIFF") + ByteArray(4) + ascii("WAVE"),
            "video/mp4" to ByteArray(4) + ascii("ftypisom"),
            "video/3gpp" to ByteArray(4) + ascii("ftyp3gp4"),
            "audio/mp4" to ByteArray(4) + ascii("ftypM4A "),
            "audio/mpeg" to ascii("ID3") + bytes(4, 0),
            "audio/ogg" to ascii("OggS"),
            "audio/amr" to ascii("#!AMR\n"),
            "application/pdf" to ascii("%PDF-1.7"),
            "application/zip" to ascii("PK") + bytes(3, 4),
        )
        for ((mime, head) in cases) assertEquals(mime, AttachmentValidator.sniff(head)?.mime, mime)
    }

    @Test fun `executables and unknown binary are never sniffed as files`() {
        assertNull(AttachmentValidator.sniff(bytes(0x7f) + ascii("ELF")))
        assertNull(AttachmentValidator.sniff(ascii("MZ") + ByteArray(8)))
        assertNull(AttachmentValidator.sniff(ascii("dex\n035")))
        assertNull(AttachmentValidator.sniff(ascii("#!/bin/sh\necho hi")))
        assertNull(AttachmentValidator.sniff(ByteArray(0)))
        assertNull(AttachmentValidator.sniff(bytes(0x68, 0x00, 0x69))) // NUL byte: not text
    }

    @Test fun `plain utf8 text is accepted as text`() {
        val s = AttachmentValidator.sniff("hello".toByteArray())
        assertEquals(MediaKind.TEXT, s?.kind)
    }

    @Test fun `safeName strips paths, control characters, leading dots and reserved characters`() {
        assertEquals("a.jpg", AttachmentValidator.safeName("/sdcard/DCIM/a.jpg"))
        assertEquals("a.jpg", AttachmentValidator.safeName("C:\\Users\\x\\a.jpg"))
        assertEquals("hidden", AttachmentValidator.safeName("...hidden"))
        assertEquals("ab.png", AttachmentValidator.safeName("a<b>\u0001.png"))
        assertEquals("attachment", AttachmentValidator.safeName("   "))
        assertEquals(100, AttachmentValidator.safeName("x".repeat(300)).length)
    }

    @Test fun `routes without an automated attachment path have no limits`() {
        assertNull(ProviderMedia.limits("sms"))
        assertNull(ProviderMedia.limits("textnow"))
        assertNull(ProviderMedia.limits("carrier-pigeon"))
        assertNotNull(ProviderMedia.limits("MMS"))
        assertTrue("application/zip" in ProviderMedia.limits("email")!!.allowed)
        assertTrue("application/zip" !in mms.allowed)
    }

    @Test fun `validate rejects an unsupported route, an empty file and an oversized file`() {
        val jpeg = bytes(0xFF, 0xD8, 0xFF, 0xE0)
        assertIs<AttachmentCheck.Rejected>(AttachmentValidator.validate("a.jpg", null, jpeg, 10, null))
        assertIs<AttachmentCheck.Rejected>(AttachmentValidator.validate("a.jpg", null, jpeg, 0, mms))
        val big = AttachmentValidator.validate("a.jpg", null, jpeg, mms.maxBytes + 1, mms)
        assertIs<AttachmentCheck.Rejected>(big)
        assertTrue(big.reasons.single().contains("allows"))
    }

    @Test fun `validate accepts a matching file and reports the sniffed type and clean name`() {
        val ok = AttachmentValidator.validate("/x/pic.jpg", "image/jpeg", bytes(0xFF, 0xD8, 0xFF, 0xE0), 500, mms)
        assertIs<AttachmentCheck.Ok>(ok)
        assertEquals("image/jpeg", ok.mime)
        assertEquals("pic.jpg", ok.safeName)
        // octet-stream is treated as "no useful declaration"
        assertIs<AttachmentCheck.Ok>(AttachmentValidator.validate("pic.jpg", "application/octet-stream", bytes(0xFF, 0xD8, 0xFF, 0xE0), 500, mms))
    }

    @Test fun `a type the route does not allow is rejected even when the content is genuine`() {
        val zip = ascii("PK") + bytes(3, 4)
        assertIs<AttachmentCheck.Rejected>(AttachmentValidator.validate("a.zip", null, zip, 100, mms))
        assertIs<AttachmentCheck.Ok>(AttachmentValidator.validate("a.zip", null, zip, 100, ProviderMedia.limits("email")))
    }

    @Test fun `every dot-separated extension is checked so a double extension cannot hide`() {
        val jpeg = bytes(0xFF, 0xD8, 0xFF, 0xE0)
        for (n in listOf("a.apk.jpg", "a.jpg.SH", "a.html.jpg")) {
            assertIs<AttachmentCheck.Rejected>(AttachmentValidator.validate(n, null, jpeg, 10, mms), n)
        }
    }

    @Test fun `missing second byte cannot complete an MPEG sync word`() {
        val truncated = bytes(0xFF)
        assertNull(AttachmentValidator.sniff(truncated))
        assertIs<AttachmentCheck.Rejected>(AttachmentValidator.validate("clip.mp3", "audio/mpeg", truncated, 1, mms))
        assertEquals("audio/mpeg", AttachmentValidator.sniff(bytes(0xFF, 0xFB, 0x90, 0x64))?.mime)
    }
}
