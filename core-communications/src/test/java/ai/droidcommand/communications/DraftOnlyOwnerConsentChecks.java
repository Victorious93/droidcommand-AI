package ai.droidcommand.communications;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

final class DraftOnlyOwnerConsentChecks {
    private static final String BOTS = "com.victorious.bots";
    private static final String CONVERSATION = "abcdabcdabcdabcdabcdabcdabcdabcd";
    private static final String TARGET = "c:" + CONVERSATION;
    private static final Map<String, String> STAGE = Map.of("conversation", CONVERSATION, "bot_id", "bot");
    private static final Map<String, String> STATUS = Map.of("message_id", "dca-manual_123");

    public static void main(String[] ignored) {
        var grants = new AtomicReference<List<DraftOnlyOwnerConsent.Grant>>(List.of());
        var target = new DraftOnlyReviewTarget();
        var consent = new DraftOnlyOwnerConsent(grants::get, target, () -> 100L);
        check(consent, DraftOnlyArchiveRoute.DISCOVER, Map.of(), true);
        check(consent, DraftOnlyArchiveRoute.STAGE, STAGE, false);
        grants.set(List.of(grant("READ_MESSAGES", Set.of(TARGET), null, false, false, 101L)));
        check(consent, DraftOnlyArchiveRoute.LIST, Map.of(), false);
        check(consent, DraftOnlyArchiveRoute.LIST, Map.of("conversation", CONVERSATION), true);
        check(consent, DraftOnlyArchiveRoute.LIST, Map.of("conversation", "0".repeat(32)), false);
        check(consent, DraftOnlyArchiveRoute.LIST, Map.of("conversation", CONVERSATION, "limit", "1"), false);
        check(consent, DraftOnlyArchiveRoute.LIST, Map.of("conversation", ""), false);
        check(consent, DraftOnlyArchiveRoute.STATUS, STATUS, false);
        var id = target.reserve(BOTS, CONVERSATION, "manual_123");
        if (!target.confirmReceived(BOTS, id, "received")) throw new AssertionError("setup");
        check(consent, DraftOnlyArchiveRoute.STATUS, STATUS, true);
        check(consent, DraftOnlyArchiveRoute.STATUS, Map.of("message_id", "dca-another_234"), false);
        check(consent, DraftOnlyArchiveRoute.STAGE, STAGE, false);
        grants.set(List.of(grant("READ_MESSAGES", null, null, false, false, 101L)));
        check(consent, DraftOnlyArchiveRoute.LIST, Map.of(), false);
        check(consent, DraftOnlyArchiveRoute.LIST, Map.of("conversation", CONVERSATION), false);
        grants.set(List.of(grant("READ_MESSAGES", Set.of(TARGET), null, false, true, 101L)));
        check(consent, DraftOnlyArchiveRoute.LIST, Map.of("conversation", CONVERSATION), false);
        grants.set(List.of(grant("CREATE_DRAFTS", Set.of(TARGET), "bot", false, false, 101L)));
        check(consent, DraftOnlyArchiveRoute.STAGE, STAGE, true);
        check(consent, DraftOnlyArchiveRoute.STAGE, Map.of("conversation", CONVERSATION), false);
        check(consent, DraftOnlyArchiveRoute.STAGE, Map.of("conversation", "bad", "bot_id", "bot"), false);
        grants.set(List.of(grant("CREATE_DRAFTS", Set.of(TARGET), "bot", false, false, 100L)));
        check(consent, DraftOnlyArchiveRoute.STAGE, STAGE, false);
        grants.set(List.of(grant("CREATE_DRAFTS", Set.of(TARGET), "bot", true, false, 101L)));
        check(consent, DraftOnlyArchiveRoute.STAGE, STAGE, false);
        grants.set(List.of(grant("CREATE_DRAFTS", Set.of(TARGET), "bot", false, true, 101L)));
        check(consent, DraftOnlyArchiveRoute.STAGE, STAGE, false);
        var unavailable = new DraftOnlyOwnerConsent(() -> { throw new IllegalStateException(); }, target, () -> 100L);
        check(unavailable, DraftOnlyArchiveRoute.STATUS, STATUS, false);
        System.out.println("21 draft-only operation consent checks passed");
    }

    private static DraftOnlyOwnerConsent.Grant grant(String permission, Set<String> scope, String bot,
                                                       boolean oneTime, boolean revoked, Long expiry) {
        return new DraftOnlyOwnerConsent.Grant(BOTS, bot, scope, Set.of(permission), expiry, oneTime, revoked);
    }

    private static void check(DraftOnlyOwnerConsent consent, DraftOnlyArchiveRoute route,
                              Map<String, String> args, boolean allowed) {
        if (consent.permits(route, args) != allowed) throw new AssertionError("unexpected " + route + " grant decision");
    }
}
