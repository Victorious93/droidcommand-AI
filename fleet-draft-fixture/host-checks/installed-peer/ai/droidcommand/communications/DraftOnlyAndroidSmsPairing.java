package ai.droidcommand.communications;
import android.content.Context;
import java.util.function.Supplier;
/** Test compile-only double; this check injects a synthetic pairing view. */
final class DraftOnlyAndroidSmsPairing {
    static Supplier<DraftOnlyVictorSmsPeer.Pairing> fromContext(Context context) {
        throw new AssertionError("Android preferences are not part of the host check");
    }
}
