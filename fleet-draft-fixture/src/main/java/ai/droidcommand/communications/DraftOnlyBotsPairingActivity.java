package ai.droidcommand.communications;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Local owner screen for the isolated fixture only. Register as non-exported when packaging. */
public class DraftOnlyBotsPairingActivity extends Activity {
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private DraftOnlyAndroidBotsPairingFile.Owner owner;
    private TextView status;
    private EditText trusted;
    private Button inspect;
    private Button save;
    private Button revoke;
    private boolean busy;
    private boolean previewed;
    private int generation;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        owner = new DraftOnlyAndroidBotsPairingFile.Owner(this);
        var layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        var intro = new TextView(this);
        intro.setText("Fleet no-send test pairing. Verify the installed VictorBots signer "
                + "against the trusted test artifact before pairing. This cannot send messages.");
        layout.addView(intro);
        status = new TextView(this);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setSaveEnabled(false);
        layout.addView(status);
        inspect = button(layout, "Review installed signer");
        trusted = new EditText(this);
        trusted.setHint("SHA-256 from the trusted test artifact");
        trusted.setSingleLine(true);
        trusted.setSaveEnabled(false);
        layout.addView(trusted);
        save = button(layout, "Confirm and save test pairing");
        revoke = button(layout, "Revoke test pairing");
        inspect.setOnClickListener(v -> {
            if (busy) return;
            clearReview("Checking installed VictorBots…");
            launch(owner::preview, digest -> {
                if (digest == null) {
                    clearReview("No eligible installed VictorBots signer found.");
                } else {
                    previewed = true;
                    status.setText("Installed signer SHA-256: " + digest
                            + "\nEnter the SHA-256 from the trusted artifact, not from this screen.");
                    refreshControls();
                }
            });
        });
        save.setOnClickListener(v -> {
            if (busy || !previewed) return;
            String verified = trusted.getText().toString().trim();
            clearReview("Checking and saving test pairing…");
            launch(() -> owner.saveConfirmed(verified), ok -> clearReview(Boolean.TRUE.equals(ok)
                    ? "Test pairing saved." : "Test pairing not saved. Review the installed signer again."));
        });
        revoke.setOnClickListener(v -> {
            if (busy) return;
            clearReview("Revoking test pairing…");
            launch(owner::revoke, ok -> clearReview(Boolean.TRUE.equals(ok)
                    ? "Test pairing revoked." : "Could not revoke test pairing. Do not run the test."));
        });
        clearReview("Review the installed signer to begin.");
        var scroll = new ScrollView(this);
        scroll.addView(layout);
        setContentView(scroll);
    }

    @Override protected void onStop() {
        // A preview cannot survive backgrounding, rotation, or a late worker callback.
        generation++;
        busy = false;
        clearReview("Review the installed signer to begin.");
        enqueue(owner::cancelPreview);
        super.onStop();
    }

    @Override protected void onDestroy() {
        generation++;
        work.shutdown();
        super.onDestroy();
    }

    private Button button(LinearLayout parent, String label) {
        var button = new Button(this);
        button.setText(label);
        parent.addView(button);
        return button;
    }

    private void clearReview(String message) {
        previewed = false;
        trusted.setText("");
        status.setText(message);
        refreshControls();
    }

    private void refreshControls() {
        inspect.setEnabled(!busy);
        revoke.setEnabled(!busy);
        save.setEnabled(!busy && previewed);
        trusted.setEnabled(!busy && previewed);
    }

    private <T> void launch(Supplier<T> action, Consumer<T> update) {
        busy = true;
        int request = ++generation;
        refreshControls();
        enqueue(() -> {
            T result;
            try {
                result = action.get();
            } catch (RuntimeException unavailable) {
                result = null;
            }
            T snapshot = result;
            runOnUiThread(() -> {
                if (request != generation) return;
                busy = false;
                update.accept(snapshot);
            });
        });
    }

    void enqueue(Runnable action) {
        work.execute(action);
    }
}
