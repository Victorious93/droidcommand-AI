package ai.droidcommand.communications;

import android.util.JsonReader;
import android.util.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.util.HashSet;
import java.util.Set;

/** Isolated VictorSMS reply-envelope check. It never interprets a result as a draft receipt. */
final class DraftOnlySmsReply {
    private static final int MAX_FRAME_CHARS = 65_536;
    private static final int MAX_VALUE_DEPTH = 12;

    enum Outcome { RESULT, ERROR }

    private DraftOnlySmsReply() {}

    /** Pass only the UID stamped by Messenger, never a field of the reply. Null means rejected. */
    static Outcome accept(DraftOnlyVictorSmsPeer peer, DraftOnlyVictorSmsPeer.Expected expected,
                          int sendingUid, String frame) {
        if (expected == null || sendingUid != expected.uid() || frame == null ||
                frame.isEmpty() || frame.length() > MAX_FRAME_CHARS) return null;
        try (JsonReader reader = new JsonReader(new StringReader(frame))) {
            Set<String> seen = new HashSet<>();
            String request = null;
            String node = null;
            Boolean ok = null;
            boolean major = false;
            boolean result = false;
            boolean error = false;
            reader.beginObject();
            while (reader.hasNext()) {
                String name = reader.nextName();
                if (!seen.add(name)) return null;
                switch (name) {
                    case "protocol_major" -> {
                        if (reader.peek() != JsonToken.NUMBER || !"1".equals(reader.nextString())) return null;
                        major = true;
                    }
                    case "request_id" -> request = string(reader);
                    case "node_id" -> node = string(reader);
                    case "ok" -> {
                        if (reader.peek() != JsonToken.BOOLEAN) return null;
                        ok = reader.nextBoolean();
                    }
                    case "result" -> {
                        if (reader.peek() != JsonToken.BEGIN_OBJECT || !boundedValue(reader, 0)) return null;
                        result = true;
                    }
                    case "error" -> {
                        if (!readError(reader)) return null;
                        error = true;
                    }
                    default -> { return null; }
                }
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT || ok == null || !major ||
                    result != ok || error == ok ||
                    !peer.acceptReply(expected, sendingUid, 1, node, request)) return null;
            return ok ? Outcome.RESULT : Outcome.ERROR;
        } catch (IOException | IllegalStateException invalid) {
            return null;
        }
    }

    private static String string(JsonReader reader) throws IOException {
        if (reader.peek() != JsonToken.STRING) throw new IllegalStateException();
        return reader.nextString();
    }

    private static boolean readError(JsonReader reader) throws IOException {
        String category = null;
        String message = null;
        String code = null;
        Set<String> seen = new HashSet<>();
        reader.beginObject();
        while (reader.hasNext()) {
            String name = reader.nextName();
            if (!seen.add(name)) return false;
            switch (name) {
                case "category" -> category = string(reader);
                case "message" -> message = string(reader);
                case "code" -> code = string(reader);
                default -> { return false; }
            }
        }
        reader.endObject();
        return category != null && !category.isEmpty() && message != null && !message.isEmpty() &&
                (code == null || code.equals(category));
    }

    private static boolean boundedValue(JsonReader reader, int depth) throws IOException {
        if (depth > MAX_VALUE_DEPTH) return false;
        switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                Set<String> seen = new HashSet<>();
                reader.beginObject();
                while (reader.hasNext()) {
                    if (!seen.add(reader.nextName()) || !boundedValue(reader, depth + 1)) return false;
                }
                reader.endObject();
            }
            case BEGIN_ARRAY -> {
                reader.beginArray();
                while (reader.hasNext()) if (!boundedValue(reader, depth + 1)) return false;
                reader.endArray();
            }
            case NUMBER, STRING, BOOLEAN, NULL -> reader.skipValue();
            default -> { return false; }
        }
        return true;
    }
}
