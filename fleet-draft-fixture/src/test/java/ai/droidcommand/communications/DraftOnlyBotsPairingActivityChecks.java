package ai.droidcommand.communications;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HexFormat;

public final class DraftOnlyBotsPairingActivityChecks {
    private static final String BOTS = "com.victorious.bots";
    private static int cases;

    private static final class Fixture extends DraftOnlyBotsPairingActivity {
        private final Path root;
        final ArrayDeque<Runnable> work = new ArrayDeque<>();
        byte signer = 9;
        Fixture(Path root) { this.root = root; }
        @Override public File getFilesDir() { return root.toFile(); }
        @Override void enqueue(Runnable action) { work.add(action); }
        void drain() { while (!work.isEmpty()) work.remove().run(); }

        @Override public PackageManager getPackageManager() {
            return new PackageManager() {
                @Override public PackageInfo getPackageInfo(String name, int flags) throws NameNotFoundException {
                    if (!BOTS.equals(name) || flags != GET_SIGNING_CERTIFICATES) throw new NameNotFoundException();
                    var p = new PackageInfo();
                    p.packageName = BOTS;
                    p.applicationInfo = new ApplicationInfo();
                    p.applicationInfo.uid = 28;
                    p.signingInfo = new SigningInfo(new Signature[]{new Signature(new byte[]{signer})});
                    return p;
                }
                @Override public String[] getPackagesForUid(int uid) {
                    return uid == 28 ? new String[]{BOTS} : null;
                }
            };
        }
    }

    public static void main(String[] args) throws Exception {
        var root = Files.createTempDirectory("fleet-owner-screen");
        var screen = new Fixture(root);
        try {
            screen.onCreate(null);
            var fields = ((LinearLayout) ((ScrollView) screen.content).child).children;
            var status = (TextView) fields.get(1);
            var preview = (Button) fields.get(2);
            var trusted = (EditText) fields.get(3);
            var save = (Button) fields.get(4);
            var revoke = (Button) fields.get(5);
            var reader = DraftOnlyAndroidBotsPairing.fromContext(screen);
            String cert = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(new byte[]{9}));

            check(screen.work.isEmpty() && !save.isEnabled(), "no auto-pairing");
            preview.performClick();
            check(!preview.isEnabled() && !save.isEnabled(), "controls disabled while inspecting package");
            screen.drain();
            check(status.getText().toString().contains(cert) && trusted.getText().length() == 0,
                    "preview does not prefill the trusted signer");
            save.performClick();
            screen.drain();
            check(!reader.accepts(BOTS, cert), "empty input cannot pair");

            preview.performClick();
            screen.drain();
            trusted.setText(cert);
            screen.signer++;
            save.performClick();
            screen.drain();
            check(!reader.accepts(BOTS, cert), "package change during UI review refused");
            screen.signer--;

            preview.performClick();
            screen.onStop();
            screen.drain();
            check(!save.isEnabled() && !status.getText().toString().contains(cert),
                    "late preview ignored after screen leaves");
            preview.performClick();
            screen.drain();
            trusted.setText(cert);
            save.performClick();
            check(!reader.accepts(BOTS, cert), "no pairing until the save operation runs");
            screen.drain();
            check(reader.accepts(BOTS, cert) && status.getText().toString().contains("saved"),
                    "explicit match is committed and acknowledged");
            check(!save.isEnabled() && trusted.getText().length() == 0, "save clears the one-use review");
            revoke.performClick();
            screen.drain();
            check(!reader.accepts(BOTS, cert) && status.getText().toString().contains("revoked"),
                    "revoke removes only test pairing");
        } finally {
            screen.onDestroy();
            try (var paths = Files.walk(root)) {
                for (var path : paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new))
                    Files.deleteIfExists(path);
            }
        }
        System.out.println(cases + " isolated local owner screen host checks passed");
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        cases++;
    }
}
