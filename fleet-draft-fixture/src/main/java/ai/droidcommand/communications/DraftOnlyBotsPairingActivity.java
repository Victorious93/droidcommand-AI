package ai.droidcommand.communications;

import android.app.Activity;
import android.os.Bundle;
import android.content.pm.PackageManager;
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
    private DraftOnlyAndroidSmsPairing.Owner smsOwner;
    private TextView smsStatus;
    private EditText smsTrusted;
    private Button smsInspect, smsSave, smsRevoke;
    private boolean smsPreviewed;
    private DraftOnlyArchiveSelection archive;
    private TextView archiveStatus;
    private EditText archiveId;
    private EditText archiveConfirmation;
    private Button saveArchive;
    private Button revokeArchive;
    private EditText trusted;
    private Button inspect;
    private Button save;
    private Button revoke;
    private boolean busy;
    private boolean previewed;
    private volatile int generation;
    private TextView draftStatus;
    private Button reviewDrafts, allowDrafts, revokeDrafts;
    private DraftReview draftReview;
    private DraftOnlyVictorSmsPeer draftSmsPeer;
    private DraftOnlyAndroidCaller draftBotsCaller;

    private record DraftReview(DraftOnlyArchiveSelection.Snapshot archive,
                               int botsUid, DraftOnlyVictorSmsPeer.Expected sms, long reviewedAt) {}


    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        owner = new DraftOnlyAndroidBotsPairingFile.Owner(this);
        smsOwner = new DraftOnlyAndroidSmsPairing.Owner(this);
        archive = DraftOnlyArchiveSelection.fromOwnerContext(this);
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
        var archiveIntro = new TextView(this);
        archiveIntro.setText("Synthetic archive only. Import the canonical no-send fixture in VictorSMS "
                + "on an isolated test device. Enter and confirm its exact archive ID. "
                + "Never use a personal conversation. Selecting an archive does not grant access or send anything.");
        layout.addView(archiveIntro);
        archiveStatus = new TextView(this);
        archiveStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        archiveStatus.setSaveEnabled(false);
        layout.addView(archiveStatus);
        archiveId = privateInput(layout, "Synthetic archive ID (32 lowercase hex digits)");
        archiveConfirmation = privateInput(layout, "Confirm the same synthetic archive ID");
        saveArchive = button(layout, "Save synthetic archive selection");
        revokeArchive = button(layout, "Revoke synthetic archive selection");
        var smsIntro = new TextView(this);
        smsIntro.setText("Separately verify and pair the installed VictorSMS test receiver. "
                + "This only pins its signer. It does not grant archive access or authorize sending.");
        layout.addView(smsIntro);
        smsStatus = new TextView(this);
        smsStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        smsStatus.setSaveEnabled(false);
        layout.addView(smsStatus);
        smsInspect = button(layout, "Review installed VictorSMS signer");
        smsTrusted = privateInput(layout, "SHA-256 from the trusted VictorSMS test artifact");
        smsSave = button(layout, "Confirm and save VictorSMS test pairing");
        smsRevoke = button(layout, "Revoke VictorSMS test pairing");
        var draftIntro = new TextView(this);
        draftIntro.setText("Optional test access: for 30 minutes VictorBots may look up the one "
                + "selected synthetic archive and stage a draft for on-phone review. "
                + "Nothing can be sent through this fixture. Pair both test apps first.");
        layout.addView(draftIntro);
        draftStatus = new TextView(this);
        draftStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        draftStatus.setSaveEnabled(false);
        layout.addView(draftStatus);
        reviewDrafts = button(layout, "Review 30-minute draft access");
        allowDrafts = button(layout, "Allow synthetic draft access");
        revokeDrafts = button(layout, "Revoke synthetic draft access");
        draftSmsPeer = DraftOnlyInstalledSmsPeer.fromContext(this);
        draftBotsCaller = new DraftOnlyAndroidCaller(getPackageManager(),
                DraftOnlyAndroidBotsPairing.fromContext(this));
        reviewDrafts.setOnClickListener(v -> {
            if (busy) return;
            clearDraftReview("Checking the selected archive and installed test peers…");
            launch(this::readDraftReview, review -> {
                draftReview = review;
                draftStatus.setText(review == null
                        ? "Select a synthetic archive and verify both installed test peers first."
                        : "Ready for review: one synthetic archive, draft and status only, 30 minutes, no sending.");
                refreshControls();
            });
        });
        allowDrafts.setOnClickListener(v -> {
            if (busy || draftReview == null) return;
            var reviewed = draftReview;
            int request = generation + 1;
            clearDraftReview("Confirming synthetic draft access…");
            launch(() -> confirmDrafts(request, reviewed), ok -> clearDraftReview(Boolean.TRUE.equals(ok)
                    ? "Synthetic draft access approved for 30 minutes. Sending is unavailable."
                    : "Draft access was not approved. Review the test peers and archive again."));
        });
        revokeDrafts.setOnClickListener(v -> {
            if (busy) return;
            clearDraftReview("Revoking synthetic draft access…");
            launch(archive::revokeTestDrafts, ok -> clearDraftReview(Boolean.TRUE.equals(ok)
                    ? "Synthetic draft access revoked."
                    : "Could not revoke synthetic draft access. Do not run the test."));
        });
        clearDraftReview("Draft access is separate from pairing and archive selection.");

        smsInspect.setOnClickListener(v -> {
            if (busy) return;
            clearSmsReview("Checking installed VictorSMS…");
            launch(smsOwner::preview, digest -> {
                if (digest == null) {
                    clearSmsReview("No eligible installed VictorSMS signer found.");
                } else {
                    smsPreviewed = true;
                    smsStatus.setText("Installed signer SHA-256: " + digest
                            + "\nEnter the SHA-256 from the trusted VictorSMS test artifact.");
                    refreshControls();
                }
            });
        });
        smsSave.setOnClickListener(v -> {
            if (busy || !smsPreviewed) return;
            String verified = smsTrusted.getText().toString().trim();
            clearDraftReview("Peer changes require a fresh draft review.");
            clearSmsReview("Checking and saving VictorSMS pairing…");
            launch(() -> archive.changePairing(() -> smsOwner.saveConfirmed(verified)), ok -> clearSmsReview(Boolean.TRUE.equals(ok)
                    ? "VictorSMS test pairing saved. No access granted."
                    : "VictorSMS pairing not saved. Review the installed signer again."));
        });
        smsRevoke.setOnClickListener(v -> {
            if (busy) return;
            clearDraftReview("Peer changes require a fresh draft review.");
            clearSmsReview("Revoking VictorSMS test pairing…");
            launch(() -> archive.changePairing(smsOwner::revoke), ok -> clearSmsReview(Boolean.TRUE.equals(ok)
                    ? "VictorSMS test pairing revoked."
                    : "Could not revoke the VictorSMS test pairing. Do not run the test."));
        });
        clearSmsReview("Review the installed VictorSMS signer to begin.");

        saveArchive.setOnClickListener(v -> {
            if (busy) return;
            String candidate = archiveId.getText().toString();
            String confirmation = archiveConfirmation.getText().toString();
            clearDraftReview("Archive changes require a fresh draft review.");
            clearArchiveInput("Saving test archive selection…");
            launch(() -> archive.saveConfirmed(candidate, confirmation),
                    ok -> clearArchiveInput(Boolean.TRUE.equals(ok)
                            ? "Synthetic archive selection saved. A changed selection needs a fresh test run."
                            : "Synthetic archive selection not saved. Enter the same exact synthetic ID twice."));
        });
        revokeArchive.setOnClickListener(v -> {
            if (busy) return;
            clearDraftReview("Archive changes require a fresh draft review.");
            clearArchiveInput("Revoking test archive selection…");
            launch(archive::revoke, ok -> clearArchiveInput(Boolean.TRUE.equals(ok)
                    ? "Synthetic archive selection revoked."
                    : "Could not revoke the selection. Do not run the test."));
        });
        clearArchiveInput("Choose only the canonical synthetic archive for this run.");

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
            clearDraftReview("Peer changes require a fresh draft review.");
            clearReview("Checking and saving test pairing…");
            launch(() -> archive.changePairing(() -> owner.saveConfirmed(verified)), ok -> clearReview(Boolean.TRUE.equals(ok)
                    ? "Test pairing saved." : "Test pairing not saved. Review the installed signer again."));
        });
        revoke.setOnClickListener(v -> {
            if (busy) return;
            clearDraftReview("Peer changes require a fresh draft review.");
            clearReview("Revoking test pairing…");
            launch(() -> archive.changePairing(owner::revoke), ok -> clearReview(Boolean.TRUE.equals(ok)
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
        clearArchiveInput("Choose only the canonical synthetic archive for this run.");
        clearSmsReview("Review the installed VictorSMS signer to begin.");
        clearDraftReview("Draft access is separate from pairing and archive selection.");
        enqueue(owner::cancelPreview);
        enqueue(smsOwner::cancelPreview);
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

    private EditText privateInput(LinearLayout parent, String hint) {
        var input = new EditText(this);
        input.setHint(hint);
        input.setSingleLine(true);
        input.setSaveEnabled(false);
        parent.addView(input);
        return input;
    }

    private void clearArchiveInput(String message) {
        archiveId.setText("");
        archiveConfirmation.setText("");
        archiveStatus.setText(message);
        refreshControls();
    }

    private void clearReview(String message) {
        previewed = false;
        trusted.setText("");
        status.setText(message);
        refreshControls();
    }

    private void clearSmsReview(String message) {
        smsPreviewed = false;
        smsTrusted.setText("");
        smsStatus.setText(message);
        refreshControls();
    }

    private DraftReview readDraftReview() {
        var selected = archive.read();
        if (selected == null) return null;
        try {
            var info = getPackageManager().getPackageInfo(DraftOnlyPairedCaller.VICTOR_BOTS,
                    PackageManager.GET_SIGNING_CERTIFICATES);
            if (info == null || info.applicationInfo == null) return null;
            int uid = info.applicationInfo.uid;
            if (!draftBotsCaller.current(uid).getAsBoolean()) return null;
            // This verifies only local package identity; it never binds to VictorSMS.
            var sms = draftSmsPeer.beforeConnect("dca-local-review");
            return sms == null ? null : new DraftReview(selected, uid, sms, System.currentTimeMillis());
        } catch (PackageManager.NameNotFoundException unavailable) {
            return null;
        }
    }

    private boolean confirmDrafts(int request, DraftReview reviewed) {
        long now = System.currentTimeMillis();
        if (now < reviewed.reviewedAt() || now - reviewed.reviewedAt() >= 60_000) return false;
        return archive.allowTestDrafts(reviewed.archive(), now, () -> request == generation
                && draftBotsCaller.current(reviewed.botsUid()).getAsBoolean()
                && draftSmsPeer.stillPaired(reviewed.sms()) && request == generation);
    }

    private void clearDraftReview(String message) {
        draftReview = null;
        draftStatus.setText(message);
        refreshControls();
    }

    private void refreshControls() {
        reviewDrafts.setEnabled(!busy);
        allowDrafts.setEnabled(!busy && draftReview != null);
        revokeDrafts.setEnabled(!busy);
        smsInspect.setEnabled(!busy);
        smsRevoke.setEnabled(!busy);
        smsSave.setEnabled(!busy && smsPreviewed);
        smsTrusted.setEnabled(!busy && smsPreviewed);
        inspect.setEnabled(!busy);
        revoke.setEnabled(!busy);
        save.setEnabled(!busy && previewed);
        trusted.setEnabled(!busy && previewed);
        archiveId.setEnabled(!busy);
        archiveConfirmation.setEnabled(!busy);
        saveArchive.setEnabled(!busy);
        revokeArchive.setEnabled(!busy);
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
