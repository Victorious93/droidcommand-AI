import io
import unittest
import xml.etree.ElementTree as ET
from zipfile import ZipFile

from check_source_manifest import ANDROID, MANIFEST, android
from verify_fixture_apk import check_archive, check_classes, check_manifest

NAMES = {
    "DraftOnlyBotsPairingActivity", "DraftOnlyFixtureLauncherActivity",
    "DraftOnlyBotsFixtureService", "DraftOnlyAndroidSmsEntry",
}
PREFIX = "Lai/droidcommand/communications/"


class ApkEvidenceChecks(unittest.TestCase):
    def manifest(self):
        root = ET.parse(MANIFEST).getroot()
        root.attrib.update(package="ai.droidcommand.app", platformBuildVersionCode="36")
        root.attrib.update(android(versionCode="1", versionName="0.0.0-fleet-draft-fixture",
                                   compileSdkVersion="36"))
        ET.SubElement(root, "uses-sdk", android(minSdkVersion="28", targetSdkVersion="36"))
        return root

    def test_exact_packaged_manifest(self):
        check_manifest(self.manifest())

    def test_changed_permissions_sdk_identity_or_debugging_fail(self):
        for update in (
            lambda r: ET.SubElement(r, "uses-permission", android(name="android.permission.SEND_SMS")),
            lambda r: r.find("uses-sdk").set(ANDROID + "minSdkVersion", "27"),
            lambda r: r.find("application").set(ANDROID + "debuggable", "true"),
            lambda r: r.set("package", "ai.droidcommand.app.debug"),
            lambda r: r.set(ANDROID + "sharedUserId", "unexpected.uid"),
        ):
            root = self.manifest()
            update(root)
            with self.assertRaises(ValueError):
                check_manifest(root)

    def test_class_inventory_rejects_extra_classes_and_requires_entry_points(self):
        classes = {f"{PREFIX}{name};" for name in NAMES}
        check_classes(classes | {"Lj$/util/Objects;", PREFIX + "DraftOnlyAndroidSmsEntry$1;"}, NAMES)
        for extra in (PREFIX + "ProductionSender;", "Landroidx/startup/Initializer;",
                      "Lai/droidcommand/app/ProductionApp;", PREFIX + "DraftOnlyAndroidGrantFile;"):
            with self.assertRaises(ValueError):
                check_classes(classes | {extra}, NAMES)
        with self.assertRaises(ValueError):
            check_classes(set(), NAMES)

    def test_archive_only_accepts_the_reviewed_payload(self):
        for unexpected in (None, "lib/arm64-v8a/native.so", "assets/worker", "classes2.dex", "META-INF/CERT.RSA"):
            output = io.BytesIO()
            with ZipFile(output, "w") as z:
                for path in ("AndroidManifest.xml", "classes.dex"):
                    z.writestr(path, b"fixture")
                if unexpected:
                    z.writestr(unexpected, b"unexpected")
            with ZipFile(output) as z:
                if unexpected:
                    with self.assertRaisesRegex(ValueError, "unexpected APK entry") as error:
                        check_archive(z)
                    self.assertIn(unexpected, str(error.exception))
                else:
                    check_archive(z)


if __name__ == "__main__":
    unittest.main()
