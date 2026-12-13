package ai.droidcommand.communications;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

public final class DraftOnlySmsArchivePreviewChecks {
    private static final String CONVO = "ab12".repeat(8);
    private static final String CERT = "f1".repeat(32);
    private static final String RID = "dca-knownarc";
    private static final String BOTS = "com.victorious.bots";
    private static final String ROW = "{\"id\":\"" + CONVO + "\",\"title\":\"Synthetic fixture\",\"provider\":\"SMS\","
            + "\"is_group\":false,\"message_count\":1,\"last_ts\":1767614400000}";
    private static final String BODY = "{\"protocol_major\":1,\"request_id\":\"" + RID
            + "\",\"node_id\":\"fixture-sms\",\"ok\":true,\"result\":{\"count\":1,\"truncated\":false,\"conversations\":[" + ROW + "]}}";
    private static int checks;

    static String resultFor(String conversation) {
        return "\"count\":1,\"truncated\":false,\"conversations\":[" + ROW.replace(CONVO, conversation) + "]";
    }

    public static void main(String[] args) {
        var grants = new AtomicReference<>(List.of(grant(Set.of("c:" + CONVO))));
        var frame = new AtomicReference<>(BODY);
        var verified = new AtomicReference<>(true);
        var beforeReceipt = new AtomicReference<Runnable>(() -> {});
        var peer = new DraftOnlyVictorSmsPeer(
                () -> new DraftOnlyVictorSmsPeer.Pairing("com.victorious.sms", "fixture-sms", CERT),
                ignored -> new DraftOnlyVictorSmsPeer.Installed(72, List.of(CERT)));
        int[] calls = {0};
        var trip = new DraftOnlySmsRoundTrip(peer, grants::get, () -> 10L, bind -> {
            var dispatched = new AtomicReference<DraftOnlySmsRequest.Frame>();
            if (!bind.dispatch(bind.packageName(), bind.serviceClassName(), dispatched::set)) return null;
            calls[0]++;
            check(dispatched.get().body().contains("\"parameters\":{\"conversation\":\"" + CONVO + "\"}"),
                    "only exact ID goes to VictorSMS");
            beforeReceipt.get().run();
            return new DraftOnlySmsRoundTrip.Reply(72, frame.get());
        });
        check(CONVO.equals(trip.list(verified::get, RID, CONVO)), "only the requested synthetic identifier is projected");
        int previous = calls[0];
        check(trip.list(verified::get, RID, "0".repeat(32)) == null && calls[0] == previous, "wrong selection refused before dispatch");
        check(trip.list(verified::get, RID, null) == null && calls[0] == previous, "missing selection cannot enumerate");
        for (String wrong : List.of(
                BODY.replace(CONVO, "0".repeat(32)),
                BODY.replace("\"count\":1", "\"count\":2"),
                BODY.replace("\"truncated\":false", "\"truncated\":true"),
                BODY.replace("\"message_count\":1", "\"message_count\":2"),
                BODY.replace("1767614400000", "1767614400001"),
                BODY.replace("\"SMS\"", "\"email\""),
                BODY.replace("\"is_group\":false", "\"is_group\":true"),
                BODY.replace(ROW + "]", ROW + "," + ROW + "]"),
                BODY.replace("\"title\":", "\"body\":"),
                BODY.replace(RID, "dca-otherarc"))) {
            frame.set(wrong);
            check(trip.list(verified::get, RID, CONVO) == null, "unexpected result is never projected");
        }
        frame.set(BODY);
        beforeReceipt.set(() -> grants.set(List.of()));
        check(trip.list(verified::get, RID, CONVO) == null, "revoked owner grant suppresses reply");
        grants.set(List.of(grant(Set.of("c:" + CONVO))));
        beforeReceipt.set(() -> verified.set(false));
        check(trip.list(verified::get, RID, CONVO) == null, "revoked caller pairing suppresses reply");
        System.out.println(checks + " exact archive preview host checks passed");
    }

    private static DraftOnlyOwnerConsent.Grant grant(Set<String> target) {
        return new DraftOnlyOwnerConsent.Grant(BOTS, null, target, Set.of("READ_MESSAGES"), null, false, false);
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        checks++;
    }
}
