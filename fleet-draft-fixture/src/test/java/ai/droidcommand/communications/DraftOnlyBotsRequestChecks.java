package ai.droidcommand.communications;

public final class DraftOnlyBotsRequestChecks {
    private static final String ID = "ab10".repeat(6);
    private static final String CONVO = "d0c1".repeat(8);
    private static final String STAGE = "{\"conversation\":\"" + CONVO + "\",\"body\":\"Fleet no-send test: from-bots\"}";
    private static final long NOW = 100_000;
    private static int cases;

    private static String call(String capability, String arguments) {
        return "{\"v\":1,\"min_v\":1,\"task\":\"call\",\"request_id\":\"" + ID + "\",\"nonce\":\""
                + "a1".repeat(16) + "\",\"ts\":100000,\"expires_at\":220000,\"capability\":\"" + capability
                + "\",\"args\":" + arguments + ",\"reason\":\"Owner selected the synthetic fixture\"}";
    }

    public static void main(String[] args) {
        String discover = "{\"v\":1,\"min_v\":1,\"task\":\"discover\",\"request_id\":\"" + ID + "\"}";
        var d = DraftOnlyBotsRequest.decode(discover, NOW, null);
        check(d != null && d.route() == DraftOnlyArchiveRoute.DISCOVER && ID.equals(d.requestId()),
                "VictorBots discovery shape");
        String list = call("communications.list_conversations", "{\"limit\":\"100\"}");
        var selected = DraftOnlyBotsRequest.decode(list, NOW, CONVO);
        check(selected != null && selected.route() == DraftOnlyArchiveRoute.LIST && CONVO.equals(selected.conversation()),
                "list projects only the owner-selected fixture ID");
        check(DraftOnlyBotsRequest.decode(list, NOW, null) == null, "no selection cannot request general listing");
        check(DraftOnlyBotsRequest.decode(list.replace("\"100\"", "\"500\""), NOW, CONVO) == null, "bad list limit refused");
        String stage = call("communications.create_draft", STAGE);
        var s = DraftOnlyBotsRequest.decode(stage, NOW, CONVO);
        check(s != null && s.route() == DraftOnlyArchiveRoute.STAGE && s.marker().equals("Fleet no-send test: from-bots"),
                "manual synthetic stage shape");
        check(DraftOnlyBotsRequest.decode(stage, NOW, "0".repeat(32)) == null, "caller cannot choose a different fixture");
        String status = call("communications.get_delivery_status", "{\"message_id\":\"dca-" + ID + "\"}");
        var read = DraftOnlyBotsRequest.decode(status, NOW, CONVO);
        check(read != null && read.route() == DraftOnlyArchiveRoute.STATUS && read.draftId().equals("dca-" + ID),
                "readback selects only a draft reference");
        for (String denied : new String[]{
                stage.replace("Fleet no-send test: from-bots", "ordinary message"),
                stage.replace("\"v\":1", "\"v\":\"1\""),
                stage.replace("\"min_v\":1", "\"min_v\":2"),
                stage.replace("\"v\":1", "\"v\":1,\"v\":1"),
                stage.replace("\"body\":", "\"number\":"),
                stage.replace("\"reason\":", "\"actor\":{},\"reason\":"),
                stage.replace("create_draft", "send"),
                stage.replace("100000", "100001").replace("220000", "220001"),
                stage.replace("220000", "220001"),
                stage.replace("a1".repeat(16), "a1".repeat(15)),
                status.replace("dca-" + ID, ID),
                list.replace("\"limit\":", "\"provider\":"),
                discover.replace("discover", "receipt"),
                discover + "{}", discover + " ".repeat(4097)
        }) {
            check(DraftOnlyBotsRequest.decode(denied, NOW, CONVO) == null, "malformed or unsupported request");
        }
        check(DraftOnlyBotsRequest.decode(stage, NOW + 120_000, CONVO) == null, "expiry is exclusive");
        System.out.println(cases + " bounded VictorBots ingress framing host checks passed");
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        cases++;
    }
}
