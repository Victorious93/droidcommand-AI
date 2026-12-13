package ai.droidcommand.communications;

import android.content.Intent;
import android.content.pm.PackageManager;

final class DraftOnlyBotsFixtureServiceChecks {
    private static final String ACTION = "ai.droidcommand.action.COMPANION_COMMS";

    private static class Fixture extends DraftOnlyBotsFixtureService {
        private final boolean fail;
        int endpoints;

        Fixture(boolean fail) { this.fail = fail; }

        @Override DraftOnlyBotsMessenger createEndpoint() {
            endpoints++;
            if (fail) throw new IllegalStateException("simulated missing fixture state");
            return new DraftOnlyBotsMessenger((uid, raw, open) -> null);
        }

        @Override public PackageManager getPackageManager() { throw new AssertionError("host SDK only"); }
    }

    public static void main(String[] args) {
        var service = new Fixture(false);
        check(service.onBind(new Intent(ACTION)) == null, "cannot bind before fixture lifecycle begins");
        service.onCreate();
        try {
            check(service.onBind(null) == null && service.onBind(new Intent("unrelated")) == null,
                    "cannot bind without exact fixture action");
            var binder = service.onBind(new Intent(ACTION));
            check(binder != null && binder == service.onBind(new Intent(ACTION)) && service.endpoints == 1,
                    "rebind uses the same isolated run state");
        } finally {
            service.onDestroy();
        }
        check(service.onBind(new Intent(ACTION)) == null, "destroyed fixture no longer exposes its binder");
        var failed = new Fixture(true);
        failed.onCreate();
        try {
            check(failed.onBind(new Intent(ACTION)) == null && failed.endpoints == 1,
                    "unavailable setup fails without installing a fallback endpoint");
        } finally {
            failed.onDestroy();
        }
        System.out.println("5 isolated Android service lifecycle host checks passed");
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
