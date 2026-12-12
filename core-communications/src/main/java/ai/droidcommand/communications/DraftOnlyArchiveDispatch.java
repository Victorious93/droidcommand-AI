package ai.droidcommand.communications;

import java.util.Map;
import java.util.Objects;

/** Narrow dispatch seam for the isolated manual archive-draft fixture. */
final class DraftOnlyArchiveDispatch<R> {
    enum State { FORWARDED, DENIED, UNSUPPORTED, INVALID_REQUEST }

    record Result<R>(State state, R reply) {}

    /** The binding must recheck the verified caller's current owner grant for these exact arguments. */
    interface CurrentConsent {
        boolean permits(DraftOnlyArchiveRoute route, Map<String, String> arguments);
    }

    /** Only the four permitted operations. This interface has no generic executor or send method. */
    interface Port<R> {
        R discover();
        R list(Map<String, String> arguments);
        R stage(Map<String, String> arguments);
        R status(Map<String, String> arguments);
    }

    private final CurrentConsent consent;
    private final Port<R> port;

    /** Construct only after authenticating a caller. This class accepts no identity claim from a payload. */
    DraftOnlyArchiveDispatch(CurrentConsent consent, Port<R> port) {
        this.consent = Objects.requireNonNull(consent);
        this.port = Objects.requireNonNull(port);
    }

    Result<R> handle(String task, String capability, Map<String, String> arguments) {
        var route = DraftOnlyArchiveRoute.resolve(task, capability);
        if (route == null) return new Result<>(State.UNSUPPORTED, null);

        final Map<String, String> snapshot;
        try {
            snapshot = Map.copyOf(arguments);
        } catch (NullPointerException malformed) {
            return new Result<>(State.INVALID_REQUEST, null);
        }
        if (route == DraftOnlyArchiveRoute.DISCOVER && !snapshot.isEmpty())
            return new Result<>(State.INVALID_REQUEST, null);
        if (!consent.permits(route, snapshot)) return new Result<>(State.DENIED, null);

        R reply = switch (route) {
            case DISCOVER -> port.discover();
            case LIST -> port.list(snapshot);
            case STAGE -> port.stage(snapshot);
            case STATUS -> port.status(snapshot);
        };
        return new Result<>(State.FORWARDED, reply);
    }
}
