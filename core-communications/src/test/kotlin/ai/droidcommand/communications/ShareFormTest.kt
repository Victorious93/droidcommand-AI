package ai.droidcommand.communications

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShareFormTest {
    private fun build(f: ShareForm) = ShareForms.build(f, 1_000L) { "id1" }
    private val base = ShareForm("conv-A", path = "/sdcard/DCIM/Cats", ops = setOf(FileOp.BROWSE, FileOp.SEND))

    @Test fun `a valid form builds a read-only, approval-required, expiring grant`() {
        val g = build(base).getOrThrow()
        assertTrue(g.readOnly && g.requireApproval)
        assertEquals(1_000L + 24 * 3_600_000L, g.expiresAtMs)
        assertEquals(ShareScope.Folder("/sdcard/DCIM/Cats", false), g.scopes.single())
        assertNull(g.allowedRecipients)
        assertNull(g.subject.botId)
    }

    @Test fun `read-only is derived from the operations so it can never contradict them`() {
        assertFalse(build(base.copy(ops = setOf(FileOp.MODIFY))).getOrThrow().readOnly)
        assertTrue(build(base.copy(ops = setOf(FileOp.READ, FileOp.SEND))).getOrThrow().readOnly)
    }

    @Test fun `every kind maps to the right scope`() {
        assertIs<ShareScope.File>(build(base.copy(kind = ShareKind.FILE, path = "/sdcard/a.jpg")).getOrThrow().scopes.single())
        assertEquals(true, (build(base.copy(kind = ShareKind.FOLDER_WITH_SUBFOLDERS)).getOrThrow().scopes.single() as ShareScope.Folder).subfolders)
    }

    @Test fun `refuses missing choices and unsafe input with a reason`() {
        assertTrue(build(base.copy(conversation = " ")).isFailure)
        assertTrue(build(base.copy(ops = emptySet())).isFailure)
        for (p in listOf("", "relative/path", "/a/../b", "/a/%2e%2e/b", "/")) assertTrue(build(base.copy(path = p)).isFailure, p)
        assertTrue(build(base.copy(ttlHours = 0)).isFailure)
        assertTrue(build(base.copy(ttlHours = ShareForms.MAX_TTL_HOURS + 1)).isFailure)
        assertTrue(build(base.copy(recipients = (1..21).joinToString(",") { "55500$it" })).isFailure)
    }

    @Test fun `no expiry, bot id and recipient parsing`() {
        val g = build(base.copy(ttlHours = null, botId = " bot1 ", recipients = "+15551230001, +15551230002\n+15551230001")).getOrThrow()
        assertNull(g.expiresAtMs)
        assertEquals("bot1", g.subject.botId)
        assertEquals(setOf("+15551230001", "+15551230002"), g.allowedRecipients)
    }

    @Test fun `a built grant is accepted by the engine and then works`() {
        val e = FileShareEngine(clock = { 2_000L })
        e.grant(build(base.copy(requireApproval = false, recipients = "+15551230001")).getOrThrow()).getOrThrow()
        val d = e.decide(ShareRequest(ShareSubject("conv-A"), FileOp.SEND, "/sdcard/DCIM/Cats/a.jpg", "+15551230001"))
        assertIs<ShareDecision.Allow>(d)
    }

    @Test fun `multiple folders are explicit and isolated by conversation`() {
        val g = build(base.copy(path = "/sdcard/A\n/sdcard/B\n/sdcard/A", requireApproval = false, botId = "bot1", recipients = "+15551230001")).getOrThrow()
        assertEquals(listOf(ShareScope.Folder("/sdcard/A"), ShareScope.Folder("/sdcard/B")), g.scopes)
        val e = FileShareEngine(clock = { 2_000L })
        e.grant(g).getOrThrow()
        fun ask(conv: String, bot: String, path: String) =
            e.decide(ShareRequest(ShareSubject(conv, bot), FileOp.SEND, path, "+15551230001"))
        assertIs<ShareDecision.Allow>(ask("conv-A", "bot1", "/sdcard/A/a.jpg"))
        assertIs<ShareDecision.Allow>(ask("conv-A", "bot1", "/sdcard/B/b.jpg"))
        assertIs<ShareDecision.Deny>(ask("conv-A", "bot1", "/sdcard/C/c.jpg"))
        assertIs<ShareDecision.Deny>(ask("conv-A", "bot1", "/sdcard/A/sub/a.jpg"))
        assertIs<ShareDecision.Deny>(ask("conv-B", "bot1", "/sdcard/A/a.jpg"))
        assertIs<ShareDecision.Deny>(ask("conv-A", "bot2", "/sdcard/B/b.jpg"))
        assertTrue(e.revoke(g.id))
        assertIs<ShareDecision.Deny>(ask("conv-A", "bot1", "/sdcard/B/b.jpg"))
    }

    @Test fun `one invalid folder rejects the entire selection`() {
        assertTrue(build(base.copy(path = "/sdcard/A\n/")).isFailure)
        assertTrue(build(base.copy(path = "/sdcard/A\n/sdcard/../secret")).isFailure)
        assertTrue(build(base.copy(path = (1..33).joinToString("\n") { "/sdcard/f$it" })).isFailure)
        assertTrue(build(base.copy(kind = ShareKind.FILE, path = "/sdcard/a.jpg\n/sdcard/b.jpg")).isFailure)
    }

    @Test fun `multiple picked folders stay read-only and retain explicit recursion choice`() {
        val a = "content://com.android.externalstorage.documents/tree/primary%3APictures%2FA"
        val b = "content://com.android.externalstorage.documents/tree/primary%3APictures%2FB"
        val form = base.copy(kind = ShareKind.TREE, path = "$a\n$b\n$a")
        val g = build(form).getOrThrow()
        assertEquals(2, g.scopes.size)
        assertTrue(g.scopes.all { it is ShareScope.Tree && !it.subfolders })
        assertTrue(build(form.copy(kind = ShareKind.TREE_WITH_SUBFOLDERS)).getOrThrow().scopes.all { it is ShareScope.Tree && it.subfolders })
        assertTrue(build(form.copy(ops = setOf(FileOp.MODIFY))).isFailure)
        assertTrue(build(form.copy(path = "$a\ninvalid")).isFailure)
    }

    @Test fun `verified recipient is pinned at grant creation`() {
        val recipient = "+15551230001"
        val g = build(base.copy(verifiedRecipient = recipient, requireApproval = false)).getOrThrow()
        assertEquals(setOf(recipient), g.allowedRecipients)
        val e = FileShareEngine(clock = { 1_000L })
        e.grant(g).getOrThrow()
        val file = "/sdcard/DCIM/Cats/a.jpg"
        val request = ShareRequest(ShareSubject("conv-A", contact = recipient), FileOp.SEND, file, recipient)
        assertIs<ShareDecision.Allow>(e.decide(request))
        val changed = "+15551230002"
        assertIs<ShareDecision.Deny>(e.decide(request.copy(subject = request.subject.copy(contact = changed), recipient = changed)))
        assertTrue(build(base.copy(verifiedRecipient = recipient, recipients = changed)).isFailure)
    }
}
