package android.content;

public abstract class Context {
    public static final int BIND_AUTO_CREATE = 1;
    public boolean bindService(Intent intent, ServiceConnection connection, int flags) {
        throw new UnsupportedOperationException("Host check requires a binding double");
    }
    public void unbindService(ServiceConnection connection) {
        throw new UnsupportedOperationException("Host check requires a binding double");
    }

    public static final int MODE_PRIVATE = 0;
    public String getPackageName() { return "ai.droidcommand.app"; }

    public abstract android.content.pm.PackageManager getPackageManager();

    public java.io.File getFilesDir() {
        throw new UnsupportedOperationException("Host check requires an explicit app-private fixture");
    }

    public SharedPreferences getSharedPreferences(String name, int mode) {
        throw new UnsupportedOperationException("Host check requires an explicit preferences fixture");
    }
}
