package app.camdeck.spotify

import org.junit.Assert.*
import org.junit.Test

class SpotifyPauseErrorTest {
    @Test fun handoverPauseIgnores404And403() {
        assertNull(SpotifyRemote.pauseError(200, handover = true))
        assertNull(SpotifyRemote.pauseError(204, handover = true))
        assertNull(SpotifyRemote.pauseError(403, handover = true))
        assertNull(SpotifyRemote.pauseError(404, handover = true))
        assertNotNull(SpotifyRemote.pauseError(429, handover = true))
        assertNotNull(SpotifyRemote.pauseError(500, handover = true))
    }

    @Test fun userPauseStillReports404() {
        assertNull(SpotifyRemote.pauseError(403, handover = false))
        assertEquals("Open the Spotify app on this tablet once, then try again.", SpotifyRemote.pauseError(404, handover = false))
        assertEquals("Open the Spotify app on this tablet once, then try again.", SpotifyRemote.pauseError(404))
    }
}
