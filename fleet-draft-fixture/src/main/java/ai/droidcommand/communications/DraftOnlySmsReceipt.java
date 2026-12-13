package ai.droidcommand.communications;

import android.util.JsonReader;
import android.util.JsonToken;
import java.io.IOException;
import java.io.StringReader;

/** Projects only the three no-send review states; never exposes private receipt details. */
final class DraftOnlySmsReceipt {
    enum Status { AWAITING_OWNER, OWNER_DECLINED, EXPIRED }

    private record Fields(String state, String outcome, boolean hasDetail) {}

    private DraftOnlySmsReceipt() {}

    static boolean stage(DraftOnlyVictorSmsPeer peer, DraftOnlyVictorSmsPeer.Expected expected,
                         int uid, String expectedDraftId, String frame) {
        Fields fields = read(peer, expected, uid, expectedDraftId, frame);
        return fields != null && "received".equals(fields.state())
                && fields.outcome() == null && !fields.hasDetail();
    }

    static Status status(DraftOnlyVictorSmsPeer peer, DraftOnlyVictorSmsPeer.Expected expected,
                         int uid, String expectedDraftId, String frame) {
        Fields fields = read(peer, expected, uid, expectedDraftId, frame);
        if (fields == null) return null;
        if ("received".equals(fields.state()) && fields.outcome() == null) return Status.AWAITING_OWNER;
        if (!"declined".equals(fields.state())) return null;
        if ("owner_declined".equals(fields.outcome())) return Status.OWNER_DECLINED;
        if ("expired".equals(fields.outcome())) return Status.EXPIRED;
        return null;
    }

    private static Fields read(DraftOnlyVictorSmsPeer peer, DraftOnlyVictorSmsPeer.Expected expected,
                               int uid, String expectedDraftId, String frame) {
        if (expectedDraftId == null || expectedDraftId.codePoints().allMatch(Character::isWhitespace) ||
                DraftOnlySmsReply.accept(peer, expected, uid, frame) != DraftOnlySmsReply.Outcome.RESULT)
            return null;
        // Only read the already-validated immutable frame. The envelope check
        // rejected duplicates at every level and authenticated the sender.
        try (JsonReader reader = new JsonReader(new StringReader(frame))) {
            reader.beginObject();
            while (reader.hasNext()) {
                if ("result".equals(reader.nextName())) return result(reader, expectedDraftId);
                reader.skipValue();
            }
        } catch (IOException | IllegalStateException invalid) {
            return null;
        }
        return null;
    }

    private static Fields result(JsonReader reader, String expectedDraftId) throws IOException {
        String draft = null;
        String state = null;
        String outcome = null;
        boolean detail = false;
        reader.beginObject();
        while (reader.hasNext()) {
            String name = reader.nextName();
            if (reader.peek() != JsonToken.STRING) return null;
            switch (name) {
                case "draftId" -> draft = reader.nextString();
                case "state" -> state = reader.nextString();
                case "review_outcome" -> outcome = reader.nextString();
                case "detail" -> {
                    if (reader.nextString().length() > 200) return null;
                    detail = true;
                }
                default -> { return null; }
            }
        }
        reader.endObject();
        return expectedDraftId.equals(draft) && state != null ? new Fields(state, outcome, detail) : null;
    }
}
