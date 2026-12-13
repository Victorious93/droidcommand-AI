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

/** App-private test pairing; never falls back to the production pairing or grant stores. */
final class DraftOnlyAndroidBotsPairingFile {
    private static final String NAME = "fleet-victorbots-pairing-v1.json";
    private static final int MAX_BYTES = 512;
    private final Path record;

    DraftOnlyAndroidBotsPairingFile(Context context) {
        record = Objects.requireNonNull(context).getFilesDir().toPath().resolve(NAME);
    }

    String read() {
        try {
            if (!Files.isRegularFile(record, LinkOption.NOFOLLOW_LINKS)) return null;
            try (var in = Files.newInputStream(record, LinkOption.NOFOLLOW_LINKS)) {
                var data = new byte[MAX_BYTES + 1];
                int size = 0;
                while (size < data.length) {
                    int n = in.read(data, size, data.length - size);
                    if (n == -1) return new String(data, 0, size, StandardCharsets.US_ASCII);
                    for (int i = size; i < size + n; i++) if (data[i] < 0) return null;
                    size += n;
                }
                return null;
            }
        } catch (IOException | RuntimeException unavailable) {
            return null;
        }
    }

    private boolean replace(String snapshot) {
        Path temp = null;
        try {
            if (Files.exists(record, LinkOption.NOFOLLOW_LINKS)
                    && !Files.isRegularFile(record, LinkOption.NOFOLLOW_LINKS)) return false;
            temp = Files.createTempFile(record.getParent(), NAME + ".", ".pending");
            try (var out = new FileOutputStream(temp.toFile())) {
                out.write(snapshot.getBytes(StandardCharsets.US_ASCII));
                out.getFD().sync();
            }
            // Never fall back to overwriting the live record if the atomic move is unavailable.
            Files.move(temp, record, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException | RuntimeException unavailable) {
            return false;
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException | RuntimeException ignored) {
                    // The reader never considers a pending file.
                }
            }
        }
    }

    private boolean remove() {
        try {
            if (Files.isDirectory(record, LinkOption.NOFOLLOW_LINKS)) return false;
            Files.deleteIfExists(record);
            return true;
        } catch (IOException | RuntimeException unavailable) {
            return false;
        }
    }

    /** For one local owner-review session only, never an exported service or message handler. */
    static final class Owner {
        private final DraftOnlyAndroidBotsPairingFile store;
        private final DraftOnlyAndroidBotsEnrollment enrollment;

        Owner(Context context) {
            store = new DraftOnlyAndroidBotsPairingFile(context);
            enrollment = new DraftOnlyAndroidBotsEnrollment(context.getPackageManager());
        }

        synchronized String preview() {
            return enrollment.preview();
        }

        synchronized boolean saveConfirmed(String ownerVerifiedDigest) {
            var snapshot = enrollment.confirm(ownerVerifiedDigest);
            return snapshot != null && store.replace(snapshot);
        }

        synchronized void cancelPreview() {
            enrollment.confirm(null);
        }

        synchronized boolean revoke() {
            enrollment.confirm(null);
            return store.remove();
        }
    }
}
