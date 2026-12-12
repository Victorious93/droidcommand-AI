package ai.droidcommand.communications;

import android.content.Context;
import android.content.pm.PackageManager;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/** Android package identity for the fixture's VictorSMS peer, not a service or transport. */
final class DraftOnlyInstalledSmsPeer {
    private static final String SMS = "com.victorious.sms";
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private DraftOnlyInstalledSmsPeer() {}

    static DraftOnlyVictorSmsPeer fromContext(Context context) {
        Objects.requireNonNull(context);
        return create(context.getPackageManager(), DraftOnlyAndroidSmsPairing.fromContext(context));
    }

    static DraftOnlyVictorSmsPeer create(PackageManager pm,
                                        Supplier<DraftOnlyVictorSmsPeer.Pairing> pairing) {
        Objects.requireNonNull(pm);
        return new DraftOnlyVictorSmsPeer(pairing, name -> inspect(pm, name));
    }

    @SuppressWarnings("deprecation") // API 28-compatible PackageManager overload.
    private static DraftOnlyVictorSmsPeer.Installed inspect(PackageManager pm, String name) {
        if (!SMS.equals(name)) return null;
        try {
            var info = pm.getPackageInfo(SMS, PackageManager.GET_SIGNING_CERTIFICATES);
            if (info == null || !SMS.equals(info.packageName) || info.applicationInfo == null
                || info.applicationInfo.uid < 0 || info.sharedUserId != null || info.signingInfo == null)
                return null;
            int uid = info.applicationInfo.uid;
            var visibleNames = pm.getPackagesForUid(uid);
            if (visibleNames == null || visibleNames.length != 1 || !SMS.equals(visibleNames[0])) return null;
            // The package declaration also denies shared UIDs when visibility hides another package.
            var signers = info.signingInfo.getApkContentsSigners();
            if (signers == null || signers.length != 1 || signers[0] == null) return null;
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(signers[0].toByteArray());
            var hex = new char[digest.length * 2];
            for (int i = 0; i < digest.length; i++) {
                int b = digest[i] & 255;
                hex[2 * i] = HEX[b >>> 4];
                hex[2 * i + 1] = HEX[b & 15];
            }
            return new DraftOnlyVictorSmsPeer.Installed(uid, List.of(new String(hex)));
        } catch (PackageManager.NameNotFoundException | NoSuchAlgorithmException unavailable) {
            return null;
        }
    }
}
