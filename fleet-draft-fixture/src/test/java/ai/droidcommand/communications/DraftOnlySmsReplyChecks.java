package ai.droidcommand.communications;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

public final class DraftOnlySmsReplyChecks {
    private static final String ID = "dca-12345678";
    private static final String NODE = "fixture-sms";
    private static final String CERT = "a".repeat(64);
    private static final String BASE = "{\"protocol_major\":1,\"request_id\":\"" + ID +
            "\",\"node_id\":\"" + NODE + "\",";
    private static final String OK = BASE + "\"ok\":true,\"result\":{\"state\":\"declined\"}}";
    private static final String ERROR = BASE +
            "\"ok\":false,\"error\":{\"category\":\"permission_denied\",\"message\":\"not authorized\",\"code\":\"permission_denied\"}}";
    private static int checks;

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        checks++;
    }

    public static void main(String[] args) {
        var pairing = new AtomicReference<>(new DraftOnlyVictorSmsPeer.Pairing(
                "com.victorious.sms", NODE, CERT));
        var peer = new DraftOnlyVictorSmsPeer(pairing::get,
                unused -> new DraftOnlyVictorSmsPeer.Installed(123, List.of(CERT)));
        var expected = peer.beforeConnect(ID);
        check(DraftOnlySmsReply.accept(peer, expected, 123, OK) ==
                DraftOnlySmsReply.Outcome.RESULT, "authenticated result");
        check(DraftOnlySmsReply.accept(peer, expected, 123, ERROR) ==
                DraftOnlySmsReply.Outcome.ERROR, "authenticated error is not a result");
        for (String malformed : List.of(
                OK.replace("\"ok\":true", "\"ok\":\"true\""),
                OK.replace("\"ok\":true", "\"ok\":false,\"ok\":true"),
                OK.replace("\"protocol_major\":1", "\"protocol_major\":1.0"),
                OK.replace("\"result\":{", "\"error\":{},\"result\":{"),
                OK.replace("{\"state\":\"declined\"}", "[]"),
                OK.replace("{\"state\":\"declined\"}", "{\"state\":\"received\",\"state\":\"declined\"}"),
                OK.replace("{\"state\":\"declined\"}", "{\"nested\":".repeat(30) + "0" + "}".repeat(30)),
                OK + " {}",
                OK + " ".repeat(65_537),
                ERROR.replace("\"message\":\"not authorized\",", ""),
                ERROR.replace("\"code\":\"permission_denied\"", "\"code\":\"not_found\""),
                OK.replace(ID, "dca-87654321"), OK.replace(NODE, "other"),
                OK.replace("\"node_id\"", "\"unknown\""))) {
            check(DraftOnlySmsReply.accept(peer, expected, 123, malformed) == null, "reject malformed or mismatched input");
        }
        check(DraftOnlySmsReply.accept(peer, expected, 124, OK) == null, "reject wrong OS UID");
        pairing.set(null);
        check(DraftOnlySmsReply.accept(peer, expected, 123, OK) == null, "reject revoked pairing");
        System.out.println(checks + " strict reply envelope host checks passed");
    }
}
