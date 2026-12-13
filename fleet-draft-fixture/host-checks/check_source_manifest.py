#!/usr/bin/env python3
"""Check the *source* manifest of the Fleet no-send fixture, not a packaged APK."""
import pathlib
import unittest
import xml.etree.ElementTree as ET

ANDROID = "{http://schemas.android.com/apk/res/android}"
PREFIX = "ai.droidcommand.communications."
MANIFEST = pathlib.Path(__file__).resolve().parents[1] / "src/main/AndroidManifest.xml"


def android(**fields):
    return {ANDROID + key: value for key, value in fields.items()}


def component(node, tag, attributes, child_tags=()):
    if (node is None or node.tag != tag or node.attrib != attributes
            or sorted(child.tag for child in node) != sorted(child_tags)
            or (node.text or "").strip() or (node.tail or "").strip()):
        raise ValueError(f"unexpected manifest structure at {tag}")


def validate(root):
    component(root, "manifest", {}, ("queries", "application"))
    queries = root.find("queries")
    component(queries, "queries", {}, ("package", "package"))
    names = sorted(child.attrib.get(ANDROID + "name", "") for child in queries)
    if names != ["com.victorious.bots", "com.victorious.sms"]:
        raise ValueError("unexpected package queries")
    for child in queries:
        component(child, "package", android(name=child.attrib[ANDROID + "name"]))
    app = root.find("application")
    component(app, "application", android(allowBackup="false", label="Fleet no-send fixture",
              usesCleartextTraffic="false"), ("activity", "activity", "service"))
    component(app.find("activity"), "activity", android(
        name=PREFIX + "DraftOnlyBotsPairingActivity", exported="false"))
    launcher = app.find(f"activity[@{ANDROID}name='{PREFIX}DraftOnlyFixtureLauncherActivity']")
    component(launcher, "activity", android(name=PREFIX + "DraftOnlyFixtureLauncherActivity",
              exported="true"), ("intent-filter",))
    launch_filter = launcher.find("intent-filter")
    component(launch_filter, "intent-filter", {}, ("action", "category"))
    component(launch_filter.find("action"), "action", android(name="android.intent.action.MAIN"))
    component(launch_filter.find("category"), "category", android(name="android.intent.category.LAUNCHER"))
    service = app.find("service")
    component(service, "service", android(
        name=PREFIX + "DraftOnlyBotsFixtureService", exported="true"), ("intent-filter",))
    action_filter = service.find("intent-filter")
    component(action_filter, "intent-filter", {}, ("action",))
    component(action_filter.find("action"), "action",
              android(name="ai.droidcommand.action.COMPANION_COMMS"))


class SourceManifestChecks(unittest.TestCase):
    def test_exact_source_boundary(self):
        self.assertTrue(MANIFEST.is_file(), "isolated source manifest is missing")
        validate(ET.parse(MANIFEST).getroot())

    def test_refuses_new_permissions_or_entry_points(self):
        launcher = f"application/activity[@{ANDROID}name='{PREFIX}DraftOnlyFixtureLauncherActivity']"
        for parent, tag, name in (
            (".", "uses-permission", "android.permission.INTERNET"),
            (".", "uses-permission-sdk-23", "android.permission.SEND_SMS"),
            (".", "instrumentation", "unexpected.runner"),
            ("application", "receiver", "unexpected.receiver"),
            ("application", "provider", "unexpected.provider"),
            ("application/service/intent-filter", "action", "unexpected.action"),
            ("application", "activity-alias", "unexpected.launcher"),
            (launcher + "/intent-filter", "category", "android.intent.category.BROWSABLE"),
        ):
            with self.subTest(tag=tag):
                root = ET.parse(MANIFEST).getroot()
                ET.SubElement(root.find(parent), tag, android(name=name))
                with self.assertRaises(ValueError):
                    validate(root)

    def test_refuses_changed_trust_boundary_attributes(self):
        for path, field, value in (
            ("application/activity", "exported", "true"),
            ("application/service", "name", PREFIX + "ProductionBroker"),
            ("application/service", "permission", "unexpected.permission"),
            ("application", "allowBackup", "true"),
            ("application", "debuggable", "true"),
            ("queries/package", "name", "unexpected.package"),
        ):
            with self.subTest(path=path, field=field):
                root = ET.parse(MANIFEST).getroot()
                root.find(path).set(ANDROID + field, value)
                with self.assertRaises(ValueError):
                    validate(root)


if __name__ == "__main__":
    unittest.main()
