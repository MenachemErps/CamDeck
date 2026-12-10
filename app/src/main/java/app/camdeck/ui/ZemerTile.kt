package app.camdeck.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Zemer used to have a tile of its own. It lives in the music player now (its approved artists in the Library, the rest in the
 * PIN-protected Zemer tab), and the tile can no longer be added. This stub is only here so the home grid still compiles; a saved
 * layout that still had a Zemer tile drops it, because the key is no longer a valid one (see HomeLayout.BUILT_IN).
 */
@Composable
internal fun ZemerTile(modifier: Modifier) {
    MusicStrip(modifier)
}
