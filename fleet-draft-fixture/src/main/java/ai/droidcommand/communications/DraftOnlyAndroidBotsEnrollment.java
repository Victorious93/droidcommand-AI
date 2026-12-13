package ai.droidcommand.communications;

import android.content.pm.PackageManager;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;

/**
 * One local owner-review session for the isolated fixture. The screen must
 * compare the preview with independently trusted artifact evidence, then
 * pass that verified digest only after affirmative owner action. Never call
 * this from a Messenger handler. This class does not persist any pairing.
 */
final class DraftOnlyAndroidBotsEnrollment {
    private static final String BOT = DraftOnlyPairedCaller.VICTOR_BOTS;
    private final PackageManager packages;
    private Candidate pending;

    private record Candidate(int uid, String digest) {}

    DraftOnlyAndroidBotsEnrollment(PackageManager packages) {
        this.packages = Objects.requireNonNull(packages);
    }

    synchronized String preview() {
        pending = installed();
        return pending == null ? null : pending.digest();
    }

    /** Null means decline. Any attempt, successful or not, consumes the preview. */
    synchronized String confirm(String verifiedDigest) {
        var presented = pending;
        pending = null;
        if (presented == null || !presented.digest().equals(verifiedDigest)
                || !presented.equals(installed())) return null;
        return "{\"version\":1,\"package\":\"" + BOT + "\",\"signing_cert_sha256\":\""
                + presented.digest() + "\",\"enabled\":true}";
    }

    private Candidate installed() {
        try {
            var info = packages.getPackageInfo(BOT, PackageManager.GET_SIGNING_CERTIFICATES);
            if (info == null || !BOT.equals(info.packageName) || info.sharedUserId != null
                    || info.applicationInfo == null || info.signingInfo == null) return null;
            int uid = info.applicationInfo.uid;
            if (uid < 0) return null;
            var names = packages.getPackagesForUid(uid);
            if (names == null || names.length != 1 || !BOT.equals(names[0])) return null;
            var signers = info.signingInfo.getApkContentsSigners();
            if (signers == null || signers.length != 1 || signers[0] == null) return null;
            var bytes = signers[0].toByteArray();
            if (bytes == null || bytes.length == 0) return null;
            var sha = MessageDigest.getInstance("SHA-256").digest(bytes);
            var hex = new StringBuilder(64);
            for (byte b : sha) {
                hex.append(Character.forDigit((b & 0xff) >>> 4, 16));
                hex.append(Character.forDigit(b & 0x0f, 16));
            }
            return new Candidate(uid, hex.toString());
        } catch (PackageManager.NameNotFoundException | NoSuchAlgorithmException | RuntimeException unavailable) {
            return null;
        }
    }
}
