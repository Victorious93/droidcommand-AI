package android.os;
/** Host marker only; no Android callback scheduler. */
public final class Looper {
    private static final Looper MAIN = new Looper();
    public static final ThreadLocal<Looper> CURRENT = new ThreadLocal<>();
    public static Looper getMainLooper() { return MAIN; }
    public static Looper myLooper() { return CURRENT.get(); }
}
