package ai.droidcommand.communications;

import android.os.Bundle;
import android.os.Message;
import android.os.Messenger;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

final class DraftOnlyBotsMessengerChecks {
    private static final String ACTION = "ai.droidcommand.action.COMPANION_COMMS";
    private static int assertions;

    public static void main(String[] args) throws Exception {
        var entered = new CountDownLatch(1);
        var continueWork = new CountDownLatch(1);
        var answered = new CountDownLatch(1);
        var calls = new AtomicInteger();
        var captured = new AtomicReference<String>();
        var reply = new AtomicReference<Message>();
        var realReply = new Messenger(message -> {
            reply.set(message);
            answered.countDown();
        });
        try (var endpoint = new DraftOnlyBotsMessenger((uid, body, open) -> {
            calls.incrementAndGet();
            entered.countDown();
            await(continueWork);
            captured.set(uid + ":" + body + ":" + open.getAsBoolean());
            return "fixture-response";
        })) {
            check(endpoint.binderForAction("other") == null && endpoint.binderForAction(null) == null,
                    "only the existing fixture action may bind");
            var requestPipe = new Messenger(endpoint.binderForAction(ACTION));
            requestPipe.send(request(7, 42, "wrong kind", realReply));
            requestPipe.send(request(1, -1, "no framework uid", realReply));
            requestPipe.send(request(1, 42, "x".repeat(4097), realReply));
            requestPipe.send(request(1, 42, "missing reply", null));
            var extra = request(1, 42, "extra fields", realReply);
            extra.peekData().putInt("uid", 42);
            requestPipe.send(extra);
            check(calls.get() == 0, "invalid envelopes never dispatch");

            var msg = request(1, 42, "selected envelope", realReply);
            msg.arg1 = 7;
            requestPipe.send(msg);
            await(entered);
            msg.sendingUid = 99;
            msg.peekData().putString("request_json", "recycled data");
            msg.replyTo = null;
            requestPipe.send(request(1, 43, "overflow", realReply));
            continueWork.countDown();
            await(answered);
            check("42:selected envelope:true".equals(captured.get()), "copies framework UID and request before handoff");
            check(calls.get() == 1, "one active task and no queued overflow");
            check(reply.get().what == 2 && reply.get().peekData().size() == 1 &&
                    "fixture-response".equals(reply.get().peekData().getString("result_json")), "exact VictorBots reply envelope");
        }

        var closing = new CountDownLatch(1);
        var exited = new CountDownLatch(1);
        var suppressed = new AtomicInteger();
        var liveStatus = new AtomicReference<Boolean>();
        try (var endpoint = new DraftOnlyBotsMessenger((uid, body, open) -> {
            closing.countDown();
            try { new CountDownLatch(1).await(); }
            catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
            liveStatus.set(open.getAsBoolean());
            exited.countDown();
            return "late";
        })) {
            var pipe = new Messenger(endpoint.binderForAction(ACTION));
            var client = new Messenger(message -> suppressed.incrementAndGet());
            pipe.send(request(1, 42, "active", client));
            await(closing);
            endpoint.close();
            await(exited);
            check(Boolean.FALSE.equals(liveStatus.get()), "shutdown is visible to the in-flight dispatch guard");
            check(endpoint.binderForAction(ACTION) == null && suppressed.get() == 0, "closed endpoint has no binder or late reply");
        }
        System.out.println(assertions + " bounded VictorBots Messenger host checks passed");
    }

    private static Message request(int what, int uid, String body, Messenger reply) {
        var request = Message.obtain(null, what);
        request.sendingUid = uid;
        request.replyTo = reply;
        var data = new Bundle();
        data.putString("request_json", body);
        request.setData(data);
        return request;
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(3, TimeUnit.SECONDS)) throw new AssertionError("timed out waiting for host exchange");
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new AssertionError("host exchange interrupted", stopped);
        }
    }

    private static void check(boolean pass, String label) {
        if (!pass) throw new AssertionError(label);
        assertions++;
    }
}
