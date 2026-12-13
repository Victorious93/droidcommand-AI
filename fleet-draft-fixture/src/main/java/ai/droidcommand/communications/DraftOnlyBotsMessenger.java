package ai.droidcommand.communications;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import java.util.Objects;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/** Bounded Messenger endpoint for the isolated draft fixture only. Not a registered service. */
final class DraftOnlyBotsMessenger implements AutoCloseable {
    private static final String ACTION = "ai.droidcommand.action.COMPANION_COMMS";
    private static final int REQUEST = 1;
    private static final int RESULT = 2;
    private static final int MAX_CHARS = 4096;
    private static final String REQUEST_JSON = "request_json";
    private static final String RESULT_JSON = "result_json";

    interface Dispatch {
        String handle(int frameworkUid, String body, BooleanSupplier open);
    }

    private final AtomicBoolean open = new AtomicBoolean(true);
    // At most one admitted item; saturation drops rather than queueing, executing inline or retrying.
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0L,
            TimeUnit.MILLISECONDS, new SynchronousQueue<>());
    private final Dispatch dispatch;
    private final Messenger messenger;

    static DraftOnlyBotsMessenger fromOwnerContext(Context context) {
        var entry = DraftOnlyAndroidSmsEntry.fromOwnerContext(context);
        return new DraftOnlyBotsMessenger(entry::frame);
    }

    DraftOnlyBotsMessenger(Dispatch dispatch) {
        this.dispatch = Objects.requireNonNull(dispatch);
        this.messenger = new Messenger(new Handler(Looper.getMainLooper(), this::accept));
    }

    IBinder binderForAction(String action) {
        return open.get() && ACTION.equals(action) ? messenger.getBinder() : null;
    }

    private boolean accept(Message incoming) {
        if (!open.get() || incoming == null || incoming.what != REQUEST
                || incoming.sendingUid < 0 || incoming.replyTo == null) return true;
        // Snapshot immutable input and framework identity on receipt. Never retain the Message or Bundle.
        try {
            Bundle data = incoming.peekData();
            if (data == null || data.size() != 1) return true;
            String body = data.getString(REQUEST_JSON);
            if (body == null || body.isEmpty() || body.length() > MAX_CHARS) return true;
            int uid = incoming.sendingUid;
            Messenger recipient = incoming.replyTo;
            worker.execute(() -> deliver(uid, body, recipient));
        } catch (RejectedExecutionException saturatedOrClosed) {
            // No work was queued. The client can display that it received no confirmation.
        } catch (RuntimeException malformedEnvelope) {
            // Refuse unknown or malformed values without leaking the raw frame.
        }
        return true;
    }

    private void deliver(int uid, String body, Messenger recipient) {
        if (!open.get()) return;
        try {
            String result = dispatch.handle(uid, body, open::get);
            if (!open.get() || result == null || result.isEmpty() || result.length() > MAX_CHARS) return;
            var response = Message.obtain(null, RESULT);
            var data = new Bundle();
            data.putString(RESULT_JSON, result);
            response.setData(data);
            recipient.send(response);
        } catch (RemoteException | RuntimeException unavailable) {
            // A completed stage is never rerun just because the result could not be delivered.
        }
    }

    @Override public void close() {
        if (open.compareAndSet(true, false)) worker.shutdownNow();
    }
}
