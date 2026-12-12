package ai.droidcommand.communications;

import android.content.pm.PackageManager;
import android.os.Message;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Android identity adapter for the isolated archive-only fixture. No service is
 * registered here; only the fixture's local Messenger Handler may call it.
 */
final class DraftOnlyAndroidCaller {
    private final PackageManager packages;
    private final DraftOnlyPairedCaller.CurrentPairing pairing;

    DraftOnlyAndroidCaller(PackageManager packages, DraftOnlyPairedCaller.CurrentPairing pairing) {
        this.packages = Objects.requireNonNull(packages);
        this.pairing = Objects.requireNonNull(pairing);
    }

    <R> DraftOnlyArchiveDispatch.Result<R> handle(Message incoming,
                                                  DraftOnlyArchiveDispatch<R> dispatch,
                                                  String task, String capability,
                                                  Map<String, String> arguments) {
        // Messenger supplies this field; Bundle data, arg1 and replyTo are not identity.
        int uid = incoming.sendingUid;
        var guard = new DraftOnlyPairedCaller(this::packagesForUid,
            name -> installedSigners(name, uid), pairing);
        return guard.handle(uid, dispatch, task, capability, arguments);
    }

    private List<String> packagesForUid(int uid) {
        var names = packages.getPackagesForUid(uid);
        return names == null ? List.of() : Arrays.asList(names);
    }

    private List<byte[]> installedSigners(String name, int uid) {
        try {
            var info = packages.getPackageInfo(name, PackageManager.GET_SIGNING_CERTIFICATES);
            if (info.applicationInfo == null || info.applicationInfo.uid != uid || info.signingInfo == null)
                return List.of();
            // Require current APK signers, not cert history from a different installed version.
            var signers = info.signingInfo.getApkContentsSigners();
            if (signers == null) return List.of();
            var certs = new ArrayList<byte[]>(signers.length);
            for (var signer : signers) certs.add(signer.toByteArray());
            return certs;
        } catch (PackageManager.NameNotFoundException unavailable) {
            return List.of();
        }
    }
}
