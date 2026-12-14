package ai.droidcommand.fixture.imagesender;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Drives the foreground preview as a separate sender UID without adopting shell permissions. */
public final class ShareImageSmoke extends Instrumentation {
    private static final String RECEIVER = "ai.droidcommand.app";
    private static final String PREVIEW = RECEIVER + ".ui.share.SharedTextPreviewActivity";
    private static final String REVEAL = "Reveal image on this phone";
    private static final String IMAGE = "Image you shared";
    private static final String PREVIEW_TITLE = "Shared image preview";
    private static final String REFUSED = "This image couldn't be previewed.";
    private static final String READING = "Reading the shared image on this phone…";
    private static final int READ = Intent.FLAG_GRANT_READ_URI_PERMISSION;
    private UiAutomation ui;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        int code = Activity.RESULT_CANCELED;
        Context app = getTargetContext();
        Uri valid = Uri.parse("content://" + FixtureImages.AUTHORITY + "/valid");
        Uri revoked = Uri.parse("content://" + FixtureImages.AUTHORITY + "/revoked");
        Uri noGrant = Uri.parse("content://" + FixtureImages.AUTHORITY + "/no-grant");
        Uri revokedWhileReading = Uri.parse("content://" + FixtureImages.AUTHORITY + "/revoked-while-reading");
        Uri closedWhileReading = Uri.parse("content://" + FixtureImages.AUTHORITY + "/closed-while-reading");
        Uri replacement = Uri.parse("content://" + FixtureImages.AUTHORITY + "/replacement");
        try {
            require(app.getPackageName().equals("ai.droidcommand.fixture.imagesender"), "driver package");
            FixtureImages.receiverUid = app.getPackageManager().getApplicationInfo(RECEIVER, 0).uid;
            require(FixtureImages.receiverUid != Process.myUid(), "receiver UID not distinct");
            ui = getUiAutomation();
            require(ui != null, "missing UI automation");
            File image = new File(app.getCacheDir(), "synthetic.png");
            Bitmap bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
            try (FileOutputStream out = new FileOutputStream(image)) {
                bitmap.eraseColor(0xff7f3fbf);
                require(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out), "fixture encoding");
            } finally { bitmap.recycle(); }
            FixtureImages.fixture = image;

            offer(app, valid);
            assertHidden();
            click(REVEAL);
            await(IMAGE, true);
            require(FixtureImages.TYPED_OPENS.get() == 1, "expected exactly one typed open");
            require(FixtureImages.OTHER_OPENS.get() == 0, "unexpected untyped open");
            click("Close");
            await(PREVIEW_TITLE, false);

            offer(app, noGrant, 0);
            await("No supported image. Share one PNG or JPEG with temporary read access.", true);
            assertHidden();
            require(find(REVEAL) == null, "missing grant still offered Reveal");
            click("Close");
            await(PREVIEW_TITLE, false);

            offer(app, revoked);
            assertHidden();
            app.revokeUriPermission(revoked, READ);
            click(REVEAL);
            await(REFUSED, true);
            require(find(IMAGE) == null, "revoked image became visible");
            require(FixtureImages.TYPED_OPENS.get() == 0 && FixtureImages.OTHER_OPENS.get() == 0,
                    "revoked offer reached provider");
            click("Close");
            await(PREVIEW_TITLE, false);
            FixtureImages.HeldOpen revokedGate = new FixtureImages.HeldOpen(revokedWhileReading);
            FixtureImages.heldOpen = revokedGate;
            offer(app, revokedWhileReading);
            assertHidden();
            long revealAt = SystemClock.elapsedRealtime();
            click(REVEAL);
            awaitGate(revokedGate.entered, "provider did not start before in-flight revocation");
            require(FixtureImages.TYPED_OPENS.get() == 1 && find(READING) != null,
                    "expected a single in-flight provider call");
            app.revokeUriPermission(revokedWhileReading, READ);
            revokedGate.release.countDown();
            awaitGate(revokedGate.descriptorReady, "provider did not return a descriptor after revocation");
            await(REFUSED, true);
            // An expired worker also produces this label; that alone would not prove revocation.
            require(SystemClock.elapsedRealtime() - revealAt < 5_000,
                    "refusal came too late to distinguish from timeout");
            require(find(IMAGE) == null && FixtureImages.OTHER_OPENS.get() == 0,
                    "image exposed after its grant was revoked");
            click("Close");
            await(PREVIEW_TITLE, false);

