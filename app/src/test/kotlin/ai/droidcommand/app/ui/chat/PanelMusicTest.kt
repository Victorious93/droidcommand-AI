package ai.droidcommand.app.ui.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PanelMusicTest {
    @Test
    fun exactCommandsOnly() {
        assertEquals(MusicAction.PLAY, musicAction(" Resume music. "))
        assertEquals(MusicAction.PAUSE, musicAction("pause playback"))
        assertEquals(MusicAction.NEXT, musicAction("Next track!"))
        assertEquals(MusicAction.PREVIOUS, musicAction("previous song"))
        assertNull(musicAction("don't pause music"))
        assertNull(musicAction("play music and open settings"))
        assertNull(musicAction("play"))
        assertNull(musicAction("https://example.org/song"))
    }
}
