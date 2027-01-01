// Fleet Shizuku standard UserService AIDL.
// destroy() MUST use transaction 16777114 — Shizuku calls it when unbinding.
package ai.droidcommand.app.shizuku;

import android.os.ParcelFileDescriptor;

interface IPrivilegedShell {
    void destroy() = 16777114;

    String exec(in String[] argv, long timeoutMs) = 1;

    String readDeviceState() = 2;

    String pmGrant(String packageName, String permission) = 3;

    String readPackageInfo(String packageName) = 4;

    String readCrashLines(String packageName) = 5;

    String installApk(in ParcelFileDescriptor apk, String expectedSha256, String packageName) = 6;

    String pmRevoke(String packageName, String permission) = 7;

    String setDisplayPower(boolean on) = 8;
}
