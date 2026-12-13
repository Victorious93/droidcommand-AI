package ai.droidcommand.communications;

import android.util.JsonReader;
import android.util.JsonToken;
import java.io.IOException;
import java.io.StringReader;

/** Accepts only metadata consistent with the pinned one-row synthetic archive, not message data. */
final class DraftOnlySmsArchivePreview {
    private static final String FIXTURE_TIME = "1767614400000";

    private DraftOnlySmsArchivePreview() {}

    static boolean matches(DraftOnlyVictorSmsPeer peer, DraftOnlyVictorSmsPeer.Expected expected,
                           int uid, String conversation, String frame) {
        if (conversation == null || frame == null || frame.length() > 2048 ||
                DraftOnlySmsReply.accept(peer, expected, uid, frame) != DraftOnlySmsReply.Outcome.RESULT)
            return false;
        // Envelope verification checks caller identity, request identity, JSON structure and duplicates.
        try (var reader = new JsonReader(new StringReader(frame))) {
            reader.beginObject();
            while (reader.hasNext()) {
                if ("result".equals(reader.nextName())) return matchesResult(reader, conversation);
                reader.skipValue();
            }
        } catch (IOException | IllegalStateException invalid) {
            return false;
        }
        return false;
    }

    private static boolean matchesResult(JsonReader reader, String conversation) throws IOException {
        int fields = 0;
        reader.beginObject();
        while (reader.hasNext()) {
            switch (reader.nextName()) {
                case "count" -> { if (!number(reader, "1")) return false; }
                case "truncated" -> { if (!falseValue(reader)) return false; }
                case "conversations" -> {
                    reader.beginArray();
                    if (!reader.hasNext() || !matchesRow(reader, conversation) || reader.hasNext()) return false;
                    reader.endArray();
                }
                default -> { return false; }
            }
            fields++;
        }
        reader.endObject();
        return fields == 3;
    }

    private static boolean matchesRow(JsonReader reader, String conversation) throws IOException {
        int fields = 0;
        reader.beginObject();
        while (reader.hasNext()) {
            switch (reader.nextName()) {
                case "id" -> {
                    if (reader.peek() != JsonToken.STRING || !conversation.equals(reader.nextString())) return false;
                }
                case "title" -> {
                    // Accept the shape, never report or retain the title.
                    if (reader.peek() != JsonToken.STRING || reader.nextString().length() > 128) return false;
                }
                case "provider" -> {
                    if (reader.peek() != JsonToken.STRING) return false;
                    var provider = reader.nextString();
                    if (!"SMS".equals(provider) && !"sms".equals(provider)) return false;
                }
                case "is_group" -> { if (!falseValue(reader)) return false; }
                case "message_count" -> { if (!number(reader, "1")) return false; }
                case "last_ts" -> { if (!number(reader, FIXTURE_TIME)) return false; }
                default -> { return false; }
            }
            fields++;
        }
        reader.endObject();
        return fields == 6;
    }

    private static boolean number(JsonReader reader, String expected) throws IOException {
        return reader.peek() == JsonToken.NUMBER && expected.equals(reader.nextString());
    }

    private static boolean falseValue(JsonReader reader) throws IOException {
        return reader.peek() == JsonToken.BOOLEAN && !reader.nextBoolean();
    }
}
