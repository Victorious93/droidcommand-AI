package ai.droidcommand.communications;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

/** Draft-only fixture service; never include it in the normal DroidCommand manifest. */
public class DraftOnlyBotsFixtureService extends Service {
    private DraftOnlyBotsMessenger endpoint;

    @Override public void onCreate() {
        super.onCreate();
        try {
            endpoint = createEndpoint();
        } catch (RuntimeException unavailable) {
            // No active fixture state and no fallback to the production service.
            endpoint = null;
        }
    }

    DraftOnlyBotsMessenger createEndpoint() {
        return DraftOnlyBotsMessenger.fromOwnerContext(this);
    }

    @Override public IBinder onBind(Intent bindIntent) {
        return endpoint == null || bindIntent == null ? null : endpoint.binderForAction(bindIntent.getAction());
    }

    @Override public void onDestroy() {
        var closing = endpoint;
        endpoint = null;
        try {
            if (closing != null) closing.close();
        } finally {
            super.onDestroy();
        }
    }
}
