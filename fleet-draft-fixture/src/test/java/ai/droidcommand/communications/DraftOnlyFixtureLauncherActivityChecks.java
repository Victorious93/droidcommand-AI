package ai.droidcommand.communications;

import android.widget.Button;
import android.widget.LinearLayout;

/** Host double check only: no Android launch or installation. */
public final class DraftOnlyFixtureLauncherActivityChecks {
    public static void main(String[] args) {
        var launcher = new DraftOnlyFixtureLauncherActivity();
        launcher.onCreate(null);
        check(launcher.startedActivity == null, "creation performs no launch");
        var layout = (LinearLayout) launcher.content;
        check(layout.children.size() == 2, "only fixture description and local setup control");
        check(layout.children.get(1) instanceof Button, "setup requires an explicit button");
        check(layout.children.get(1).performClick(), "local setup click");
        var first = launcher.startedActivity;
        check(first != null && first.getAction() == null, "fresh component-only intent");
        check("ai.droidcommand.app".equals(first.getComponent().getPackageName()), "fixture package only");
        check(DraftOnlyBotsPairingActivity.class.getName().equals(first.getComponent().getClassName()),
                "open precisely the non-exported owner activity");
        layout.children.get(1).performClick();
        check(launcher.startedActivity != first, "no reused incoming intent");
        System.out.println("8 local fixture launcher host checks passed");
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
