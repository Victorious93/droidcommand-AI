#!/usr/bin/env python3
"""Copy only reviewed Fleet no-send inputs into a new directory outside the checkout."""
import argparse
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

from check_source_manifest import validate

FIXTURE = Path("fleet-draft-fixture/src/main")
CORE = Path("core-communications/src/main")
PACKAGE = Path("java/ai/droidcommand/communications")
MANIFEST = Path("AndroidManifest.xml")
PROJECT_TEMPLATES = Path("fleet-draft-fixture/android-project")

# Do not widen these lists with a wildcard. Host tests and the production app
# do not belong in the staged Android input.
FIXTURE_CLASSES = (
    "DraftOnlyAndroidBotsEnrollment",
    "DraftOnlyAndroidBotsPairing",
    "DraftOnlyAndroidBotsPairingFile",
    "DraftOnlyAndroidCaller",
    "DraftOnlyAndroidGrantFile",
    "DraftOnlyAndroidSmsEntry",
    "DraftOnlyAndroidSmsPairing",
    "DraftOnlyArchiveSelection",
    "DraftOnlyBotsFixtureService",
    "DraftOnlyBotsMessenger",
    "DraftOnlyBotsPairingActivity",
    "DraftOnlyBotsReplay",
    "DraftOnlyBotsReply",
    "DraftOnlyBotsRequest",
    "DraftOnlyFixtureLauncherActivity",
    "DraftOnlyInstalledSmsPeer",
    "DraftOnlySmsAndroidExchange",
    "DraftOnlySmsArchivePreview",
    "DraftOnlySmsBindGate",
    "DraftOnlySmsMessengerFrames",
    "DraftOnlySmsReceipt",
    "DraftOnlySmsReply",
    "DraftOnlySmsRequest",
    "DraftOnlySmsRoundTrip",
)
CORE_CLASSES = (
    "ArchiveDraftReceipt",
    "OwnerGrantScope",
    "DraftOnlyArchiveRoute",
    "DraftOnlyArchiveDispatch",
    "DraftOnlyOwnerConsent",
    "DraftOnlyPairedCaller",
    "DraftOnlyReviewTarget",
    "DraftOnlyVictorSmsPeer",
)


def java_paths(classes):
    return {PACKAGE / (name + ".java") for name in classes}


def regular_file(repo, relative):
    current = repo
    for part in relative.parts:
        current /= part
        if current.is_symlink():
            raise ValueError(f"source symlink refused: {relative}")
    if not current.is_file():
        raise ValueError(f"required file missing: {relative}")
    return current


def stage(repo, output, *, android_project=False):
    repo = repo.resolve(strict=True)
    if output.is_symlink():
        raise ValueError("staging directory must not be a symlink")
    output = output.parent.resolve(strict=True) / output.name
    if output == repo or repo in output.parents:
        raise ValueError("staging directory must be outside the checkout")
    if output.exists():
        raise ValueError("staging directory must not already exist")

    fixture_files = java_paths(FIXTURE_CLASSES) | {MANIFEST}
    core_files = java_paths(CORE_CLASSES)
    if fixture_files & core_files:
        raise ValueError("fixture and core input names overlap")
    inputs = {dest: regular_file(repo, FIXTURE / dest) for dest in fixture_files}
    inputs.update({dest: regular_file(repo, CORE / dest) for dest in core_files})
    # A checked manifest already establishes that the fixture root and its
    # ancestors are not symlinks. Reject all extra inputs here, even resources.
    for source in (repo / FIXTURE).rglob("*"):
        if source.is_symlink() or (not source.is_dir() and source.relative_to(repo / FIXTURE)
                                  not in fixture_files):
            raise ValueError("unreviewed file in the fixture source tree")
    validate(ET.parse(inputs[MANIFEST]).getroot())
    if android_project:
        inputs = {Path("src/main") / dest: source for dest, source in inputs.items()}
        for filename in ("build.gradle.kts", "settings.gradle.kts"):
            inputs[Path(filename)] = regular_file(repo, PROJECT_TEMPLATES / filename)

    output.mkdir()
    for dest, source in sorted(inputs.items()):
        target = output / dest
        target.parent.mkdir(parents=True, exist_ok=True)
        with target.open("xb") as stream:
            stream.write(source.read_bytes())


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("checkout", type=Path)
    parser.add_argument("destination", type=Path)
    parser.add_argument("--android-project", action="store_true",
                        help="stage a standalone unsigned Android build definition")
    args = parser.parse_args(argv)
    try:
        stage(args.checkout, args.destination, android_project=args.android_project)
    except (OSError, ValueError, ET.ParseError) as exc:
        print(f"Cannot stage the draft-only Android sources: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
