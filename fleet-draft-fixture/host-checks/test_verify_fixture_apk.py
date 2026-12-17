from hashlib import sha256
import io
import json
import struct
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch
import unittest
import xml.etree.ElementTree as ET
from zipfile import ZipFile

from check_source_manifest import ANDROID, MANIFEST, android
from verify_fixture_apk import match_ci_payload, check_archive, check_classes, check_manifest, empty_generated_classes, verify, verify_resource_constructor, check_record_tag, RECORD_TAG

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

    def test_unknown_descriptor_is_reported_without_raw_controls_or_unbounded_data(self):
        classes = {f"{PREFIX}{name};" for name in NAMES}
        with self.assertRaisesRegex(ValueError, "unreviewed packaged class") as error:
            check_classes(classes | {PREFIX + "Unreviewed;"}, NAMES)
        self.assertIn(PREFIX + "Unreviewed;", str(error.exception))
        with self.assertRaisesRegex(ValueError, "unexpected packaged namespace") as error:
            check_classes(classes | {"Lother/" + chr(27) + "X" * 300 + ";"}, NAMES)
        self.assertIn(r"\x1b", str(error.exception))
        self.assertNotIn(chr(27), str(error.exception))
        self.assertLess(len(str(error.exception)), 220)

    def test_d8_constructor_marker_requires_a_reviewed_owner_and_no_members(self):
        owner = PREFIX + "DraftOnlyAndroidSmsEntry;"
        marker = owner[:-1] + "-IA;"
        classes = sorted({f"{PREFIX}{name};" for name in NAMES} | {marker})
        offset = 112
        data = bytearray(offset + len(classes) * 32)
        data[:8] = b"dex\n039\x00"
        struct.pack_into("<I", data, 40, 0x12345678)
        struct.pack_into("<II", data, 96, len(classes), offset)
        record = offset + classes.index(marker) * 32
        struct.pack_into("<I", data, record + 4, 0x1000)
        verified, has_resources = empty_generated_classes(data, classes)
        self.assertFalse(has_resources)
        self.assertEqual(verified, {marker})
        check_classes(set(classes), NAMES, empty_markers=verified)
        for invalid in (marker[:-1] + "2;", PREFIX + "Unknown-IA;"):
            with self.subTest(invalid=invalid), self.assertRaisesRegex(ValueError, "unreviewed"):
                check_classes(set(classes) | {invalid}, NAMES, empty_markers={marker, invalid})
        for field, value in ((4, 0), (12, 1), (24, 1), (28, 1)):
            bad = data[:]
            struct.pack_into("<I", bad, record + field, value)
            with self.subTest(field=field), self.assertRaisesRegex(ValueError, "constructor marker"):
                empty_generated_classes(bad, classes)

    def test_empty_exact_agp_resource_class_and_no_resource_descendants(self):
        resource = PREFIX + "R;"
        classes = sorted({f"{PREFIX}{name};" for name in NAMES} | {resource})
        offset = 112
        data = bytearray(offset + len(classes) * 32)
        data[:8] = b"dex\n039\x00"
        struct.pack_into("<I", data, 40, 0x12345678)
        struct.pack_into("<II", data, 96, len(classes), offset)
        markers, has_resources = empty_generated_classes(data, classes)
        self.assertTrue(has_resources)
        self.assertFalse(markers)
        check_classes(set(classes), NAMES, inert_resource_class=has_resources)
        with self.assertRaisesRegex(ValueError, "unreviewed"):
            check_classes(set(classes) | {PREFIX + "R$string;"}, NAMES, inert_resource_class=has_resources)
        for field in (12, 28):
            bad = data[:]
            struct.pack_into("<I", bad, offset + classes.index(resource) * 32 + field, 1)
            with self.assertRaisesRegex(ValueError, "nonempty generated resource class"):
                empty_generated_classes(bad, classes)

    def test_generated_resource_constructor_can_only_call_no_arg_object_init(self):
        data = bytearray(384)
        for header, count, start in ((56, 3, 112), (64, 3, 124), (72, 1, 136), (88, 2, 148)):
            struct.pack_into("<II", data, header, count, start)
        for index, label in enumerate((b"Ljava/lang/Object;", b"V", b"<init>")):
            start = 184 + 25 * index
            struct.pack_into("<I", data, 112 + index * 4, start)
            data[start:start + len(label) + 2] = bytes([len(label)]) + label + b"\0"
        struct.pack_into("<3I", data, 124, 0, 1, 0)
        struct.pack_into("<3I", data, 136, 0, 1, 0)
        struct.pack_into("<HHIHHI", data, 148, 0, 0, 2, 2, 0, 2)
        data[272:282] = bytes([0, 0, 1, 0, 1, 0x82, 0x80, 0x04, 0xc0, 0x02])
        struct.pack_into("<4HII4H", data, 320, 1, 1, 1, 0, 0, 4, 0x1070, 0, 0, 0x0e)
        verify_resource_constructor(data, 272, 2, 0)
        tag = data[:]
        tag[:8] = b"dex\n039\x00"
        struct.pack_into("<I", tag, 40, 0x12345678)
        struct.pack_into("<II", tag, 96, 1, 352)
        struct.pack_into("<8I", tag, 352, 2, 0x400, 0, 0, 0, 0, 272, 0)
        tag[277:280] = bytes([0x84, 0xa0, 0x04])
        self.assertTrue(check_record_tag(tag, [RECORD_TAG]))
        self.assertFalse(check_record_tag(tag, ["Lcom/android/tools/r8/Other;"]))
        struct.pack_into("<I", tag, 356, 0)
        with self.assertRaisesRegex(ValueError, "record tag structure"):
            check_record_tag(tag, [RECORD_TAG])
        for offset, value in ((272, 1), (336, 0x71), (338, 1), (342, 0x12)):
            bad = data[:]
            bad[offset] = value
            with self.subTest(offset=offset), self.assertRaisesRegex(ValueError, "constructor"):
                verify_resource_constructor(bad, 272, 2, 0)

    def test_ci_comparison_requires_pinned_zip_commit_and_identical_entries(self):
        commit = "a" * 40
        payload = {"AndroidManifest.xml": "1" * 64, "classes.dex": "2" * 64}
        package = {"package": "ai.droidcommand.app", "version_name": "0.0.0-fleet-draft-fixture",
                   "signer_verified": False, "device_tested": False, "payload_sha256": payload}
        with TemporaryDirectory() as tmp:
            path = Path(tmp) / "evidence.zip"
            with ZipFile(path, "w") as archive:
                archive.writestr("package.json", json.dumps(package))
                archive.writestr("commit.txt", commit + "\n")
            pin = sha256(path.read_bytes()).hexdigest()
            match_ci_payload(path, pin, commit, payload)
            for wrong_pin, wrong_commit, candidate in (
                ("3" * 64, commit, payload),
                (pin, "b" * 40, payload),
                (pin, commit, {**payload, "classes.dex": "3" * 64}),
                (pin, commit, {"classes.dex": payload["classes.dex"]}),
            ):
                with self.assertRaises(ValueError):
                    match_ci_payload(path, wrong_pin, wrong_commit, candidate)
            with ZipFile(path, "a") as archive:
                archive.writestr("extra", "not evidence")
            with self.assertRaisesRegex(ValueError, "unexpected evidence entries"):
                match_ci_payload(path, sha256(path.read_bytes()).hexdigest(), commit, payload)

    def test_ci_comparison_refuses_ambiguous_or_non_json_report_fields(self):
        commit = "a" * 40
        payload = {"AndroidManifest.xml": "1" * 64, "classes.dex": "2" * 64}
        report = json.dumps({"package": "ai.droidcommand.app", "version_name": "0.0.0-fleet-draft-fixture",
                             "signer_verified": False, "device_tested": False, "payload_sha256": payload})
        cases = (
            (report.replace('"signer_verified": false', '"signer_verified": true, "signer_verified": false'),
             "duplicate CI evidence field"),
            (report.replace('"classes.dex":', '"classes.dex": "", "classes.dex":'), "duplicate CI evidence field"),
            (report[:-1] + ', "extra": NaN}', "invalid CI evidence JSON constant"),
        )
        with TemporaryDirectory() as tmp:
            path = Path(tmp) / "evidence.zip"
            for content, reason in cases:
                with self.subTest(reason=reason):
                    with ZipFile(path, "w") as archive:
                        archive.writestr("package.json", content)
                        archive.writestr("commit.txt", commit + "\n")
                    pin = sha256(path.read_bytes()).hexdigest()
                    with self.assertRaisesRegex(ValueError, reason):
                        match_ci_payload(path, pin, commit, payload)

    def test_archive_only_accepts_the_reviewed_payload(self):
        for unexpected in (None, "lib/arm64-v8a/native.so", "assets/worker", "classes3.dex", "META-INF/CERT.RSA"):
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

    def test_secondary_dex_is_inspected_and_only_allows_unique_backports(self):
        primary = sorted(f"{PREFIX}{name};" for name in NAMES)
        backport = "Lj$/util/Objects;"

        def dump(names):
            return "".join(f"Class #{i}            -\n  Class descriptor  : '{name}'\n"
                           for i, name in enumerate(names))

        for primary_names, secondary, expected in (
            (primary, dump([backport]), None),
            (primary, dump([PREFIX + "DraftOnlyAndroidSmsEntry;"]), "backport"),
            (primary + [backport], dump([backport]), "repeated class"),
            (primary, dump([backport, backport]), "repeated class"),
            (primary, "Class #0            -\n  Class descriptor  : 'malformed'\n", "inventory"),
            (primary, "", "inventory"),
        ):
            with self.subTest(primary=primary_names, secondary=secondary):
                with TemporaryDirectory() as tmp:
                    apk = Path(tmp) / "fixture.apk"
                    with ZipFile(apk, "w") as z:
                        z.writestr("AndroidManifest.xml", b"manifest")
                        z.writestr("classes.dex", b"primary")
                        z.writestr("classes2.dex", b"secondary")

                    def inspect(args, **kwargs):
                        if args[0] == "apkanalyzer":
                            return ET.tostring(self.manifest())
                        return {b"primary": dump(primary_names), b"secondary": secondary}[
                            Path(args[1]).read_bytes()
                        ]

                    with patch("verify_fixture_apk.subprocess.check_output", side_effect=inspect):
                        if expected is not None:
                            with self.assertRaisesRegex(ValueError, expected):
                                verify(apk, "apkanalyzer", "dexdump")
                        else:
                            evidence = verify(apk, "apkanalyzer", "dexdump")
                            self.assertEqual(evidence["classes_by_dex"], {
                                "classes.dex": primary, "classes2.dex": [backport],
                            })
                            self.assertEqual(evidence["payload_sha256"], {
                                "AndroidManifest.xml": sha256(b"manifest").hexdigest(),
                                "classes.dex": sha256(b"primary").hexdigest(),
                                "classes2.dex": sha256(b"secondary").hexdigest(),
                            })
                            self.assertFalse(evidence["signer_verified"])
                            self.assertFalse(evidence["device_tested"])


