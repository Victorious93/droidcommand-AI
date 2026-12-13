package ai.droidcommand.communications;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

public final class DraftOnlySmsRoundTripChecks {
    private static final String CALLER = "com.victorious.bots";
    private static final String CONVERSATION = "abc0".repeat(8);
    private static final String CERT = "a".repeat(64);
    private static final String PREVIEW = "dca-preview12";
    private static final String DRAFT = "dca-draft1234";
    private static final String STATUS = "dca-status123";
    private static final String MARK = "Fleet no-send test: synthetic-1";
    private static int checks;

    private static class Scenario {
        final AtomicReference<List<DraftOnlyOwnerConsent.Grant>> grants = new AtomicReference<>(List.of(
                grant("CREATE_DRAFTS"), grant("READ_MESSAGES")));
        final List<String> frames = new ArrayList<>();
        final AtomicReference<DraftOnlyVictorSmsPeer.Pairing> pairing = new AtomicReference<>(
                new DraftOnlyVictorSmsPeer.Pairing("com.victorious.sms", "fixture-sms", CERT));
        final DraftOnlyVictorSmsPeer peer = new DraftOnlyVictorSmsPeer(pairing::get, pkg ->
                new DraftOnlyVictorSmsPeer.Installed(123, List.of(CERT)));
        Runnable duringStage = () -> {};
        Runnable duringStatus = () -> {};
        Runnable onConnect = () -> {};
        boolean wrongService;
        boolean skipDispatch;
        DraftOnlySmsBindGate lastBinding;
        String stagedId = DRAFT;
        boolean noStageReply;
        final DraftOnlySmsRoundTrip session = new DraftOnlySmsRoundTrip(peer, grants::get, () -> 100L,
                binding -> {
                    lastBinding = binding;
                    onConnect.run();
                    var sent = new AtomicReference<DraftOnlySmsRequest.Frame>();
                    if (!skipDispatch && !binding.dispatch(binding.packageName(),
                            wrongService ? "com.victorious.sms.WrongService" : binding.serviceClassName(), sent::set))
                        return null;
                    var frame = sent.get();
                    if (frame == null) {
                        return new DraftOnlySmsRoundTrip.Reply(123, "{\"protocol_major\":1,\"request_id\":\""
                                + DRAFT + "\",\"node_id\":\"fixture-sms\",\"ok\":true,\"result\":{\"draftId\":\""
                                + DRAFT + "\",\"state\":\"received\"}}");
                    }
                    var expected = frame.peer();
                    String request = frame.body();
                    if (request.contains("\"comms.conversations.list\"")) {
                        return new DraftOnlySmsRoundTrip.Reply(123, "{\"protocol_major\":1,\"request_id\":\""
                                + expected.requestId() + "\",\"node_id\":\"fixture-sms\",\"ok\":true,\"result\":{"
                                + DraftOnlySmsArchivePreviewChecks.resultFor(CONVERSATION) + "}}");
                    }
                    frames.add(request);
                    final boolean stage = request.contains("\"message.draft.from_archive\"");
                    if (stage) {
                        duringStage.run();
                        if (noStageReply) return null;
                    } else duringStatus.run();
                    String result = stage
                            ? "\"draftId\":\"" + stagedId + "\",\"state\":\"received\""
                            : "\"draftId\":\"" + DRAFT + "\",\"state\":\"declined\",\"review_outcome\":\"owner_declined\"";
                    return new DraftOnlySmsRoundTrip.Reply(123, "{\"protocol_major\":1,\"request_id\":\""
                            + expected.requestId() + "\",\"node_id\":\"" + expected.nodeId() + "\",\"ok\":true,\"result\":{" + result + "}}");
                });
    }

    private static Scenario ready() {
        var scenario = new Scenario();
        if (!CONVERSATION.equals(scenario.session.list(() -> true, PREVIEW, CONVERSATION)))
            throw new AssertionError("fixture preview setup failed");
        return scenario;
    }

    private static DraftOnlyOwnerConsent.Grant grant(String permission) {
        return new DraftOnlyOwnerConsent.Grant(CALLER, null, Set.of("c:" + CONVERSATION),
                Set.of(permission), null, false, false);
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        checks++;
    }

