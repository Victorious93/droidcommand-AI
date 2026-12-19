package ai.droidcommand.llm.local.android

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The native libraries this module builds (llama.cpp/ggml, and Shaderc, glslang and SPIRV inside
 * ggml-vulkan) ship their licence texts as assets. This keeps NOTICE.txt and the files it names in step.
 */
class NativeLicenceNoticesTest {
    private val dir = File("src/main/assets/third_party_licenses/native")

    @Test fun `every licence file named in NOTICE txt is present and not empty`() {
        val notice = File(dir, "NOTICE.txt")
        assertTrue(notice.isFile, "missing ${notice.path}")
        val named = Regex("""[A-Za-z0-9.+-]+-(?:LICENSE|MIT|Apache-2\.0|CC-BY-4\.0)\.(?:txt|md)""")
            .findAll(notice.readText()).map { it.value }.toSet()
        assertTrue(named.size >= 10, "expected the 10 licence files, found ${named.size}: $named")
        for (name in named) {
            val file = File(dir, name)
            assertTrue(file.isFile && file.length() > 0, "NOTICE.txt names $name but it is missing or empty")
        }
        val onDisk = dir.listFiles().orEmpty().map { it.name }.filter { it != "NOTICE.txt" }.toSet()
        assertTrue(onDisk == named, "files on disk $onDisk do not match NOTICE.txt $named")
    }

    @Test fun `glslang notice keeps the Bison exception text`() {
        val text = File(dir, "glslang-LICENSE.txt").readText()
        assertTrue("As a special exception, you may create a larger work" in text)
    }
}
