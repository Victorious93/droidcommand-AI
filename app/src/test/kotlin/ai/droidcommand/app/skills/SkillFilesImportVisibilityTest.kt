package ai.droidcommand.app.skills

import ai.droidcommand.skills.importing.SkillImportGate
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SkillFilesImportVisibilityTest {
    @Test
    fun `import is hidden when the built-in feature switch is off`() {
        assertFalse(SkillImportGate.importVisible(false))
        assertTrue(SkillImportGate.importVisible(true))
    }
}
