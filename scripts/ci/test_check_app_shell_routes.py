#!/usr/bin/env python3
"""Proves the shell-route guard rejects each bypass and passes the real tree. Run: python3 -I scripts/ci/test_check_app_shell_routes.py"""
import importlib.util
import pathlib
import tempfile
import unittest

HERE = pathlib.Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("guard", HERE / "check_app_shell_routes.py")
guard = importlib.util.module_from_spec(spec)
spec.loader.exec_module(guard)

BAD = {
    "process_builder_executor": "val e = ProcessBuilderShellExecutor(policy)",
    "local_target": "val t = LocalProcessExecutionTarget()",
    "shellbacked_msf": "MetasploitTool(ShellBackedMetasploitExecutor(x))",
    "adb_root": "val r = AdbRootExecutor(adb)",
    "shizuku_all": "ShizukuTool.all(shell).forEach { register(it) }",
    "shizuku_exec": "ShizukuTool(shell, ShizukuToolKind.EXEC)",
    "root_tool_real": "register(RootTool(MagiskRoot()))",
    "process_builder": 'ProcessBuilder("sh", "-c", cmd).start()',
    "runtime_exec": 'Runtime.getRuntime().exec("sh")',
    "allowlist_without_termux": "AllowlistShellExecutor { setOf(\"ls\") }",
    "in_process_su_check": "register(DetectRootClientTool(SuClientDetector()))",
    "default_root_check": "register(DetectRootClientTool())",
}


class GuardTest(unittest.TestCase):
    def tree(self, body, name="kotlin/x/Wiring.kt"):
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        f = pathlib.Path(d.name) / "app" / "src" / "main" / name
        f.parent.mkdir(parents=True)
        f.write_text("package x\n" + body + "\n")
        return pathlib.Path(d.name)

    def test_each_bypass_is_rejected(self):
        for label, line in BAD.items():
            with self.subTest(label):
                self.assertTrue(guard.scan(self.tree(line)), label)
                self.assertEqual(guard.main(["x", str(self.tree(line))]), 1)

    def test_comments_and_the_null_root_tool_pass(self):
        root = self.tree("// ProcessBuilderShellExecutor in a comment\n * ShizukuTool.all(shell)\nregister(RootTool(NullRootExecutor()))\n"
                         "register(AutomationShellTool(AllowlistShellExecutor(termux) { advanced.shellAllowlist() }))\n"
                         "register(DetectRootClientTool(VictorSuiteSuClientCheck { BrokerOneShot(broker) }))")
        self.assertEqual(guard.scan(root), [])

    def test_a_bypass_after_a_slash_slash_inside_a_string_is_still_caught(self):
        for line in ('val u = "https://example.com"; ProcessBuilder("sh").start()',
                     "val u = \"a//b\" + ProcessBuilder(\"sh\").start()",
                     "val c = '\"'; val u = \"x//y\"; ProcessBuilder(\"sh\")"):
            with self.subTest(line):
                self.assertTrue(guard.scan(self.tree(line)), line)

    def test_a_real_trailing_comment_is_still_ignored(self):
        for line in ('val ok = 1 // ProcessBuilder("sh")',
                     'val u = "https://example.com" // ProcessBuilder("sh")',
                     'val q = "say \\"hi\\"" // Runtime.getRuntime().exec("sh")'):
            with self.subTest(line):
                self.assertEqual(guard.scan(self.tree(line)), [], line)

    def test_code_after_a_closed_block_comment_at_line_start_is_still_caught(self):
        for line in ('/* why */ ProcessBuilder("sh").start()',
                     '  /* a */ /* b */ Runtime.getRuntime().exec("sh")',
                     '/** doc */ val e = ProcessBuilderShellExecutor(policy)'):
            with self.subTest(line):
                self.assertTrue(guard.scan(self.tree(line)), line)

    def test_block_comment_lines_with_no_code_after_them_still_pass(self):
        body = ('/* ProcessBuilder("sh") */\n/** Runtime.getRuntime().exec("sh") */   \n'
                '/*\n * ProcessBuilder("sh")\n */\n/* a */ // ProcessBuilder("sh")\nval ok = 1')
        self.assertEqual(guard.scan(self.tree(body)), [])

    def test_code_after_the_end_of_a_multiline_block_comment_is_still_caught(self):
        for body in ('/* why\n */ ProcessBuilder("sh").start()',
                     '/**\n * note\n */ Runtime.getRuntime().exec("sh")',
                     '/*\n * a\n */ /* b */ val e = ProcessBuilderShellExecutor(policy)',
                     '/*\n*/ProcessBuilder("sh")'):
            with self.subTest(body):
                self.assertTrue(guard.scan(self.tree(body)), body)

    def test_the_closing_line_of_a_multiline_block_comment_with_no_code_still_passes(self):
        body = ('/*\n * ProcessBuilder("sh")\n */\n/**\n * Runtime.getRuntime().exec("sh")\n */   \n'
                '/*\n */ // ProcessBuilder("sh")\nval ok = 1')
        self.assertEqual(guard.scan(self.tree(body)), [])

    def test_allowlisted_file_only_allows_its_own_pattern(self):
        rel = "kotlin/ai/droidcommand/app/shizuku/ToolboxRuntime.kt"
        self.assertEqual(guard.scan(self.tree("ProcessBuilder(argv).start()", rel)), [])
        self.assertTrue(guard.scan(self.tree("ProcessBuilderShellExecutor(p)", rel)))

    def test_the_real_app_tree_passes(self):
        root = HERE.parent.parent
        self.assertEqual(guard.scan(root), [])


if __name__ == "__main__":
    unittest.main()
