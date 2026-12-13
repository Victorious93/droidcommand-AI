package ai.droidcommand.communications;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Inert launcher shell. No incoming request can supply setup data or run a draft. */
public final class DraftOnlyFixtureLauncherActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        var layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        var title = new TextView(this);
        title.setText("Fleet no-send test fixture. Use only the approved synthetic archive.");
        layout.addView(title);
        var setup = new Button(this);
        setup.setText("Open local setup");
        setup.setOnClickListener(view -> startActivity(new Intent(this, DraftOnlyBotsPairingActivity.class)));
        layout.addView(setup);
        setContentView(layout);
    }
}
