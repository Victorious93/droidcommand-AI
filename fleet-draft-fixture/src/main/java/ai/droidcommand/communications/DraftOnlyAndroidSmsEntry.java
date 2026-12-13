package ai.droidcommand.communications;

import android.content.Context;
import android.os.Message;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** Typed entry for the isolated fixture only. No exported service or manifest is registered here. */
final class DraftOnlyAndroidSmsEntry {
    private static final Pattern SYNTHETIC_ID = Pattern.compile("[a-f0-9]{32}");
    private final DraftOnlyBotsReplay replay = new DraftOnlyBotsReplay();
    private final AtomicReference<DraftOnlyArchiveSelection.Snapshot> runSelection = new AtomicReference<>();
    private final DraftOnlyArchiveSelection ownerFile;
    private final DraftOnlyAndroidCaller caller;
    private final DraftOnlySmsRoundTrip roundTrip;

    /** Read only the fixture’s app-private pairing; there is no production or request fallback. */
    static DraftOnlyAndroidSmsEntry fromOwnerContext(Context context) {
        var caller = new DraftOnlyAndroidCaller(context.getPackageManager(), DraftOnlyAndroidBotsPairing.fromContext(context));
        var ownerFile = DraftOnlyArchiveSelection.fromOwnerContext(context);
        var peer = DraftOnlyInstalledSmsPeer.fromContext(context);
        return new DraftOnlyAndroidSmsEntry(caller,
                new DraftOnlySmsRoundTrip(peer, () -> ownerFile.grants(System.currentTimeMillis()),
                        System::currentTimeMillis, new DraftOnlySmsAndroidExchange(context)),
                ownerFile);
    }

    DraftOnlyAndroidSmsEntry(DraftOnlyAndroidCaller caller, DraftOnlySmsRoundTrip roundTrip) {
        this(caller, roundTrip, null);
    }

    private DraftOnlyAndroidSmsEntry(DraftOnlyAndroidCaller caller, DraftOnlySmsRoundTrip roundTrip,
                                     DraftOnlyArchiveSelection ownerFile) {
        this.caller = Objects.requireNonNull(caller);
        this.roundTrip = Objects.requireNonNull(roundTrip);
        this.ownerFile = ownerFile;
    }

    String list(Message incoming, String requestId, String conversation) {
        return roundTrip.list(caller.current(incoming), requestId, conversation);
    }

    String stage(Message incoming, String requestId, String conversation, String marker) {
        return roundTrip.stage(caller.current(incoming), requestId, conversation, marker);
    }

    DraftOnlySmsReceipt.Status status(Message incoming, String requestId, String draftId) {
        return roundTrip.status(caller.current(incoming), requestId, draftId);
    }
    String frame(int frameworkUid, String raw, BooleanSupplier open) {
        return ownerFile == null ? null : frame(caller.current(frameworkUid), raw,
                ownerFile::read, System::currentTimeMillis, open);
    }

    /** Worker-side fixture routing only; it has no binder registration, queue, or production fallback. */
    String frame(Message incoming, String raw, Supplier<DraftOnlyArchiveSelection.Snapshot> ownerSelection, LongSupplier clock) {
        return frame(caller.current(incoming), raw, ownerSelection, clock, () -> true);
    }

    private String frame(BooleanSupplier paired, String raw,
                         Supplier<DraftOnlyArchiveSelection.Snapshot> ownerSelection, LongSupplier clock,
                         BooleanSupplier open) {
        if (!open.getAsBoolean() || !paired.getAsBoolean()) return null;
        try {
            long sampledAt = clock.getAsLong();
            var snapshot = ownerSelection.get();
            String selection = snapshot == null ? null : snapshot.conversation();
            var request = DraftOnlyBotsRequest.decode(raw, sampledAt, selection);
            if (request == null || !open.getAsBoolean() || !paired.getAsBoolean()) return null;
            if (selection == null || !SYNTHETIC_ID.matcher(selection).matches())
                return DraftOnlyBotsReply.refused(request);

            boolean discovery = request.route() == DraftOnlyArchiveRoute.DISCOVER;
            BooleanSupplier current = () -> {
                try {
                    long now = clock.getAsLong();
                    return open.getAsBoolean() && now >= sampledAt && (discovery
                            || (now < request.expiresAt() && DraftOnlyArchiveSelection.isConsentCurrent(snapshot, now))) && paired.getAsBoolean()
                            && snapshot.equals(ownerSelection.get());
                } catch (RuntimeException unavailable) {
                    return false;
                }
            };

            if (!current.getAsBoolean()) return DraftOnlyBotsReply.refused(request);
            // Discovery advertises only fixed capabilities. It cannot bind the service to a
            // pre-consent selection or use the receiver. Only the first authorized call pins it.
            if (discovery) return DraftOnlyBotsReply.discover(request);
            runSelection.compareAndSet(null, snapshot);
            if (!snapshot.equals(runSelection.get()) || !current.getAsBoolean())
                return DraftOnlyBotsReply.refused(request);
            if (!replay.claim(request, clock.getAsLong())) return DraftOnlyBotsReply.refused(request);

            String downstreamId = "dca-" + request.requestId();
            String result = switch (request.route()) {
                case LIST -> DraftOnlyBotsReply.list(request,
                        roundTrip.list(current, downstreamId, request.conversation()));
                case STAGE -> DraftOnlyBotsReply.stage(request,
                        roundTrip.stage(current, downstreamId, request.conversation(), request.marker()));
                case STATUS -> DraftOnlyBotsReply.status(request,
                        roundTrip.statusForConversation(current, downstreamId, request.draftId(), selection));
                default -> DraftOnlyBotsReply.refused(request);
            };
            if (!open.getAsBoolean() || !paired.getAsBoolean()) return null;
            return current.getAsBoolean() ? result : DraftOnlyBotsReply.refused(request);
        } catch (RuntimeException unavailable) {
            // A receiver may already have seen a request. No retry or success from ambiguity.
            return null;
        }
    }

}
