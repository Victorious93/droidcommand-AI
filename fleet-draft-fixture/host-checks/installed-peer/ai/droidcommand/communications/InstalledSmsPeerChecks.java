package ai.droidcommand.communications;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicReference;

public final class InstalledSmsPeerChecks {
    private static final String SMS = "com.victorious.sms";
    private static final String HASH = "8d7c093e9812158355d410e4e118ef5e0ed14e0df89d37db437f0ca7b6ab8263";
    private static final String REQUEST = "dca-fixture123";
    private static int cases;

    public static void main(String[] args) throws Exception {
        var paired = new AtomicReference<>(new DraftOnlyVictorSmsPeer.Pairing(SMS, "sms-fixture", HASH));
        var actual = new FakePackages();
        var peer = DraftOnlyInstalledSmsPeer.create(actual, paired::get);
        var expected = peer.beforeConnect(REQUEST);
        check(expected != null && expected.uid() == 12001, "installed package and SHA match");
        check(peer.acceptReply(expected, 12001, 1, "sms-fixture", REQUEST), "reply from unchanged UID");
        check(!peer.acceptReply(expected, 12002, 1, "sms-fixture", REQUEST), "different sender");
        actual.info.signingInfo = signers("rotated-signer");
        check(peer.beforeConnect(REQUEST) == null, "changed signer");
        check(!peer.acceptReply(expected, 12001, 1, "sms-fixture", REQUEST), "changed mid-exchange");
        actual.info.signingInfo = signers("fixture-signer", "rotated-signer");
        check(peer.beforeConnect(REQUEST) == null, "multiple current signers");
        actual.info.signingInfo = signers("fixture-signer");
        actual.info.sharedUserId = "com.example.shared";
        check(peer.beforeConnect(REQUEST) == null, "declared shared UID even if only one visible package");
        actual.info.sharedUserId = null;
        actual.visible = new String[] { SMS, "com.example.other" };
        check(peer.beforeConnect(REQUEST) == null, "shared package observation");
        actual.visible = new String[] { SMS };
        actual.info.packageName = "com.example.other";
        check(peer.beforeConnect(REQUEST) == null, "wrong returned application package");
        actual.info.packageName = SMS;
        actual.info.applicationInfo.uid = 12002;
        check(!peer.acceptReply(expected, 12001, 1, "sms-fixture", REQUEST), "reinstalled UID");
        actual.info.applicationInfo.uid = 12001;
        actual.removed = true;
        check(peer.beforeConnect(REQUEST) == null, "receiver unavailable");
        actual.removed = false;
        paired.set(null);
        check(!peer.acceptReply(expected, 12001, 1, "sms-fixture", REQUEST), "pairing revoked");
        var directory = Files.createTempDirectory("fleet-sms-pair");
        try {
            var context = new Context() {
                public PackageManager getPackageManager() { return actual; }
                public java.io.File getFilesDir() { return directory.toFile(); }
                public android.content.SharedPreferences getSharedPreferences(String name, int mode) {
                    return (key, fallback) -> "{\"nodes\":[{\"package\":\"" + SMS
                            + "\",\"node_id\":\"old-production-node\",\"signing_cert_sha256\":\"" + HASH + "\"}]}";
                }
            };
            var reader = DraftOnlyInstalledSmsPeer.fromContext(context);
            check(reader.beforeConnect(REQUEST) == null, "the fixture cannot activate a production pairing");
            var file = directory.resolve("fleet-victorsms-pairing-v1.json");
            var otherFile = Files.createTempFile("fleet-sms-untrusted", ".json");
            try {
                Files.createSymbolicLink(file, otherFile);
                var owner = new DraftOnlyAndroidSmsPairing.Owner(context);
                check(HASH.equals(owner.preview()) && !owner.saveConfirmed(HASH)
                        && reader.beforeConnect(REQUEST) == null && Files.isSymbolicLink(file),
                        "linked pairing record cannot be read or overwritten");
            } finally {
                Files.deleteIfExists(file);
                Files.delete(otherFile);
            }
        } finally {
            Files.delete(directory);
        }
        System.out.println(cases + " installed receiver identity checks passed");
    }

    private static SigningInfo signers(String... fragments) {
        var s = new Signature[fragments.length];
        for (int i = 0; i < s.length; i++) s[i] = new Signature(fragments[i].getBytes(StandardCharsets.UTF_8));
        return new SigningInfo(s);
    }

    private static final class FakePackages extends PackageManager {
        final PackageInfo info = new PackageInfo();
        String[] visible = { SMS };
        boolean removed;
        FakePackages() {
            info.packageName = SMS;
            info.applicationInfo = new ApplicationInfo();
            info.applicationInfo.uid = 12001;
            info.signingInfo = signers("fixture-signer");
        }
        public PackageInfo getPackageInfo(String name, int flags) throws NameNotFoundException {
            if (!SMS.equals(name) || flags != GET_SIGNING_CERTIFICATES || removed) throw new NameNotFoundException();
            return info;
        }
        public String[] getPackagesForUid(int uid) { return visible; }
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        cases++;
    }
}
