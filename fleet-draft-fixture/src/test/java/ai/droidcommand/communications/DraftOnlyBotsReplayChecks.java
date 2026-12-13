package ai.droidcommand.communications;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

final class DraftOnlyBotsReplayChecks {
    private static int checks;
    private static final long START = 20_000L;
    private static final long END = START + 120_000L;
    private static final String A = "0123456789abcdef0123456789abcdef";
    private static final String B = "1123456789abcdef0123456789abcdef";

    public static void main(String[] args) throws InterruptedException {
        var gate = new DraftOnlyBotsReplay();
        var list = request(DraftOnlyArchiveRoute.LIST, "request-a", A, START);
        yes(gate.claim(list, START), "first list");
        no(gate.claim(list, START), "same request");
        no(gate.claim(request(DraftOnlyArchiveRoute.STAGE, "request-b", A, START), START), "same nonce across routes");
        no(gate.claim(request(DraftOnlyArchiveRoute.STAGE, "request-a", B, START), START), "same ID with new nonce");
        yes(gate.claim(request(DraftOnlyArchiveRoute.STAGE, "request-b", B, START), START), "refusals consume neither key");
        no(gate.claim(null, START), "missing decode");
        no(gate.claim(request(DraftOnlyArchiveRoute.DISCOVER, "discover", null, START), START), "discovery not a mutating call");
        no(gate.claim(request(null, "invalid-route", A, START), START), "missing route");
        no(gate.claim(request(DraftOnlyArchiveRoute.STATUS, "request-f", A, START + 1), START), "before issue");
        no(gate.claim(list, -1), "invalid clock");
        no(gate.claim(list, END), "expires at boundary");
        no(gate.claim(list, END - 1), "clock rollback does not restore expired requests");
        yes(gate.claim(request(DraftOnlyArchiveRoute.STATUS, "request-a", A, END), END), "prunes only after expiry");

        var full = new DraftOnlyBotsReplay();
        for (int i = 0; i < 128; i++) {
            if (!full.claim(request(DraftOnlyArchiveRoute.STATUS, "request-" + i,
                    String.format("%032x", i), START), START)) throw new AssertionError("premature capacity cutoff");
        }
        var overflow = request(DraftOnlyArchiveRoute.STATUS, "overflow", A, START);
        no(full.claim(overflow, START), "full cache denies rather than evicts");
        no(full.claim(request(DraftOnlyArchiveRoute.STATUS, "request-0", B, START), START), "denial did not evict first ID");
        yes(full.claim(request(DraftOnlyArchiveRoute.STATUS, "overflow", A, END), END), "new live call fits after expiry");
        no(full.claim(overflow, START), "rewind does not admit backlog");

        var concurrent = new DraftOnlyBotsReplay();
        var start = new CountDownLatch(1);
        var winnerCount = new AtomicInteger();
        var threads = new Thread[8];
        var failures = new AtomicInteger();
        for (int i = 0; i < threads.length; i++) {
            threads[i] = new Thread(() -> {
                try {
                    start.await();
                    if (concurrent.claim(list, START)) winnerCount.incrementAndGet();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    failures.incrementAndGet();
                }
            });
            threads[i].start();
        }
        start.countDown();
        for (var thread : threads) thread.join();
        yes(winnerCount.get() == 1 && failures.get() == 0, "concurrent duplicate has one winner");
        System.out.println(checks + " bounded fixture replay host checks passed");
    }

    private static DraftOnlyBotsRequest.Request request(DraftOnlyArchiveRoute route, String id, String nonce, long issued) {
        return new DraftOnlyBotsRequest.Request(route, id, nonce, issued + 120_000L, null, null, null);
    }

    private static void yes(boolean result, String label) {
        if (!result) throw new AssertionError(label);
        checks++;
    }

    private static void no(boolean result, String label) { yes(!result, label); }
}
