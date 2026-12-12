package ai.droidcommand.communications;

import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;

public final class DraftOnlyArchiveDispatchChecks {
    private DraftOnlyArchiveDispatchChecks() {}

    public static void main(String[] args) {
        var calls = new ArrayList<String>();
        boolean[] live = {true};
        var port = new DraftOnlyArchiveDispatch.Port<String>() {
            public String discover() { calls.add("discover"); return "listed capabilities"; }
            public String list(Map<String, String> arguments) {
                calls.add("list"); return "synthetic archive";
            }
            public String stage(Map<String, String> arguments) {
                calls.add("stage:" + arguments.get("conversation")); return "synthetic draft";
            }
            public String status(Map<String, String> arguments) {
                calls.add("status:" + arguments.get("message_id")); return "declined";
            }
        };
        var gate = new DraftOnlyArchiveDispatch<String>((route, fields) -> {
            calls.add("check:" + route.name());
            return live[0];
        }, port);
        check(gate.handle("call", "communications.send_sms", Map.of()).state().name().equals("UNSUPPORTED"));
        check(gate.handle("discover", null, Map.of("unexpected", "fixture")).state().name().equals("INVALID_REQUEST"));
        check(gate.handle("call", "communications.create_draft", null).state().name().equals("INVALID_REQUEST"));
        check(calls.isEmpty());
        check(gate.handle("discover", null, Map.of()).reply().equals("listed capabilities"));
        check(gate.handle("call", "communications.list_conversations", Map.of()).reply().equals("synthetic archive"));
        check(gate.handle("call", "communications.create_draft", Map.of("conversation", "fixture")).reply().equals("synthetic draft"));
        check(gate.handle("call", "communications.get_delivery_status", Map.of("message_id", "synthetic draft"))
              .reply().equals("declined"));
        live[0] = false;
        var denied = gate.handle("call", "communications.get_delivery_status", Map.of("message_id", "synthetic draft"));
        check(denied.state().name().equals("DENIED") && denied.reply() == null);
        check(gate.handle("call", "communications.create_draft", Map.of("conversation", "fixture"))
              .state().name().equals("DENIED"));
        check(calls.equals(List.of("check:DISCOVER", "discover", "check:LIST", "list",
                                  "check:STAGE", "stage:fixture", "check:STATUS", "status:synthetic draft",
                                  "check:STATUS", "check:STAGE")));
        var original = new HashMap<>(Map.of("conversation", "expected"));
        var noSwap = new DraftOnlyArchiveDispatch<String>((route, fields) -> {
            original.put("conversation", "changed");
            return fields.get("conversation").equals("expected");
        }, port);
        check(noSwap.handle("call", "communications.create_draft", original)
              .state().name().equals("FORWARDED"));
        check(calls.get(calls.size() - 1).equals("stage:expected"));
        System.out.println("13 draft-only dispatch checks passed");
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Expected dispatch invariant");
    }
}
