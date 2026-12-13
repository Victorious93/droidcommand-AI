import pathlib
import shutil
import subprocess
import sys
import tempfile
import unittest

SRC = pathlib.Path("fleet-draft-fixture/src/main")
JAVA = pathlib.Path("java/ai/droidcommand/communications")
CORE = pathlib.Path("core-communications/src/main") / JAVA
REPO = pathlib.Path(__file__).resolve().parents[2]


class FixtureSourceStageChecks(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        directory = pathlib.Path(work.name)
        self.checkout = directory / "checkout"
        self.destination = directory / "stage"
        shutil.copytree(REPO / SRC, self.checkout / SRC)
        (self.checkout / CORE).mkdir(parents=True)
        # Include unrelated files deliberately. None are authorized staging inputs.
        for source in (REPO / CORE).glob("*.java"):
            shutil.copyfile(source, self.checkout / CORE / source.name)
        (self.checkout / CORE / "ProductionService.java").write_text("unrelated")
        doubles = self.checkout / "fleet-draft-fixture/host-checks/installed-peer/android"
        doubles.mkdir(parents=True)
        (doubles / "Context.java").write_text("host double")

    def run_stage(self, *options):
        return subprocess.run([sys.executable, str(pathlib.Path(__file__).with_name("stage_fixture_sources.py")),
                               str(self.checkout), str(self.destination), *options],
                              capture_output=True, check=False).returncode

    def test_only_fixture_manifest_and_reviewed_java_are_staged(self):
        self.assertEqual(self.run_stage(), 0)
        self.assertEqual({p.name for p in self.destination.iterdir()}, {"AndroidManifest.xml", "java"})
        self.assertEqual((self.destination / "AndroidManifest.xml").read_bytes(),
                         (self.checkout / SRC / "AndroidManifest.xml").read_bytes())
        expected_core = {"ArchiveDraftReceipt", "OwnerGrantScope", "DraftOnlyArchiveRoute",
                         "DraftOnlyArchiveDispatch", "DraftOnlyOwnerConsent", "DraftOnlyPairedCaller",
                         "DraftOnlyReviewTarget", "DraftOnlyVictorSmsPeer"}
        expected = {p.name for p in (self.checkout / SRC / JAVA).glob("*.java")}
        self.assertEqual({p.name for p in (self.destination / JAVA).iterdir()},
                         expected | {name + ".java" for name in expected_core})
        self.assertFalse((self.destination / "java/android").exists())
        for name in expected:
            self.assertEqual((self.destination / JAVA / name).read_bytes(),
                             (self.checkout / SRC / JAVA / name).read_bytes())

    def test_standalone_project_stages_only_its_templates_and_reviewed_sources(self):
        templates = pathlib.Path("fleet-draft-fixture/android-project")
        if (REPO / templates).is_dir():
            shutil.copytree(REPO / templates, self.checkout / templates)
        (self.checkout / "settings.gradle.kts").write_text("root project must not leak")
        (self.checkout / "local.properties").write_text("local settings must not leak")
        self.assertEqual(self.run_stage("--android-project"), 0)
        root_names = {p.name for p in self.destination.iterdir()}
        self.assertEqual(root_names, {"build.gradle.kts", "settings.gradle.kts", "src"})
        self.assertEqual((self.destination / "src/main/AndroidManifest.xml").read_bytes(),
                         (self.checkout / SRC / "AndroidManifest.xml").read_bytes())
        self.assertEqual(len(list((self.destination / "src/main" / JAVA).glob("*.java"))), 31)
        self.assertFalse((self.destination / "src/main" / JAVA / "DraftOnlyAndroidGrantFile.java").exists())
        self.assertFalse((self.destination / "src/test").exists())
        self.assertFalse((self.destination / "src/debug").exists())
        self.assertFalse((self.destination / "src/main/jniLibs").exists())
        build = (self.destination / "build.gradle.kts").read_text()
        self.assertIn('applicationId = "ai.droidcommand.app"', build)
        self.assertIn("minSdk = 28", build)
        self.assertIn('withBuildType("debug")', build)
        self.assertIn("it.enable = false", build)
        self.assertNotIn("signingConfig", build)
        self.assertNotIn("project(", build)

    def test_unexpected_fixture_resource_is_rejected(self):
        (self.checkout / SRC / "leftover.txt").write_text("unknown input")
        self.assertEqual(self.run_stage(), 1)
        self.assertFalse(self.destination.exists())

    def test_overpermissive_manifest_is_rejected_before_writing(self):
        manifest = self.checkout / SRC / "AndroidManifest.xml"
        manifest.write_text(manifest.read_text().replace('android:exported="false"', 'android:exported="true"'))
        self.assertEqual(self.run_stage(), 1)
        self.assertFalse(self.destination.exists())

    def test_missing_reviewed_core_input_is_rejected_before_writing(self):
        (self.checkout / CORE / "OwnerGrantScope.java").unlink()
        self.assertEqual(self.run_stage(), 1)
        self.assertFalse(self.destination.exists())

    def test_rejects_source_symlink_even_to_identical_bytes(self):
        source = self.checkout / SRC / JAVA / "DraftOnlyAndroidCaller.java"
        sibling = source.with_name("copy.txt")
        source.rename(sibling)
        indirect = source.parent.parent.parent.parent / "outside.txt"
        sibling.rename(indirect)
        source.symlink_to(indirect)
        self.assertEqual(self.run_stage(), 1)
        self.assertFalse(self.destination.exists())

    def test_refuses_a_preexisting_stage_instead_of_leaving_old_files(self):
        self.destination.mkdir()
        stale = self.destination / "ProductionService.java"
        stale.write_text("keep existing file untouched")
        self.assertEqual(self.run_stage(), 1)
        self.assertEqual(list(self.destination.iterdir()), [stale])


if __name__ == "__main__":
    unittest.main()
