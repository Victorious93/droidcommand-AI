package ai.droidcommand.communications;

import android.content.Context;
import android.os.Message;
import java.util.Objects;

/** Typed entry for the isolated fixture only. No exported service or manifest is registered here. */
final class DraftOnlyAndroidSmsEntry {
    private final DraftOnlyAndroidCaller caller;
    private final DraftOnlySmsRoundTrip roundTrip;

    /** Read only the fixture’s app-private pairing; there is no production or request fallback. */
    static DraftOnlyAndroidSmsEntry fromOwnerContext(Context context) {
        var caller = new DraftOnlyAndroidCaller(context.getPackageManager(), DraftOnlyAndroidBotsPairing.fromContext(context));
        var grants = DraftOnlyAndroidGrantFile.fromContext(context);
        var peer = DraftOnlyInstalledSmsPeer.fromContext(context);
        return new DraftOnlyAndroidSmsEntry(caller,
                new DraftOnlySmsRoundTrip(peer, grants, System::currentTimeMillis, new DraftOnlySmsAndroidExchange(context)));
    }

    DraftOnlyAndroidSmsEntry(DraftOnlyAndroidCaller caller, DraftOnlySmsRoundTrip roundTrip) {
        this.caller = Objects.requireNonNull(caller);
        this.roundTrip = Objects.requireNonNull(roundTrip);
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
}
