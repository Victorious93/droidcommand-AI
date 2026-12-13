package ai.droidcommand.communications;

import java.util.regex.Pattern;

/** Fixed synthetic replies; a dispatcher must verify local identity and downstream results first. */
final class DraftOnlyBotsReply {
    // Only these JSON-safe identifiers can enter otherwise fixed response strings.
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{8,60}");
    private static final Pattern CONVERSATION = Pattern.compile("[a-f0-9]{32}");
    private static final Pattern DRAFT = Pattern.compile("dca-[A-Za-z0-9_-]{8,60}");

    private DraftOnlyBotsReply() {}

    /** Declare these routes only from a ready, paired fixture, not from a public Binder query. */
    static String discover(DraftOnlyBotsRequest.Request request) {
        if (!matchesRoute(request, DraftOnlyArchiveRoute.DISCOVER)) return refused(request);
        return success(request) + ",\"versions\":{\"min\":1,\"max\":1},\"capabilities\":["
                + "{\"id\":\"communications.list_conversations\",\"status\":\"available\"},"
                + "{\"id\":\"communications.create_draft\",\"status\":\"available\"},"
                + "{\"id\":\"communications.get_delivery_status\",\"status\":\"available\"}]}";
    }

    static String list(DraftOnlyBotsRequest.Request request, String confirmedConversation) {
        if (!matchesRoute(request, DraftOnlyArchiveRoute.LIST) || !matches(CONVERSATION, confirmedConversation)
                || !confirmedConversation.equals(request.conversation())) return refused(request);
        return result(request) + "\"conversations\":[{\"id\":\"" + confirmedConversation
                + "\",\"title\":\"Synthetic Fleet fixture\",\"provider\":\"sms\",\"message_count\":1}],"
                + "\"count\":1,\"truncated\":false}}";
    }

    static String stage(DraftOnlyBotsRequest.Request request, String confirmedDraft) {
        if (!matchesRoute(request, DraftOnlyArchiveRoute.STAGE)
                || !("dca-" + request.requestId()).equals(confirmedDraft)) return refused(request);
        return result(request) + "\"draft_id\":\"" + confirmedDraft
                + "\",\"state\":\"awaiting_owner\",\"awaiting_owner\":true,\"sent\":false,\"delivery_confirmed\":false}}";
    }

    /** Supply only the status verified against this exact request's draft and installed receiver. */
    static String status(DraftOnlyBotsRequest.Request request, DraftOnlySmsReceipt.Status confirmed) {
        if (!matchesRoute(request, DraftOnlyArchiveRoute.STATUS) || confirmed == null
                || !matches(DRAFT, request.draftId())) return refused(request);
        String prefix = result(request) + "\"draft_id\":\"" + request.draftId() + "\",";
        return switch (confirmed) {
            case AWAITING_OWNER -> prefix + "\"state\":\"awaiting_owner\",\"delivery_confirmed\":false}}";
            case OWNER_DECLINED -> prefix + "\"state\":\"declined\",\"delivery_confirmed\":false,\"review_outcome\":\"owner_declined\"}}";
            case EXPIRED -> prefix + "\"state\":\"declined\",\"delivery_confirmed\":false,\"review_outcome\":\"expired\"}}";
        };
    }

    static String refused(DraftOnlyBotsRequest.Request request) {
        if (request == null || !matches(ID, request.requestId())) return null;
        return "{\"v\":1,\"ok\":false,\"request_id\":\"" + request.requestId()
                + "\",\"state\":\"error\",\"code\":\"fixture_refused\"}";
    }

    private static boolean matchesRoute(DraftOnlyBotsRequest.Request request, DraftOnlyArchiveRoute route) {
        return request != null && request.route() == route && matches(ID, request.requestId());
    }

    private static boolean matches(Pattern pattern, String candidate) {
        return candidate != null && pattern.matcher(candidate).matches();
    }

    private static String success(DraftOnlyBotsRequest.Request request) {
        return "{\"v\":1,\"ok\":true,\"request_id\":\"" + request.requestId() + "\",\"state\":\"completed\"";
    }

    private static String result(DraftOnlyBotsRequest.Request request) {
        return success(request) + ",\"result\":{";
    }
}
