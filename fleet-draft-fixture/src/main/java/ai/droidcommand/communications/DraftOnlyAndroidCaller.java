package ai.droidcommand.communications;

import android.content.pm.PackageManager;
import android.os.Message;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;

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
        if (!current(incoming).getAsBoolean())
            return new DraftOnlyArchiveDispatch.Result<>(DraftOnlyArchiveDispatch.State.DENIED, null);
        return dispatch.handle(task, capability, arguments);
    }

    /** Snapshot Android's UID before handing work to another thread; reread pairing on each check. */
    BooleanSupplier current(Message incoming) {
        // Bundle data, arg1 and replyTo never establish identity.
        return current(incoming == null ? -1 : incoming.sendingUid);
    }

    /** Only the local Messenger endpoint may provide the framework-stamped UID. */
    BooleanSupplier current(int uid) {
        var guard = new DraftOnlyPairedCaller(this::packagesForUid,
            name -> installedSigners(name, uid), pairing);
        return () -> guard.isCurrent(uid);
    }

    private List<String> packagesForUid(int uid) {
        var names = packages.getPackagesForUid(uid);
        return names == null ? List.of() : Arrays.asList(names);
    }

    private List<byte[]> installedSigners(String name, int uid) {
        try {
            var info = packages.getPackageInfo(name, PackageManager.GET_SIGNING_CERTIFICATES);
            if (!name.equals(info.packageName) || info.sharedUserId != null || info.applicationInfo == null
                    || info.applicationInfo.uid != uid || info.signingInfo == null)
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
