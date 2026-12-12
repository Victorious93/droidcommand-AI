package ai.droidcommand.communications;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

final class DraftOnlyVictorSmsPeerChecks {
    private static final String SMS = "com.victorious.sms";
    private static final String CERT = "a".repeat(64);
    private static final String OTHER = "b".repeat(64);
    private static final int UID = 10102;

    public static void main(String[] args) {
        var pairing = new AtomicReference<>(new DraftOnlyVictorSmsPeer.Pairing(SMS, "victorsms", CERT));
        var installed = new AtomicReference<>(new DraftOnlyVictorSmsPeer.Installed(UID, List.of(CERT)));
        var peer = new DraftOnlyVictorSmsPeer(pairing::get, pkg -> SMS.equals(pkg) ? installed.get() : null);
        var expected = peer.beforeConnect("dca-check123");
        if (expected == null || expected.uid() != UID || !SMS.equals(expected.packageName()))
            throw new AssertionError("paired install must be selected");
        check(peer.acceptReply(expected, UID, 1, "victorsms", "dca-check123"), true);
        check(peer.acceptReply(expected, UID + 1, 1, "victorsms", "dca-check123"), false);
        check(peer.acceptReply(expected, UID, 2, "victorsms", "dca-check123"), false);
        check(peer.acceptReply(expected, UID, 1, "other", "dca-check123"), false);
        check(peer.acceptReply(expected, UID, 1, "victorsms", "dca-checkBAD"), false);
        installed.set(new DraftOnlyVictorSmsPeer.Installed(UID, List.of(CERT, OTHER)));
        check(peer.beforeConnect("dca-check123") != null, false);
        installed.set(new DraftOnlyVictorSmsPeer.Installed(UID, List.of(OTHER)));
        check(peer.beforeConnect("dca-check123") != null, false);
        installed.set(new DraftOnlyVictorSmsPeer.Installed(UID + 1, List.of(CERT)));
        check(peer.acceptReply(expected, UID, 1, "victorsms", "dca-check123"), false);
        installed.set(new DraftOnlyVictorSmsPeer.Installed(UID, List.of(CERT)));
        pairing.set(new DraftOnlyVictorSmsPeer.Pairing("com.example.not_sms", "victorsms", CERT));
        check(peer.beforeConnect("dca-check123") != null, false);
        pairing.set(null);
        check(peer.beforeConnect("dca-check123") != null, false);
        check(peer.acceptReply(expected, UID, 1, "victorsms", "dca-check123"), false);
        System.out.println("12 draft-only VictorSMS peer checks passed");
    }

    private static void check(boolean actual, boolean expected) {
        if (actual != expected) throw new AssertionError("wrong peer verification result");
    }
}
