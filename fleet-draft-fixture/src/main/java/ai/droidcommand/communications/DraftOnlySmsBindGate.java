package ai.droidcommand.communications;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** One use after the pinned service connects. Does not start or bind any Android service. */
final class DraftOnlySmsBindGate {
    private static final String SMS_SERVICE = "com.victorious.sms.bridge.BridgeService";

    private final DraftOnlySmsRequest.Frame frame;
    private final BooleanSupplier currentAuthorization;
    private final Thread worker = Thread.currentThread();
    private boolean consumed;
    private boolean dispatched;
    private boolean closed;

    DraftOnlySmsBindGate(DraftOnlySmsRequest.Frame frame, BooleanSupplier currentAuthorization) {
        this.frame = Objects.requireNonNull(frame);
        this.currentAuthorization = Objects.requireNonNull(currentAuthorization);
    }

    String packageName() { return frame.peer().packageName(); }
    String serviceClassName() { return SMS_SERVICE; }
    String action() { return frame.peer().action(); }

    /**
     * On the calling worker, pass the OS-reported connected component. The callback must dispatch the frame
     * synchronously and return without waiting for a reply; never retain the frame to retry.
     */
    synchronized boolean dispatch(String connectedPackage, String connectedClass,
                                  Consumer<DraftOnlySmsRequest.Frame> send) {
        if (Thread.currentThread() != worker || closed || consumed) return false;
        consumed = true;
        if (!packageName().equals(connectedPackage) || !SMS_SERVICE.equals(connectedClass)
                || send == null || !currentAuthorization.getAsBoolean()) return false;
        send.accept(frame);
        dispatched = true;
        return true;
    }

    synchronized boolean dispatched() { return dispatched; }

    synchronized void close() { closed = true; }
}
