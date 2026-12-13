package ai.droidcommand.communications;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

public final class DraftOnlyAndroidBotsPairingFileChecks {
    private static final String BOTS = "com.victorious.bots";
    private static final String FILE = "fleet-victorbots-pairing-v1.json";
    private static int cases;

    private static final class Fixture extends Context {
        final Path root;
        byte signer = 10;
        Fixture(Path root) { this.root = root; }
        @Override public File getFilesDir() { return root.toFile(); }
        @Override public PackageManager getPackageManager() {
            return new PackageManager() {
                @Override public PackageInfo getPackageInfo(String name, int flags) throws NameNotFoundException {
                    if (!BOTS.equals(name) || flags != GET_SIGNING_CERTIFICATES) throw new NameNotFoundException();
                    var info = new PackageInfo();
                    info.packageName = BOTS;
                    info.applicationInfo = new ApplicationInfo();
                    info.applicationInfo.uid = 29;
                    info.signingInfo = new SigningInfo(new Signature[]{new Signature(new byte[]{signer})});
                    return info;
                }
                @Override public String[] getPackagesForUid(int uid) {
                    return uid == 29 ? new String[]{BOTS} : null;
                }
            };
        }
    }

    public static void main(String[] args) throws Exception {
        var root = Files.createTempDirectory("fleet-private-pairing");
        try {
            var ctx = new Fixture(root);
            var file = root.resolve(FILE);
            var owner = new DraftOnlyAndroidBotsPairingFile.Owner(ctx);
            var reader = DraftOnlyAndroidBotsPairing.fromContext(ctx);
            var first = owner.preview();
            check(!reader.accepts(BOTS, first), "unconfirmed preview never grants access");
            check(!owner.saveConfirmed(null) && !Files.exists(file), "decline changes nothing");
            check(!owner.saveConfirmed(first), "decline consumed preview");
            owner.preview();
            check(owner.saveConfirmed(first), "save after explicit digest confirmation");
            check(reader.accepts(BOTS, first), "same reader observes newly committed pairing");
            check(DraftOnlyAndroidBotsPairing.fromContext(ctx).accepts(BOTS, first), "fresh reader sees pairing");

            ctx.signer++;
            var second = owner.preview();
            check(!owner.saveConfirmed(first) && reader.accepts(BOTS, first), "wrong confirmation preserves previous record");
            owner.preview();
            check(owner.saveConfirmed(second), "new confirmation replaces the one pairing");
            check(reader.accepts(BOTS, second) && !reader.accepts(BOTS, first), "no old signer in store");
            try (var files = Files.list(root)) {
                check(files.count() == 1, "successful write leaves no temporary file");
            }
            owner.preview();
            check(owner.revoke(), "owner revocation removes the record");
            check(!reader.accepts(BOTS, second) && !Files.exists(file), "held reader rejects revoked pairing");
            check(!owner.saveConfirmed(second), "revocation discards any pending preview");
            check(owner.revoke(), "revoking an absent record is safe");

            Files.createDirectory(file);
            Files.writeString(file.resolve("occupied"), "keep");
            owner.preview();
            check(!owner.saveConfirmed(second), "unwritable destination cannot report success");
            check(!reader.accepts(BOTS, second) && !owner.revoke(), "directory cannot grant pairing or report deletion");
            try (var files = Files.list(root)) {
                check(files.count() == 1, "failed write removes its temporary file");
            }
            Files.delete(file.resolve("occupied"));
            Files.delete(file);

            var outside = Files.createTempFile("fleet-outside-pairing", ".json");
            try {
                owner.preview();
                check(owner.saveConfirmed(second), "seed fixture pairing for link test");
                Files.copy(file, outside, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                Files.delete(file);
                Files.createSymbolicLink(file, outside);
                check(!reader.accepts(BOTS, second), "never read a symlink as fixture consent");
                owner.preview();
                check(!owner.saveConfirmed(second), "never write through or replace a symlink");
                check(owner.revoke() && Files.isRegularFile(outside), "revocation clears only the local link");
            } finally {
                Files.deleteIfExists(outside);
            }
            Files.writeString(file, " ".repeat(513));
            check(!reader.accepts(BOTS, second), "oversized persisted record is refused");
        } finally {
            try (var paths = Files.walk(root)) {
                for (var path : paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new))
                    Files.deleteIfExists(path);
            }
        }
        System.out.println(cases + " isolated file-backed enrollment host checks passed");
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        cases++;
    }
}
