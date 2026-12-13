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
