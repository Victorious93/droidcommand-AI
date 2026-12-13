package android.os;
public final class Messenger {
    private final IBinder binder;
    public Messenger() { this.binder = ignored -> {}; }
    public Messenger(Handler handler) { this.binder = handler::dispatchMessage; }
    public Messenger(IBinder binder) { this.binder = binder; }
    public IBinder getBinder() { return binder; }
    public void send(Message message) throws RemoteException { binder.deliver(message); }
}
