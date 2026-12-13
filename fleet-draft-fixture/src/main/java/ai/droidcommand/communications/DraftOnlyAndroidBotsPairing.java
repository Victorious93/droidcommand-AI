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

/** A read-only projection of one owner-confirmed VictorBots test pairing. Not a production pairing store. */
final class DraftOnlyAndroidBotsPairing implements DraftOnlyPairedCaller.CurrentPairing {
    private static final String PREFS = "fleet_draft_fixture_owner";
    private static final String KEY = "victorbots_pairing_v1";
    private static final int MAX_CHARS = 512;
    private static final Pattern CERT = Pattern.compile("[a-f0-9]{64}");
    private final Supplier<String> read;

    static DraftOnlyAndroidBotsPairing fromContext(Context context) {
        Objects.requireNonNull(context);
        return new DraftOnlyAndroidBotsPairing(() ->
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null));
    }

    DraftOnlyAndroidBotsPairing(Supplier<String> read) {
        this.read = Objects.requireNonNull(read);
    }

    @Override public boolean accepts(String packageName, String certSha256) {
        if (!DraftOnlyPairedCaller.VICTOR_BOTS.equals(packageName)
                || certSha256 == null || !CERT.matcher(certSha256).matches()) return false;
        try {
            String snapshot = read.get();
            if (snapshot == null || snapshot.length() > MAX_CHARS) return false;
            try (var in = new JsonReader(new StringReader(snapshot))) {
                var fields = new HashSet<String>();
                String pairedPackage = null;
                String pairedCert = null;
                boolean enabled = false;
                in.beginObject();
                while (in.hasNext()) {
                    String key = in.nextName();
                    if (!fields.add(key)) return false;
                    switch (key) {
                        case "version" -> {
                            if (in.peek() != JsonToken.NUMBER || !"1".equals(in.nextString())) return false;
                        }
                        case "package" -> pairedPackage = string(in);
                        case "signing_cert_sha256" -> pairedCert = string(in);
                        case "enabled" -> {
                            if (in.peek() != JsonToken.BOOLEAN) return false;
                            enabled = in.nextBoolean();
                        }
                        default -> { return false; }
                    }
                }
                in.endObject();
                return in.peek() == JsonToken.END_DOCUMENT && fields.size() == 4 && enabled
                        && packageName.equals(pairedPackage) && certSha256.equals(pairedCert);
            }
        } catch (IOException | RuntimeException unavailable) {
            return false;
        }
    }

    private static String string(JsonReader in) throws IOException {
        if (in.peek() != JsonToken.STRING) throw new IllegalStateException();
        return in.nextString();
    }
}
