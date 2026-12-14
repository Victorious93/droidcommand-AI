package ai.droidcommand.skills.importing

import ai.droidcommand.skills.SkillDiscovery
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.isSymbolicLink
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SkillPackageImporterTest {
    private val importer = SkillPackageImporter()

    @Test
    fun `parses a markdown skill with frontmatter`() {
        val result = assertIs<SkillImportResult.Ready>(importer.preview(skillMarkdown("summarize").toByteArray(), "SKILL.md"))
        assertEquals("summarize", result.preview.manifest.name)
        assertEquals("Summarize text", result.preview.manifest.description)
        assertTrue(result.preview.manifest.instructions.contains("five bullets"))
        assertEquals(SkillImportSource.MARKDOWN, result.preview.source)
        assertFalse(result.preview.nameConflict)
        assertEquals(listOf("SKILL.md"), result.preview.files.map { it.relativePath })
    }

    @Test
    fun `missing frontmatter is a failure`() {
        val result = assertIs<SkillImportResult.Failure>(importer.preview("# just text\n".toByteArray(), "notes.md"))
        assertTrue(result.reason.contains("frontmatter"), result.reason)
    }

    @Test
    fun `garbled frontmatter is a failure`() {
        val doc = "---\nname: x\ndescription this is broken\n---\nBody.\n"
        val result = assertIs<SkillImportResult.Failure>(importer.preview(doc.toByteArray(), "SKILL.md"))
        assertTrue(result.reason.contains("malformed"), result.reason)
    }

    @Test
    fun `invalid utf-8 is refused`() {
        val bytes = byteArrayOf(0x2d, 0x2d, 0x2d, 0x0a, 0xff.toByte(), 0xfe.toByte())
        val result = assertIs<SkillImportResult.Failure>(importer.preview(bytes, "SKILL.md"))
        assertTrue(result.reason.contains("UTF-8"), result.reason)
    }

    @Test
    fun `name longer than the cap is refused`() {
        val name = "a".repeat(65)
        val result = assertIs<SkillImportResult.Failure>(
            importer.preview(skillMarkdown(name).toByteArray(), "SKILL.md"),
        )
        assertTrue(result.reason.contains("at most 64"), result.reason)
    }

    @Test
    fun `declared tools are warnings not grants`() {
        val doc = """
            ---
            name: withtools
            description: Uses tools
            tools: [run_shell, read_file]
            allowed-tools: [root]
            ---
            Body.
        """.trimIndent()
        val result = assertIs<SkillImportResult.Ready>(importer.preview(doc.toByteArray(), "SKILL.md"))
        assertEquals(listOf("run_shell", "read_file"), result.preview.manifest.declaredTools)
        assertTrue(result.preview.warnings.any { it.contains("information only") })
        assertTrue(result.preview.warnings.any { it.contains("allowed-tools") && it.contains("ignored") })
        assertTrue(result.preview.warnings.any { it.contains("never grant") })
    }

    @Test
    fun `toggle off hides import`() {
        assertFalse(SkillImportGate.importVisible(false))
        assertTrue(SkillImportGate.importVisible(true))
        val off = assertIs<SkillImportResult.Failure>(
            importer.preview(skillMarkdown("x").toByteArray(), "SKILL.md", importEnabled = false),
        )
        assertTrue(off.reason.contains("off"), off.reason)
    }

    @Test
    fun `zip with SKILL md and a text reference is accepted`() {
        val bytes = zipOf(
            "SKILL.md" to skillMarkdown("packaged"),
            "notes/refs.md" to "# notes\n",
        )
        val result = assertIs<SkillImportResult.Ready>(importer.preview(bytes, "packaged.zip"))
        assertEquals("packaged", result.preview.manifest.name)
        assertEquals(SkillImportSource.ZIP, result.preview.source)
        assertEquals(setOf("SKILL.md", "notes/refs.md"), result.preview.files.map { it.relativePath }.toSet())
        assertTrue(result.preview.files.none { it.flagged })
    }

    @Test
    fun `a zipped folder wrapping SKILL md is flattened`() {
        val bytes = zipOf(
            "greet/SKILL.md" to skillMarkdown("greet"),
            "greet/examples.md" to "hi\n",
        )
        val result = assertIs<SkillImportResult.Ready>(importer.preview(bytes, "greet.zip"))
        assertEquals(setOf("SKILL.md", "examples.md"), result.preview.files.map { it.relativePath }.toSet())
    }

    @Test
    fun `path traversal in a zip is refused`() {
        val bytes = zipOf("../outside/SKILL.md" to skillMarkdown("evil"))
        val result = assertIs<SkillImportResult.Failure>(importer.preview(bytes, "evil.zip"))
        assertTrue(result.reason.contains("path") || result.reason.contains("SKILL.md"), result.reason)
    }

    @Test
    fun `absolute zip paths are refused`() {
        val bytes = zipOf("/tmp/SKILL.md" to skillMarkdown("abs"))
        val result = assertIs<SkillImportResult.Failure>(importer.preview(bytes, "abs.zip"))
        assertTrue(result.reason.contains("path") || result.reason.contains("SKILL.md"), result.reason)
    }

    @Test
    fun `nested zip is refused`() {
        val inner = zipOf("SKILL.md" to skillMarkdown("inner"))
        val outer = zipBytes("SKILL.md" to skillMarkdown("outer").toByteArray(), "payload.zip" to inner)
        val result = assertIs<SkillImportResult.Failure>(importer.preview(outer, "nested.zip"))
        assertTrue(result.reason.contains("nested"), result.reason)
    }

    @Test
    fun `symlink entries are refused`() {
        val bytes = unixSymlinkZip("link", "/etc/passwd")
        val result = assertIs<SkillImportResult.Failure>(importer.preview(bytes, "link.zip"))
        assertTrue(result.reason.contains("symbolic link"), result.reason)
    }

    @Test
    fun `more than fifty files is refused`() {
        val files = mutableListOf("SKILL.md" to skillMarkdown("many"))
        repeat(50) { i -> files += "f$i.txt" to "x" }
        val result = assertIs<SkillImportResult.Failure>(importer.preview(zipOf(*files.toTypedArray()), "many.zip"))
        assertTrue(result.reason.contains("at most 50"), result.reason)
    }

    @Test
    fun `oversize uncompressed content is refused`() {
        val huge = "a".repeat(1_048_577)
        val result = assertIs<SkillImportResult.Failure>(
            importer.preview(zipOf("SKILL.md" to skillMarkdown("big"), "blob.txt" to huge), "big.zip"),
        )
        assertTrue(result.reason.contains("larger"), result.reason)
    }

    @Test
    fun `a script file is stored as inert text and flagged`() {
        val bytes = zipOf(
            "SKILL.md" to skillMarkdown("scripty"),
            "run.sh" to "#!/bin/sh\necho hi\n",
        )
        val result = assertIs<SkillImportResult.Ready>(importer.preview(bytes, "scripty.zip"))
        val script = result.preview.files.first { it.relativePath == "run.sh" }
        assertTrue(script.flagged)
        assertTrue(script.flagReason!!.contains("inert"))
        assertTrue(result.preview.warnings.any { it.contains("run.sh") })
    }

    @Test
    fun `binary extensions are refused`() {
        val bytes = zipBytes(
            "SKILL.md" to skillMarkdown("bin").toByteArray(),
            "lib.so" to byteArrayOf(0x7f, 0x45, 0x4c, 0x46, 0, 1, 2, 3),
        )
        val result = assertIs<SkillImportResult.Failure>(importer.preview(bytes, "bin.zip"))
        assertTrue(result.reason.contains("binary") || result.reason.contains("lib.so"), result.reason)
    }

    @Test
    fun `apk files are refused`() {
        val bytes = zipBytes(
            "SKILL.md" to skillMarkdown("app").toByteArray(),
            "helper.apk" to byteArrayOf(0x50, 0x4b, 0x03, 0x04, 1, 2, 3, 4),
        )
        val result = assertIs<SkillImportResult.Failure>(importer.preview(bytes, "app.zip"))
        assertTrue(result.reason.contains("apk") || result.reason.contains("nested") || result.reason.contains("binary"), result.reason)
    }

    @Test
    fun `duplicate names are reported and create refuses to overwrite`() {
        val root = Files.createTempDirectory("skill-import-dup")
        val existing = root.resolve("summarize")
        existing.createDirectories()
        existing.resolve("SKILL.md").writeText(skillMarkdown("summarize", "old body"))

        val ready = assertIs<SkillImportResult.Ready>(
            importer.preview(skillMarkdown("summarize", "new body").toByteArray(), "SKILL.md", existingNames = setOf("summarize")),
        )
        assertTrue(ready.preview.nameConflict)

        val create = assertIs<SkillCommitResult.Failure>(
            importer.commit(ready.preview, root, SkillCommitAction.Create),
        )
        assertTrue(create.reason.contains("already installed"), create.reason)
        assertEquals("old body", existing.resolve("SKILL.md").readText().let { bodyOf(it) })
    }

    @Test
    fun `replace overwrites after an explicit replace action`() {
        val root = Files.createTempDirectory("skill-import-replace")
        val existing = root.resolve("summarize")
        existing.createDirectories()
        existing.resolve("SKILL.md").writeText(skillMarkdown("summarize", "old body"))

        val ready = assertIs<SkillImportResult.Ready>(
            importer.preview(skillMarkdown("summarize", "new body").toByteArray(), "SKILL.md", existingNames = setOf("summarize")),
        )
        val written = assertIs<SkillCommitResult.Written>(
            importer.commit(ready.preview, root, SkillCommitAction.Replace),
        )
        assertEquals("summarize", written.folderName)
        assertEquals("new body", bodyOf(existing.resolve("SKILL.md").readText()))
    }

    @Test
    fun `rename writes a new folder and does not delete the original`() {
        val root = Files.createTempDirectory("skill-import-rename")
        val existing = root.resolve("summarize")
        existing.createDirectories()
        existing.resolve("SKILL.md").writeText(skillMarkdown("summarize", "old body"))

        val ready = assertIs<SkillImportResult.Ready>(
            importer.preview(skillMarkdown("summarize", "new body").toByteArray(), "SKILL.md", existingNames = setOf("summarize")),
        )
        val written = assertIs<SkillCommitResult.Written>(
            importer.commit(ready.preview, root, SkillCommitAction.Rename("summarize-2")),
        )
        assertEquals("summarize-2", written.folderName)
        assertEquals("summarize-2", written.manifest.name)
        assertTrue(existing.exists())
        val copied = root.resolve("summarize-2").resolve("SKILL.md").readText()
        assertTrue(copied.contains("name: summarize-2"))
        assertEquals("new body", bodyOf(copied))
    }

    @Test
    fun `commit then discovery finds the skill and it starts off disk as files only`() {
        val root = Files.createTempDirectory("skill-import-commit")
        val ready = assertIs<SkillImportResult.Ready>(
            importer.preview(
                zipOf("SKILL.md" to skillMarkdown("greet", "Hello."), "extra.txt" to "ref"),
                "greet.zip",
            ),
        )
        val written = assertIs<SkillCommitResult.Written>(
            importer.commit(ready.preview, root, SkillCommitAction.Create),
        )
        val report = SkillDiscovery().discover(root)
        assertEquals(listOf("greet"), report.discovered.map { it.manifest.name })
        assertEquals("Hello.", report.discovered.single().manifest.instructions)
        assertTrue(root.resolve("greet").resolve("extra.txt").exists())
        assertFalse(Files.walk(root).use { it.anyMatch { p -> p.isSymbolicLink() } })
        assertEquals("greet", written.folderName)
    }

    @Test
    fun `commit with import disabled is refused`() {
        val root = Files.createTempDirectory("skill-import-off")
        val ready = assertIs<SkillImportResult.Ready>(importer.preview(skillMarkdown("x").toByteArray(), "SKILL.md"))
        val result = assertIs<SkillCommitResult.Failure>(
            importer.commit(ready.preview, root, SkillCommitAction.Create, importEnabled = false),
        )
        assertTrue(result.reason.contains("off"), result.reason)
        assertTrue(root.listDirectoryEntries().none { it.fileName.toString() == "x" })
    }

    @Test
    fun `deleteSkillFolder removes only the named slug under the root`() {
        val root = Files.createTempDirectory("skill-import-del")
        val ready = assertIs<SkillImportResult.Ready>(importer.preview(skillMarkdown("gone").toByteArray(), "SKILL.md"))
        importer.commit(ready.preview, root, SkillCommitAction.Create)
        assertTrue(root.resolve("gone").exists())
        assertTrue(importer.deleteSkillFolder(root, "gone"))
        assertFalse(root.resolve("gone").exists())
        assertFalse(importer.deleteSkillFolder(root, "../gone"))
        assertFalse(importer.deleteSkillFolder(root, "gone/../gone"))
    }

    @Test
    fun `export of a single SKILL md is markdown and extra files become a zip`() {
        val root = Files.createTempDirectory("skill-import-export")
        val onlyMd = assertIs<SkillImportResult.Ready>(importer.preview(skillMarkdown("solo").toByteArray(), "SKILL.md"))
        importer.commit(onlyMd.preview, root, SkillCommitAction.Create)
        val md = assertIs<SkillExportResult.Markdown>(importer.export(root.resolve("solo")))
        assertEquals("solo.md", md.fileName)
        assertTrue(String(md.utf8).contains("name: solo"))

        val withRef = assertIs<SkillImportResult.Ready>(
            importer.preview(zipOf("SKILL.md" to skillMarkdown("bundle"), "a.txt" to "A"), "b.zip"),
        )
        importer.commit(withRef.preview, root, SkillCommitAction.Create)
        val zip = assertIs<SkillExportResult.Zip>(importer.export(root.resolve("bundle")))
        assertEquals("bundle.zip", zip.fileName)
        val roundTrip = assertIs<SkillImportResult.Ready>(importer.preview(zip.bytes, zip.fileName))
        assertEquals(setOf("SKILL.md", "a.txt"), roundTrip.preview.files.map { it.relativePath }.toSet())
    }

    @Test
    fun `normalizeZipPath rejects traversal and absolute names`() {
        assertEquals(null, ZipGuard.normalizeZipPath("../etc/passwd"))
        assertEquals(null, ZipGuard.normalizeZipPath("/etc/passwd"))
        assertEquals(null, ZipGuard.normalizeZipPath("C:/Windows/notepad.exe"))
        assertEquals(null, ZipGuard.normalizeZipPath("ok/../../secret"))
        assertEquals("ok/refs.md", ZipGuard.normalizeZipPath("ok/refs.md"))
        assertEquals("ok_refs.md", ZipGuard.normalizeZipPath("ok refs.md"))
    }

    private fun skillMarkdown(name: String, body: String = "Read the document and produce at most five bullets."): String =
        """
        ---
        name: $name
        description: Summarize text
        ---
        $body
        """.trimIndent()

    private fun bodyOf(markdown: String): String {
        val lines = markdown.replace("\r\n", "\n").split("\n")
        var fences = 0
        val body = StringBuilder()
        for (line in lines) {
            if (line.trim() == "---") {
                fences++
                continue
            }
            if (fences >= 2) {
                if (body.isNotEmpty()) body.append('\n')
                body.append(line)
            }
        }
        return body.toString().trim()
    }

    private fun zipOf(vararg files: Pair<String, String>): ByteArray =
        zipBytes(*files.map { it.first to it.second.toByteArray() }.toTypedArray())

    private fun zipBytes(vararg files: Pair<String, ByteArray>): ByteArray {
        val raw = ByteArrayOutputStream()
        ZipOutputStream(raw).use { zip ->
            for ((name, content) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content)
                zip.closeEntry()
            }
        }
        return raw.toByteArray()
    }

    /**
     * A one-entry stored zip whose central-directory Unix mode is S_IFLNK.
     * ZipOutputStream cannot set that bit, so the bytes are written by hand.
     */
    private fun unixSymlinkZip(entryName: String, target: String): ByteArray {
        val name = entryName.toByteArray()
        val data = target.toByteArray()
        val crc = CRC32().also { it.update(data) }.value.toInt()
        val local = ByteBuffer.allocate(30 + name.size + data.size).order(ByteOrder.LITTLE_ENDIAN)
        local.putInt(0x04034b50)
        local.putShort(20)
        local.putShort(0)
        local.putShort(0)
        local.putShort(0)
        local.putShort(0)
        local.putInt(crc)
        local.putInt(data.size)
        local.putInt(data.size)
        local.putShort(name.size.toShort())
        local.putShort(0)
        local.put(name)
        local.put(data)
        val localBytes = local.array()

        val central = ByteBuffer.allocate(46 + name.size).order(ByteOrder.LITTLE_ENDIAN)
        central.putInt(0x02014b50)
        central.putShort(0x0314) // Unix, v2.0
        central.putShort(20)
        central.putShort(0)
        central.putShort(0)
        central.putShort(0)
        central.putShort(0)
        central.putInt(crc)
        central.putInt(data.size)
        central.putInt(data.size)
        central.putShort(name.size.toShort())
        central.putShort(0)
        central.putShort(0)
        central.putShort(0)
        central.putShort(0)
        central.putInt(0xA000 shl 16) // S_IFLNK
        central.putInt(0)
        central.put(name)
        val centralBytes = central.array()

        val eocd = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN)
        eocd.putInt(0x06054b50)
        eocd.putShort(0)
        eocd.putShort(0)
        eocd.putShort(1)
        eocd.putShort(1)
        eocd.putInt(centralBytes.size)
        eocd.putInt(localBytes.size)
        eocd.putShort(0)

        return localBytes + centralBytes + eocd.array()
    }
}
