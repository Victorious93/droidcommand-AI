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
        framedChecks(hash);
        System.out.println(cases + " isolated Android caller entry and framed dispatch host checks passed");
    }

    private static void framedChecks(String hash) {
        var scenario = new Scenario(hash);
        var clock = new java.util.concurrent.atomic.AtomicLong(100L);
        var selected = new DraftOnlyArchiveSelection.Snapshot(CONVERSATION, "d".repeat(32), 100L);
        var chosen = new AtomicReference<>(selected);
        var message = inbound(42);
        String list = call("list-entry", "communications.list_conversations", "a".repeat(32),
                "{\"limit\":\"10\"}");
        String stage = call("entry123", "communications.create_draft", "b".repeat(32),
                "{\"conversation\":\"" + CONVERSATION + "\",\"body\":\"" + MARKER + "\"}");
        String status = call("status12", "communications.get_delivery_status", "c".repeat(32),
                "{\"message_id\":\"" + REQUEST + "\"}");
        java.util.function.Function<String, String> frame =
                raw -> scenario.entry.frame(message, raw, chosen::get, clock::get);
        check(scenario.entry.frame(inbound(99), list, () -> {
            throw new AssertionError("must authenticate before reading owner state");
        }, clock::get) == null && scenario.sent == 0, "spoofed UID never reaches decode or replay gate");
        String discovery = "{\"v\":1,\"min_v\":1,\"task\":\"discover\",\"request_id\":\"discover-1\"}";
        chosen.set(null);
        check(refused(frame.apply(discovery)), "discovery without owner selection refused");
        chosen.set(new DraftOnlyArchiveSelection.Snapshot(CONVERSATION, "f".repeat(32)));
        check(frame.apply(discovery).contains("\"capabilities\"") && scenario.sent == 0,
                "paired configured fixture reports only manual routes without a receiver call");
        check(refused(frame.apply(list)) && scenario.sent == 0,
                "a saved selection without a separate owner grant cannot reach VictorSMS");
        chosen.set(selected);
        String listed = frame.apply(list);
        check(listed.contains("\"id\":\"" + CONVERSATION + "\"") && scenario.sent == 1, "actual exact preview frames one choice");
        check(refused(frame.apply(list)) && scenario.sent == 1, "replayed preview cannot reach receiver");
        check(refused(frame.apply(stage.replace("b".repeat(32), "a".repeat(32)))) && scenario.sent == 1,
                "a previous nonce cannot stage with a new request ID");
        String staged = frame.apply(stage);
        check(staged.contains("\"draft_id\":\"" + REQUEST + "\"")
                && staged.contains("\"request_id\":\"entry123\"")
                && staged.contains("\"sent\":false") && scenario.sent == 2,
                "exact relative stage correlation and no-send response");
        check(refused(frame.apply(stage)) && scenario.sent == 2, "stage replay never creates a second draft");
        String receipt = frame.apply(status);
        check(receipt.contains("\"review_outcome\":\"owner_declined\"")
                && receipt.contains("\"delivery_confirmed\":false") && scenario.sent == 3,
                "exact decline projects status without delivery");
        String newStatus = status.replace("status12", "status13").replace("c".repeat(32), "d".repeat(32));
        chosen.set(new DraftOnlyArchiveSelection.Snapshot(CONVERSATION, "9".repeat(32)));
        check(refused(frame.apply(newStatus)) && scenario.sent == 3,
                "local consent revocation blocks readback even before VictorBots is unpaired");
        chosen.set(new DraftOnlyArchiveSelection.Snapshot(CONVERSATION, "7".repeat(32), 100L));
        check(refused(frame.apply(newStatus)) && scenario.sent == 3,
                "granting the same archive again cannot read the former run");
        chosen.set(new DraftOnlyArchiveSelection.Snapshot("0123".repeat(8), "f".repeat(32)));
        check(refused(frame.apply(newStatus))
                && scenario.sent == 3, "different owner selection cannot read the former draft");
        chosen.set(selected);
        scenario.paired = false;
        check(frame.apply(status) == null && scenario.sent == 3, "revoked caller receives no status");

        var rotated = new Scenario(hash);
        check(rotated.entry.frame(message, list, chosen::get, clock::get).contains(CONVERSATION),
                "original owner selection is accepted");
        chosen.set(new DraftOnlyArchiveSelection.Snapshot(CONVERSATION, "e".repeat(32), 100L));
        check(refused(rotated.entry.frame(message, stage, chosen::get, clock::get)) && rotated.sent == 1,
                "re-selecting the same ID cannot reuse the previous run's preview");
        chosen.set(selected);

        var expiring = new Scenario(hash);
        expiring.beforeDispatch = () -> clock.set(120_100L);
        check(refused(expiring.entry.frame(message, list, chosen::get, clock::get)) && expiring.sent == 0,
                "expiration at receiver dispatch refuses the call");

        var deadline = new Scenario(hash);
        clock.set(1_800_099L);
        String closeToExpiry = list.replace("\"ts\":100", "\"ts\":1800099")
                .replace("\"expires_at\":120100", "\"expires_at\":1920099");
        deadline.beforeDispatch = () -> clock.set(1_800_100L);
        check(refused(deadline.entry.frame(message, closeToExpiry, chosen::get, clock::get))
                && deadline.sent == 0, "local consent expiry during binding blocks receiver dispatch");

        var withdrawn = new Scenario(hash);
        clock.set(100L);
        check(withdrawn.entry.frame(message, list, chosen::get, clock::get).contains(CONVERSATION),
                "owner grant permits preview before revocation");
        withdrawn.beforeDispatch = () -> chosen.set(
                new DraftOnlyArchiveSelection.Snapshot(CONVERSATION, "a".repeat(32)));
        check(refused(withdrawn.entry.frame(message, stage, chosen::get, clock::get))
                && withdrawn.sent == 1, "local consent revoked after preview prevents staging");
        chosen.set(selected);

        var switched = new Scenario(hash);
        clock.set(100L);
        switched.beforeDispatch = () -> chosen.set(new DraftOnlyArchiveSelection.Snapshot("0123".repeat(8), "f".repeat(32)));
        check(refused(switched.entry.frame(message, list, chosen::get, clock::get)) && switched.sent == 0,
                "changed owner selection during binding never reaches receiver");
    }

    private static boolean refused(String result) {
        return result != null && result.contains("\"code\":\"fixture_refused\"");
    }

    private static String call(String id, String capability, String nonce, String arguments) {
        return "{\"v\":1,\"min_v\":1,\"task\":\"call\",\"request_id\":\"" + id + "\",\"capability\":\""
                + capability + "\",\"nonce\":\"" + nonce
                + "\",\"ts\":100,\"expires_at\":120100,\"reason\":\"Synthetic test\",\"args\":" + arguments + "}";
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