            FixtureImages.HeldOpen closedGate = new FixtureImages.HeldOpen(closedWhileReading);
            FixtureImages.heldOpen = closedGate;
            offer(app, closedWhileReading);
            assertHidden();
            click(REVEAL);
            awaitGate(closedGate.entered, "provider did not start before Close");
            require(FixtureImages.TYPED_OPENS.get() == 1 && find(READING) != null,
                    "expected one pending read before Close");
            click("Close");
            await(PREVIEW_TITLE, false);
            require(closedGate.descriptorReady.getCount() == 1, "descriptor arrived before Close");
            closedGate.release.countDown();
            awaitGate(closedGate.descriptorReady, "provider did not return a descriptor after Close");
            // A new, unrevealed offer must not display a late image from the closed Activity.
            FixtureImages.heldOpen = null;
            offer(app, replacement);
            assertHidden();
            click("Close");
            await(PREVIEW_TITLE, false);

            result.putString("image_share_cross_uid", "PASS");
            result.putString("image_share_lifecycle", "PASS");
            code = Activity.RESULT_OK;
        } catch (Throwable failure) {
            result.putString("image_share_cross_uid_failure", failure.getClass().getSimpleName()
                    + ": " + failure.getMessage());
        } finally {
            if (FixtureImages.heldOpen != null) FixtureImages.heldOpen.release.countDown();
            FixtureImages.heldOpen = null;
            app.revokeUriPermission(replacement, READ);
            app.revokeUriPermission(closedWhileReading, READ);
            app.revokeUriPermission(revokedWhileReading, READ);
            app.revokeUriPermission(noGrant, READ);
            app.revokeUriPermission(valid, READ);
            app.revokeUriPermission(revoked, READ);
            if (FixtureImages.fixture != null) FixtureImages.fixture.delete();
            finish(code, result);
        }
    }

    private void offer(Context app, Uri uri) {
        offer(app, uri, READ);
        await(REVEAL, true);
    }

    private void offer(Context app, Uri uri, int grantFlag) {
        FixtureImages.TYPED_OPENS.set(0);
        FixtureImages.OTHER_OPENS.set(0);
        FixtureImages.expectedUri = uri;
        Intent send = new Intent(Intent.ACTION_SEND).setClassName(RECEIVER, PREVIEW)
                .setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | grantFlag);
        send.setClipData(new ClipData("Synthetic image", new String[]{"image/png"}, new ClipData.Item(uri)));
        app.startActivity(send);
    }

    private static void awaitGate(CountDownLatch gate, String message) throws InterruptedException {
        require(gate.await(3, TimeUnit.SECONDS), message);
    }

    private void assertHidden() {
        SystemClock.sleep(400);
        require(find(IMAGE) == null, "image visible before Reveal");
        require(FixtureImages.TYPED_OPENS.get() == 0 && FixtureImages.OTHER_OPENS.get() == 0,
                "provider opened before Reveal");
    }

    private AccessibilityNodeInfo find(String label) {
        AccessibilityNodeInfo root = ui.getRootInActiveWindow();
        if (root == null || !RECEIVER.contentEquals(root.getPackageName())) return null;
        return search(root, label, 0);
    }

    private AccessibilityNodeInfo search(AccessibilityNodeInfo node, String label, int depth) {
        if (depth > 25 || node == null) return null;
        if (label.equals(String.valueOf(node.getText()))
                || label.equals(String.valueOf(node.getContentDescription()))) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo found = search(node.getChild(i), label, depth + 1);
            if (found != null) return found;
        }
        return null;
    }

    private AccessibilityNodeInfo await(String label, boolean present) {
        long end = SystemClock.uptimeMillis() + 10_000;
        do {
            AccessibilityNodeInfo node = find(label);
            if ((node != null) == present) return node;
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < end);
        throw new AssertionError("Timed out waiting for " + label + " present=" + present);
    }

    private void click(String label) {
        AccessibilityNodeInfo node = await(label, true);
        for (int i = 0; node != null && i < 6; i++, node = node.getParent()) {
            if (node.isClickable() && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
        }
        throw new AssertionError("Could not click " + label);
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
