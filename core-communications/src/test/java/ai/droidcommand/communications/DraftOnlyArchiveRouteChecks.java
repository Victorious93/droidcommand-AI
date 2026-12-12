package ai.droidcommand.communications;

import java.util.Objects;

public final class DraftOnlyArchiveRouteChecks {
    private DraftOnlyArchiveRouteChecks() {}

    public static void main(String[] args) {
        check("comms.capabilities", resolve("discover", null));
        check("comms.conversations.list", resolve("call", "communications.list_conversations"));
        check("message.draft.from_archive", resolve("call", "communications.create_draft"));
        check("message.draft.status", resolve("call", "communications.get_delivery_status"));
        check(null, resolve("receipt", null));
        check(null, resolve("receipt", "communications.create_draft"));
        check(null, resolve("discover", "communications.create_draft"));
        check(null, resolve("discover", ""));
        check(null, resolve("call", "communications.send_sms"));
        check(null, resolve("call", "communications.read_conversation"));
        check(null, resolve("call", "communications.generate_reply"));
        check(null, resolve("call", "message.draft.from_archive"));
        check(null, resolve("call", "communications.create_draft "));
        check(null, resolve("call", "COMMUNICATIONS.CREATE_DRAFT"));
        check(null, resolve("call", null));
        check(null, resolve(null, "communications.create_draft"));
        check(4, DraftOnlyArchiveRoute.values().length);
        System.out.println("17 draft-only route checks passed");
    }

    private static String resolve(String task, String capability) {
        DraftOnlyArchiveRoute route = DraftOnlyArchiveRoute.resolve(task, capability);
        return route == null ? null : route.receiverOperation();
    }

    private static void check(Object expected, Object actual) {
        if (!Objects.equals(expected, actual))
            throw new AssertionError("Expected " + expected + "; got " + actual);
    }
}
