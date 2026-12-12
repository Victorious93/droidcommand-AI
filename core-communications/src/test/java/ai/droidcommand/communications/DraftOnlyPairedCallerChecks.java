package ai.droidcommand.communications;

import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;

final class DraftOnlyPairedCallerChecks {
    private static final String BOTS = "com.victorious.bots";
    private static final String ABC_SHA256 =
        "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final int UID = 10231;
    private static final byte[] CURRENT = {97, 98, 99};

    public static void main(String[] args) {
        check(-1, ignored -> { throw new AssertionError("invalid UID queried"); }, List.of(CURRENT), true, false);
        check(UID, ignored -> List.of(), List.of(CURRENT), true, false);
        check(UID, ignored -> List.of(BOTS, "other.app"), List.of(CURRENT), true, false);
        check(UID, ignored -> List.of("other.app"), List.of(CURRENT), true, false);
        check(UID, ignored -> List.of(BOTS), List.of(), true, false);
        check(UID, ignored -> List.of(BOTS), List.of(new byte[0]), true, false);
        check(UID, ignored -> List.of(BOTS), List.of(CURRENT, new byte[]{1}), true, false);
        check(UID, ignored -> List.of(BOTS), List.of(new byte[]{1}), true, false);
        check(UID, ignored -> List.of(BOTS), List.of(CURRENT), false, false);
        check(UID, ignored -> List.of(BOTS), List.of(CURRENT), true, true);
        check(UID, ignored -> { throw new IllegalStateException("lookup unavailable"); },
            List.of(CURRENT), true, false);
        int[] calls = {0};
        boolean[] paired = {true};
        var auth = new DraftOnlyPairedCaller(uid -> List.of(BOTS), pkg -> List.of(CURRENT),
            (pkg, digest) -> paired[0]);
        var dispatch = dispatcher(calls, true);
        var ok = auth.handle(UID, dispatch, "call", "communications.create_draft", Map.of());
        paired[0] = false;
        var denied = auth.handle(UID, dispatch, "call", "communications.get_delivery_status", Map.of());
        if (ok.state() != DraftOnlyArchiveDispatch.State.FORWARDED
            || denied.state() != DraftOnlyArchiveDispatch.State.DENIED || calls[0] != 1)
            throw new AssertionError("revoked pairing reached dispatch");
        var noGrant = new DraftOnlyPairedCaller(uid -> List.of(BOTS), pkg -> List.of(CURRENT),
            (pkg, digest) -> true).handle(UID, dispatcher(calls, false),
                "call", "communications.create_draft", Map.of());
        if (noGrant.state() != DraftOnlyArchiveDispatch.State.DENIED || calls[0] != 1)
            throw new AssertionError("pairing incorrectly replaced operation consent");
        System.out.println("13 draft-only caller checks passed");
    }

    private static void check(int uid, IntFunction<List<String>> packages, List<byte[]> signers,
                              boolean paired, boolean expected) {
        int[] calls = {0};
        var auth = new DraftOnlyPairedCaller(packages, pkg -> signers,
            (pkg, digest) -> paired && pkg.equals(BOTS) && digest.equals(ABC_SHA256));
        var result = auth.handle(uid, dispatcher(calls, true), "call", "communications.create_draft", Map.of());
        if (result.state() != (expected ? DraftOnlyArchiveDispatch.State.FORWARDED
                                      : DraftOnlyArchiveDispatch.State.DENIED)
            || calls[0] != (expected ? 1 : 0)) throw new AssertionError("unexpected authentication result");
    }

    private static DraftOnlyArchiveDispatch<String> dispatcher(int[] calls, boolean permit) {
        return new DraftOnlyArchiveDispatch<>((route, args) -> permit,
            new DraftOnlyArchiveDispatch.Port<>() {
                public String discover() { throw new AssertionError("not a discovery request"); }
                public String list(Map<String, String> args) { throw new AssertionError("not a list request"); }
                public String stage(Map<String, String> args) { calls[0]++; return "staged"; }
                public String status(Map<String, String> args) { calls[0]++; return "status"; }
            });
    }
}
