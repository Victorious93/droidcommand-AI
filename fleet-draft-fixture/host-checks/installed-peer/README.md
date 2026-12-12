# Installed VictorSMS identity host check

From the repository root with JDK 17 or later:

```sh
out="$(mktemp -d)"
host=fleet-draft-fixture/host-checks/installed-peer
pkg=ai/droidcommand/communications
javac -d "$out" $(find "$host" -name '*.java') \
    "fleet-draft-fixture/src/main/java/$pkg/DraftOnlyInstalledSmsPeer.java" \
    "core-communications/src/main/java/$pkg/DraftOnlyVictorSmsPeer.java"
java -cp "$out" ai.droidcommand.communications.InstalledSmsPeerChecks
```

These doubles model only PackageManager observations. This check supplies synthetic pairing records, not the Android preference reader or a real signing identity. Never include this directory in the Android fixture or production build.
