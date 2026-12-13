package ai.droidcommand.communications;

final class DraftOnlyBotsReplyChecks {
    private static final String ID = "lookup-0001";
    private static final String CONV = "0123456789abcdef0123456789abcdef";
    private static final String DRAFT = "dca-stage-0002";
    private static final String OK = "{\"v\":1,\"ok\":true,\"request_id\":\"" + ID + "\",\"state\":\"completed\"";
    private static final String DENIED = "{\"v\":1,\"ok\":false,\"request_id\":\"" + ID
            + "\",\"state\":\"error\",\"code\":\"fixture_refused\"}";
    private static int checks;

    public static void main(String[] args) {
        eq(OK + ",\"versions\":{\"min\":1,\"max\":1},\"capabilities\":["
                + "{\"id\":\"communications.list_conversations\",\"status\":\"available\"},"
                + "{\"id\":\"communications.create_draft\",\"status\":\"available\"},"
                + "{\"id\":\"communications.get_delivery_status\",\"status\":\"available\"}]}",
                DraftOnlyBotsReply.discover(req(DraftOnlyArchiveRoute.DISCOVER)), "only three manual routes");
        eq(OK + ",\"result\":{\"conversations\":[{\"id\":\"" + CONV
                + "\",\"title\":\"Synthetic Fleet fixture\",\"provider\":\"sms\",\"message_count\":1}],"
                + "\"count\":1,\"truncated\":false}}", DraftOnlyBotsReply.list(req(DraftOnlyArchiveRoute.LIST), CONV),
                "only one verified selection and fixed public metadata");
        eq(DENIED, DraftOnlyBotsReply.list(req(DraftOnlyArchiveRoute.LIST), "ffffffffffffffffffffffffffffffff"),
                "different valid ID is not the selection");
        eq(DENIED, DraftOnlyBotsReply.list(req(DraftOnlyArchiveRoute.LIST), null), "no confirmed preview");
        eq(DENIED, DraftOnlyBotsReply.list(req(DraftOnlyArchiveRoute.STAGE), CONV), "wrong route is refused");
        eq(OK + ",\"result\":{\"draft_id\":\"dca-" + ID
                + "\",\"state\":\"awaiting_owner\",\"awaiting_owner\":true,\"sent\":false,\"delivery_confirmed\":false}}",
                DraftOnlyBotsReply.stage(req(DraftOnlyArchiveRoute.STAGE), "dca-" + ID),
                "stage acknowledges only exact unsent draft awaiting owner");
        eq(DENIED, DraftOnlyBotsReply.stage(req(DraftOnlyArchiveRoute.STAGE), DRAFT), "stage mismatch refused");
        eq(DENIED, DraftOnlyBotsReply.stage(req(DraftOnlyArchiveRoute.STAGE), null), "no acknowledged stage");
        eq(OK + ",\"result\":{\"draft_id\":\"" + DRAFT + "\",\"state\":\"awaiting_owner\",\"delivery_confirmed\":false}}",
                DraftOnlyBotsReply.status(req(DraftOnlyArchiveRoute.STATUS), DraftOnlySmsReceipt.Status.AWAITING_OWNER),
                "pending contains no fabricated outcome");
        eq(OK + ",\"result\":{\"draft_id\":\"" + DRAFT
                + "\",\"state\":\"declined\",\"delivery_confirmed\":false,\"review_outcome\":\"owner_declined\"}}",
                DraftOnlyBotsReply.status(req(DraftOnlyArchiveRoute.STATUS), DraftOnlySmsReceipt.Status.OWNER_DECLINED),
                "decline distinct from expiry and never delivery");
        eq(OK + ",\"result\":{\"draft_id\":\"" + DRAFT
                + "\",\"state\":\"declined\",\"delivery_confirmed\":false,\"review_outcome\":\"expired\"}}",
                DraftOnlyBotsReply.status(req(DraftOnlyArchiveRoute.STATUS), DraftOnlySmsReceipt.Status.EXPIRED),
                "expiry is not owner refusal");
        eq(DENIED, DraftOnlyBotsReply.status(req(DraftOnlyArchiveRoute.STATUS), null), "unknown status returns generic failure");
        eq(DENIED, DraftOnlyBotsReply.refused(req(DraftOnlyArchiveRoute.STATUS)), "refusal contains only correlation");
        eq(null, DraftOnlyBotsReply.refused(null), "missing input has no echo");
        eq(null, DraftOnlyBotsReply.refused(new DraftOnlyBotsRequest.Request(
                DraftOnlyArchiveRoute.LIST, "\"synthetic\"", null, 0, CONV, null, null)), "untrusted correlation not interpolated");
        eq(DENIED, DraftOnlyBotsReply.status(new DraftOnlyBotsRequest.Request(
                DraftOnlyArchiveRoute.STATUS, ID, null, 0, null, null, "wrong"),
                DraftOnlySmsReceipt.Status.AWAITING_OWNER), "invalid draft ID refused");
        System.out.println(checks + " bounded no-send reply host checks passed");
    }

    private static DraftOnlyBotsRequest.Request req(DraftOnlyArchiveRoute route) {
        return new DraftOnlyBotsRequest.Request(route, ID, null, 0, CONV, null, DRAFT);
    }

    private static void eq(String expected, String actual, String label) {
        if (!java.util.Objects.equals(expected, actual)) throw new AssertionError(label);
        checks++;
    }
}
