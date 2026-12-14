package ai.droidcommand.llm.local

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HuggingFaceHostPolicyTest {
    @Test
    fun `search stays on huggingface co https`() {
        assertTrue(HuggingFaceHostPolicy.isAllowedApiUrl("https://huggingface.co/api/models?search=qwen"))
        assertFalse(HuggingFaceHostPolicy.isAllowedApiUrl("http://huggingface.co/api/models"))
        assertFalse(HuggingFaceHostPolicy.isAllowedApiUrl("https://cdn.hf.co/api/models"))
        assertFalse(HuggingFaceHostPolicy.isAllowedApiUrl("https://evil.example/huggingface.co"))
        assertFalse(HuggingFaceHostPolicy.isAllowedApiUrl("https://user:pass@huggingface.co/api/models"))
    }

    @Test
    fun `downloads may follow huggingface co and hf co CDN hosts`() {
        assertTrue(HuggingFaceHostPolicy.isAllowedDownloadUrl("https://huggingface.co/o/r/resolve/abc/file.gguf"))
        assertTrue(HuggingFaceHostPolicy.isAllowedDownloadUrl("https://cdn-lfs.huggingface.co/repos/aa/bb/file"))
        assertTrue(HuggingFaceHostPolicy.isAllowedDownloadUrl("https://cdn.hf.co/file.gguf"))
        assertTrue(HuggingFaceHostPolicy.isAllowedDownloadUrl("https://cas-bridge.xethub.hf.co/file"))
        assertFalse(HuggingFaceHostPolicy.isAllowedDownloadUrl("https://objects.githubusercontent.com/file.gguf"))
        assertFalse(HuggingFaceHostPolicy.isAllowedDownloadUrl("http://huggingface.co/file.gguf"))
    }
}
