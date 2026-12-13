package ai.droidcommand.communications;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** Read-only consent selector for the paired VictorBots archive-only fixture. */
final class DraftOnlyOwnerConsent implements DraftOnlyArchiveDispatch.CurrentConsent {
    private static final String CALLER = DraftOnlyPairedCaller.VICTOR_BOTS;
    private static final Pattern CONVERSATION = Pattern.compile("[a-f0-9]{32}");

    /** Projected from the current owner store, never supplied by a wire request. */
    record Grant(String caller, String bot, Set<String> contacts, Set<String> permissions,
                 Long expiryMs, boolean oneTime, boolean revoked) {
        Grant {
            Objects.requireNonNull(caller);
            if (contacts != null) contacts = Set.copyOf(contacts);
            permissions = Set.copyOf(permissions);
        }
    }

    private final Supplier<List<Grant>> currentGrants;
    private final DraftOnlyReviewTarget targets;
    private final LongSupplier clock;

    DraftOnlyOwnerConsent(Supplier<List<Grant>> currentGrants, DraftOnlyReviewTarget targets,
                          LongSupplier clock) {
        this.currentGrants = Objects.requireNonNull(currentGrants);
        this.targets = Objects.requireNonNull(targets);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public boolean permits(DraftOnlyArchiveRoute route, Map<String, String> args) {
        // Discovery reports capabilities only and the entry point has already authenticated the caller.
        if (route == DraftOnlyArchiveRoute.DISCOVER) return args.isEmpty();
        final String target;
        final String permission;
        final String bot;
        switch (route) {
            case LIST -> {
                if (!args.keySet().equals(Set.of("conversation"))) return false;
                var conversation = args.get("conversation");
                if (conversation == null || !CONVERSATION.matcher(conversation).matches()) return false;
                target = "c:" + conversation;
                permission = "READ_MESSAGES";
                bot = null;
            }
            case STAGE -> {
                var conversation = args.get("conversation");
                if (conversation == null || !CONVERSATION.matcher(conversation).matches()) return false;
                target = "c:" + conversation;
                permission = "CREATE_DRAFTS";
                bot = args.get("bot_id");
            }
            case STATUS -> {
                target = targets.statusTarget(CALLER, args.get("message_id"));
                if (target == null) return false;
                permission = "READ_MESSAGES";
                bot = null;
            }
            default -> { return false; }
        }
        try {
            var snapshot = List.copyOf(currentGrants.get());
            long now = clock.getAsLong();
            var requested = Set.of(target);
            for (Grant grant : snapshot) {
                // This fixture cannot atomically consume a one-time grant, so it cannot use one.
                // Exact discoverability needs a grant for precisely this one synthetic conversation.
                if (!grant.oneTime() && (route != DraftOnlyArchiveRoute.LIST || requested.equals(grant.contacts()))
                    && grant.permissions().contains(permission)
                    && OwnerGrantScope.usable(grant.caller(), grant.bot(), grant.contacts(),
                        grant.expiryMs(), false, 0, grant.revoked(), CALLER, bot, requested, () -> now))
                    return true;
            }
        } catch (RuntimeException unavailable) {
            // Unavailable or malformed owner data is a denial, never implicit consent.
            return false;
        }
        return false;
    }
}
