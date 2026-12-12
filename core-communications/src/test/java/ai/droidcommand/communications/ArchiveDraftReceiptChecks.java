package ai.droidcommand.communications;

import java.util.Objects;

/** Standalone JVM checks of the receipt rules, with no transports or app dependencies. */
public final class ArchiveDraftReceiptChecks {
    private ArchiveDraftReceiptChecks() {}

    public static void main(String[] args) {
        String expected = "dca-synthetic_fixture";
        equal(true, ArchiveDraftReceipt.matches(expected, expected));
        equal(false, ArchiveDraftReceipt.matches(expected, "dca-other_fixture"));
        equal(false, ArchiveDraftReceipt.matches(expected, expected.toUpperCase(java.util.Locale.ROOT)));
        equal(false, ArchiveDraftReceipt.matches(expected, null));

        equal("owner_declined", ArchiveDraftReceipt.reviewOutcome("declined", "owner_declined"));
        equal("expired", ArchiveDraftReceipt.reviewOutcome("declined", "expired"));
        equal(null, ArchiveDraftReceipt.reviewOutcome("declined", null));
        equal(null, ArchiveDraftReceipt.reviewOutcome("declined", "OWNER_DECLINED"));
        equal(null, ArchiveDraftReceipt.reviewOutcome("declined", "other"));
        equal(null, ArchiveDraftReceipt.reviewOutcome("received", "owner_declined"));
        equal(null, ArchiveDraftReceipt.reviewOutcome("submitted", "expired"));

        equal("awaiting_owner", ArchiveDraftReceipt.clientState("received"));
        equal("submitted", ArchiveDraftReceipt.clientState("submitted"));
        equal("declined", ArchiveDraftReceipt.clientState("declined"));
        equal("failed", ArchiveDraftReceipt.clientState("failed"));
        equal("unknown", ArchiveDraftReceipt.clientState("unknown"));
        equal("unknown", ArchiveDraftReceipt.clientState("future-status"));
        equal("unknown", ArchiveDraftReceipt.clientState(""));
        System.out.println("18 archive draft receipt checks passed");
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual))
            throw new AssertionError("Expected " + expected + "; got " + actual);
    }
}
