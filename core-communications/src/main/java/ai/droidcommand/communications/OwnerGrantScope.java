package ai.droidcommand.communications;

import java.util.Set;
import java.util.function.LongSupplier;

/** Checks scope on one owner-created grant; does not authenticate callers or confer a permission. */
final class OwnerGrantScope {
    private OwnerGrantScope() {}

    static boolean usable(String ownerCaller, String ownerBot, Set<String> allowedTargets,
                          Long expiresAtMs, boolean oneTime, int uses, boolean revoked,
                          String caller, String bot, Set<String> targets, LongSupplier clock) {
        return !revoked && ownerCaller.equals(caller)
                && (expiresAtMs == null || clock.getAsLong() < expiresAtMs)
                && !(oneTime && uses > 0)
                && (ownerBot == null || ownerBot.equals(bot))
                && (allowedTargets == null || allowedTargets.containsAll(targets));
    }
}
