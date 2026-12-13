package ai.droidcommand.communications;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.os.Message;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

public final class DraftOnlyAndroidSmsEntryChecks {
    private static final String BOTS = "com.victorious.bots";
    private static final String CONVERSATION = "abc0".repeat(8);
    private static final String PREVIEW = "dca-entrypreview";
    private static final String REQUEST = "dca-entry123";
    private static final String STATUS = "dca-status12";
    private static final String MARKER = "Fleet no-send test: marker-123";
    private static final String SMS_CERT = "ab".repeat(32);
    private static final byte[] CERT = "fixture-bots-cert".getBytes(StandardCharsets.UTF_8);
    private static int cases;

    private static class Packages extends PackageManager {
        final PackageInfo pkg = new PackageInfo();

        Packages() {
            pkg.packageName = BOTS;
            pkg.applicationInfo = new ApplicationInfo();
            pkg.applicationInfo.uid = 42;
            pkg.signingInfo = new SigningInfo(new Signature[]{ new Signature(CERT) });
        }

        @Override public String[] getPackagesForUid(int uid) { return uid == 42 ? new String[]{ BOTS } : null; }
        @Override public PackageInfo getPackageInfo(String name, int flags) throws NameNotFoundException {
            if (!BOTS.equals(name) || flags != GET_SIGNING_CERTIFICATES) throw new NameNotFoundException();
            return pkg;
        }
    }

    private static class Scenario {
        final Packages packages = new Packages();
        final DraftOnlyAndroidSmsEntry entry;
        int sent;
        boolean paired = true;
        Runnable beforeDispatch = () -> {};
        Runnable afterDispatch = () -> {};

        Scenario(String hash) {
            var caller = new DraftOnlyAndroidCaller(packages,
                    (name, signer) -> paired && BOTS.equals(name) && hash.equals(signer));
            var peer = new DraftOnlyVictorSmsPeer(
                    () -> new DraftOnlyVictorSmsPeer.Pairing("com.victorious.sms", "synthetic", SMS_CERT),
                    ignored -> new DraftOnlyVictorSmsPeer.Installed(71, List.of(SMS_CERT)));
            var grant = new DraftOnlyOwnerConsent.Grant(BOTS, null, Set.of("c:" + CONVERSATION),
                    Set.of("CREATE_DRAFTS", "READ_MESSAGES"), null, false, false);
            var trip = new DraftOnlySmsRoundTrip(peer, () -> List.of(grant), () -> 100L, gate -> {
                beforeDispatch.run();
                var selected = new AtomicReference<DraftOnlySmsRequest.Frame>();
                if (!gate.dispatch(gate.packageName(), gate.serviceClassName(), selected::set)) return null;
                sent++;
                afterDispatch.run();
                var frame = selected.get();
                if (frame.body().contains("\"comms.conversations.list\"")) {
                    return new DraftOnlySmsRoundTrip.Reply(71, "{\"protocol_major\":1,\"request_id\":\""
                            + frame.peer().requestId() + "\",\"node_id\":\"synthetic\",\"ok\":true,\"result\":{"
                            + DraftOnlySmsArchivePreviewChecks.resultFor(CONVERSATION) + "}}");
                }
                var result = frame.body().contains("message.draft.status")
                        ? "\"state\":\"declined\",\"review_outcome\":\"owner_declined\""
                        : "\"state\":\"received\"";
                return new DraftOnlySmsRoundTrip.Reply(71, "{\"protocol_major\":1,\"request_id\":\""
                        + frame.peer().requestId() + "\",\"node_id\":\"synthetic\",\"ok\":true,\"result\":{"
                        + "\"draftId\":\"" + REQUEST + "\"," + result + "}}");
            });
            entry = new DraftOnlyAndroidSmsEntry(caller, trip);
        }

        String stage(Message message) { return entry.stage(message, REQUEST, CONVERSATION, MARKER); }
    }

    private static Scenario ready(String hash) {
        var scenario = new Scenario(hash);
        if (!CONVERSATION.equals(scenario.entry.list(inbound(42), PREVIEW, CONVERSATION)))
            throw new AssertionError("fixture preview setup failed");
        scenario.sent = 0;
        return scenario;
    }

    public static void main(String[] args) throws Exception {
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(CERT));
        var unattested = new Scenario(hash);
        check(unattested.stage(inbound(42)) == null && unattested.sent == 0, "entry requires a verified archive preview");
        var ok = ready(hash);
        check(REQUEST.equals(ok.stage(inbound(42))) && ok.sent == 1, "current paired caller reaches draft");
        check(ok.entry.status(inbound(42), STATUS, REQUEST) == DraftOnlySmsReceipt.Status.OWNER_DECLINED
                && ok.sent == 2, "current paired caller reads exact decline");

        var outsider = ready(hash);
        var claimed = inbound(12);
        claimed.arg1 = 42;
        check(outsider.stage(claimed) == null && outsider.sent == 0, "payload UID never trusted");
        check(outsider.stage(null) == null && outsider.sent == 0, "missing message refused");
        var shared = ready(hash);
        shared.packages.pkg.sharedUserId = "shared.fixture";
        check(shared.stage(inbound(42)) == null && shared.sent == 0, "shared UID refused even with one visible package");
        var mismatch = ready(hash);
        mismatch.packages.pkg.packageName = "wrong.fixture";
        check(mismatch.stage(inbound(42)) == null && mismatch.sent == 0, "package-manager result must match");
        var revoked = ready(hash);
        revoked.beforeDispatch = () -> revoked.paired = false;
        check(revoked.stage(inbound(42)) == null && revoked.sent == 0, "revocation before dispatch");
        var midflight = ready(hash);
        midflight.afterDispatch = () -> midflight.paired = false;
        check(midflight.stage(inbound(42)) == null && midflight.sent == 1, "revoked caller gets no stage receipt");
        var changed = ready(hash);
        check(REQUEST.equals(changed.stage(inbound(42))), "valid stage before signer change");
        changed.beforeDispatch = () -> changed.packages.pkg.signingInfo =
                new SigningInfo(new Signature[]{ new Signature(new byte[]{ 17 }) });
        check(changed.entry.status(inbound(42), STATUS, REQUEST) == null && changed.sent == 1,
                "changed signer before status blocks request");

        var mutable = inbound(42);
        var captured = ready(hash);
        captured.beforeDispatch = () -> mutable.sendingUid = 99;
        check(REQUEST.equals(captured.stage(mutable)) && captured.sent == 1,
                "request uses the UID captured before the asynchronous boundary");
        System.out.println(cases + " isolated Android caller entry host checks passed");
    }

    private static Message inbound(int uid) {
        var message = Message.obtain(null, 1);
        message.sendingUid = uid;
        return message;
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        cases++;
    }
}
