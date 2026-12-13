package ai.droidcommand.communications;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** Fixture-only archive lookup and draft review coordinator. Entry point must authenticate VictorBots before each use. */
final class DraftOnlySmsRoundTrip {
    record Reply(int sendingUid, String frame) {}

    /** A binding must use the selected peer and the OS-stamped UID. Host checks use a fake exchange. */
    interface Exchange {
        Reply call(DraftOnlySmsBindGate binding);
    }

    private final DraftOnlyVictorSmsPeer peer;
    private final DraftOnlyReviewTarget target = new DraftOnlyReviewTarget();
    private final DraftOnlyOwnerConsent consent;
    private final Exchange exchange;
    private record Preview(String conversation, DraftOnlyVictorSmsPeer.Expected receiver) {}
    private Preview preview;
    private record ConfirmedDraft(String id, DraftOnlyVictorSmsPeer.Expected receiver) {}
    private volatile ConfirmedDraft confirmedDraft;

    DraftOnlySmsRoundTrip(DraftOnlyVictorSmsPeer peer,
                          Supplier<List<DraftOnlyOwnerConsent.Grant>> grants, LongSupplier clock,
                          Exchange exchange) {
        this.peer = Objects.requireNonNull(peer);
        this.consent = new DraftOnlyOwnerConsent(grants, target, clock);
        this.exchange = Objects.requireNonNull(exchange);
    }

    /** Return only the same operator-selected synthetic ID, never archive metadata or other rows. */
    synchronized String list(BooleanSupplier callerCurrent, String requestId, String conversation) {
        if (!current(callerCurrent)) return null;
        preview = null; // A failed refresh cannot leave a previously previewed selection valid.
        if (conversation == null) return null;
        var scope = Map.of("conversation", conversation);
        if (!consent.permits(DraftOnlyArchiveRoute.LIST, scope)) return null;
        var expected = peer.beforeConnect(requestId);
        var request = DraftOnlySmsRequest.list(expected, conversation);
        if (request == null) return null;
        Reply reply = exchange(callerCurrent, request, DraftOnlyArchiveRoute.LIST, scope);
        if (reply == null || !DraftOnlySmsArchivePreview.matches(peer, expected, reply.sendingUid(),
                conversation, reply.frame())) return null;
        if (!current(callerCurrent) || !consent.permits(DraftOnlyArchiveRoute.LIST, scope)) return null;
        preview = new Preview(conversation, expected);
        return conversation;
    }

    /** The local fixture generates requestId. This route cannot select a bot or a real recipient. */
    synchronized String stage(BooleanSupplier callerCurrent, String requestId, String conversation, String marker) {
        if (!current(callerCurrent) || conversation == null) return null;
        var scope = Map.of("conversation", conversation);
        var selected = preview;
        if (selected == null || !selected.conversation().equals(conversation)
                || selected.receiver().requestId().equals(requestId)) return null;
        var expected = peer.beforeConnect(requestId);
        if (!DraftOnlyVictorSmsPeer.samePeer(selected.receiver(), expected)) return null;
        BooleanSupplier selectionCurrent = () -> current(callerCurrent)
                && consent.permits(DraftOnlyArchiveRoute.LIST, scope);
        if (!selectionCurrent.getAsBoolean() || !consent.permits(DraftOnlyArchiveRoute.STAGE, scope)) return null;
        // The receipt uses the stage request ID for the reserved draft ID.
        var request = DraftOnlySmsRequest.stage(expected, conversation, requestId, marker);
        if (request == null) return null;
        String caller = DraftOnlyPairedCaller.VICTOR_BOTS;
        String draftId = target.reserve(caller, conversation, requestId.substring(4));
        if (draftId == null || !consent.permits(DraftOnlyArchiveRoute.STAGE, scope)) return null;

        Reply reply = exchange(selectionCurrent, request, DraftOnlyArchiveRoute.STAGE, scope);
        if (reply == null || !DraftOnlySmsReceipt.stage(peer, expected, reply.sendingUid(), draftId, reply.frame())
                || !selectionCurrent.getAsBoolean() || !consent.permits(DraftOnlyArchiveRoute.STAGE, scope)) return null;
        if (!target.confirmReceived(caller, draftId, "received")) return null;
        confirmedDraft = new ConfirmedDraft(draftId, expected);
        return draftId;
    }

    DraftOnlySmsReceipt.Status statusForConversation(BooleanSupplier callerCurrent, String requestId,
                                                    String draftId, String conversation) {
        if (conversation == null || !("c:" + conversation).equals(
                target.statusTarget(DraftOnlyPairedCaller.VICTOR_BOTS, draftId))) return null;
        return status(callerCurrent, requestId, draftId);
    }

    DraftOnlySmsReceipt.Status status(BooleanSupplier callerCurrent, String requestId, String draftId) {
        if (!current(callerCurrent) || draftId == null || draftId.equals(requestId)) return null;
        var scope = Map.of("message_id", draftId);
        if (!consent.permits(DraftOnlyArchiveRoute.STATUS, scope)) return null;
        var confirmed = confirmedDraft;
        if (confirmed == null || !confirmed.id().equals(draftId)) return null;
        var expected = peer.beforeConnect(requestId);
        if (!DraftOnlyVictorSmsPeer.samePeer(confirmed.receiver(), expected)) return null;
        var request = DraftOnlySmsRequest.status(expected, draftId);
        if (request == null || !consent.permits(DraftOnlyArchiveRoute.STATUS, scope)) return null;
        Reply reply = exchange(callerCurrent, request, DraftOnlyArchiveRoute.STATUS, scope);
        if (reply == null) return null;
        var status = DraftOnlySmsReceipt.status(peer, expected, reply.sendingUid(), draftId, reply.frame());
        return status != null && current(callerCurrent)
                && consent.permits(DraftOnlyArchiveRoute.STATUS, scope) ? status : null;
    }

    private static boolean current(BooleanSupplier caller) {
        try { return caller != null && caller.getAsBoolean(); }
        catch (RuntimeException unavailable) { return false; }
    }

    private Reply exchange(BooleanSupplier callerCurrent, DraftOnlySmsRequest.Frame request,
                           DraftOnlyArchiveRoute route, Map<String, String> scope) {
        var binding = new DraftOnlySmsBindGate(request,
                () -> current(callerCurrent) && peer.stillPaired(request.peer()) && consent.permits(route, scope));
        try {
            Reply result = exchange.call(binding);
            return binding.dispatched() ? result : null;
        } catch (RuntimeException unavailable) {
            // The draft could already have been staged. Never retry the exchange.
            return null;
        } finally {
            binding.close();
        }
    }
}
