package ai.droidcommand.communications;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Messenger;
import android.os.RemoteException;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** One local Messenger exchange, only reachable through the draft-only fixture binding gate. */
final class DraftOnlySmsAndroidExchange implements DraftOnlySmsRoundTrip.Exchange {
    private static final long MAX_WAIT_MS = 3_000;
    private final Context context;
    private final long timeoutMs;

    DraftOnlySmsAndroidExchange(Context context) { this(context, MAX_WAIT_MS); }

    DraftOnlySmsAndroidExchange(Context context, long timeoutMs) {
        this.context = Objects.requireNonNull(context);
        if (timeoutMs < 1 || timeoutMs > MAX_WAIT_MS) throw new IllegalArgumentException("invalid wait");
        this.timeoutMs = timeoutMs;
    }

    private record Connected(ComponentName name, IBinder binder) {}

    @Override public DraftOnlySmsRoundTrip.Reply call(DraftOnlySmsBindGate gate) {
        if (gate == null || Looper.myLooper() == Looper.getMainLooper()) return null;
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        var target = new ComponentName(gate.packageName(), gate.serviceClassName());
        var connected = new CompletableFuture<Connected>();
        var received = new CompletableFuture<DraftOnlySmsRoundTrip.Reply>();
        var ended = new AtomicBoolean();
        var sent = new AtomicReference<DraftOnlySmsRequest.Frame>();
        var callback = new Messenger(new Handler(Looper.getMainLooper(), message -> {
            var frame = sent.get();
            if (frame != null && !ended.get() && remaining(deadline) > 0) {
                var response = DraftOnlySmsMessengerFrames.unpack(frame, message);
                if (response != null) received.complete(response);
            }
            return true;
        }));
        var connection = new ServiceConnection() {
            private void abort() {
                ended.set(true);
                connected.complete(null);
                received.complete(null);
            }

            @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                if (!target.equals(name) || binder == null) abort();
                else if (!ended.get()) connected.complete(new Connected(name, binder));
            }

            @Override public void onServiceDisconnected(ComponentName name) { abort(); }
            @Override public void onNullBinding(ComponentName name) { abort(); }
            @Override public void onBindingDied(ComponentName name) { abort(); }
        };

        boolean attempted = false;
        try {
            attempted = true;
            var intent = new Intent(gate.action()).setComponent(target);
            if (!context.bindService(intent, connection, Context.BIND_AUTO_CREATE)) return null;
            Connected peer = awaiting(connected, deadline);
            if (peer == null || ended.get()) return null;
            if (!gate.dispatch(peer.name().getPackageName(), peer.name().getClassName(), frame -> {
                if (ended.get() || remaining(deadline) <= 0) throw new IllegalStateException("binding expired");
                var request = DraftOnlySmsMessengerFrames.pack(frame, callback);
                sent.set(frame);
                try {
                    new Messenger(peer.binder()).send(request);
                } catch (RemoteException unavailable) {
                    throw new IllegalStateException("receiver unavailable", unavailable);
                }
            })) return null;
            var reply = awaiting(received, deadline);
            return ended.get() ? null : reply;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        } catch (TimeoutException | ExecutionException | RuntimeException unavailable) {
            return null;
        } finally {
            ended.set(true);
            sent.set(null);
            gate.close();
            if (attempted) {
                try { context.unbindService(connection); }
                catch (IllegalArgumentException | SecurityException alreadyUnavailable) { /* no binding to release */ }
            }
        }
    }

    private static long remaining(long deadline) { return deadline - System.nanoTime(); }

    private static <T> T awaiting(CompletableFuture<T> future, long deadline)
            throws InterruptedException, ExecutionException, TimeoutException {
        long wait = remaining(deadline);
        if (wait <= 0) throw new TimeoutException();
        return future.get(wait, TimeUnit.NANOSECONDS);
    }
}
