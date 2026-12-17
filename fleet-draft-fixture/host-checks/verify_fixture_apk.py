#!/usr/bin/env python3
"""Check a built Fleet APK's contents. This is not signing or device acceptance."""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import struct
from tempfile import TemporaryDirectory
import xml.etree.ElementTree as ET
from zipfile import BadZipFile, ZipFile

from check_source_manifest import ANDROID, android, component, validate
from stage_fixture_sources import CORE_CLASSES, FIXTURE_CLASSES

PACKAGE = "ai.droidcommand.app"
VERSION_NAME = "0.0.0-fleet-draft-fixture"
SDK = {"minSdkVersion": "28", "targetSdkVersion": "36"}
MAX_SIZE = 16 * 1024 * 1024
REQUIRED = {"AndroidManifest.xml", "classes.dex"}
SECONDARY_DEX = "classes2.dex"
ALLOWED = REQUIRED | {
    SECONDARY_DEX,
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
CLASS_HEADER = re.compile(r"^Class #(\d+)[ \t]+-[ \t]*$", re.MULTILINE)
RESOURCE_CLASS = CLASS_PREFIX + "R;"
RECORD_TAG = "Lcom/android/tools/r8/RecordTag;"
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


def reject_descriptor(reason, descriptor):
    # An escaped, bounded identifier is enough to diagnose the compiler output.
    # Do not log dex contents, resources, or runtime inputs.
    raise ValueError(f"{reason}: {ascii(descriptor[:160])}")


def check_classes(classes, class_names, *, empty_markers=frozenset(), inert_resource_class=False):
    roots = set()
    if len(classes) > 2048:
        raise ValueError("too many packaged classes")
    for descriptor in sorted(classes):
        if descriptor == RESOURCE_CLASS and inert_resource_class:
            continue
        if BACKPORT.fullmatch(descriptor):
            continue
        if not descriptor.startswith(CLASS_PREFIX) or not descriptor.endswith(";"):
            reject_descriptor("unexpected packaged namespace", descriptor)
        local = descriptor[len(CLASS_PREFIX):-1]
        if descriptor in empty_markers:
            owner = local.removesuffix("-IA")
            if (owner != local and re.fullmatch(r"[A-Za-z0-9_$]+", owner)
                    and owner.split("$", 1)[0] in class_names
                    and CLASS_PREFIX + owner + ";" in classes):
                continue
        if not re.fullmatch(r"[A-Za-z0-9_$]+", local) or local.split("$", 1)[0] not in class_names:
            reject_descriptor("unreviewed packaged class", descriptor)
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


def read_uleb(data, offset):
    value = 0
    for i in range(5):
        if not 0 <= offset < len(data):
            raise ValueError("invalid DEX member data")
        byte = data[offset]
        value |= (byte & 127) << (7 * i)
        offset += 1
        if byte < 128 and value <= 0xffffffff:
            return value, offset
    raise ValueError("invalid DEX member data")


def verify_resource_constructor(data, members, owner, superclass, *, record_tag=False):
    """Allow only the ordinary no-arg Object constructor on a known generated class."""
    def table(header, index, layout):
        count, start = struct.unpack_from("<II", data, header)
        stride = struct.calcsize(layout)
        if not 0 <= index < count or start < 112 or start + count * stride > len(data):
            raise ValueError("invalid DEX constructor reference")
        return struct.unpack_from(layout, data, start + index * stride)

    def string(index, expected):
        (start,) = table(56, index, "<I")
        n, start = read_uleb(data, start)
        return n == len(expected) and data[start:start + n + 1] == expected + b"\0"

    def type_is(index, descriptor):
        (name,) = table(64, index, "<I")
        return string(name, descriptor)

    def method_is(index, holder):
        actual, proto, name = table(88, index, "<HHI")
        _, result, params = table(72, proto, "<III")
        return actual == holder and not params and type_is(result, b"V") and string(name, b"<init>")

    values = []
    cursor = members
    for _ in range(7):
        value, cursor = read_uleb(data, cursor)
        values.append(value)
    static, instance, direct, virtual, method, flags, code = values
    permitted_flags = (0x10004, 0x11004) if record_tag else (0x10000, 0x10001, 0x10002, 0x10004)
    if ((static, instance, direct, virtual) != (0, 0, 1, 0)
            or flags not in permitted_flags
            or code < 112 or code % 4 or code + 24 > len(data)
            or not method_is(method, owner)
            or not type_is(superclass, b"Ljava/lang/Object;")):
        raise ValueError("unexpected generated resource constructor")
    registers, inputs, outgoing, tries, _, size = struct.unpack_from("<4HII", data, code)
    invoke, target, args, ret = struct.unpack_from("<4H", data, code + 16)
    # invoke-direct {v0}, Object.<init>(); return-void. No other code or handlers.
    if ((registers, inputs, outgoing, tries, size) != (1, 1, 1, 0, 4)
            or (invoke, args, ret) != (0x1070, 0, 0x000e)
            or not method_is(target, superclass)):
        raise ValueError("unexpected generated resource constructor code")


def empty_generated_classes(data, classes):
    """Recognize inert D8 constructor markers and the exact inert AGP R class.

    A DEX class_def has eight uint32 fields. Inspect flags and offsets by the
    same definition index dexdump uses, not by trusting the name suffix alone.
    """
    candidates = [(i, name) for i, name in enumerate(classes)
                  if name == RESOURCE_CLASS or (name.startswith(CLASS_PREFIX) and name.endswith("-IA;"))]
    if not candidates:
        return frozenset(), False
    if (len(data) < 112 or not re.fullmatch(rb"dex\n0[3-4][0-9]\x00", data[:8])
            or struct.unpack_from("<I", data, 40)[0] != 0x12345678):
        raise ValueError("invalid DEX header for generated classes")
    count, offset = struct.unpack_from("<II", data, 96)
    if count != len(classes) or offset < 112 or offset + count * 32 > len(data):
        raise ValueError("invalid DEX class table for generated classes")
    verified = set()
    resource_verified = False
    for i, name in candidates:
        owner, flags, superclass, interfaces, _, _, members, static_values = struct.unpack_from(
            "<8I", data, offset + i * 32)
        if name == RESOURCE_CLASS:
            if interfaces or static_values:
                reject_descriptor("nonempty generated resource class", name)
            if members:
                verify_resource_constructor(data, members, owner, superclass)
            resource_verified = True
        else:
            if not flags & 0x1000 or interfaces or members or static_values:
                reject_descriptor("nonempty or nonsynthetic constructor marker", name)
            verified.add(name)
    return frozenset(verified), resource_verified


def check_record_tag(data, inventory):
    if RECORD_TAG not in inventory:
        return False
    if (len(data) < 112 or not re.fullmatch(rb"dex\n0[3-4][0-9]\x00", data[:8])
            or struct.unpack_from("<I", data, 40)[0] != 0x12345678):
        raise ValueError("invalid DEX header for record tag")
    count, offset = struct.unpack_from("<II", data, 96)
    if count != len(inventory) or offset < 112 or offset + count * 32 > len(data):
        raise ValueError("invalid DEX class table for record tag")
    owner, flags, superclass, interfaces, _, _, members, static_values = struct.unpack_from(
        "<8I", data, offset + inventory.index(RECORD_TAG) * 32)
    if not flags & 0x400 or interfaces or not members or static_values:
        raise ValueError("unexpected D8 record tag structure")
    verify_resource_constructor(data, members, owner, superclass, record_tag=True)
    return True


def read_dex_classes(archive, tmp, dexdump, name):
    dex = Path(tmp) / name
    dex.write_bytes(archive.read(name))
    inventory = subprocess.check_output([dexdump, str(dex)], text=True, timeout=30)
    classes = CLASS_LINE.findall(inventory)
    headers = CLASS_HEADER.findall(inventory)
    if not classes or headers != [str(i) for i in range(len(classes))]:
        raise ValueError(f"incomplete class inventory in {name}")
    if len(classes) > 2048:
        raise ValueError("too many packaged classes")
    if len(classes) != len(set(classes)):
        raise ValueError("repeated class definitions")
    return classes


def verify(apk, apkanalyzer, dexdump):
    if not 0 < apk.stat().st_size < MAX_SIZE:
        raise ValueError("unexpected APK size")
    with ZipFile(apk) as archive, TemporaryDirectory() as tmp:
        check_archive(archive)
        manifest = subprocess.check_output([apkanalyzer, "manifest", "print", str(apk)], timeout=30)
        check_manifest(ET.fromstring(manifest))
        primary_inventory = read_dex_classes(archive, tmp, dexdump, "classes.dex")
        markers, inert_resource_class = empty_generated_classes(archive.read("classes.dex"), primary_inventory)
        primary = set(primary_inventory)
        check_classes(primary, set(FIXTURE_CLASSES) | set(CORE_CLASSES), empty_markers=markers,
                      inert_resource_class=inert_resource_class)
        classes_by_dex = {"classes.dex": sorted(primary)}
        classes = primary
        record_tag = False
        if SECONDARY_DEX in archive.namelist():
            # AGP's L8 desugaring emits this exact secondary member.
            inventory = read_dex_classes(archive, tmp, dexdump, SECONDARY_DEX)
            record_tag = check_record_tag(archive.read(SECONDARY_DEX), inventory)
            secondary = set(inventory)
            outside_backports = {d for d in secondary if not BACKPORT.fullmatch(d)}
            if record_tag:
                outside_backports.remove(RECORD_TAG)
            if outside_backports:
                unexpected = min(outside_backports)
                reject_descriptor("secondary DEX contains a non-backport class", unexpected)
            if primary & secondary:
                raise ValueError("repeated class definitions across DEX files")
            classes_by_dex[SECONDARY_DEX] = sorted(secondary)
            classes = primary | secondary
            if len(classes) > 2048:
                raise ValueError("too many packaged classes")
        # v2/v3 signing adds a block outside the ZIP entries. Compare contents
        # independently of ZIP metadata and the whole-APK digest.
        payload_digests = {}
        for name in sorted(archive.namelist()):
            with archive.open(name) as entry:
                payload_digests[name] = hashlib.file_digest(entry, "sha256").hexdigest()
    with apk.open("rb") as src:
        digest = hashlib.file_digest(src, "sha256").hexdigest()
    return {
        "package": PACKAGE, "version_name": VERSION_NAME, "min_sdk": 28, "target_sdk": 36,
        "sha256": digest, "payload_sha256": payload_digests,
        "classes": sorted(classes), "classes_by_dex": classes_by_dex,
        "synthetic_constructor_markers": sorted(markers),
        "verified_generated_resource_class": inert_resource_class,
        "verified_desugaring_record_tag": record_tag, "native_libraries": False,
        "signer_verified": False, "device_tested": False,
    }


def unique_evidence_fields(pairs):
    fields = {}
    for key, value in pairs:
        if key in fields:
            raise ValueError("duplicate CI evidence field")
        fields[key] = value
    return fields


def reject_evidence_constant(_):
    raise ValueError("invalid CI evidence JSON constant")


def match_ci_payload(evidence_zip, archive_sha256, commit, candidate_payload):
    """Compare to separately pinned Actions evidence, not to candidate metadata."""
    if not re.fullmatch(r"[a-f0-9]{64}", archive_sha256) or not re.fullmatch(r"[a-f0-9]{40}", commit):
        raise ValueError("invalid CI digest or revision pin")
    limit = 2 * 1024 * 1024
    flags = os.O_RDONLY | getattr(os, "O_NONBLOCK", 0) | getattr(os, "O_BINARY", 0)
    with os.fdopen(os.open(evidence_zip, flags), "rb") as stream:
        if not stat.S_ISREG(os.fstat(stream.fileno()).st_mode):
            raise ValueError("CI evidence must be a regular file")
        data = stream.read(limit + 1)
    if len(data) > limit or hashlib.sha256(data).hexdigest() != archive_sha256:
        raise ValueError("CI evidence archive digest mismatch")
    with ZipFile(io.BytesIO(data)) as archive:
        entries = archive.infolist()
        if (len(entries) != 2 or {x.filename for x in entries} != {"commit.txt", "package.json"}
                or sum(x.file_size for x in entries) > limit):
            raise ValueError("unexpected evidence entries")
        if archive.read("commit.txt") != (commit + "\n").encode("ascii"):
            raise ValueError("CI evidence revision mismatch")
        report = json.loads(
            archive.read("package.json"),
            object_pairs_hook=unique_evidence_fields,
            parse_constant=reject_evidence_constant,
        )
    if (not isinstance(report, dict) or report.get("package") != PACKAGE
            or report.get("version_name") != VERSION_NAME or report.get("signer_verified") is not False
            or report.get("device_tested") is not False or report.get("payload_sha256") != candidate_payload):
        raise ValueError("candidate payload does not match CI evidence")


def verify_signer(apk, apksigner, trusted_pin, device_api):
    """Check a nonrotating test certificate at one specific Android API."""
    if not re.fullmatch(r"[a-f0-9]{64}", trusted_pin) or not 28 <= device_api <= 2147483647:
        raise ValueError("invalid independent signer pin or device API")
    api = str(device_api)
    output = subprocess.check_output([
        apksigner, "verify", "-Werr", "--verbose", "--print-certs",
        "--min-sdk-version", api, "--max-sdk-version", api, str(apk),
    ], text=True, timeout=30)
    counts = re.findall(r"^Number of signers: (.+)$", output, re.M)
    certificates = re.findall(r"^(Signer .*?) certificate SHA-256 digest: (.+)$", output, re.M)
    schemes = re.findall(r"^Verified using (v2|v3|v3\.1) scheme \([^\n]+\): (true|false)$", output, re.M)
    if (output.splitlines().count("Verifies") != 1 or counts != ["1"]
            or certificates != [("Signer #1", trusted_pin)]
            or len({name for name, _ in schemes}) != len(schemes)
            or ("v3.1", "true") in schemes
            or not any((scheme, "true") in schemes for scheme in ("v2", "v3"))):
        raise ValueError("candidate does not have one pinned nonrotating v2/v3 signer")
    return trusted_pin


def verify_candidate(apk, apkanalyzer, dexdump, pins, signing):
    result = verify(apk, apkanalyzer, dexdump)
    if pins[0] is not None:
        match_ci_payload(*pins, result["payload_sha256"])
        result.update(ci_payload_match=True, ci_commit=pins[2], ci_archive_sha256=pins[1])
    if signing[0] is not None:
        apksigner, trusted_pin, api = signing
        cert = verify_signer(apk, apksigner, trusted_pin, api)
        result.update(signer_verified=True, signer_sha256=cert, signature_device_api=api)
    return result


def snapshot_candidate(source, snapshot):
    # All external tools and hashes must see the same private snapshot.
    flags = os.O_RDONLY | getattr(os, "O_NONBLOCK", 0) | getattr(os, "O_BINARY", 0)
    with os.fdopen(os.open(source, flags), "rb") as stream:
        if not stat.S_ISREG(os.fstat(stream.fileno()).st_mode):
            raise ValueError("candidate must be a regular file")
        contents = stream.read(MAX_SIZE)
    if not 0 < len(contents) < MAX_SIZE:
        raise ValueError("unexpected APK size")
    snapshot.write_bytes(contents)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--apkanalyzer", required=True)
    parser.add_argument("--dexdump", required=True)
    parser.add_argument("--ci-evidence", type=Path, help="Evidence ZIP from the exact green fixture run")
    parser.add_argument("--ci-archive-sha256", help="Independently verified evidence ZIP SHA-256 (hex)")
    parser.add_argument("--ci-commit", help="Independently verified run head (40 hex characters)")
    parser.add_argument("--apksigner", help="Trusted Android SDK apksigner")
    parser.add_argument("--trusted-signer-sha256", help="Independent test certificate SHA-256 (lowercase hex)")
    parser.add_argument("--device-api", type=int, help="Exact Android API of the authorized test device")
    args = parser.parse_args()
    pins = (args.ci_evidence, args.ci_archive_sha256, args.ci_commit)
    if any(value is not None for value in pins) and any(value is None for value in pins):
        parser.error("all three CI evidence options are required together")
    signing = (args.apksigner, args.trusted_signer_sha256, args.device_api)
    signed_mode = any(value is not None for value in signing)
    if signed_mode and any(value is None for value in (*pins, *signing)):
        parser.error("signed verification requires all CI and signer options")
    try:
        if signed_mode:
            with TemporaryDirectory() as tmp:
                snapshot = Path(tmp) / "fixture.apk"
                snapshot_candidate(args.apk, snapshot)
                result = verify_candidate(snapshot, args.apkanalyzer, args.dexdump, pins, signing)
        else:
            result = verify_candidate(args.apk.resolve(), args.apkanalyzer, args.dexdump, pins, signing)
    except (ValueError, OSError, BadZipFile, RuntimeError, RecursionError, subprocess.SubprocessError) as exc:
        parser.exit(1, f"Fixture verification refused: {exc}\n")
    print(json.dumps(result, indent=2))


if __name__ == "__main__":
    main()
