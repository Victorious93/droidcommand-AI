package ai.droidcommand.communications;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Comparator;

final class DraftOnlyArchiveSelectionChecks {
    private static final String ID = "a123".repeat(8);
    private static final String OTHER = "b789".repeat(8);
    private static int assertions;

    public static void main(String[] args) throws Exception {
        var dir = Files.createTempDirectory("fleet-fixture-selection");
        try {
            var selection = new DraftOnlyArchiveSelection(dir);
            var record = dir.resolve("fleet-synthetic-archive-v1");
            check(selection.read() == null, "unset selection is refused");
            check(!selection.saveConfirmed(ID, OTHER) && selection.read() == null, "separate confirmation must match");
            check(!selection.saveConfirmed(" " + ID, " " + ID), "no normalization or arbitrary destination");
            check(!selection.saveConfirmed(null, null), "null confirmation refused");
            check(selection.saveConfirmed(ID, ID), "matching owner confirmation written");
            var first = selection.read();
            check(first != null && ID.equals(first.conversation()), "reads exactly selected ID");
            check(first.equals(new DraftOnlyArchiveSelection(dir).read()), "new readers see committed generation");
            check(!selection.saveConfirmed(OTHER, ID) && first.equals(selection.read()), "invalid edit leaves previous selection");
            check(selection.saveConfirmed(ID, ID) && !first.equals(selection.read()), "same reselected ID has new generation");
            var selected = selection.read();
            Files.writeString(record, selected.conversation() + ":" + selected.generation() + ":1797180000000",
                    StandardCharsets.US_ASCII);
            check(selection.read() != null && ID.equals(selection.read().conversation()),
                    "a bounded consent record keeps the same single archive selection");
            long now = 1_797_180_000_000L;
            check(selection.saveConfirmed(ID, ID) && selection.grants(now).isEmpty(),
                    "archive selection alone never grants access");
            var pending = selection.read();
            check(selection.saveConfirmed(ID, ID) && !selection.allowTestDrafts(pending, now)
                    && selection.grants(now).isEmpty(), "stale reviewed selection cannot grant access");
            var current = selection.read();
            check(selection.allowTestDrafts(current, now) && !current.equals(selection.read()),
                    "explicit consent opens a fresh run");
            var active = selection.read();
            var grants = selection.grants(now);
            check(grants.size() == 1
                    && grants.get(0).caller().equals("com.victorious.bots")
                    && grants.get(0).contacts().equals(java.util.Set.of("c:" + ID))
                    && grants.get(0).permissions().equals(java.util.Set.of("READ_MESSAGES", "CREATE_DRAFTS"))
                    && grants.get(0).expiryMs() == now + 1_800_000L,
                    "consent gives only two permissions for one synthetic archive and one caller");
            check(selection.grants(now - 1).isEmpty() && selection.grants(now + 1_800_000L).isEmpty()
                    && !selection.grants(now + 1_799_999L).isEmpty(),
                    "consent respects clock rollback and expires at the exact boundary");
            check(selection.revokeTestDrafts() && selection.grants(now).isEmpty()
                    && !active.equals(selection.read()) && ID.equals(selection.read().conversation()),
                    "revocation keeps the archive but ends the old run");
            check(!selection.allowTestDrafts(active, now), "old consent cannot be restored without a new review");
            check(selection.revoke() && selection.read() == null && !Files.exists(record), "revocation clears selection");
            check(selection.revoke(), "revoke is idempotent");

            for (var invalid : new String[]{ID, ID + ":123", ID + ":" + "0".repeat(32) + "\n",
                    "F".repeat(32) + ":" + "0".repeat(32), "x".repeat(4096)}) {
                Files.writeString(record, invalid, StandardCharsets.US_ASCII);
                check(selection.read() == null, "malformed selection never used");
            }
            Files.delete(record);
            var unrelated = dir.resolve("ignored-owner-settings");
            Files.writeString(unrelated, ID + ":" + "a".repeat(32), StandardCharsets.US_ASCII);
            check(selection.read() == null, "never falls back to other settings");
            Files.createSymbolicLink(record, unrelated);
            check(selection.read() == null && !selection.saveConfirmed(ID, ID), "symlink never followed on read or save");
            check(selection.revoke() && Files.isRegularFile(unrelated), "revokes symlink without deleting target");
            Files.createDirectory(record);
            check(selection.read() == null && !selection.saveConfirmed(ID, ID) && !selection.revoke(),
                    "directory collision refused without deletion");
        } finally {
            try (var files = Files.walk(dir)) {
                for (var file : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
            }
        }
        System.out.println(assertions + " isolated owner archive selection checks passed");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        assertions++;
    }
}
