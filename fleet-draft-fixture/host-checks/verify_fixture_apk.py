#!/usr/bin/env python3
"""Check a built Fleet APK's contents. This is not signing or device acceptance."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
from tempfile import TemporaryDirectory
import xml.etree.ElementTree as ET
from zipfile import ZipFile

from check_source_manifest import ANDROID, android, component, validate
from stage_fixture_sources import CORE_CLASSES, FIXTURE_CLASSES

PACKAGE = "ai.droidcommand.app"
VERSION_NAME = "0.0.0-fleet-draft-fixture"
SDK = {"minSdkVersion": "28", "targetSdkVersion": "36"}
MAX_SIZE = 16 * 1024 * 1024
REQUIRED = {"AndroidManifest.xml", "classes.dex"}
ALLOWED = REQUIRED | {
    "resources.arsc",
    "META-INF/com/android/build/gradle/app-metadata.properties",
    "META-INF/version-control-info.textproto",
}
ENTRY_CLASSES = {
    "DraftOnlyAndroidSmsEntry", "DraftOnlyBotsFixtureService",
    "DraftOnlyBotsPairingActivity", "DraftOnlyFixtureLauncherActivity",
}
CLASS_PREFIX = "Lai/droidcommand/communications/"
CLASS_LINE = re.compile(r"^\s*Class descriptor\s*:\s*'(L[^'\s]+;)'\s*$", re.MULTILINE)
BACKPORT = re.compile(r"Lj\$/[A-Za-z0-9_$]+(?:/[A-Za-z0-9_$]+)*;")


def check_manifest(root):
    for key, expected in {
        "package": PACKAGE, ANDROID + "versionCode": "1", ANDROID + "versionName": VERSION_NAME,
    }.items():
        if root.attrib.pop(key, None) != expected:
            raise ValueError("unexpected packaged fixture identity")
    # SDK compiler metadata is not part of the permission surface.
    for key in ("platformBuildVersionCode", "platformBuildVersionName",
                ANDROID + "compileSdkVersion", ANDROID + "compileSdkVersionCodename"):
        root.attrib.pop(key, None)
    uses_sdk = root.find("uses-sdk")
    component(uses_sdk, "uses-sdk", android(**SDK))
    root.remove(uses_sdk)
    app = root.find("application")
    if app is None:
        raise ValueError("missing fixture application")
    for key in ("debuggable", "extractNativeLibs", "testOnly"):
        if app.attrib.pop(ANDROID + key, "false") != "false":
            raise ValueError("unexpected packaged fixture application mode")
    validate(root)


def check_classes(classes, class_names):
    roots = set()
    if len(classes) > 2048:
        raise ValueError("too many packaged classes")
    for descriptor in classes:
        if BACKPORT.fullmatch(descriptor):
            continue
        if not descriptor.startswith(CLASS_PREFIX) or not descriptor.endswith(";"):
            raise ValueError("unexpected packaged namespace")
        local = descriptor[len(CLASS_PREFIX):-1]
        if not re.fullmatch(r"[A-Za-z0-9_$]+", local) or local.split("$", 1)[0] not in class_names:
            raise ValueError("unreviewed packaged class")
        roots.add(local)
    if not ENTRY_CLASSES <= roots:
        raise ValueError("required fixture classes missing")


def check_archive(archive):
    files = archive.infolist()
    names = {entry.filename for entry in files}
    extras = sorted(names - ALLOWED)
    if extras:
        shown = ", ".join(ascii(name[:120]) for name in extras[:12])
        raise ValueError(f"unexpected APK entry ({len(extras)} total): {shown}")
    if not REQUIRED <= names:
        raise ValueError("missing required manifest or DEX")
    if len(files) != len(names):
        raise ValueError("duplicate APK entries")
    if sum(entry.file_size for entry in files) > MAX_SIZE:
        raise ValueError("APK uncompressed contents exceed the limit")


def verify(apk, apkanalyzer, dexdump):
    if not 0 < apk.stat().st_size < MAX_SIZE:
        raise ValueError("unexpected APK size")
    with ZipFile(apk) as archive, TemporaryDirectory() as tmp:
        check_archive(archive)
        manifest = subprocess.check_output([apkanalyzer, "manifest", "print", str(apk)], timeout=30)
        check_manifest(ET.fromstring(manifest))
        dex = Path(tmp) / "classes.dex"
        dex.write_bytes(archive.read("classes.dex"))
        inventory = subprocess.check_output([dexdump, str(dex)], text=True, timeout=30)
        classes = CLASS_LINE.findall(inventory)
        if len(classes) != len(set(classes)):
            raise ValueError("repeated class definitions")
        check_classes(set(classes), set(FIXTURE_CLASSES) | set(CORE_CLASSES))
    with apk.open("rb") as src:
        digest = hashlib.file_digest(src, "sha256").hexdigest()
    return {
        "package": PACKAGE, "version_name": VERSION_NAME, "min_sdk": 28, "target_sdk": 36,
        "sha256": digest,
        "classes": sorted(classes), "native_libraries": False,
        "signer_verified": False, "device_tested": False,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--apkanalyzer", required=True)
    parser.add_argument("--dexdump", required=True)
    args = parser.parse_args()
    print(json.dumps(verify(args.apk.resolve(), args.apkanalyzer, args.dexdump), indent=2))


if __name__ == "__main__":
    main()
