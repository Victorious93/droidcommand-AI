package ai.droidcommand.communications;

import android.content.Context;
import android.util.JsonReader;
import android.util.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.util.HashSet;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** Read-only view of the existing owner-confirmed VictorSMS pairing, with no pairing writer. */
final class DraftOnlyAndroidSmsPairing implements Supplier<DraftOnlyVictorSmsPeer.Pairing> {
    private static final String SMS = "com.victorious.sms";
    private static final String ACTION = "com.victorious.sms.action.BRIDGE";
    private static final int MAX_CHARS = 65_536;
    private static final int MAX_NODES = 128;
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");
    private static final Pattern NODE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}");
    private static final Pattern CERT = Pattern.compile("[a-f0-9]{64}");
    private static final Pattern ACTION_FIELD = Pattern.compile("[A-Za-z0-9_.]{1,255}");

    private final Supplier<String> ownerPreference;

    /** The context must be the controller's owner-controlled app process, not an imported copy. */
    static DraftOnlyAndroidSmsPairing fromContext(Context context) {
        Objects.requireNonNull(context);
        return new DraftOnlyAndroidSmsPairing(() -> context
                .getSharedPreferences("fleet_paired_nodes", Context.MODE_PRIVATE)
                .getString("nodes_v1", null));
    }

    DraftOnlyAndroidSmsPairing(Supplier<String> ownerPreference) {
        this.ownerPreference = Objects.requireNonNull(ownerPreference);
    }

    @Override
    public DraftOnlyVictorSmsPeer.Pairing get() {
        try {
            String snapshot = ownerPreference.get();
            return snapshot == null || snapshot.length() > MAX_CHARS ? null : select(snapshot);
        } catch (IOException | RuntimeException unavailable) {
            return null;
        }
    }

    private static DraftOnlyVictorSmsPeer.Pairing select(String snapshot) throws IOException {
        try (JsonReader reader = new JsonReader(new StringReader(snapshot))) {
            reader.beginObject();
            if (!reader.hasNext() || !"nodes".equals(reader.nextName())) return null;
            reader.beginArray();
            var packages = new HashSet<String>();
            var ids = new HashSet<String>();
            DraftOnlyVictorSmsPeer.Pairing selected = null;
            while (reader.hasNext()) {
                if (packages.size() >= MAX_NODES) return null;
                reader.beginObject();
                var fields = new HashSet<String>();
                String pkg = null, id = null, cert = null, action = null;
                while (reader.hasNext()) {
                    var field = reader.nextName();
                    if (!fields.add(field)) return null;
                    switch (field) {
                        case "package" -> pkg = string(reader);
                        case "node_id" -> id = string(reader);
                        case "signing_cert_sha256" -> cert = string(reader);
                        case "action" -> {
                            if (reader.peek() == JsonToken.NULL) reader.nextNull();
                            else action = string(reader);
                        }
                        default -> { return null; }
                    }
                }
                reader.endObject();
                if (pkg == null || pkg.length() > 255 || !PACKAGE.matcher(pkg).matches()
                    || id == null || !NODE.matcher(id).matches()
                    || cert == null || !CERT.matcher(cert).matches()
                    || (action != null && !ACTION_FIELD.matcher(action).matches())
                    || !packages.add(pkg) || !ids.add(id)) return null;
                if (SMS.equals(pkg)) {
                    if (action != null && !ACTION.equals(action)) return null;
                    selected = new DraftOnlyVictorSmsPeer.Pairing(pkg, id, cert);
                }
            }
            reader.endArray();
            if (reader.hasNext()) return null;
            reader.endObject();
            return reader.peek() == JsonToken.END_DOCUMENT ? selected : null;
        }
    }

    private static String string(JsonReader reader) throws IOException {
        if (reader.peek() != JsonToken.STRING) throw new IOException("Expected a pairing string");
        return reader.nextString();
    }
}
