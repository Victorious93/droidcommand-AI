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
    private static final String SMS = "com.victorious.sms";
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
                    if ((!BOTS.equals(name) && !SMS.equals(name)) || flags != GET_SIGNING_CERTIFICATES) throw new NameNotFoundException();
                    var p = new PackageInfo();
                    p.packageName = name;
                    p.applicationInfo = new ApplicationInfo();
                    p.applicationInfo.uid = BOTS.equals(name) ? 28 : 29;
                    p.signingInfo = new SigningInfo(new Signature[]{new Signature(new byte[]{signer})});
                    return p;
                }
                @Override public String[] getPackagesForUid(int uid) {
                    return uid == 28 ? new String[]{BOTS} : uid == 29 ? new String[]{SMS} : null;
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
            var selectionStatus = (TextView) fields.get(7);
            var selection = (EditText) fields.get(8);
            var confirmation = (EditText) fields.get(9);
            var select = (Button) fields.get(10);
            var clear = (Button) fields.get(11);
            var archive = DraftOnlyArchiveSelection.fromOwnerContext(screen);
            String synthetic = "1ab2".repeat(8);
            check(archive.read() == null && selection.getText().length() == 0 && confirmation.getText().length() == 0,
                    "owner archive is never inferred or prefilled");
            selection.setText(synthetic);
            confirmation.setText("3cd4".repeat(8));
            select.performClick();
            screen.drain();
            check(archive.read() == null && selectionStatus.getText().toString().contains("not saved"),
                    "mismatched exact input cannot configure an archive");
            selection.setText(synthetic);
            confirmation.setText(synthetic);
            screen.onStop();
            screen.drain();
            check(selection.getText().length() == 0 && confirmation.getText().length() == 0,
                    "leaving the screen clears uncommitted archive input");
            check(archive.read() == null, "backgrounding cannot save a selection");

            selection.setText(synthetic);
            confirmation.setText(synthetic);
            select.performClick();
            check(!select.isEnabled() && !clear.isEnabled() && archive.read() == null,
                    "owner write runs off the UI thread and controls lock until it returns");
            screen.drain();
            check(archive.read() != null && synthetic.equals(archive.read().conversation())
                    && selectionStatus.getText().toString().contains("saved"),
                    "an exact selection is acknowledged only after persistence");
            check(selection.getText().length() == 0 && confirmation.getText().length() == 0
                    && !selectionStatus.getText().toString().contains(synthetic),
                    "committed ID is not echoed or retained in the inputs");
            check(!reader.accepts(BOTS, cert), "archive selection creates no pairing or grant");
            clear.performClick();
            screen.drain();
            check(archive.read() == null && selectionStatus.getText().toString().contains("revoked"),
                    "owner can clear only this fixture selection");
            var smsStatus = (TextView) fields.get(13);
            var smsReview = (Button) fields.get(14);
            var smsPin = (EditText) fields.get(15);
            var smsSave = (Button) fields.get(16);
            var smsRevoke = (Button) fields.get(17);
            var smsReader = DraftOnlyInstalledSmsPeer.fromContext(screen);
            String request = "dca-fixture123";
            check(!smsSave.isEnabled() && smsReader.beforeConnect(request) == null,
                    "no automatic receiver pairing");
            smsReview.performClick();
            screen.drain();
            check(smsStatus.getText().toString().contains(cert) && smsPin.getText().length() == 0,
                    "receiver preview does not fill the independent pin");
            smsPin.setText(cert);
            screen.onStop();
            screen.drain();
            check(!smsSave.isEnabled() && smsPin.getText().length() == 0,
                    "backgrounding invalidates receiver preview");
            smsReview.performClick();
            screen.drain();
            smsPin.setText(cert);
            screen.signer++;
            smsSave.performClick();
            screen.drain();
            check(smsReader.beforeConnect(request) == null, "changed receiver signer refuses confirmation");
            screen.signer--;

            smsReview.performClick();
            screen.drain();
            smsPin.setText(cert);
            smsSave.performClick();
            screen.drain();
            var first = smsReader.beforeConnect(request);
            check(first != null && first.uid() == 29 && !reader.accepts(BOTS, cert)
                    && smsStatus.getText().toString().contains("No access granted."),
                    "local confirmation pairs only the SMS receiver");
            check(DraftOnlyAndroidGrantFile.fromContext(screen).get().isEmpty(),
                    "receiver pairing does not provision local communications grants");
            smsRevoke.performClick();
            screen.drain();
            check(smsReader.beforeConnect(request) == null && !smsReader.stillPaired(first),
                    "revocation also invalidates an outstanding receiver identity");
            smsReview.performClick();
            screen.drain();
            smsPin.setText(cert);
            smsSave.performClick();
            screen.drain();
            var second = smsReader.beforeConnect(request);
            check(second != null && !first.nodeId().equals(second.nodeId()) && !smsReader.stillPaired(first),
                    "same signer reconfirmation does not resurrect an old run");
            Button reviewDrafts = findButton(fields, "Review 30-minute draft access");
            Button allowDrafts = findButton(fields, "Allow synthetic draft access");
            Button revokeDrafts = findButton(fields, "Revoke synthetic draft access");
            check(!allowDrafts.isEnabled(), "draft access needs a separate local review");
            selectArchive(screen, selection, confirmation, select, synthetic);
            reviewDrafts.performClick();
            screen.drain();
            check(!allowDrafts.isEnabled(), "a missing VictorBots pairing cannot open draft access");

            preview.performClick();
            screen.drain();
            trusted.setText(cert);
            save.performClick();
            screen.drain();
            reviewDrafts.performClick();
            screen.drain();
            check(allowDrafts.isEnabled() && archive.grants(System.currentTimeMillis()).isEmpty(),
                    "review with both peers never activates a grant");
            screen.onStop();
            screen.drain();
            check(!allowDrafts.isEnabled(), "backgrounding invalidates draft review");

            reviewDrafts.performClick();
            screen.drain();
            screen.signer++;
            allowDrafts.performClick();
            screen.drain();
            check(archive.grants(System.currentTimeMillis()).isEmpty(), "changed installed signer rejects draft access");
            screen.signer--;

            reviewDrafts.performClick();
            screen.drain();
            allowDrafts.performClick();
            screen.onStop();
            screen.drain();
            check(archive.grants(System.currentTimeMillis()).isEmpty(),
                    "a queued confirmation cannot commit after leaving the review screen");

            reviewDrafts.performClick();
            screen.drain();
            selectArchive(screen, selection, confirmation, select, "3cd4".repeat(8));
            check(!allowDrafts.isEnabled() && archive.grants(System.currentTimeMillis()).isEmpty(),
                    "archive replacement invalidates review");

            reviewDrafts.performClick();
            screen.drain();
            allowDrafts.performClick();
            screen.drain();
            check(archive.grants(System.currentTimeMillis()).size() == 1, "explicit confirmation persists one grant");
            revokeDrafts.performClick();
            screen.drain();
            check(archive.grants(System.currentTimeMillis()).isEmpty() && archive.read() != null,
                    "revoking draft access keeps the synthetic archive selected");

            reviewDrafts.performClick();
            screen.drain();
            allowDrafts.performClick();
            screen.drain();
            smsRevoke.performClick();
            screen.drain();
            check(archive.grants(System.currentTimeMillis()).isEmpty() && smsReader.beforeConnect(request) == null,
                    "revoking a test peer also revokes the local draft grant");
        } finally {
            screen.onDestroy();
            try (var paths = Files.walk(root)) {
                for (var path : paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new))
                    Files.deleteIfExists(path);
            }
        }
        System.out.println(cases + " isolated local owner screen host checks passed");
    }

    private static Button findButton(java.util.List<?> views, String label) {
        for (var v : views) if (v instanceof Button b && label.equals(b.getText().toString())) return b;
        throw new AssertionError("Missing owner control: " + label);
    }

    private static void selectArchive(Fixture screen, EditText selection, EditText confirmation,
                                      Button select, String synthetic) {
        selection.setText(synthetic);
        confirmation.setText(synthetic);
        select.performClick();
        screen.drain();
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        cases++;
    }
}
