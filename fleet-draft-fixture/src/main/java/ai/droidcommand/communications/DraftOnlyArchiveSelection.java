package ai.droidcommand.communications;

import android.content.Context;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/** A single owner-confirmed test archive selection; never reads production settings or grants. */
final class DraftOnlyArchiveSelection {
    private static final String NAME = "fleet-synthetic-archive-v1";
    private static final Pattern HEX = Pattern.compile("[a-f0-9]{32}");
    private static final int LENGTH = 65;
    private final Path record;

    record Snapshot(String conversation, String generation) {}

    static DraftOnlyArchiveSelection fromOwnerContext(Context context) {
        return new DraftOnlyArchiveSelection(context.getFilesDir().toPath());
    }

    DraftOnlyArchiveSelection(Path appFiles) {
        record = Objects.requireNonNull(appFiles).resolve(NAME);
    }

    Snapshot read() {
        try {
            if (!Files.isRegularFile(record, LinkOption.NOFOLLOW_LINKS)) return null;
            var bytes = new byte[LENGTH + 1];
            int size = 0;
            try (var in = Files.newInputStream(record, LinkOption.NOFOLLOW_LINKS)) {
                while (size < bytes.length) {
                    int n = in.read(bytes, size, bytes.length - size);
                    if (n == -1) break;
                    if (n == 0) return null;
                    size += n;
                }
            }
            if (size != LENGTH || bytes[32] != ':') return null;
            var id = new String(bytes, 0, 32, StandardCharsets.US_ASCII);
            var generation = new String(bytes, 33, 32, StandardCharsets.US_ASCII);
            return valid(id) && valid(generation) ? new Snapshot(id, generation) : null;
        } catch (IOException | RuntimeException unavailable) {
            return null;
        }
    }

    /** Called only by a local owner flow after explicitly confirming the imported synthetic ID. */
    boolean saveConfirmed(String conversation, String confirmation) {
        if (!valid(conversation) || !conversation.equals(confirmation)) return false;
        Path pending = null;
        try {
            if (Files.exists(record, LinkOption.NOFOLLOW_LINKS)
                    && !Files.isRegularFile(record, LinkOption.NOFOLLOW_LINKS)) return false;
            String generation = UUID.randomUUID().toString().replace("-", "");
            pending = Files.createTempFile(record.getParent(), NAME + ".", ".pending");
            try (var out = new FileOutputStream(pending.toFile())) {
                out.write((conversation + ":" + generation).getBytes(StandardCharsets.US_ASCII));
                out.getFD().sync();
            }
            Files.move(pending, record, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException | RuntimeException unavailable) {
            return false;
        } finally {
            if (pending != null) {
                try { Files.deleteIfExists(pending); }
                catch (IOException | RuntimeException ignored) { /* Not a recognized selection. */ }
            }
        }
    }

    boolean revoke() {
        try {
            if (Files.isDirectory(record, LinkOption.NOFOLLOW_LINKS)) return false;
            Files.deleteIfExists(record);
            return true;
        } catch (IOException | RuntimeException unavailable) {
            return false;
        }
    }

    private static boolean valid(String value) {
        return value != null && HEX.matcher(value).matches();
    }
}
