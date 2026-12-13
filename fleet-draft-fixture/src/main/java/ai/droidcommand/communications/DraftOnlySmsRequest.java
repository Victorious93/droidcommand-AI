package ai.droidcommand.communications;

import java.util.regex.Pattern;

/** Frames only the manual synthetic exact lookup, stage and status calls; no transport or generic forwarding. */
final class DraftOnlySmsRequest {
    private static final Pattern CONVERSATION = Pattern.compile("[a-f0-9]{32}");
    private static final Pattern DRAFT = Pattern.compile("dca-[A-Za-z0-9_-]{8,64}");
    private static final Pattern MARKER = Pattern.compile("Fleet no-send test: [A-Za-z0-9_-]{8,32}");

    /** Only the restricted factories below can create a frame. */
    static final class Frame {
        private final DraftOnlyVictorSmsPeer.Expected peer;
        private final String body;

        private Frame(DraftOnlyVictorSmsPeer.Expected peer, String body) {
            this.peer = peer;
            this.body = body;
        }

        DraftOnlyVictorSmsPeer.Expected peer() { return peer; }
        String body() { return body; }
    }

    private DraftOnlySmsRequest() {}

    static Frame list(DraftOnlyVictorSmsPeer.Expected peer, String conversation) {
        if (peer == null || !matches(CONVERSATION, conversation)) return null;
        return envelope(peer, DraftOnlyArchiveRoute.LIST, "{\"conversation\":\"" + conversation + "\"}");
    }

    static Frame stage(DraftOnlyVictorSmsPeer.Expected peer, String conversation,
                        String draftId, String marker) {
        if (peer == null || !matches(CONVERSATION, conversation) || !matches(DRAFT, draftId)
                || !matches(MARKER, marker)) return null;
        return envelope(peer, DraftOnlyArchiveRoute.STAGE, "{\"conversation\":\"" + conversation
                + "\",\"draftId\":\"" + draftId + "\",\"body\":\"" + marker + "\",\"channel\":\"sms\"}");
    }

    static Frame status(DraftOnlyVictorSmsPeer.Expected peer, String draftId) {
        if (peer == null || !matches(DRAFT, draftId)) return null;
        return envelope(peer, DraftOnlyArchiveRoute.STATUS, "{\"draftId\":\"" + draftId + "\"}");
    }

    private static boolean matches(Pattern pattern, String value) {
        return value != null && pattern.matcher(value).matches();
    }

    // Expected has a private constructor and validates both envelope identifiers.
    // All parameter values above are also restricted to fixed ASCII patterns; nothing
    // from a caller can inject a literal, recipient field, or operation.
    private static Frame envelope(DraftOnlyVictorSmsPeer.Expected peer,
                                   DraftOnlyArchiveRoute operation, String parameters) {
        return new Frame(peer, "{\"protocol_major\":1,\"request_id\":\"" + peer.requestId() + "\",\"target_node_id\":\""
                + peer.nodeId() + "\",\"operation\":\"" + operation.receiverOperation()
                + "\",\"parameters\":" + parameters + "}");
    }
}
