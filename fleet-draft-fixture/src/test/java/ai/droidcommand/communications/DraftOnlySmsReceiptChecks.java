package ai.droidcommand.communications;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

public final class DraftOnlySmsReceiptChecks {
    private static final String CERT = "a".repeat(64);
    private static final String REQUEST = "dca-12345678";
    private static final String DRAFT = "fixture-draft-1";
    private static final String RECEIPT = "\"draftId\":\"" + DRAFT + "\"";
    private static final String RECEIVED = RECEIPT + ",\"state\":\"received\"";
    private static final String DECLINED = RECEIPT + ",\"state\":\"declined\"";
    private static final String OWNER = DECLINED + ",\"review_outcome\":\"owner_declined\"";
    private static int checks;

    private static String frame(String fields) {
        return "{\"protocol_major\":1,\"request_id\":\"" + REQUEST
            + "\",\"node_id\":\"fixture-sms\",\"ok\":true,\"result\":{" + fields + "}}";
    }

    private static void check(boolean valid, String name) {
        if (!valid) throw new AssertionError(name);
        checks++;
    }

    public static void main(String[] args) {
        var pairing = new AtomicReference<>(new DraftOnlyVictorSmsPeer.Pairing(
                "com.victorious.sms", "fixture-sms", CERT));
        var peer = new DraftOnlyVictorSmsPeer(pairing::get, pkg ->
                new DraftOnlyVictorSmsPeer.Installed(123, List.of(CERT)));
        var expected = peer.beforeConnect(REQUEST);
        check(!DraftOnlySmsReceipt.stage(peer, expected, 123, "", frame(RECEIVED.replace(DRAFT, ""))),
                "empty draft identity refused");
        check(!DraftOnlySmsReceipt.stage(peer, expected, 123, " \u2003", frame(RECEIVED.replace(DRAFT, " \u2003"))),
                "unicode-whitespace draft identity refused");
        check(DraftOnlySmsReceipt.stage(peer, expected, 123, DRAFT, frame(RECEIVED)), "exact stage receipt");
        check(DraftOnlySmsReceipt.status(peer, expected, 123, DRAFT, frame(RECEIVED)) ==
                DraftOnlySmsReceipt.Status.AWAITING_OWNER, "awaiting owner");
        check(DraftOnlySmsReceipt.status(peer, expected, 123, DRAFT,
                frame(OWNER + ",\"detail\":\"Declined by the owner.\"")) ==
                DraftOnlySmsReceipt.Status.OWNER_DECLINED, "exact owner decline");
        check(DraftOnlySmsReceipt.status(peer, expected, 123, DRAFT,
                frame(DECLINED + ",\"review_outcome\":\"expired\"")) ==
                DraftOnlySmsReceipt.Status.EXPIRED, "expiry distinct from decline");
        for (String unsupported : List.of(
                OWNER.replace(DRAFT, "different-draft"), DECLINED,
                OWNER.replace("\"declined\"", "\"submitted\""),
                OWNER.replace("\"declined\"", "\"failed\""),
                OWNER.replace("\"declined\"", "\"unknown\""),
                OWNER.replace("\"declined\"", "\"received\""),
                OWNER.replace("\"owner_declined\"", "true"),
                OWNER + ",\"review_outcome\":\"owner_declined\"",
                OWNER + ",\"delivery_confirmed\":true", OWNER + ",\"detail\":null")) {
            check(DraftOnlySmsReceipt.status(peer, expected, 123, DRAFT, frame(unsupported)) == null,
                    "refuses ambiguous or out-of-scope status");
        }
        check(!DraftOnlySmsReceipt.stage(peer, expected, 123, DRAFT, frame(OWNER)), "decline not a stage acknowledgement");
        check(!DraftOnlySmsReceipt.stage(peer, expected, 123, DRAFT, frame(RECEIVED.replace(DRAFT, "other"))),
                "wrong returned draft cannot reserve status");
        check(DraftOnlySmsReceipt.status(peer, expected, 124, DRAFT, frame(OWNER)) == null, "wrong OS UID");
        check(DraftOnlySmsReceipt.status(peer, expected, 123, DRAFT,
                frame(OWNER).replace(REQUEST, "dca-87654321")) == null, "wrong request");
        pairing.set(null);
        check(DraftOnlySmsReceipt.status(peer, expected, 123, DRAFT, frame(OWNER)) == null, "revoked pair");
        System.out.println(checks + " synthetic draft receipt host checks passed");
    }
}
