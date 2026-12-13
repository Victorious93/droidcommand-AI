package ai.droidcommand.communications;

import android.os.Bundle;
import android.os.Message;
import android.os.Messenger;

/** Android framing only for the isolated fixture. No binding, retry, or service entry point. */
final class DraftOnlySmsMessengerFrames {
    private static final int WHAT_REQUEST = 1;
    private static final int WHAT_RESPONSE = 2;
    private static final int MAX_RESPONSE_CHARS = 65_536;

    private DraftOnlySmsMessengerFrames() {}

    static Message pack(DraftOnlySmsRequest.Frame frame, Messenger callback) {
        if (frame == null || callback == null) return null;
        var data = new Bundle();
        data.putString("request", frame.body());
        var message = Message.obtain(null, WHAT_REQUEST);
        message.setData(data);
        message.replyTo = callback;
        return message;
    }

    /** Only Messenger's UID is considered. The round trip must still validate the reply envelope and receipt. */
    static DraftOnlySmsRoundTrip.Reply unpack(DraftOnlySmsRequest.Frame frame, Message message) {
        if (frame == null || message == null || message.what != WHAT_RESPONSE
                || message.sendingUid != frame.peer().uid()) return null;
        try {
            var data = message.peekData();
            if (data == null || data.size() != 1) return null;
            String response = data.getString("response");
            return response == null || response.isEmpty() || response.length() > MAX_RESPONSE_CHARS
                    ? null : new DraftOnlySmsRoundTrip.Reply(message.sendingUid, response);
        } catch (RuntimeException malformedBundle) {
            return null;
        }
    }
}
