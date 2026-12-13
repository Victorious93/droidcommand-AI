package ai.droidcommand.communications;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public final class DraftOnlyAndroidGrantFileChecks {
    private static final String CONVO = "a".repeat(32);
    private static final String GRANT = "{\"id\":\"g1\",\"caller\":\"com.victorious.bots\","
        + "\"bot\":\"manual\",\"contacts\":[\"c:" + CONVO + "\"],"
        + "\"permissions\":[\"CREATE_DRAFTS\",\"READ_MESSAGES\",\"SEND_MESSAGES\"],"
        + "\"expires\":200,\"one_time\":false,\"created\":1,\"revoked\":false,\"uses\":0}";
    private static final Map<String, String> ARGS = Map.of("conversation", CONVO, "bot_id", "manual");
    private static int cases;

    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("fixture-grants");
        Path ownerFile = dir.resolve("grants.json");
        try {
            var reader = new DraftOnlyAndroidGrantFile(ownerFile);
            var auth = new DraftOnlyOwnerConsent(reader, new DraftOnlyReviewTarget(), () -> 100L);
            write(ownerFile, GRANT);
            check(auth.permits(DraftOnlyArchiveRoute.STAGE, ARGS), "reads actual owner file and permits exact stage");
            check(reader.get().get(0).permissions().size() == 2, "never projects a send permission");
            check(!auth.permits(DraftOnlyArchiveRoute.LIST, Map.of()), "one conversation cannot authorize an unfiltered list");
            check(!auth.permits(DraftOnlyArchiveRoute.STAGE, Map.of("conversation", CONVO)), "exact bot scope");
            write(ownerFile, GRANT.replace("\"revoked\":false", "\"revoked\":true"));
            check(!auth.permits(DraftOnlyArchiveRoute.STAGE, ARGS), "next request reads revocation");
            for (String invalid : List.of(
                GRANT.replace("\"one_time\":false", "\"one_time\":true"),
                GRANT.replace("\"expires\":200", "\"expires\":100"),
                GRANT.replace("\"revoked\":false", "\"revoked\":\"false\""),
                GRANT.replace(",\"revoked\":false", ""),
                GRANT.replace("\"expires\":200", "\"expires\":\"200\""),
                GRANT.replace("\"expires\":200", "\"expires\":null"),
                GRANT.replace("\"contacts\":[", "\"contacts\":null,\"contacts\":["),
                GRANT + "," + GRANT,
                GRANT + ",{}",
                GRANT + " ".repeat(140_000)
            )) {
                write(ownerFile, invalid);
                check(!auth.permits(DraftOnlyArchiveRoute.STAGE, ARGS), "invalid, one-time or expired input denies");
            }
            write(ownerFile, GRANT.replace("\"bot\":\"manual\",\"contacts\":[\"c:" + CONVO + "\"],", ""));
            check(!auth.permits(DraftOnlyArchiveRoute.LIST, Map.of()), "unscoped listing is absent from the fixture");
            check(!auth.permits(DraftOnlyArchiveRoute.LIST, Map.of("conversation", CONVO)), "unscoped read cannot authorize exact fixture listing");
            write(ownerFile, GRANT.replace("\"bot\":\"manual\",", ""));
            check(auth.permits(DraftOnlyArchiveRoute.LIST, Map.of("conversation", CONVO)), "fixture-only scoped read permits the exact conversation");
            Files.delete(ownerFile);
            write(dir.resolve("grants.json.tmp"), GRANT);
            check(reader.get().isEmpty(), "uncommitted or missing file is not authority");
            Files.delete(dir.resolve("grants.json.tmp"));
            Path alternate = dir.resolve("unexpected.json");
            write(alternate, GRANT);
            Files.createSymbolicLink(ownerFile, alternate);
            check(reader.get().isEmpty(), "refuses a redirected owner file");
            Files.delete(alternate);
            System.out.println(cases + " owner-grant file checks passed");
        } finally {
            Files.deleteIfExists(ownerFile);
            Files.deleteIfExists(dir.resolve("unexpected.json"));
            Files.deleteIfExists(dir.resolve("grants.json.tmp"));
            Files.delete(dir);
        }
    }

    private static void write(Path path, String grant) throws Exception {
        Files.writeString(path, "[" + grant + "]");
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        cases++;
    }
}
