package ai.droidcommand.communications;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

public final class DraftOnlyAndroidBotsPairingChecks {
    private static final String BOTS = "com.victorious.bots";
    private static final String CERT = "ab".repeat(32);
    private static final String VALID = "{\"version\":1,\"package\":\"" + BOTS
            + "\",\"signing_cert_sha256\":\"" + CERT + "\",\"enabled\":true}";
    private static int cases;

    public static void main(String[] args) {
        var snapshot = new AtomicReference<String>();
        var reader = new DraftOnlyAndroidBotsPairing(snapshot::get);
        check(!reader.accepts(BOTS, CERT), "no owner pairing by default");
        snapshot.set(VALID);
        check(reader.accepts(BOTS, CERT), "exact enabled fixture pairing");
        check(!reader.accepts("com.victorious.sms", CERT), "no pairing for other package");
        check(!reader.accepts(BOTS, "cd".repeat(32)), "changed signer refused");
        check(!reader.accepts(BOTS, CERT.toUpperCase(Locale.ROOT)), "require canonical signer");
        for (var bad : new String[]{
                VALID.replace("true", "false"), VALID.replace("true", "\"true\""),
                VALID.replace("1,", "\"1\","), VALID.replace("1,", "1.0,"),
                VALID.replace(",\"enabled\":true", ""),
                VALID.replace("\"enabled\":true", "\"enabled\":false,\"enabled\":true"),
                VALID.replace("\"enabled\":true", "\"enabled\":true,\"unknown\":0"),
                VALID.replace(BOTS, "com.victorious.other"),
                VALID + "{}", VALID + " ".repeat(513)
        }) {
            snapshot.set(bad);
            check(!reader.accepts(BOTS, CERT), "disabled or invalid pairing rejected");
        }
        var context = new Context() {
            @Override public PackageManager getPackageManager() { throw new AssertionError("read only"); }
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                if (!"fleet_draft_fixture_owner".equals(name) || mode != MODE_PRIVATE)
                    throw new AssertionError("unexpected preference store");
                return (key, defaultValue) -> {
                    if (!"victorbots_pairing_v1".equals(key)) throw new AssertionError("unexpected key");
                    return snapshot.get();
                };
            }
        };
        snapshot.set(VALID);
        var fromContext = DraftOnlyAndroidBotsPairing.fromContext(context);
        check(fromContext.accepts(BOTS, CERT), "reads only the fixture-private pairing key");
        snapshot.set(null);
        check(!fromContext.accepts(BOTS, CERT), "no stale cache after owner removes pairing");
        var failing = new DraftOnlyAndroidBotsPairing(() -> { throw new IllegalStateException("fixture"); });
        check(!failing.accepts(BOTS, CERT), "unavailable owner store refused");
        System.out.println(cases + " isolated owner pairing host checks passed");
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        cases++;
    }
}