    public static void main(String[] args) throws InterruptedException {
        Scenario a = new Scenario();
        check(a.session.status(() -> true, STATUS, DRAFT) == null && a.frames.isEmpty(), "no read before confirmed stage");
        check(a.session.stage(() -> true, DRAFT, "bcd0".repeat(8), MARK) == null && a.frames.isEmpty(), "out-of-scope stage");
        check(a.session.stage(() -> true, DRAFT, CONVERSATION, "ordinary text") == null && a.frames.isEmpty(), "invalid marker never reaches exchange");
        check(a.session.stage(() -> true, DRAFT, CONVERSATION, MARK) == null && a.frames.isEmpty(),
                "a direct stage cannot skip the synthetic archive proof");
        check(CONVERSATION.equals(a.session.list(() -> true, PREVIEW, CONVERSATION)), "exact preview available");
        check(a.session.stage(() -> true, PREVIEW, CONVERSATION, MARK) == null && a.frames.isEmpty(),
                "preview request ID cannot be reused for a draft");
        check(DRAFT.equals(a.session.stage(() -> true, DRAFT, CONVERSATION, MARK)), "one verified synthetic stage");
        check(a.session.stage(() -> true, "dca-another12", CONVERSATION, MARK) == null && a.frames.size() == 1, "no second stage");
        check(a.session.status(() -> true, STATUS, "dca-other123") == null && a.frames.size() == 1, "no other draft lookup");
        check(a.session.status(() -> true, STATUS, DRAFT) == DraftOnlySmsReceipt.Status.OWNER_DECLINED && a.frames.size() == 2,
                "correlated decline from mock exchange");
        a.grants.set(List.of());
        check(a.session.status(() -> true, STATUS, DRAFT) == null && a.frames.size() == 2, "revocation blocks fresh status");

        Scenario b = ready();
        b.duringStage = () -> b.grants.set(List.of(grant("READ_MESSAGES")));
        check(b.session.stage(() -> true, DRAFT, CONVERSATION, MARK) == null && b.frames.size() == 1, "revoked staging receipt is withheld");
        check(b.session.status(() -> true, STATUS, DRAFT) == null && b.frames.size() == 1, "withheld stage never unlocks status");

        Scenario c = ready();
        check(DRAFT.equals(c.session.stage(() -> true, DRAFT, CONVERSATION, MARK)), "confirmed before read revocation");
        c.duringStatus = () -> c.grants.set(List.of());
        check(c.session.status(() -> true, STATUS, DRAFT) == null && c.frames.size() == 2, "late reply after read revocation is withheld");

        Scenario d = ready();
        d.noStageReply = true;
        check(d.session.stage(() -> true, DRAFT, CONVERSATION, MARK) == null, "missing acknowledgement");
        check(d.session.stage(() -> true, DRAFT, CONVERSATION, MARK) == null && d.frames.size() == 1, "no retry after uncertainty");

        Scenario e = ready();
        e.stagedId = "dca-unrelated";
        check(e.session.stage(() -> true, DRAFT, CONVERSATION, MARK) == null, "mismatched acknowledgement");
        check(e.session.status(() -> true, STATUS, DRAFT) == null && e.frames.size() == 1, "wrong receipt never unlocks readback");
        Scenario f = ready();
        f.onConnect = () -> f.grants.set(List.of());
        check(f.session.stage(() -> true, DRAFT, CONVERSATION, MARK) == null && f.frames.isEmpty(),
                "consent revoked during bind prevents any transport send");
        f.grants.set(List.of(grant("CREATE_DRAFTS")));
        check(!f.lastBinding.dispatch("com.victorious.sms", "com.victorious.sms.bridge.BridgeService",
                ignored -> { throw new AssertionError("closed binding sent"); }), "late callback cannot send");
        Scenario g = ready();
        g.onConnect = () -> g.pairing.set(null);
        check(g.session.stage(() -> true, DRAFT, CONVERSATION, MARK) == null && g.frames.isEmpty(),
                "pairing revoked during bind prevents any transport send");
        Scenario h = ready();
        h.wrongService = true;
        check(h.session.stage(() -> true, DRAFT, CONVERSATION, MARK) == null && h.frames.isEmpty(), "unexpected service refused");
        check("com.victorious.sms".equals(h.lastBinding.packageName())
                && "com.victorious.sms.bridge.BridgeService".equals(h.lastBinding.serviceClassName())
                && "com.victorious.sms.action.BRIDGE".equals(h.lastBinding.action()), "exact receiver component");
        Scenario i = ready();
        i.skipDispatch = true;
        check(i.session.stage(() -> true, DRAFT, CONVERSATION, MARK) == null && i.frames.isEmpty(),
                "a reply without a dispatch does not confirm receipt");
        Scenario j = ready();
        check(DRAFT.equals(j.session.stage(() -> true, DRAFT, CONVERSATION, MARK)), "stage before delayed status");
        j.onConnect = () -> j.grants.set(List.of());
        check(j.session.status(() -> true, STATUS, DRAFT) == null && j.frames.size() == 1,
                "status consent revoked before dispatch");
        var expected = j.peer.beforeConnect(STATUS);
        var workerGate = new DraftOnlySmsBindGate(DraftOnlySmsRequest.status(expected, DRAFT), () -> true);
        var ordinaryCallback = new AtomicReference<Boolean>();
        var other = new Thread(() -> ordinaryCallback.set(workerGate.dispatch(
                workerGate.packageName(), workerGate.serviceClassName(), ignored -> {})));
        other.start();
        other.join();
        check(Boolean.FALSE.equals(ordinaryCallback.get()), "callback thread cannot dispatch");
        check(workerGate.dispatch(workerGate.packageName(), workerGate.serviceClassName(), ignored -> {}),
                "the calling worker can dispatch exactly once");
        check(!workerGate.dispatch(workerGate.packageName(), workerGate.serviceClassName(), ignored -> {}),
                "duplicate connection cannot dispatch again");
        var wrongArchive = ready();
        wrongArchive.grants.set(List.of(new DraftOnlyOwnerConsent.Grant(CALLER, null, Set.of("c:" + "0".repeat(32)),
                Set.of("CREATE_DRAFTS"), null, false, false), grant("READ_MESSAGES")));
        check(wrongArchive.session.stage(() -> true, DRAFT, "0".repeat(32), MARK) == null
                && wrongArchive.frames.isEmpty(), "grant for a different conversation cannot substitute for preview");

        var stale = ready();
        stale.grants.set(List.of(grant("CREATE_DRAFTS")));
        check(stale.session.stage(() -> true, DRAFT, CONVERSATION, MARK) == null && stale.frames.isEmpty(),
                "current archive read grant is required even with a draft grant");
        var whileBinding = ready();
        whileBinding.onConnect = () -> whileBinding.grants.set(List.of(grant("CREATE_DRAFTS")));
        check(whileBinding.session.stage(() -> true, DRAFT, CONVERSATION, MARK) == null
                && whileBinding.frames.isEmpty(), "lost archive consent stops stage during bind");
        var replacement = ready();
        replacement.pairing.set(new DraftOnlyVictorSmsPeer.Pairing("com.victorious.sms", "another-node", CERT));
        check(replacement.session.stage(() -> true, DRAFT, CONVERSATION, MARK) == null
                && replacement.frames.isEmpty(), "a different receiver cannot reuse the old preview");
        var redirectedStatus = ready();
        check(DRAFT.equals(redirectedStatus.session.stage(() -> true, DRAFT, CONVERSATION, MARK)),
                "confirmed stage before changing receiver");
        redirectedStatus.pairing.set(new DraftOnlyVictorSmsPeer.Pairing("com.victorious.sms", "another-node", CERT));
        check(redirectedStatus.session.statusForConversation(() -> true, STATUS, DRAFT, CONVERSATION) == null
                && redirectedStatus.frames.size() == 1,
                "replacement pairing cannot receive a status request for the previous receiver's draft");
        var failedRefresh = ready();
        check(failedRefresh.session.list(() -> true, PREVIEW, "0".repeat(32)) == null, "failed new lookup");
        check(failedRefresh.session.stage(() -> true, DRAFT, CONVERSATION, MARK) == null
                && failedRefresh.frames.isEmpty(), "failed refresh invalidates old proof");
        System.out.println(checks + " synthetic no-send round-trip host checks passed");
    }
}