class SignedFixtureTests(unittest.TestCase):
    PIN = "1a" * 32
    VERIFIED = (
        "Verifies\nVerified using v2 scheme (APK Signature Scheme v2): true\n"
        "Verified using v3 scheme (APK Signature Scheme v3): false\n"
        "Number of signers: 1\nSigner #1 certificate SHA-256 digest: " + PIN + "\n"
    )

    def test_single_pinned_v2_signer_on_exact_device_api(self):
        from verify_fixture_apk import verify_signer
        with patch("verify_fixture_apk.subprocess.check_output", return_value=self.VERIFIED) as run:
            self.assertEqual(verify_signer(Path("/tmp/fixture.apk"), "apksigner", self.PIN, 28), self.PIN)
            self.assertEqual(run.call_args.args[0], [
                "apksigner", "verify", "-Werr", "--verbose", "--print-certs",
                "--min-sdk-version", "28", "--max-sdk-version", "28", "/tmp/fixture.apk",
            ])

    def test_refuses_weak_ambiguous_or_untrusted_signer(self):
        from verify_fixture_apk import verify_signer
        bad = (
            self.VERIFIED.replace(self.PIN, "2b" * 32),
            self.VERIFIED.replace("signers: 1", "signers: 2"),
            self.VERIFIED.replace("): true", "): false"),
            self.VERIFIED + "Signer #2 certificate SHA-256 digest: " + self.PIN + "\n",
            self.VERIFIED + "Number of signers: 1\n",
            self.VERIFIED.replace("Signer #1", "Signer (minSdkVersion=28, maxSdkVersion=36)"),
        )
        for output in bad:
            with self.subTest(output=output), patch(
                "verify_fixture_apk.subprocess.check_output", return_value=output
            ), self.assertRaises(ValueError):
                verify_signer(Path("/tmp/fixture.apk"), "apksigner", self.PIN, 28)

    def test_payload_mismatch_stops_before_signature(self):
        from verify_fixture_apk import verify_candidate
        with patch("verify_fixture_apk.verify", return_value={"payload_sha256": {}}), patch(
            "verify_fixture_apk.match_ci_payload", side_effect=ValueError("payload mismatch")
        ), patch("verify_fixture_apk.verify_signer") as signer:
            with self.assertRaisesRegex(ValueError, "payload mismatch"):
                verify_candidate(Path("/tmp/fixture.apk"), "apkanalyzer", "dexdump",
                                 (Path("/tmp/report.zip"), self.PIN, "c" * 40),
                                 ("apksigner", self.PIN, 28))
            signer.assert_not_called()

    def test_invalid_pin_and_api_do_not_invoke_tool(self):
        from verify_fixture_apk import verify_signer
        with patch("verify_fixture_apk.subprocess.check_output") as run:
            for pin, api in [("not-a-pin", 28), (self.PIN, 27)]:
                with self.assertRaises(ValueError):
                    verify_signer(Path("/tmp/fixture.apk"), "apksigner", pin, api)
            run.assert_not_called()


if __name__ == "__main__":
    unittest.main()
