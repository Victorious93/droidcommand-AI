package ai.droidcommand.communications;

import android.content.Context;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.function.BooleanSupplier;

/** A single owner-confirmed test archive selection; never reads production settings or grants. */
final class DraftOnlyArchiveSelection {
    private static final String NAME = "fleet-synthetic-archive-v1";
    private static final Pattern HEX = Pattern.compile("[a-f0-9]{32}");
    private static final int LENGTH = 65;
    private static final int CONSENT_LENGTH = LENGTH + 14;
    private static final long CONSENT_WINDOW_MS = 30 * 60 * 1000L;
    private static final Pattern TIMESTAMP = Pattern.compile("[1-9][0-9]{12}");
    private static final Object OWNER_WRITES = new Object();
    private final Path record;

    record Snapshot(String conversation, String generation, Long consentAt) {
        Snapshot(String conversation, String generation) { this(conversation, generation, null); }
    }

    static DraftOnlyArchiveSelection fromOwnerContext(Context context) {
        return new DraftOnlyArchiveSelection(context.getFilesDir().toPath());
    }

    DraftOnlyArchiveSelection(Path appFiles) {
        record = Objects.requireNonNull(appFiles).resolve(NAME);
    }

    Snapshot read() {
        try {
            if (!Files.isRegularFile(record, LinkOption.NOFOLLOW_LINKS)) return null;
            var bytes = new byte[CONSENT_LENGTH + 1];
            int size = 0;
            try (var in = Files.newInputStream(record, LinkOption.NOFOLLOW_LINKS)) {
                while (size < bytes.length) {
                    int n = in.read(bytes, size, bytes.length - size);
                    if (n == -1) break;
                    if (n == 0) return null;
                    size += n;
                }
            }
            if ((size != LENGTH && size != CONSENT_LENGTH) || bytes[32] != ':') return null;
            var id = new String(bytes, 0, 32, StandardCharsets.US_ASCII);
            var generation = new String(bytes, 33, 32, StandardCharsets.US_ASCII);
            if (!valid(id) || !valid(generation)) return null;
            if (size == LENGTH) return new Snapshot(id, generation);
            var stamp = new String(bytes, LENGTH + 1, 13, StandardCharsets.US_ASCII);
            return bytes[LENGTH] == ':' && TIMESTAMP.matcher(stamp).matches()
                    ? new Snapshot(id, generation, Long.parseLong(stamp)) : null;
        } catch (IOException | RuntimeException unavailable) {
            return null;
        }
    }

    /** Selecting an archive does not grant access. */
    boolean saveConfirmed(String conversation, String confirmation) {
        if (!valid(conversation) || !conversation.equals(confirmation)) return false;
        synchronized (OWNER_WRITES) {
            return replace(conversation, null);
        }
    }

    /** Separate local owner confirmation; refuses if its reviewed selection has changed. */
    boolean allowTestDrafts(Snapshot reviewed, long now) {
        return allowTestDrafts(reviewed, now, () -> true);
    }

    boolean allowTestDrafts(Snapshot reviewed, long now, BooleanSupplier currentReview) {
        if (reviewed == null || !TIMESTAMP.matcher(Long.toString(now)).matches()) return false;
        synchronized (OWNER_WRITES) {
            return reviewed.equals(read()) && currentReview.getAsBoolean() && replace(reviewed.conversation(), now);
        }
    }

    /** Serialize re-pairing with owner consent writes, including multiple Activity instances. */
    boolean changePairing(BooleanSupplier change) {
        synchronized (OWNER_WRITES) {
            return revokeTestDrafts() && change.getAsBoolean();
        }
    }

    /** Revocation preserves the archive, but invalidates previous in-flight snapshots. */
    boolean revokeTestDrafts() {
        synchronized (OWNER_WRITES) {
            var current = read();
            if (current == null) return !Files.exists(record, LinkOption.NOFOLLOW_LINKS);
            return current.consentAt() == null || replace(current.conversation(), null);
        }
    }

    /** Project only this exact archive and the two operations used by the no-send test. */
    List<DraftOnlyOwnerConsent.Grant> grants(long now) {
        var current = read();
        if (!isConsentCurrent(current, now)) return List.of();
        return List.of(new DraftOnlyOwnerConsent.Grant(DraftOnlyPairedCaller.VICTOR_BOTS,
                null, Set.of("c:" + current.conversation()), Set.of("READ_MESSAGES", "CREATE_DRAFTS"),
                current.consentAt() + CONSENT_WINDOW_MS, false, false));
    }

    static boolean isConsentCurrent(Snapshot snapshot, long now) {
        var issued = snapshot == null ? null : snapshot.consentAt();
        return issued != null && issued > 0 && now >= issued && now - issued < CONSENT_WINDOW_MS;
    }

    private boolean replace(String conversation, Long consentAt) {
        Path pending = null;
        try {
            if (Files.exists(record, LinkOption.NOFOLLOW_LINKS)
                    && !Files.isRegularFile(record, LinkOption.NOFOLLOW_LINKS)) return false;
            String generation = UUID.randomUUID().toString().replace("-", "");
            String value = conversation + ":" + generation + (consentAt == null ? "" : ":" + consentAt);
            pending = Files.createTempFile(record.getParent(), NAME + ".", ".pending");
            try (var out = new FileOutputStream(pending.toFile())) {
                out.write(value.getBytes(StandardCharsets.US_ASCII));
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
        synchronized (OWNER_WRITES) {
            try {
                if (Files.isDirectory(record, LinkOption.NOFOLLOW_LINKS)) return false;
                Files.deleteIfExists(record);
                return true;
            } catch (IOException | RuntimeException unavailable) {
                return false;
            }
        }
    }

    private static boolean valid(String value) {
        return value != null && HEX.matcher(value).matches();
    }
}
