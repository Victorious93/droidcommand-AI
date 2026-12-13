package ai.droidcommand.communications;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import java.security.MessageDigest;
import java.util.HexFormat;

public final class DraftOnlyAndroidBotsEnrollmentChecks {
    private static final String BOTS = "com.victorious.bots";
    private static final byte[] SIGNER = {42};
    private static int cases;

    private static final class Packages extends PackageManager {
        final PackageInfo info = new PackageInfo();
        String[] names = {BOTS};
        boolean unavailable;

        Packages() {
            info.packageName = BOTS;
            info.applicationInfo = new ApplicationInfo();
            info.applicationInfo.uid = 42;
            info.signingInfo = new SigningInfo(new Signature[]{new Signature(SIGNER)});
        }

        @Override public PackageInfo getPackageInfo(String name, int flags) throws NameNotFoundException {
            if (unavailable || !BOTS.equals(name) || flags != GET_SIGNING_CERTIFICATES)
                throw new NameNotFoundException();
            return info;
        }

        @Override public String[] getPackagesForUid(int uid) {
            return uid == info.applicationInfo.uid ? names : null;
        }
    }

    public static void main(String[] args) throws Exception {
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(SIGNER));
        var packages = new Packages();
        var enrollment = new DraftOnlyAndroidBotsEnrollment(packages);
        check(enrollment.confirm(digest) == null, "confirmation requires a presented candidate");
        check(digest.equals(enrollment.preview()), "preview exact current signer");
        check(enrollment.confirm(null) == null, "declining does not produce a pairing record");
        check(enrollment.confirm(digest) == null, "decline consumed pending confirmation");
        enrollment.preview();
        check(enrollment.confirm("0".repeat(64)) == null, "wrong signer refused");
        check(enrollment.confirm(digest) == null, "mismatch consumed confirmation");
        enrollment.preview();
        var record = enrollment.confirm(digest);
        check(record != null && new DraftOnlyAndroidBotsPairing(() -> record).accepts(BOTS, digest),
                "confirmed signer produces the exact reader projection");
        check(enrollment.confirm(digest) == null, "confirmed preview is single-use");
        enrollment.preview();
        packages.info.signingInfo = new SigningInfo(new Signature[]{new Signature(new byte[]{7})});
        check(enrollment.confirm(digest) == null, "signer change after preview refused");
        packages.info.signingInfo = new SigningInfo(new Signature[]{new Signature(SIGNER)});
        enrollment.preview();
        packages.info.applicationInfo.uid++;
        check(enrollment.confirm(digest) == null, "UID change after preview refused");
        packages.names = new String[]{BOTS, "other.fixture"};
        check(enrollment.preview() == null, "shared UID refused");
        packages.names = new String[]{BOTS};
        packages.info.sharedUserId = "shared.fixture";
        check(enrollment.preview() == null, "declared shared user refused");
        packages.info.sharedUserId = null;
        packages.info.signingInfo = new SigningInfo(new Signature[]{new Signature(SIGNER), new Signature(new byte[]{1})});
        check(enrollment.preview() == null, "multiple signers refused");
        packages.info.signingInfo = new SigningInfo(new Signature[]{new Signature(SIGNER)});
        packages.info.packageName = "other.fixture";
        check(enrollment.preview() == null, "mismatched package refused");
        packages.info.packageName = BOTS;
        enrollment.preview();
        packages.unavailable = true;
        check(enrollment.preview() == null && enrollment.confirm(digest) == null, "failed refresh clears prior preview");
        System.out.println(cases + " isolated enrollment host checks passed");
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        cases++;
    }
}
