package ai.droidcommand.communications;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

public final class DraftOnlySmsRoundTripChecks {
    private static final String CALLER = "com.victorious.bots";
    private static final String CONVERSATION = "abc0".repeat(8);
    private static final String CERT = "a".repeat(64);
    private static final String DRAFT = "dca-draft1234";
    private static final String STATUS = "dca-status123";
    private static final String MARK = "Fleet no-send test: synthetic-1";
    private static int checks;

    private static class Scenario {
        final AtomicReference<List<DraftOnlyOwnerConsent.Grant>> grants = new AtomicReference<>(List.of(
                grant("CREATE_DRAFTS"), grant("READ_MESSAGES")));
        final List<String> frames = new ArrayList<>();
        final DraftOnlyVictorSmsPeer peer = new DraftOnlyVictorSmsPeer(() ->
                new DraftOnlyVictorSmsPeer.Pairing("com.victorious.sms", "fixture-sms", CERT), pkg ->
                new DraftOnlyVictorSmsPeer.Installed(123, List.of(CERT)));
        Runnable duringStage = () -> {};
        Runnable duringStatus = () -> {};
        String stagedId = DRAFT;
        boolean noStageReply;
        final DraftOnlySmsRoundTrip session = new DraftOnlySmsRoundTrip(peer, grants::get, () -> 100L,
                frame -> {
                    var expected = frame.peer();
                    String request = frame.body();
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
                            + expected.requestId() + "\",\"node_id\":\"fixture-sms\",\"ok\":true,\"result\":{" + result + "}}");
                });
    }

    private static DraftOnlyOwnerConsent.Grant grant(String permission) {
        return new DraftOnlyOwnerConsent.Grant(CALLER, null, Set.of("c:" + CONVERSATION),
                Set.of(permission), null, false, false);
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        checks++;
    }

    public static void main(String[] args) {
        Scenario a = new Scenario();
        check(a.session.status(STATUS, DRAFT) == null && a.frames.isEmpty(), "no read before confirmed stage");
        check(a.session.stage(DRAFT, "bcd0".repeat(8), MARK) == null && a.frames.isEmpty(), "out-of-scope stage");
        check(a.session.stage(DRAFT, CONVERSATION, "ordinary text") == null && a.frames.isEmpty(), "invalid marker never reaches exchange");
        check(DRAFT.equals(a.session.stage(DRAFT, CONVERSATION, MARK)), "one verified synthetic stage");
        check(a.session.stage("dca-another12", CONVERSATION, MARK) == null && a.frames.size() == 1, "no second stage");
        check(a.session.status(STATUS, "dca-other123") == null && a.frames.size() == 1, "no other draft lookup");
        check(a.session.status(STATUS, DRAFT) == DraftOnlySmsReceipt.Status.OWNER_DECLINED && a.frames.size() == 2,
                "correlated decline from mock exchange");
        a.grants.set(List.of());
        check(a.session.status(STATUS, DRAFT) == null && a.frames.size() == 2, "revocation blocks fresh status");

        Scenario b = new Scenario();
        b.duringStage = () -> b.grants.set(List.of(grant("READ_MESSAGES")));
        check(b.session.stage(DRAFT, CONVERSATION, MARK) == null && b.frames.size() == 1, "revoked staging receipt is withheld");
        check(b.session.status(STATUS, DRAFT) == null && b.frames.size() == 1, "withheld stage never unlocks status");

        Scenario c = new Scenario();
        check(DRAFT.equals(c.session.stage(DRAFT, CONVERSATION, MARK)), "confirmed before read revocation");
        c.duringStatus = () -> c.grants.set(List.of());
        check(c.session.status(STATUS, DRAFT) == null && c.frames.size() == 2, "late reply after read revocation is withheld");

        Scenario d = new Scenario();
        d.noStageReply = true;
        check(d.session.stage(DRAFT, CONVERSATION, MARK) == null, "missing acknowledgement");
        check(d.session.stage(DRAFT, CONVERSATION, MARK) == null && d.frames.size() == 1, "no retry after uncertainty");

        Scenario e = new Scenario();
        e.stagedId = "dca-unrelated";
        check(e.session.stage(DRAFT, CONVERSATION, MARK) == null, "mismatched acknowledgement");
        check(e.session.status(STATUS, DRAFT) == null && e.frames.size() == 1, "wrong receipt never unlocks readback");
        System.out.println(checks + " synthetic no-send round-trip host checks passed");
    }
}
