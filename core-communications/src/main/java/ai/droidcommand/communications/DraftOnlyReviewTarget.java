package ai.droidcommand.communications;

import java.util.regex.Pattern;

/** One in-memory draft reservation for a single isolated acceptance run. */
final class DraftOnlyReviewTarget {
    private static final Pattern CONVERSATION = Pattern.compile("[a-f0-9]{32}");
    private static final Pattern REQUEST = Pattern.compile("[A-Za-z0-9_-]{8,64}");

    private String caller;
    private String target;
    private String draftId;
    private boolean confirmed;

    /**
     * Reserve before forwarding a permitted stage operation. The caller must come
     * from the authenticated transport. Even an uncertain result consumes this slot.
     */
    synchronized String reserve(String verifiedCaller, String conversation, String requestId) {
        if (draftId != null || verifiedCaller == null || verifiedCaller.codePoints().allMatch(Character::isWhitespace)
                || conversation == null || !CONVERSATION.matcher(conversation).matches()
                || requestId == null || !REQUEST.matcher(requestId).matches()) return null;
        caller = verifiedCaller;
        target = "c:" + conversation;
        draftId = "dca-" + requestId;
        return draftId;
    }

    /** Only an exact receipt from the trusted receiver unlocks a scoped lookup. */
    synchronized boolean confirmReceived(String verifiedCaller, String observedDraftId, String state) {
        if (draftId == null || !caller.equals(verifiedCaller) || !"received".equals(state)
                || !ArchiveDraftReceipt.matches(draftId, observedDraftId)) return false;
        confirmed = true;
        return true;
    }

    /** Null must be refused, never treated as an empty target list for the grant check. */
    synchronized String statusTarget(String verifiedCaller, String requestedDraftId) {
        return confirmed && caller.equals(verifiedCaller)
                && ArchiveDraftReceipt.matches(draftId, requestedDraftId) ? target : null;
    }
}
