package ai.droidcommand.communications;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Looper;
import android.os.Message;
import android.os.RemoteException;
import java.util.List;

public final class DraftOnlySmsAndroidExchangeChecks {
    private static final String CERT = "ab".repeat(32);
    private static final ComponentName SMS = new ComponentName(
            "com.victorious.sms", "com.victorious.sms.bridge.BridgeService");
    private static int checks;

    private enum Case { OK, WRONG_COMPONENT, ABSENT, NO_CONNECT, NO_REPLY, DISCONNECTED, REMOTE_ERROR, BAD_UID }

    private static final class Fake extends Context {
        final Case mode;
        Intent intent;
        ServiceConnection connection;
        int binds, unbinds, sends;

        Fake(Case mode) { this.mode = mode; }

        @Override public PackageManager getPackageManager() { throw new AssertionError("not used"); }

        @Override public boolean bindService(Intent choice, ServiceConnection callback, int flags) {
            binds++;
            intent = choice;
            connection = callback;
            if (mode == Case.ABSENT) return false;
            if (mode != Case.NO_CONNECT) {
                var name = mode == Case.WRONG_COMPONENT ? new ComponentName(SMS.getPackageName(), "wrong") : SMS;
                callback.onServiceConnected(name, request -> {
                    sends++;
                    if (mode == Case.REMOTE_ERROR) throw new RemoteException();
                    if (mode == Case.NO_REPLY) return;
                    if (request.what != 1 || !request.peekData().getString("request").contains("message.draft.status"))
                        throw new AssertionError("unexpected request");
                    var response = Message.obtain(null, 2);
                    response.sendingUid = mode == Case.BAD_UID ? 999 : 123;
                    var data = new Bundle();
                    data.putString("response", "{}");
                    response.setData(data);
                    request.replyTo.send(response);
                });
                if (mode == Case.DISCONNECTED) callback.onServiceDisconnected(SMS);
            }
            return true;
        }

        @Override public void unbindService(ServiceConnection callback) {
            if (callback != connection) throw new AssertionError("different connection");
            unbinds++;
        }
    }

    private static DraftOnlySmsBindGate gate(boolean allowed) {
        var peer = new DraftOnlyVictorSmsPeer(
            () -> new DraftOnlyVictorSmsPeer.Pairing("com.victorious.sms", "fixture-sms", CERT),
            ignored -> new DraftOnlyVictorSmsPeer.Installed(123, List.of(CERT)));
        return new DraftOnlySmsBindGate(DraftOnlySmsRequest.status(
            peer.beforeConnect("dca-status123"), "dca-draft123"), () -> allowed);
    }

    public static void main(String[] args) {
        var ok = new Fake(Case.OK);
        var resp = new DraftOnlySmsAndroidExchange(ok).call(gate(true));
        check(resp != null && resp.sendingUid() == 123 && "{}".equals(resp.frame()), "valid response from pinned UID");
        check(SMS.equals(ok.intent.getComponent()) && "com.victorious.sms.action.BRIDGE".equals(ok.intent.getAction()),
            "explicit component, no implicit lookup");
        check(ok.binds == 1 && ok.sends == 1 && ok.unbinds == 1, "one bind, one request and one cleanup");

        for (Case mode : List.of(Case.WRONG_COMPONENT, Case.ABSENT, Case.NO_CONNECT, Case.DISCONNECTED)) {
            var fake = new Fake(mode);
            check(new DraftOnlySmsAndroidExchange(fake, 30).call(gate(true)) == null, "no response: " + mode);
            check(fake.binds == 1 && fake.sends == 0 && fake.unbinds == 1, "no dispatch and cleanup: " + mode);
        }
        for (Case mode : List.of(Case.NO_REPLY, Case.REMOTE_ERROR, Case.BAD_UID)) {
            var fake = new Fake(mode);
            check(new DraftOnlySmsAndroidExchange(fake, 80).call(gate(true)) == null, "reply refused: " + mode);
            check(fake.binds == 1 && fake.sends == 1 && fake.unbinds == 1, "no retry and cleanup: " + mode);
        }
        var denied = new Fake(Case.OK);
        check(new DraftOnlySmsAndroidExchange(denied).call(gate(false)) == null
                && denied.sends == 0 && denied.unbinds == 1, "fresh authorization refused at send");
        var main = new Fake(Case.OK);
        Looper.CURRENT.set(Looper.getMainLooper());
        try {
            check(new DraftOnlySmsAndroidExchange(main).call(gate(true)) == null && main.binds == 0, "never blocks main");
        } finally {
            Looper.CURRENT.remove();
        }
        var interrupted = new Fake(Case.NO_CONNECT);
        Thread.currentThread().interrupt();
        try {
            check(new DraftOnlySmsAndroidExchange(interrupted).call(gate(true)) == null
                    && Thread.currentThread().isInterrupted() && interrupted.unbinds == 1, "interrupt preserved and unbound");
        } finally {
            Thread.interrupted();
        }
        System.out.println(checks + " synthetic Android exchange host checks passed");
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        checks++;
    }
}
