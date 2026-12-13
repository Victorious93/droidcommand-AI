package ai.droidcommand.communications;

import java.util.List;

public final class DraftOnlySmsRequestChecks {
    private static final String CERT = "a".repeat(64);
    private static final String REQUEST = "dca-12345678";
    private static final String DRAFT = "dca-abcdefgh";
    private static final String CONVERSATION = "abc0".repeat(8);
    private static final String PREFIX = "{\"protocol_major\":1,\"request_id\":\"" + REQUEST
            + "\",\"target_node_id\":\"fixture-sms\",";
    private static int checks;

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        checks++;
    }

    public static void main(String[] args) {
        var peer = new DraftOnlyVictorSmsPeer(() -> new DraftOnlyVictorSmsPeer.Pairing(
                "com.victorious.sms", "fixture-sms", CERT),
                p -> new DraftOnlyVictorSmsPeer.Installed(123, List.of(CERT)));
        var expected = peer.beforeConnect(REQUEST);
        String body = "Fleet no-send test: fixture-1";
        String stage = DraftOnlySmsRequest.stage(expected, CONVERSATION, DRAFT, body).body();
        check((PREFIX + "\"operation\":\"message.draft.from_archive\",\"parameters\":{\"conversation\":\""
                + CONVERSATION + "\",\"draftId\":\"" + DRAFT + "\",\"body\":\"" + body + "\",\"channel\":\"sms\"}}")
                .equals(stage), "exact synthetic stage wire shape");
        check((PREFIX + "\"operation\":\"comms.conversations.list\",\"parameters\":{\"conversation\":\""
                + CONVERSATION + "\"}}").equals(DraftOnlySmsRequest.list(expected, CONVERSATION).body()),
                "exact conversation lookup never sends wide-list parameters");
        check(DraftOnlySmsRequest.list(expected, "") == null
                && DraftOnlySmsRequest.list(expected, "A".repeat(32)) == null,
                "bad exact selector cannot become an unfiltered request");
        check(DraftOnlySmsRequest.list(null, CONVERSATION) == null, "exact lookup still requires a verified peer");
        check((PREFIX + "\"operation\":\"message.draft.status\",\"parameters\":{\"draftId\":\"" + DRAFT + "\"}}")
                .equals(DraftOnlySmsRequest.status(expected, DRAFT).body()), "only draft reference in status request");
        for (String bad : List.of("ordinary text", body + "\"", body + "\n", body + " ", body + "a".repeat(35))) {
            check(DraftOnlySmsRequest.stage(expected, CONVERSATION, DRAFT, bad) == null,
                    "allow only a bounded synthetic marker");
        }
        check(DraftOnlySmsRequest.stage(expected, "phone-number", DRAFT, body) == null, "never a recipient field");
        check(DraftOnlySmsRequest.stage(expected, CONVERSATION.toUpperCase(java.util.Locale.ROOT), DRAFT, body) == null,
                "only exact saved conversation identifier");
        check(DraftOnlySmsRequest.stage(expected, CONVERSATION, DRAFT + "\"", body) == null, "refuse invalid stage draft id");
        check(DraftOnlySmsRequest.status(expected, "other-abcdefgh") == null, "refuse non-fixture draft id");
        check(DraftOnlySmsRequest.status(null, DRAFT) == null, "requires verified peer output");
        check(DraftOnlySmsRequest.stage(expected, CONVERSATION, DRAFT, null) == null, "refuse missing synthetic marker");
        System.out.println(checks + " synthetic request framing host checks passed");
    }
}
