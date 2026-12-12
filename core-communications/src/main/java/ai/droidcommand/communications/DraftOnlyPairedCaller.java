package ai.droidcommand.communications;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.IntFunction;

/** Authenticate the sole archive-draft fixture caller before evaluating its separate operation grant. */
final class DraftOnlyPairedCaller {
    private static final String HEX = "0123456789abcdef";
    private static final String VICTOR_BOTS = "com.victorious.bots";

    @FunctionalInterface
    interface CurrentPairing {
        /** Check the enabled owner pairing for this exact installed signer; never create a link here. */
        boolean accepts(String packageName, String certSha256);
    }

    private final IntFunction<List<String>> packagesForUid;
    private final Function<String, List<byte[]>> installedSigners;
    private final CurrentPairing pairing;

    /** These adapters must be backed by the OS package manager and the owner pairing store. */
    DraftOnlyPairedCaller(IntFunction<List<String>> packagesForUid,
                         Function<String, List<byte[]>> installedSigners, CurrentPairing pairing) {
        this.packagesForUid = Objects.requireNonNull(packagesForUid);
        this.installedSigners = Objects.requireNonNull(installedSigners);
        this.pairing = Objects.requireNonNull(pairing);
    }

    /** uid must be the framework-supplied Messenger sendingUid, not a request field. */
    <R> DraftOnlyArchiveDispatch.Result<R> handle(int uid, DraftOnlyArchiveDispatch<R> dispatch,
                                                  String task, String capability,
                                                  Map<String, String> arguments) {
        if (!isCurrent(uid)) return new DraftOnlyArchiveDispatch.Result<>(DraftOnlyArchiveDispatch.State.DENIED, null);
        return dispatch.handle(task, capability, arguments);
    }

    private boolean isCurrent(int uid) {
        if (uid < 0) return false;
        try {
            var packages = packagesForUid.apply(uid);
            if (packages == null || packages.size() != 1 || !VICTOR_BOTS.equals(packages.get(0))) return false;
            var signers = installedSigners.apply(VICTOR_BOTS);
            if (signers == null || signers.size() != 1) return false;
            var current = signers.get(0);
            if (current == null || current.length == 0) return false;
            var digest = MessageDigest.getInstance("SHA-256").digest(current);
            var hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) hex.append(HEX.charAt((b & 0xff) >>> 4)).append(HEX.charAt(b & 0x0f));
            return pairing.accepts(VICTOR_BOTS, hex.toString());
        } catch (NoSuchAlgorithmException | RuntimeException unavailable) {
            return false;
        }
    }
}
