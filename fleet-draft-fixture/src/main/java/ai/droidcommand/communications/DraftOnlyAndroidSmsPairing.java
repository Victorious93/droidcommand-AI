package ai.droidcommand.communications;

import android.content.Context;
import android.content.pm.PackageManager;
import android.util.JsonReader;
import android.util.JsonToken;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** Isolated owner-confirmed receiver identity. Never reads production settings or grants. */
final class DraftOnlyAndroidSmsPairing implements Supplier<DraftOnlyVictorSmsPeer.Pairing> {
    private static final String SMS = "com.victorious.sms";
    private static final String ACTION = "com.victorious.sms.action.BRIDGE";
    private static final String FILE = "fleet-victorsms-pairing-v1.json";
    private static final int MAX_FILE_BYTES = 512;
    private static final int MAX_CHARS = 65_536;
    private static final int MAX_NODES = 128;
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");
    private static final Pattern NODE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}");
    private static final Pattern CERT = Pattern.compile("[a-f0-9]{64}");
    private static final Pattern ACTION_FIELD = Pattern.compile("[A-Za-z0-9_.]{1,255}");

    private final Supplier<String> ownerPreference;

    static DraftOnlyAndroidSmsPairing fromContext(Context context) {
        var file = record(context);
        return new DraftOnlyAndroidSmsPairing(() -> read(file));
    }

    private static Path record(Context context) {
        return Objects.requireNonNull(context).getFilesDir().toPath().resolve(FILE);
    }

    private static String read(Path file) {
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return null;
            try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                byte[] bytes = new byte[MAX_FILE_BYTES + 1];
                int count = 0;
                while (count < bytes.length) {
                    int next = input.read(bytes, count, bytes.length - count);
                    if (next < 0) return new String(bytes, 0, count, StandardCharsets.US_ASCII);
                    if (next == 0) return null;
                    for (int i = count; i < count + next; i++) if (bytes[i] < 0) return null;
                    count += next;
                }
                return null;
            }
        } catch (IOException | RuntimeException unavailable) {
            return null;
        }
    }

    /** A local review session only. The independent pin must be confirmed after preview. */
    static final class Owner {
        private final Path file;
        private final PackageManager packages;
        private DraftOnlyVictorSmsPeer.Installed preview;

        Owner(Context context) {
            file = record(context);
            packages = context.getPackageManager();
        }

        synchronized String preview() {
            preview = installed();
            return preview == null ? null : preview.certs().get(0);
        }

        synchronized void cancelPreview() { preview = null; }

        synchronized boolean saveConfirmed(String approvedPin) {
            var shown = preview;
            preview = null;
            if (shown == null || approvedPin == null || !CERT.matcher(approvedPin).matches()
                    || !approvedPin.equals(shown.certs().get(0)) || !shown.equals(installed())) return false;
            // VictorSMS echoes target_node_id; it is a per-confirmation correlation label, not identity.
            String node = "fixture-sms-" + UUID.randomUUID();
            String snapshot = "{\"nodes\":[{\"package\":\"" + SMS + "\",\"node_id\":\"" + node
                    + "\",\"signing_cert_sha256\":\"" + approvedPin + "\",\"action\":\"" + ACTION + "\"}]}";
            Path temp = null;
            try {
                if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)
                        && !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return false;
                temp = Files.createTempFile(file.getParent(), FILE + ".", ".pending");
                try (var out = new FileOutputStream(temp.toFile())) {
                    out.write(snapshot.getBytes(StandardCharsets.US_ASCII));
                    out.getFD().sync();
                }
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                return true;
            } catch (IOException | RuntimeException unavailable) {
                return false;
            } finally {
                if (temp != null) {
                    try { Files.deleteIfExists(temp); }
                    catch (IOException | RuntimeException ignored) { /* Never read as an active pairing. */ }
                }
            }
        }

        synchronized boolean revoke() {
            preview = null;
            try {
                if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) return false;
                Files.deleteIfExists(file);
                return true;
            } catch (IOException | RuntimeException unavailable) {
                return false;
            }
        }

        private DraftOnlyVictorSmsPeer.Installed installed() {
            try { return DraftOnlyInstalledSmsPeer.inspect(packages, SMS); }
            catch (RuntimeException unavailable) { return null; }
        }
    }

    DraftOnlyAndroidSmsPairing(Supplier<String> ownerPreference) {
        this.ownerPreference = Objects.requireNonNull(ownerPreference);
    }

    @Override
    public DraftOnlyVictorSmsPeer.Pairing get() {
        try {
            String snapshot = ownerPreference.get();
            return snapshot == null || snapshot.length() > MAX_CHARS ? null : select(snapshot);
        } catch (IOException | RuntimeException unavailable) {
            return null;
        }
    }

    private static DraftOnlyVictorSmsPeer.Pairing select(String snapshot) throws IOException {
        try (JsonReader reader = new JsonReader(new StringReader(snapshot))) {
            reader.beginObject();
            if (!reader.hasNext() || !"nodes".equals(reader.nextName())) return null;
            reader.beginArray();
            var packages = new HashSet<String>();
            var ids = new HashSet<String>();
            DraftOnlyVictorSmsPeer.Pairing selected = null;
            while (reader.hasNext()) {
                if (packages.size() >= MAX_NODES) return null;
                reader.beginObject();
                var fields = new HashSet<String>();
                String pkg = null, id = null, cert = null, action = null;
                while (reader.hasNext()) {
                    var field = reader.nextName();
                    if (!fields.add(field)) return null;
                    switch (field) {
                        case "package" -> pkg = string(reader);
                        case "node_id" -> id = string(reader);
                        case "signing_cert_sha256" -> cert = string(reader);
                        case "action" -> {
                            if (reader.peek() == JsonToken.NULL) reader.nextNull();
                            else action = string(reader);
                        }
                        default -> { return null; }
                    }
                }
                reader.endObject();
                if (pkg == null || pkg.length() > 255 || !PACKAGE.matcher(pkg).matches()
                    || id == null || !NODE.matcher(id).matches()
                    || cert == null || !CERT.matcher(cert).matches()
                    || (action != null && !ACTION_FIELD.matcher(action).matches())
                    || !packages.add(pkg) || !ids.add(id)) return null;
                if (SMS.equals(pkg)) {
                    if (action != null && !ACTION.equals(action)) return null;
                    selected = new DraftOnlyVictorSmsPeer.Pairing(pkg, id, cert);
                }
            }
            reader.endArray();
            if (reader.hasNext()) return null;
            reader.endObject();
            return reader.peek() == JsonToken.END_DOCUMENT ? selected : null;
        }
    }

    private static String string(JsonReader reader) throws IOException {
        if (reader.peek() != JsonToken.STRING) throw new IOException("Expected a pairing string");
        return reader.nextString();
    }
}
