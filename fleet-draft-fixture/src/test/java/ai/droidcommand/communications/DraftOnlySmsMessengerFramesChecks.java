package ai.droidcommand.communications;

import android.os.Bundle;
import android.os.Message;
import android.os.Messenger;
import java.util.List;

public final class DraftOnlySmsMessengerFramesChecks {
    private static final String CERT = "ab".repeat(32);
    private static int checks;

    public static void main(String[] args) {
        var peer = new DraftOnlyVictorSmsPeer(
            () -> new DraftOnlyVictorSmsPeer.Pairing("com.victorious.sms", "fixture-sms", CERT),
            ignored -> new DraftOnlyVictorSmsPeer.Installed(123, List.of(CERT)));
        var expected = peer.beforeConnect("dca-status123");
        var frame = DraftOnlySmsRequest.status(expected, "dca-draft123");
        var callback = new Messenger();

        var outbound = DraftOnlySmsMessengerFrames.pack(frame, callback);
        check(outbound.what == 1, "fixed request message type");
        check(outbound.replyTo == callback, "exact callback");
        check(outbound.peekData().size() == 1 && frame.body().equals(outbound.peekData().getString("request")),
            "exact payload in single request key");
        check(DraftOnlySmsMessengerFrames.pack(frame, null) == null, "missing callback refused");
        check(DraftOnlySmsMessengerFrames.pack(null, callback) == null, "missing typed request refused");

        var good = response(2, 123, "{}");
        var reply = DraftOnlySmsMessengerFrames.unpack(frame, good);
        check(reply != null && reply.sendingUid() == 123 && "{}".equals(reply.frame()), "raw response with Android UID");
        var wrongSender = response(2, 456, "{}");
        wrongSender.arg1 = 123;
        check(DraftOnlySmsMessengerFrames.unpack(frame, wrongSender) == null, "arg1 cannot impersonate expected UID");
        check(DraftOnlySmsMessengerFrames.unpack(frame, response(2, -1, "{}")) == null, "missing Android UID refused");
        check(DraftOnlySmsMessengerFrames.unpack(frame, response(1, 123, "{}")) == null, "wrong response type refused");
        check(DraftOnlySmsMessengerFrames.unpack(frame, response(2, 123, "")) == null, "empty response refused");
        check(DraftOnlySmsMessengerFrames.unpack(frame, response(2, 123, "x".repeat(65_537))) == null,
            "oversized response refused");
        var noBundle = Message.obtain(null, 2);
        noBundle.sendingUid = 123;
        check(DraftOnlySmsMessengerFrames.unpack(frame, noBundle) == null, "missing bundle refused");
        var legacy = response(2, 123, "{}");
        legacy.setData(new Bundle());
        legacy.peekData().putString("frame", "{}");
        check(DraftOnlySmsMessengerFrames.unpack(frame, legacy) == null, "legacy response refused");
        var nonString = response(2, 123, "{}");
        nonString.peekData().putInt("response", 7);
        check(DraftOnlySmsMessengerFrames.unpack(frame, nonString) == null, "wrong value type refused");
        good.peekData().putString("unexpected", "extra");
        check(DraftOnlySmsMessengerFrames.unpack(frame, good) == null, "extra envelope keys refused");
        System.out.println(checks + " synthetic Messenger framing host checks passed");
    }

    private static Message response(int what, int uid, String body) {
        var message = Message.obtain(null, what);
        message.sendingUid = uid;
        var data = new Bundle();
        data.putString("response", body);
        message.setData(data);
        return message;
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        checks++;
    }
}
