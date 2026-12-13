package ai.droidcommand.communications;

import android.util.JsonReader;
import android.util.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Manual VictorBots v1 ingress projection; performs no dispatch, pairing, or grant decisions. */
final class DraftOnlyBotsRequest {
    private static final long TTL_MS = 120_000L;
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{8,60}");
    private static final Pattern CONVERSATION = Pattern.compile("[a-f0-9]{32}");
    private static final Pattern NONCE = Pattern.compile("[a-f0-9]{32}");
    private static final Pattern DRAFT = Pattern.compile("dca-[A-Za-z0-9_-]{8,60}");
    private static final Pattern MARKER = Pattern.compile("Fleet no-send test: [A-Za-z0-9_-]{8,32}");
    private static final Pattern LIMIT = Pattern.compile("(?:[1-9][0-9]?|100)");
    private static final Pattern UNSIGNED = Pattern.compile("[0-9]{1,19}");

    record Request(DraftOnlyArchiveRoute route, String requestId, String nonce, long expiresAt,
                   String conversation, String marker, String draftId) {}

    private DraftOnlyBotsRequest() {}

    /** The selected conversation comes from local owner configuration, never the Binder frame. */
    static Request decode(String frame, long now, String ownerSelection) {
        if (frame == null || frame.isEmpty() || frame.length() > 4096 || now < 0) return null;
        try (var in = new JsonReader(new StringReader(frame))) {
            var seen = new HashSet<String>();
            String task = null;
            String id = null;
            String capability = null;
            String nonce = null;
            long timestamp = -1;
            long expiresAt = -1;
            Map<String, String> args = null;
            in.beginObject();
            while (in.hasNext()) {
                String name = in.nextName();
                if (!seen.add(name)) return null;
                switch (name) {
                    case "v", "min_v" -> { if (number(in) != 1) return null; }
                    case "task" -> task = string(in, 12);
                    case "request_id" -> id = string(in, 60);
                    case "capability" -> capability = string(in, 80);
                    case "nonce" -> nonce = string(in, 32);
                    case "ts" -> timestamp = number(in);
                    case "expires_at" -> expiresAt = number(in);
                    case "reason" -> string(in, 200); // Display reason is not identity or authority.
                    case "args" -> args = args(in);
                    default -> { return null; } // Includes actor, generic routing and permission claims.
                }
            }
            in.endObject();
            if (in.peek() != JsonToken.END_DOCUMENT
                    || !seen.containsAll(Set.of("v", "min_v", "task", "request_id"))
                    || !matches(ID, id)) return null;
            var route = DraftOnlyArchiveRoute.resolve(task, capability);
            if (route == DraftOnlyArchiveRoute.DISCOVER) {
                if (seen.size() != 4) return null;
                return new Request(route, id, null, 0L, null, null, null);
            }
            if (route == null || seen.size() != 10 || args == null || !matches(NONCE, nonce)
                    || timestamp < 0 || expiresAt <= timestamp || expiresAt - timestamp != TTL_MS
                    || now < timestamp || now >= expiresAt || !matches(CONVERSATION, ownerSelection)) return null;
            return switch (route) {
                case LIST -> args.keySet().equals(Set.of("limit")) && matches(LIMIT, args.get("limit"))
                        ? new Request(route, id, nonce, expiresAt, ownerSelection, null, null) : null;
                case STAGE -> args.keySet().equals(Set.of("conversation", "body"))
                        && ownerSelection.equals(args.get("conversation")) && matches(MARKER, args.get("body"))
                        ? new Request(route, id, nonce, expiresAt, ownerSelection, args.get("body"), null) : null;
                case STATUS -> args.keySet().equals(Set.of("message_id")) && matches(DRAFT, args.get("message_id"))
                        ? new Request(route, id, nonce, expiresAt, null, null, args.get("message_id")) : null;
                default -> null;
            };
        } catch (IOException | IllegalArgumentException | IllegalStateException invalid) {
            return null;
        }
    }

    private static Map<String, String> args(JsonReader in) throws IOException {
        var parsed = new HashMap<String, String>();
        in.beginObject();
        while (in.hasNext()) {
            String key = in.nextName();
            if (key.length() > 20 || parsed.size() >= 2 || parsed.containsKey(key)) throw new IllegalStateException();
            parsed.put(key, string(in, 80));
        }
        in.endObject();
        return parsed;
    }

    private static String string(JsonReader in, int max) throws IOException {
        if (in.peek() != JsonToken.STRING) throw new IllegalStateException();
        var value = in.nextString();
        if (value.length() > max) throw new IllegalStateException();
        return value;
    }

    private static long number(JsonReader in) throws IOException {
        if (in.peek() != JsonToken.NUMBER) throw new IllegalStateException();
        var raw = in.nextString();
        if (!UNSIGNED.matcher(raw).matches()) throw new IllegalStateException();
        return Long.parseLong(raw);
    }

    private static boolean matches(Pattern pattern, String value) {
        return value != null && pattern.matcher(value).matches();
    }
}
