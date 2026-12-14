package ai.droidcommand.skills.importing

import ai.droidcommand.skills.SkillManifest
import ai.droidcommand.skills.SkillManifestParser
import ai.droidcommand.skills.SkillParseResult
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.readBytes
import kotlin.io.path.relativeTo

/**
 * Parses and validates a local skill file (a `SKILL.md` or a zip of one plus
 * plain-text references) without executing anything. Call [preview] first, show
 * the result, then [commit] only after an explicit "Add skill" tap.
 *
 * Frontmatter `tools` / `allowed-tools` / `allowedTools` is copied into warnings
 * as information only. This class never talks to a network, never launches a
 * process, and never writes executable bits.
 */
class SkillPackageImporter(
    private val limits: SkillImportLimits = SkillImportLimits.DEFAULT,
    private val parser: SkillManifestParser = SkillManifestParser(),
) {
    fun preview(
        bytes: ByteArray,
        fileName: String,
        existingNames: Set<String> = emptySet(),
        importEnabled: Boolean = true,
    ): SkillImportResult {
        if (!SkillImportGate.importVisible(importEnabled)) {
            return SkillImportResult.Failure("skill file import is off")
        }
        if (bytes.isEmpty()) {
            return SkillImportResult.Failure("the file is empty")
        }
        if (bytes.size > limits.maxTotalBytes) {
            return SkillImportResult.Failure("this file is larger than ${limits.maxTotalBytes} bytes")
        }
        return if (ZipGuard.looksLikeZip(bytes, fileName)) {
            previewZip(bytes, existingNames)
        } else {
            previewMarkdown(bytes, existingNames)
        }
    }

    fun commit(
        preview: SkillImportPreview,
        skillsRoot: Path,
        action: SkillCommitAction,
        importEnabled: Boolean = true,
    ): SkillCommitResult {
        if (!SkillImportGate.importVisible(importEnabled)) {
            return SkillCommitResult.Failure("skill file import is off")
        }
        val root = skillsRoot.toAbsolutePath().normalize()
        Files.createDirectories(root)

        val (folderName, files) = when (action) {
            is SkillCommitAction.Create -> {
                if (preview.nameConflict || skillDir(root, preview.manifest.name).exists()) {
                    return SkillCommitResult.Failure(
                        "a skill named '${preview.manifest.name}' is already installed; choose Replace or Rename",
                    )
                }
                preview.manifest.name to preview.files
            }
            is SkillCommitAction.Replace -> preview.manifest.name to preview.files
            is SkillCommitAction.Rename -> {
                val newName = action.newName.trim()
                val nameError = validateName(newName) ?: validateRenameTarget(root, newName)
                if (nameError != null) return SkillCommitResult.Failure(nameError)
                newName to rewriteSkillName(preview.files, preview.manifest.name, newName)
            }
        }

        val dest = skillDir(root, folderName)
        if (!dest.startsWith(root) || dest == root) {
            return SkillCommitResult.Failure("refused to write outside the skills folder")
        }
        if (action !is SkillCommitAction.Replace && dest.exists()) {
            return SkillCommitResult.Failure("a skill named '$folderName' is already installed; choose Replace or Rename")
        }

        val tmp = Files.createTempDirectory("dca-skill-import")
        try {
            val tmpRoot = tmp.normalize()
            for (file in files) {
                val written = writeOne(tmpRoot, file) ?: run {
                    tmp.toFile().deleteRecursively()
                    return SkillCommitResult.Failure("refused to write '${file.relativePath}' outside the skill folder")
                }
                if (!written.startsWith(tmpRoot)) {
                    tmp.toFile().deleteRecursively()
                    return SkillCommitResult.Failure("refused to write '${file.relativePath}' outside the skill folder")
                }
            }
            if (action is SkillCommitAction.Replace && dest.exists()) {
                dest.toFile().deleteRecursively()
            }
            Files.createDirectories(dest.parent)
            copyTree(tmpRoot, dest)
        } catch (e: Exception) {
            dest.toFile().deleteRecursively()
            return SkillCommitResult.Failure(e.message ?: e.javaClass.simpleName)
        } finally {
            tmp.toFile().deleteRecursively()
        }

        val manifest = when (action) {
            is SkillCommitAction.Rename -> preview.manifest.copy(name = action.newName.trim())
            else -> preview.manifest
        }
        return SkillCommitResult.Written(folderName, manifest)
    }

    /**
     * Deletes one installed skill folder. The name must be a slug, and the
     * resolved path must stay under [skillsRoot].
     */
    fun deleteSkillFolder(skillsRoot: Path, name: String): Boolean {
        if (!SkillManifest.NAME_PATTERN.matches(name)) return false
        val root = skillsRoot.toAbsolutePath().normalize()
        val dest = skillDir(root, name)
        if (!dest.startsWith(root) || dest == root) return false
        if (!dest.exists()) return false
        return dest.toFile().deleteRecursively()
    }

    fun export(skillDir: Path): SkillExportResult {
        if (!skillDir.isDirectory()) {
            return SkillExportResult.Failure("skill folder does not exist")
        }
        val files = Files.walk(skillDir).use { stream ->
            stream.filter { it.isRegularFile() }.sorted().toList()
        }
        if (files.isEmpty()) {
            return SkillExportResult.Failure("skill folder is empty")
        }
        val relative = files.map { it.relativeTo(skillDir).toString().replace('\\', '/') }
        if (relative.any { it.contains("..") }) {
            return SkillExportResult.Failure("skill folder contains an unsafe path")
        }
        val folderName = skillDir.name
        if (files.size == 1 && files.single().name == SKILL_MD) {
            return SkillExportResult.Markdown("$folderName.md", files.single().readBytes())
        }
        val zipBytes = ByteArrayOutputStream().use { raw ->
            ZipOutputStream(raw).use { zip ->
                for (file in files) {
                    val name = file.relativeTo(skillDir).toString().replace('\\', '/')
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(file.readBytes())
                    zip.closeEntry()
                }
            }
            raw.toByteArray()
        }
        return SkillExportResult.Zip("$folderName.zip", zipBytes)
    }

    private fun previewMarkdown(bytes: ByteArray, existingNames: Set<String>): SkillImportResult {
        val text = decodeUtf8(bytes) ?: return SkillImportResult.Failure("the file is not valid UTF-8")
        return previewFromSkillMarkdown(text, listOf(SkillImportFile(SKILL_MD, text)), SkillImportSource.MARKDOWN, existingNames)
    }

    private fun previewZip(bytes: ByteArray, existingNames: Set<String>): SkillImportResult {
        val extracted = when (val result = ZipGuard.extract(bytes, limits)) {
            is SafeZipResult.Failure -> return SkillImportResult.Failure(result.reason)
            is SafeZipResult.Files -> result.files
        }
        val skillDocs = extracted.filter { it.relativePath.substringAfterLast('/').equals(SKILL_MD, ignoreCase = true) }
        if (skillDocs.isEmpty()) {
            return SkillImportResult.Failure("the zip does not contain a SKILL.md file")
        }
        if (skillDocs.size > 1) {
            return SkillImportResult.Failure("the zip contains more than one SKILL.md")
        }
        val skillEntry = skillDocs.single()
        if (skillEntry.relativePath.contains('/')) {
            return SkillImportResult.Failure("SKILL.md must sit at the top of the zip (or inside one folder)")
        }
        val files = mutableListOf<SkillImportFile>()
        for (entry in extracted) {
            val classified = classifyFile(entry.relativePath, entry.bytes)
                ?: return SkillImportResult.Failure(refuseMessage(entry.relativePath))
            files += classified
        }
        val skillText = files.first { it.relativePath == skillEntry.relativePath }.text
        val normalized = files.map { file ->
            if (file.relativePath.equals(SKILL_MD, ignoreCase = true) && file.relativePath != SKILL_MD) {
                file.copy(relativePath = SKILL_MD)
            } else {
                file
            }
        }
        return previewFromSkillMarkdown(skillText, normalized, SkillImportSource.ZIP, existingNames)
    }

    private fun previewFromSkillMarkdown(
        markdown: String,
        files: List<SkillImportFile>,
        source: SkillImportSource,
        existingNames: Set<String>,
    ): SkillImportResult {
        val parsed = parser.parse(markdown)
        val manifest = when (parsed) {
            is SkillParseResult.Failure -> return SkillImportResult.Failure(parsed.reason)
            is SkillParseResult.Success -> parsed.manifest
        }
        validateName(manifest.name)?.let { return SkillImportResult.Failure(it) }
        if (manifest.description.length > limits.maxDescriptionLength) {
            return SkillImportResult.Failure(
                "skill description must be at most ${limits.maxDescriptionLength} characters",
            )
        }
        val warnings = mutableListOf<String>()
        warnings += toolsWarnings(markdown, manifest)
        files.filter { it.flagged }.forEach { file ->
            warnings += "${file.relativePath}: ${file.flagReason ?: "stored as inert text; never executed"}"
        }
        warnings += "Imported skills never run scripts, never grant tools, and never skip approval. Turn the skill on yourself after adding it."
        return SkillImportResult.Ready(
            SkillImportPreview(
                manifest = manifest,
                source = source,
                files = files,
                warnings = warnings.distinct(),
                nameConflict = existingNames.contains(manifest.name),
            ),
        )
    }

    private fun classifyFile(relativePath: String, bytes: ByteArray): SkillImportFile? {
        val ext = relativePath.substringAfterLast('.', "").lowercase()
        if (ext in BINARY_EXTENSIONS || ext in ARCHIVE_EXTENSIONS) return null
        if (bytes.contains(0.toByte())) return null
        val text = decodeUtf8(bytes) ?: return null
        val script = ext in SCRIPT_EXTENSIONS || hasShebang(text)
        return if (script) {
            SkillImportFile(
                relativePath = relativePath,
                text = text,
                flagged = true,
                flagReason = "looks like a script; stored as inert text only and never run",
            )
        } else if (ext in TEXT_EXTENSIONS || relativePath.substringAfterLast('/') == SKILL_MD) {
            SkillImportFile(relativePath = relativePath, text = text)
        } else if (ext.isEmpty()) {
            SkillImportFile(
                relativePath = relativePath,
                text = text,
                flagged = true,
                flagReason = "no file extension; stored as inert text only",
            )
        } else {
            null
        }
    }

    private fun refuseMessage(path: String): String {
        val ext = path.substringAfterLast('.', "").lowercase()
        return when {
            ext in BINARY_EXTENSIONS -> "refused binary file '$path'"
            ext in ARCHIVE_EXTENSIONS -> "nested archives are not accepted ($path)"
            ext in SCRIPT_EXTENSIONS -> "refused '$path' because it is not valid UTF-8 text"
            else -> "refused '$path' (not a plain-text reference file)"
        }
    }

    private fun toolsWarnings(markdown: String, manifest: SkillManifest): List<String> {
        val warnings = mutableListOf<String>()
        if (manifest.declaredTools.isNotEmpty()) {
            warnings += "Frontmatter lists tools (${manifest.declaredTools.joinToString(", ")}). " +
                "That is information only — import does not grant those tools or skip approval."
        }
        val frontmatter = frontmatterBlock(markdown)
        val extra = listOf("allowed-tools", "allowedTools", "allowed_tools").filter { key ->
            frontmatter.lineSequence().any { line ->
                line.substringBefore(':').trim().equals(key, ignoreCase = true)
            }
        }
        if (extra.isNotEmpty()) {
            warnings += "Frontmatter '${extra.joinToString(", ")}' is ignored. Existing approval flows stay in force."
        }
        return warnings
    }

    private fun frontmatterBlock(markdown: String): String {
        val lines = markdown.replace("\r\n", "\n").replace("\r", "\n").split("\n")
        var i = 0
        while (i < lines.size && lines[i].isBlank()) i++
        if (i >= lines.size || lines[i].trim() != "---") return ""
        i++
        val body = StringBuilder()
        while (i < lines.size && lines[i].trim() != "---") {
            body.appendLine(lines[i])
            i++
        }
        return body.toString()
    }

    private fun validateName(name: String): String? {
        if (!SkillManifest.NAME_PATTERN.matches(name)) {
            return "skill name must be a slug (letters, digits, '-', '_', '.'; starting with a letter), was '$name'"
        }
        if (name.length > limits.maxNameLength) {
            return "skill name must be at most ${limits.maxNameLength} characters"
        }
        return null
    }

    private fun validateRenameTarget(root: Path, newName: String): String? {
        if (skillDir(root, newName).exists()) {
            return "a skill named '$newName' is already installed"
        }
        return null
    }

    private fun rewriteSkillName(files: List<SkillImportFile>, oldName: String, newName: String): List<SkillImportFile> =
        files.map { file ->
            if (file.relativePath == SKILL_MD) {
                file.copy(text = replaceFrontmatterName(file.text, oldName, newName))
            } else {
                file
            }
        }

    private fun replaceFrontmatterName(markdown: String, oldName: String, newName: String): String {
        val lines = markdown.replace("\r\n", "\n").replace("\r", "\n").split("\n").toMutableList()
        var inFrontmatter = false
        for (i in lines.indices) {
            val trimmed = lines[i].trim()
            if (trimmed == "---") {
                if (!inFrontmatter) {
                    inFrontmatter = true
                    continue
                } else {
                    break
                }
            }
            if (inFrontmatter && trimmed.startsWith("name:")) {
                val value = lines[i].substringAfter(':').trim()
                if (value == oldName || value.isNotEmpty()) {
                    lines[i] = "name: $newName"
                }
                break
            }
        }
        return lines.joinToString("\n")
    }

    private fun writeOne(root: Path, file: SkillImportFile): Path? {
        val relative = ZipGuard.normalizeZipPath(file.relativePath) ?: return null
        val target = root.resolve(relative).normalize()
        if (!target.startsWith(root.normalize())) return null
        Files.createDirectories(target.parent)
        Files.write(target, file.text.toByteArray(StandardCharsets.UTF_8))
        return target
    }

    private fun skillDir(root: Path, name: String): Path = root.resolve(name).normalize()

    private fun copyTree(from: Path, to: Path) {
        val fromRoot = from.normalize()
        val toRoot = to.normalize()
        Files.walk(fromRoot).use { walk ->
            walk.forEach { source ->
                val relative = fromRoot.relativize(source).toString()
                val target = if (relative.isEmpty()) toRoot else toRoot.resolve(relative).normalize()
                if (!target.startsWith(toRoot)) {
                    error("refused to copy '${source.fileName}' outside the skill folder")
                }
                if (Files.isDirectory(source)) {
                    Files.createDirectories(target)
                } else {
                    Files.createDirectories(target.parent)
                    Files.copy(source, target)
                }
            }
        }
    }

    private fun decodeUtf8(bytes: ByteArray): String? {
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            null
        }
    }

    private fun hasShebang(text: String): Boolean {
        val first = text.lineSequence().firstOrNull { it.isNotBlank() } ?: return false
        return first.startsWith("#!")
    }

    companion object {
        const val SKILL_MD = "SKILL.md"

        private val TEXT_EXTENSIONS = setOf(
            "md", "markdown", "txt", "json", "yaml", "yml", "csv", "tsv",
            "xml", "html", "htm", "css", "toml", "ini", "conf", "rst", "adoc",
        )
        private val SCRIPT_EXTENSIONS = setOf(
            "sh", "bash", "zsh", "fish", "py", "pyw", "js", "mjs", "cjs",
            "kts", "kt", "rb", "pl", "ps1", "bat", "cmd", "php", "lua", "r",
            "groovy",
        )
        private val BINARY_EXTENSIONS = setOf(
            "apk", "aab", "dex", "so", "dll", "exe", "bin", "class", "jar",
            "aar", "o", "a", "dylib", "wasm", "png", "jpg", "jpeg", "gif",
            "webp", "ico", "pdf", "mp3", "mp4", "webm", "woff", "woff2", "ttf",
        )
        private val ARCHIVE_EXTENSIONS = setOf(
            "zip", "7z", "rar", "tar", "gz", "tgz", "bz2", "xz",
        )
    }
}
