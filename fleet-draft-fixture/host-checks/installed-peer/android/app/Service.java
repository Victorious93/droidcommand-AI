package android.app;

public abstract class Service extends android.content.Context {
    @Override public android.content.pm.PackageManager getPackageManager() {
        throw new UnsupportedOperationException("Host check requires an explicit package manager");
    }
    public void onCreate() {}
    public abstract android.os.IBinder onBind(android.content.Intent intent);
    public void onDestroy() {}
}
