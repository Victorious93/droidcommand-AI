package ai.droidcommand.communications;

import android.content.Context;
import android.util.JsonReader;
import android.util.JsonToken;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/** Read-only, bounded projection of the controller's current durable communications grants. */
final class DraftOnlyAndroidGrantFile implements Supplier<List<DraftOnlyOwnerConsent.Grant>> {
    private static final int BYTE_LIMIT = 131_072;
    private static final int GRANT_LIMIT = 256;
    private static final int SET_LIMIT = 256;
    private static final Set<String> REQUIRED =
            Set.of("id", "caller", "permissions", "one_time", "created", "revoked", "uses");

    private final Path file;

    static DraftOnlyAndroidGrantFile fromContext(Context context) {
        return new DraftOnlyAndroidGrantFile(context.getFilesDir().toPath()
                .resolve("communications").resolve("grants.json"));
    }

    DraftOnlyAndroidGrantFile(Path file) {
        this.file = Objects.requireNonNull(file);
    }

    @Override
    public List<DraftOnlyOwnerConsent.Grant> get() {
        // Read only the committed file. Never authorize from .tmp, imports, or cached grants.
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return List.of();
            byte[] bytes = new byte[BYTE_LIMIT + 1];
            int count = 0;
            try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                while (count < bytes.length) {
                    int read = input.read(bytes, count, bytes.length - count);
                    if (read < 0) break;
                    count += read;
                }
            }
            if (count > BYTE_LIMIT) return List.of();
            try (var reader = new JsonReader(new InputStreamReader(
                    new ByteArrayInputStream(bytes, 0, count), StandardCharsets.UTF_8.newDecoder()))) {
                return readGrants(reader);
            }
        } catch (IOException | RuntimeException unavailable) {
            return List.of();
        }
    }

    private static List<DraftOnlyOwnerConsent.Grant> readGrants(JsonReader reader) throws IOException {
        var grants = new ArrayList<DraftOnlyOwnerConsent.Grant>();
        var ids = new HashSet<String>();
        reader.beginArray();
        while (reader.hasNext()) {
            if (ids.size() >= GRANT_LIMIT) throw invalid();
            reader.beginObject();
            var fields = new HashSet<String>();
            String id = null, caller = null, bot = null;
            Set<String> contacts = null, permissions = null;
            Long expiry = null;
            boolean oneTime = false, revoked = false;
            while (reader.hasNext()) {
                String field = reader.nextName();
                if (!fields.add(field)) throw invalid();
                switch (field) {
                    case "id" -> id = string(reader);
                    case "caller" -> caller = string(reader);
                    case "bot" -> bot = string(reader);
                    case "contacts" -> contacts = strings(reader);
                    case "permissions" -> permissions = strings(reader);
                    case "expires" -> expiry = nonnegativeInteger(reader);
                    case "one_time" -> oneTime = reader.nextBoolean();
                    case "revoked" -> revoked = reader.nextBoolean();
                    case "created" -> nonnegativeInteger(reader);
                    case "uses" -> {
                        if (nonnegativeInteger(reader) > Integer.MAX_VALUE) throw invalid();
                    }
                    default -> throw invalid();
                }
            }
            reader.endObject();
            if (!fields.containsAll(REQUIRED) || !ids.add(id)) throw invalid();
            permissions.retainAll(Set.of("CREATE_DRAFTS", "READ_MESSAGES"));
            if (!permissions.isEmpty())
                grants.add(new DraftOnlyOwnerConsent.Grant(
                        caller, bot, contacts, permissions, expiry, oneTime, revoked));
        }
        reader.endArray();
        if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid();
        return List.copyOf(grants);
    }

    private static String string(JsonReader reader) throws IOException {
        if (reader.peek() != JsonToken.STRING) throw invalid();
        String value = reader.nextString();
        if (value.trim().isEmpty() || value.length() > 256) throw invalid();
        return value;
    }

    private static Set<String> strings(JsonReader reader) throws IOException {
        var result = new HashSet<String>();
        reader.beginArray();
        while (reader.hasNext()) {
            if (result.size() >= SET_LIMIT || !result.add(string(reader))) throw invalid();
        }
        reader.endArray();
        return result;
    }

    private static long nonnegativeInteger(JsonReader reader) throws IOException {
        if (reader.peek() != JsonToken.NUMBER) throw invalid();
        long value = Long.parseLong(reader.nextString());
        if (value < 0) throw invalid();
        return value;
    }

    private static IOException invalid() {
        return new IOException("Invalid durable communications grants");
    }
}
