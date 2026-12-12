package ai.droidcommand.communications;

import java.util.concurrent.atomic.AtomicReference;

public final class DraftOnlyAndroidSmsPairingChecks {
    private static final String SMS = "com.victorious.sms";
    private static final String CERT = "a".repeat(64);
    private static final String ENTRY = entry(SMS, "phone-sms");
    private static int checked;

    public static void main(String[] args) {
        var state = new AtomicReference<>(doc(ENTRY));
        var source = new DraftOnlyAndroidSmsPairing(state::get);
        var expected = new DraftOnlyVictorSmsPeer.Pairing(SMS, "phone-sms", CERT);
        check(expected.equals(source.get()), "reads canonical existing owner pairing");
        state.set(doc(entry("com.victorious.bots", "bots") + "," + ENTRY));
        check(expected.equals(source.get()), "selects only VictorSMS");
        state.set(doc(ENTRY.replace("}", ",\"action\":\"com.victorious.sms.action.BRIDGE\"}")));
        check(expected.equals(source.get()), "accepts only the pinned explicit action");
        state.set(doc(ENTRY.replace("}", ",\"action\":\"com.victorious.sms.action.OTHER\"}")));
        check(source.get() == null, "refuses endpoint override");
        state.set(doc(ENTRY.replace("}", ",\"action\":null}")));
        check(expected.equals(source.get()), "supports codec's optional null action");
        for (String invalid : new String[] {
                doc(ENTRY + "," + entry(SMS, "other")),
                doc(ENTRY + "," + entry("com.victorious.bots", "phone-sms")),
                doc(ENTRY.replace("{", "{\"package\":\"com.other.app\",")),
                doc(ENTRY.replace("\"phone-sms\"", "123")),
                doc(ENTRY + ",{\"package\":\"com.other.app\"}"),
                doc(ENTRY.replace(CERT, CERT.toUpperCase(java.util.Locale.ROOT))),
                doc(ENTRY) + "{}",
                "{\"nodes\":[" + ENTRY + "],\"nodes\":[]}",
                doc(ENTRY) + " ".repeat(70_000),
        }) {
            state.set(invalid);
            check(source.get() == null, "rejects malformed or ambiguous pairing");
        }
        state.set(doc(""));
        check(source.get() == null, "next read observes revocation");
        state.set(null);
        check(source.get() == null, "missing preference refuses");
        check(new DraftOnlyAndroidSmsPairing(() -> { throw new ClassCastException(); }).get() == null,
              "wrong preference type refuses");
        System.out.println(checked + " pairing preference checks passed");
    }

    private static String entry(String pkg, String node) {
        return "{\"package\":\"" + pkg + "\",\"node_id\":\"" + node
                + "\",\"signing_cert_sha256\":\"" + CERT + "\"}";
    }

    private static String doc(String entries) { return "{\"nodes\":[" + entries + "]}"; }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        checked++;
    }
}
