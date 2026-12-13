package android.os;
/** Calls a test callback inline; does not simulate Android threading. */
public final class Handler {
    public interface Callback { boolean handleMessage(Message message); }
    private final Callback callback;
    public Handler(Looper ignored, Callback callback) { this.callback = callback; }
    public void dispatchMessage(Message message) { callback.handleMessage(message); }
}
