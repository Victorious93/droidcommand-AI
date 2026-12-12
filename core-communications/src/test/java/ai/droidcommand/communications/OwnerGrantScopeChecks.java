package ai.droidcommand.communications;

import java.util.Set;
import java.util.function.LongSupplier;

public final class OwnerGrantScopeChecks {
    private static final String CALLER = "com.victorious.bots";
    private static final Set<String> SHARED = Set.of("c:fixture-one", "c:fixture-two");

    public static void main(String[] args) {
        check(usable(CALLER, "bot", SHARED, 101L, false, 0, false,
                     CALLER, "bot", Set.of("c:fixture-one"), () -> 100));
        check(!usable(CALLER, "bot", SHARED, 100L, false, 0, false,
                      CALLER, "bot", Set.of("c:fixture-one"), () -> 100));
        check(!usable(CALLER, "bot", SHARED, 101L, false, 0, true,
                      CALLER, "bot", Set.of("c:fixture-one"), () -> 100));
        check(!usable(CALLER, "bot", SHARED, null, true, 1, false,
                      CALLER, "bot", Set.of("c:fixture-one"), () -> 100));
        check(usable(CALLER, "bot", SHARED, null, false, 2, false,
                     CALLER, "bot", SHARED, () -> 100));
        check(!usable(CALLER, "bot", SHARED, null, false, 0, false,
                      "other", "bot", SHARED, () -> 100));
        check(!usable(CALLER, "bot", SHARED, null, false, 0, false,
                      CALLER, null, SHARED, () -> 100));
        check(!usable(CALLER, "bot", SHARED, null, false, 0, false,
                      CALLER, "other-bot", SHARED, () -> 100));
        check(!usable(CALLER, "bot", SHARED, null, false, 0, false,
                      CALLER, "bot", Set.of("c:fixture-one", "c:other"), () -> 100));
        check(usable(CALLER, null, null, null, true, 0, false,
                     CALLER, "bot", SHARED, () -> { throw new AssertionError("no expiry"); }));
        check(usable(CALLER, null, SHARED, null, false, 0, false,
                     CALLER, null, Set.of(), () -> 100));
        System.out.println("11 owner grant scope checks passed");
    }

    private static boolean usable(String ownerCaller, String ownerBot, Set<String> allowed, Long expiry,
                                  boolean once, int uses, boolean revoked, String caller, String bot,
                                  Set<String> targets, LongSupplier clock) {
        return OwnerGrantScope.usable(ownerCaller, ownerBot, allowed, expiry, once, uses, revoked,
                                      caller, bot, targets, clock);
    }

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Expected owner grant scope behavior");
    }
}
