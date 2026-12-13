package ai.droidcommand.communications;

import java.util.ArrayList;
import java.util.regex.Pattern;

/**
 * In-memory replay protection for decoded calls in one isolated fixture session.
 * Call only after authenticating the current paired caller and before dispatch,
 * with a fresh wall-clock reading. Keep one instance for the session, not per
 * bind or caller. This does not provide durability across process restarts.
 */
final class DraftOnlyBotsReplay {
    private static final int CAPACITY = 128;
    private static final long TTL_MS = 120_000L;
    private static final Pattern NONCE = Pattern.compile("[a-f0-9]{32}");
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{8,60}");
    private final ArrayList<Claim> active = new ArrayList<>();
    private long lastNow = -1L;

    private record Claim(String id, String nonce, long until) {}

    synchronized boolean claim(DraftOnlyBotsRequest.Request request, long now) {
        if (now < 0 || now < lastNow) return false;
        // A backwards clock jump must not resurrect entries already pruned.
        lastNow = now;
        active.removeIf(claim -> claim.until() <= now);
        if (request == null || request.route() == null
                || request.route() == DraftOnlyArchiveRoute.DISCOVER
                || request.requestId() == null || !ID.matcher(request.requestId()).matches()
                || request.nonce() == null || !NONCE.matcher(request.nonce()).matches()
                || request.expiresAt() < TTL_MS || now < request.expiresAt() - TTL_MS
                || now >= request.expiresAt() || active.size() >= CAPACITY) return false;
        for (var claim : active) {
            if (claim.id().equals(request.requestId()) || claim.nonce().equals(request.nonce())) return false;
        }
        active.add(new Claim(request.requestId(), request.nonce(), request.expiresAt()));
        return true;
    }
}
