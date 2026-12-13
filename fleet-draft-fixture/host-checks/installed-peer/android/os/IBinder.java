package android.os;
public interface IBinder {
    void deliver(Message message) throws RemoteException;
}
