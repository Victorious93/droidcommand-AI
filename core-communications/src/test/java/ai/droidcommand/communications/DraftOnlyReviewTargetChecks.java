package ai.droidcommand.communications;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

public final class DraftOnlyReviewTargetChecks {
    private static final String CALLER = "com.victorious.bots";
    private static final String OTHER = "com.example.fixture";
    private static final String CONVERSATION = "abcdef0123456789abcdef0123456789";
    private static final String DRAFT = "dca-fixture_01";

    public static void main(String[] args) {
        var targets = new DraftOnlyReviewTarget();
        check(targets.reserve(null, CONVERSATION, "fixture_01") == null);
        check(targets.reserve("", CONVERSATION, "fixture_01") == null);
        check(targets.reserve(" \t\u2003", CONVERSATION, "fixture_01") == null);
        check(targets.statusTarget(CALLER, DRAFT) == null);
        check(!targets.confirmReceived(CALLER, DRAFT, "received"));
        check(targets.reserve(CALLER, "+12025550142", "fixture_01") == null);
        check(targets.reserve(CALLER, CONVERSATION, "bad") == null);
        check(DRAFT.equals(targets.reserve(CALLER, CONVERSATION, "fixture_01")));
        check(targets.reserve(CALLER, CONVERSATION, "fixture_01") == null);
        check(targets.reserve(OTHER, CONVERSATION, "fixture_02") == null);
        check(targets.statusTarget(CALLER, DRAFT) == null);
        check(!targets.confirmReceived(OTHER, DRAFT, "received"));
        check(!targets.confirmReceived(CALLER, "dca-fixture_02", "received"));
        check(!targets.confirmReceived(CALLER, DRAFT, "submitted"));
        check(targets.confirmReceived(CALLER, DRAFT, "received"));
        check(("c:" + CONVERSATION).equals(targets.statusTarget(CALLER, DRAFT)));
        check(targets.statusTarget(OTHER, DRAFT) == null);
        check(targets.statusTarget(CALLER, "dca-fixture_02") == null);

        var calls = new AtomicInteger();
        var grant = new java.util.concurrent.atomic.AtomicReference<>(Set.of("c:" + CONVERSATION));
        var gate = new DraftOnlyArchiveDispatch<String>((route, fields) -> {
            String exact = targets.statusTarget(CALLER, fields.get("message_id"));
            return route == DraftOnlyArchiveRoute.STATUS && exact != null
                    && OwnerGrantScope.usable(CALLER, null, grant.get(), null, false, 0, false,
                                               CALLER, null, Set.of(exact), () -> 1);
        }, new DraftOnlyArchiveDispatch.Port<String>() {
            public String discover() { throw new AssertionError("unexpected discovery"); }
            public String list(Map<String, String> args) { throw new AssertionError("unexpected list"); }
            public String stage(Map<String, String> args) { throw new AssertionError("unexpected stage"); }
            public String status(Map<String, String> args) { calls.incrementAndGet(); return "declined"; }
        });
        check("declined".equals(status(gate, DRAFT).reply()));
        grant.set(Set.of("c:other-conversation"));
        check(status(gate, DRAFT).state() == DraftOnlyArchiveDispatch.State.DENIED);
        check(status(gate, "dca-fixture_02").state() == DraftOnlyArchiveDispatch.State.DENIED);
        check(calls.get() == 1);
        System.out.println("22 exact draft target checks passed");
    }

    private static DraftOnlyArchiveDispatch.Result<String> status(DraftOnlyArchiveDispatch<String> gate, String id) {
        return gate.handle("call", "communications.get_delivery_status", Map.of("message_id", id));
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Expected a scoped draft target");
    }
}
