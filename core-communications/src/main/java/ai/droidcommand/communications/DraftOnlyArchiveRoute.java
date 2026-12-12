package ai.droidcommand.communications;

/**
 * The fixed operation names for a manual archive-draft fixture.
 * Resolving a route is not authorization: the transport still verifies pairing,
 * caller identity and current owner grants. This type never executes a request.
 */
enum DraftOnlyArchiveRoute {
    DISCOVER(null, "comms.capabilities"),
    LIST("communications.list_conversations", "comms.conversations.list"),
    STAGE("communications.create_draft", "message.draft.from_archive"),
    STATUS("communications.get_delivery_status", "message.draft.status");

    private final String capability;
    private final String receiverOperation;

    DraftOnlyArchiveRoute(String capability, String receiverOperation) {
        this.capability = capability;
        this.receiverOperation = receiverOperation;
    }

    String receiverOperation() {
        return receiverOperation;
    }

    /** Match exact decoded literals; a refused route must not reach a transport. */
    static DraftOnlyArchiveRoute resolve(String task, String capability) {
        if ("discover".equals(task) && capability == null) return DISCOVER;
        if (!"call".equals(task) || capability == null) return null;
        for (DraftOnlyArchiveRoute route : values()) {
            if (capability.equals(route.capability)) return route;
        }
        return null;
    }
}
