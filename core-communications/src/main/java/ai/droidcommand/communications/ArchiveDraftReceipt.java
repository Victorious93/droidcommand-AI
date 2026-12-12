package ai.droidcommand.communications;

/** Pure receipt rules for the VictorSMS archive-draft protocol. Never sends or grants access. */
final class ArchiveDraftReceipt {
    private ArchiveDraftReceipt() {}

    static boolean matches(String expectedId, String observedId) {
        return expectedId != null && expectedId.equals(observedId);
    }

    static String reviewOutcome(String state, String outcome) {
        if (!"declined".equals(state)) return null;
        return "owner_declined".equals(outcome) || "expired".equals(outcome) ? outcome : null;
    }

    static String clientState(String state) {
        return switch (state) {
            case "received" -> "awaiting_owner";
            case "submitted", "declined", "failed" -> state;
            default -> "unknown";
        };
    }
}
