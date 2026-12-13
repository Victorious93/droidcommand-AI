package android.app;
import android.content.Context;
import android.os.Bundle;
import android.view.View;
/** Host API double only. */
public abstract class Activity extends Context {
    public View content;
    @Override public android.content.pm.PackageManager getPackageManager() {
        throw new UnsupportedOperationException("Host check requires a package-manager double");
    }
    protected void onCreate(Bundle state) {}
    protected void onStop() {}
    protected void onDestroy() {}
    public void setContentView(View view) { content = view; }
    public void runOnUiThread(Runnable action) { action.run(); }
}
