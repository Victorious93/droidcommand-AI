package ai.droidcommand.security

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CheckThisTest {
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + "....IHDR....IEND".toByteArray() + byteArrayOf(0xAE.toByte(), 0x42, 0x60, 0x82.toByte())
    private val zipApk = byteArrayOf(0x50, 0x4B, 0x03, 0x04) + "....AndroidManifest.xml....classes.dex".toByteArray()

    private fun ids(f: List<PhoneSecurityFinding>) = f.associate { it.id to it.result }

    @Test
    fun knownVectors() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", CheckThis.sha256(ByteArray(0)))
        // VirusTotal's documented id form: urlsafe base64 of the URL with "=" padding stripped.
        assertEquals("aHR0cDovL3d3dy52aXJ1c3RvdGFsLmNvbS8", CheckThis.vtUrlId("http://www.virustotal.com/"))
    }

    @Test
    fun findsTheLinkInText() {
        assertEquals("https://example.com/a?b=1", CheckThis.firstLink("look at this https://example.com/a?b=1."))
        assertEquals("https://example.com/x", CheckThis.firstLink(" example.com/x "))
        assertNull(CheckThis.firstLink("hello there"))
    }

    @Test
    fun plainHttpsLinkIsGood() {
        val f = CheckThis.linkFindings("https://www.example.com/page")
        assertEquals(mapOf("link_shape" to CheckResult.GOOD), ids(f))
        assertTrue(f.single().detail.contains("www.example.com"))
    }

    @Test
    fun phishingTricksAreFlagged() {
        val at = ids(CheckThis.linkFindings("https://paypal.com@evil.example/login"))
        assertEquals(CheckResult.RISK, at["link_userinfo"])
        assertEquals(CheckResult.ATTENTION, ids(CheckThis.linkFindings("http://192.168.4.20/x"))["link_ip"])
        assertEquals(CheckResult.INFO, ids(CheckThis.linkFindings("http://192.168.4.20/x"))["link_http"])
        assertEquals(CheckResult.ATTENTION, ids(CheckThis.linkFindings("https://xn--pypal-4ve.com/"))["link_lookalike"])
        assertEquals(CheckResult.INFO, ids(CheckThis.linkFindings("https://bit.ly/3abc"))["link_short"])
        assertEquals(CheckResult.ATTENTION, ids(CheckThis.linkFindings("https://files.example/update.apk"))["link_apk"])
        assertEquals(CheckResult.ATTENTION, ids(CheckThis.linkFindings("javascript:alert(1)"))["link_scheme"])
        val deep = CheckThis.linkFindings("https://login.bank.com.secure.verify.example.net/")
        assertTrue(deep.single { it.id == "link_deep" }.detail.contains("example.net"))
    }

    @Test
    fun sniffsRealTypes() {
        assertEquals(SharedKind.IMAGE, CheckThis.sniff(png))
        assertEquals(SharedKind.APK, CheckThis.sniff(zipApk))
        assertEquals(SharedKind.ZIP, CheckThis.sniff(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 1, 2)))
        assertEquals(SharedKind.PDF, CheckThis.sniff("%PDF-1.7".toByteArray()))
        assertEquals(SharedKind.PROGRAM, CheckThis.sniff(byteArrayOf(0x7F, 0x45, 0x4C, 0x46, 2)))
    }

    @Test
    fun appPretendingToBeAPictureIsARisk() {
        val f = CheckThis.fileFindings("holiday.jpg", "image/jpeg", zipApk)
        val type = f.single { it.id == "file_type" }
        assertEquals(CheckResult.RISK, type.result)
        assertEquals("It's named or sent as a picture, but it's really an Android app.", type.detail)
    }

    @Test
    fun cleanPictureAndHiddenPayload() {
        assertEquals(CheckResult.GOOD, ids(CheckThis.fileFindings("a.png", "image/png", png))["file_image"])
        val stuffed = png + byteArrayOf(0x50, 0x4B, 0x03, 0x04) + ByteArray(40)
        assertEquals(CheckResult.RISK, ids(CheckThis.fileFindings("a.png", "image/png", stuffed))["file_image"])
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 0xFF.toByte(), 0xD9.toByte())
        assertEquals(CheckResult.GOOD, ids(CheckThis.fileFindings("b.jpg", null, jpeg))["file_image"])
    }

    @Test
    fun pdfScriptsAreFlagged() {
        val clean = CheckThis.fileFindings("r.pdf", "application/pdf", "%PDF-1.7 /Type /Catalog".toByteArray())
        assertEquals(CheckResult.GOOD, ids(clean)["file_pdf"])
        val bad = CheckThis.fileFindings("r.pdf", "application/pdf", "%PDF-1.7 /OpenAction 5 0 R /JavaScript (x)".toByteArray()).single { it.id == "file_pdf" }
        assertEquals(CheckResult.ATTENTION, bad.result)
        assertEquals("This PDF runs scripts, acts when opened. Most PDFs don't. Open it only in a viewer that blocks scripts.", bad.detail)
    }

    @Test
    fun readsVirusTotalReports() {
        val body = """{"data":{"id":"x","attributes":{"last_analysis_stats":{"malicious":12,"suspicious":1,"harmless":0,"undetected":50,"timeout":3},"popular_threat_classification":{"suggested_threat_label":"trojan.joker"}}}}"""
        val v = CheckThis.readReport(200, body)
        assertTrue(v.known)
        assertEquals(CheckResult.RISK, v.finding.result)
        assertEquals("12 of 63 engines call this harmful. It's known as trojan.joker.", v.finding.detail)
        val clean = CheckThis.readReport(200, """{"data":{"attributes":{"last_analysis_stats":{"malicious":0,"suspicious":0,"harmless":70,"undetected":2}}}}""")
        assertEquals(CheckResult.GOOD, clean.finding.result)
        val one = CheckThis.readReport(200, """{"data":{"attributes":{"last_analysis_stats":{"malicious":1,"undetected":60}}}}""")
        assertEquals(CheckResult.ATTENTION, one.finding.result)
        assertFalse(CheckThis.readReport(404, "{}").known)
        assertTrue(CheckThis.readReport(401, "").finding.detail.contains("key"))
        assertTrue(CheckThis.readReport(429, "").finding.detail.contains("limit"))
        assertEquals(CheckResult.UNKNOWN, CheckThis.readReport(200, "not json").finding.result)
    }

    @Test
    fun readsAnalyses() {
        assertNull(CheckThis.readAnalysis(200, """{"data":{"attributes":{"status":"queued"}}}"""))
        val done = CheckThis.readAnalysis(200, """{"data":{"attributes":{"status":"completed","stats":{"malicious":0,"harmless":5,"undetected":60}}}}""")
        assertEquals(CheckResult.GOOD, done?.finding?.result)
        assertEquals("abc==", CheckThis.readAnalysisId(200, """{"data":{"type":"analysis","id":"abc=="}}"""))
        assertNull(CheckThis.readAnalysisId(400, """{"data":{"id":"abc"}}"""))
    }
}
