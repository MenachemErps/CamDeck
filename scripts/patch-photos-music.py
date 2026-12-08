#!/usr/bin/env python3
"""One-time patch: Immich photo card + network-music cache and album art.

Changes only specific blocks of existing files. Every block must be found exactly the expected
number of times, otherwise nothing is written and the script exits with an error.
"""
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/app/camdeck"

edits = {}   # path -> list of (old, new, count)


def edit(rel, old, new, count=1):
    edits.setdefault(rel, []).append((old, new, count))


# ---------------------------------------------------------------- MusicPlayer.kt
MP = "app/src/main/java/app/camdeck/music/MusicPlayer.kt"

edit(MP, "import androidx.media3.exoplayer.ExoPlayer\n",
     "import androidx.media3.exoplayer.DefaultLoadControl\nimport androidx.media3.exoplayer.ExoPlayer\n")

edit(MP, """    fun init(context: Context) {
        if (appContext == null) appContext = context.applicationContext
""", """    fun init(context: Context) {
        if (appContext == null) appContext = context.applicationContext
        MusicCache.init(context)
""")

edit(MP, """    /** Album art for a tablet track, or null (network tracks show the note icon). Cached; read off the main thread. */
    suspend fun art(ctx: Context, t: Track, px: Int): Bitmap? {
        if (t.isNetwork) return null
""", """    private val _artVersion = MutableStateFlow(0)
    /** Goes up when new album art was saved for network music, so the screens load it again. */
    val artVersion: StateFlow<Int> = _artVersion

    private fun artChanged() {
        synchronized(noArt) { noArt.clear() }
        _artVersion.value = _artVersion.value + 1
    }

    /**
     * Album art, or null (the note icon shows). Tablet tracks: from Android's media library.
     * Network tracks: art saved by [MusicCache] (from the file itself, or a cover.jpg / folder.jpg
     * in its folder, looked up on the share once in the background). Cached; read off the main thread.
     */
    suspend fun art(ctx: Context, t: Track, px: Int): Bitmap? {
""")

edit(MP, """                if (Build.VERSION.SDK_INT >= 29) {
                    ctx.contentResolver.loadThumbnail(t.uri, Size(px, px), null)""",
     """                if (t.isNetwork) {
                    MusicCache.savedArt(t, if (px > 200) 640 else 200)
                } else if (Build.VERSION.SDK_INT >= 29) {
                    ctx.contentResolver.loadThumbnail(t.uri, Size(px, px), null)""")

edit(MP, """        if (bmp != null) artCache.put(key, bmp) else synchronized(noArt) { if (noArt.size > 5000) noArt.clear(); noArt += key }
        return bmp
""", """        if (bmp != null) {
            artCache.put(key, bmp)
        } else {
            synchronized(noArt) { if (noArt.size > 5000) noArt.clear(); noArt += key }
            if (t.isNetwork) scope.launch(Dispatchers.IO) { if (MusicCache.lookUpFolderArt(t)) artChanged() }
        }
        return bmp
""")

edit(MP, """            .setHandleAudioBecomingNoisy(true)
            .build()
""", """            .setHandleAudioBecomingNoisy(true)
            // Network music: fill up to 4 minutes ahead in one go, then leave the network alone
            // until less than 30 s are left (before: a steady trickle for the whole track).
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(30_000, 240_000, 1_500, 3_000).build())
            .build()
""")

edit(MP, """            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = safely("transition") {
                publish()
                saveResume()
            }
""", """            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = safely("transition") {
                publish()
                saveResume()
                prefetchNext()
            }

            // The picture inside a network track, read by the player as it plays: saved as its album art.
            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) = safely("metadata") {
                val t = queue.getOrNull(p.currentMediaItemIndex) ?: return@safely
                val bytes = mediaMetadata.artworkData ?: return@safely
                if (t.isNetwork) scope.launch(Dispatchers.IO) { if (MusicCache.artFromPlayer(t, bytes)) artChanged() }
            }
""")

edit(MP, """            p.play()
            note("")
            publish()
            saveResume()
            true
""", """            p.play()
            note("")
            publish()
            saveResume()
            prefetchNext()
            true
""")

edit(MP, """    /** Music on the tablet (when allowed) plus music on every saved network share. */
    suspend fun loadLibrary(ctx: Context) {
""", """    /**
     * Music on the tablet (when allowed) plus music on every saved network share. The list of
     * network tracks is saved, so opening the player after a restart doesn't walk every folder on
     * the share again: the shares are scanned on Refresh ([force]), when they change, or when the
     * saved list is a day old.
     */
    suspend fun loadLibrary(ctx: Context, force: Boolean = false) {
""")

edit(MP, """            val network = try { NetShares.scanAll() } catch (e: CancellationException) { throw e } catch (e: Exception) {
""", """            val network = (if (force) null else withContext(Dispatchers.IO) { loadIndex(ctx) }) ?: try {
                NetShares.scanAll().also { found ->
                    // Only a scan where every share answered is kept.
                    if (NetShares.status.value.isBlank()) withContext(Dispatchers.IO) { saveIndex(ctx, found) }
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
""")

edit(MP, """    // ------------------------------------------------------------ playback
""", """    // ------------------------------------------------------------ saved list of network tracks

    private const val INDEX_MAX_AGE = 24 * 3600_000L

    private fun sharesSig(): String =
        NetShares.shares.value.sortedBy { it.id }.joinToString("|") { "${it.id}:${it.host}:${it.share}:${it.folder}" }

    private fun indexFile(ctx: Context) = java.io.File(ctx.filesDir, "music_network_index.json")

    private fun trackOf(j: JSONObject) = Track(
        id = j.optLong("id"), title = j.optString("t").ifBlank { "Untitled" }, artist = j.optString("a"),
        album = j.optString("al"), albumId = j.optLong("ai"), durationMs = j.optLong("d"),
        remote = j.optString("r"), folder = j.optString("f"),
    )

    /** The saved network list, or null when there is none, the shares changed, or it is a day old. */
    private fun loadIndex(ctx: Context): List<Track>? = try {
        NetShares.load()
        val f = indexFile(ctx)
        if (!f.exists() || NetShares.shares.value.isEmpty()) null else {
            val o = JSONObject(f.readText())
            if (o.optString("sig") != sharesSig() || System.currentTimeMillis() - o.optLong("at") > INDEX_MAX_AGE) null
            else {
                val a = o.getJSONArray("t")
                (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::trackOf) }.also {
                    EventLog.log("Music", "Network music list loaded from the tablet (${it.size} tracks); Refresh scans the shares again")
                }
            }
        }
    } catch (_: Exception) {
        null
    }

    private fun saveIndex(ctx: Context, list: List<Track>) {
        try {
            val a = JSONArray()
            list.forEach { a.put(trackJson(it)) }
            val f = indexFile(ctx)
            val tmp = java.io.File(f.parentFile, f.name + ".tmp")
            tmp.writeText(JSONObject().put("sig", sharesSig()).put("at", System.currentTimeMillis()).put("t", a).toString())
            if (!tmp.renameTo(f)) tmp.delete()
        } catch (_: Exception) {
        }
    }

    /** Downloads the next network track ahead while this one plays (see [MusicCache]). */
    private fun prefetchNext() {
        try {
            MusicCache.prefetch(upNext(1).firstOrNull()?.second)
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------ playback
""")

# ---------------------------------------------------------------- MusicViews.kt
MV = "app/src/main/java/app/camdeck/ui/MusicViews.kt"

edit(MV, """    val bmp by produceState<Bitmap?>(null, track?.id, px) {
        value = if (track == null) null else MusicPlayer.art(context, track, px)
    }
""", """    val artV by MusicPlayer.artVersion.collectAsState()
    val bmp by produceState<Bitmap?>(null, track?.id, px, artV) {
        value = if (track == null) null else MusicPlayer.art(context, track, px)
    }
""")

edit(MV, """        if (MusicPlayer.library.value.isEmpty() || reload > 0) MusicPlayer.loadLibrary(context)
""", """        if (MusicPlayer.library.value.isEmpty() || reload > 0) MusicPlayer.loadLibrary(context, force = reload > 0)
""")

edit(MV, """    NetShareSettings()
}
""", """    MusicCacheSettings()
    NetShareSettings()
}
""")

edit(MV, """    val target by produceState(Color.Transparent, track?.id) {
""", """    val artV by MusicPlayer.artVersion.collectAsState()
    val target by produceState(Color.Transparent, track?.id, artV) {
""")

# ---------------------------------------------------------------- Dashboard.kt
DB = "app/src/main/java/app/camdeck/ui/Dashboard.kt"

edit(DB, "import app.camdeck.data.CameraConfig\n",
     "import app.camdeck.data.CameraConfig\nimport app.camdeck.data.ExtraPrefs\n")

edit(DB, """            val hasSide = side.isNotEmpty()
""", """            // Immich photo card (Settings → Photos): at the end of the side panel or of a strip.
            val photosAt = ExtraPrefs.current.immichPlacement
            val photoCardDp = ExtraPrefs.current.immichCardDp
            val hasSide = side.isNotEmpty() || photosAt == Placement.SIDE
            val hasTop = top.isNotEmpty() || photosAt == Placement.TOP
            val hasBottom = bottom.isNotEmpty() || photosAt == Placement.BOTTOM
""")

edit(DB, """            @Composable
            fun DashSideColumn(modifier: Modifier) {
                SidePanel(activity, settings, side, modifier)
            }
""", """            @Composable
            fun DashSideColumn(modifier: Modifier) {
                if (photosAt != Placement.SIDE) {
                    SidePanel(activity, settings, side, modifier)
                } else {
                    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (side.isNotEmpty()) SidePanel(activity, settings, side, Modifier.weight(1f).fillMaxWidth())
                        ImmichCard(
                            if (side.isEmpty()) Modifier.weight(1f).fillMaxWidth()
                            else Modifier.fillMaxWidth().height(photoCardDp.coerceIn(140, 600).dp)
                        )
                    }
                }
            }
""")

edit(DB, """            @Composable
            fun DashStripRow(isTop: Boolean) {
                Strip(activity, settings, if (isTop) top else bottom, Modifier.fillMaxWidth().heightIn(max = stripHeight))
            }
""", """            @Composable
            fun DashStripRow(isTop: Boolean) {
                val items = if (isTop) top else bottom
                if (photosAt != (if (isTop) Placement.TOP else Placement.BOTTOM)) {
                    Strip(activity, settings, items, Modifier.fillMaxWidth().heightIn(max = stripHeight))
                } else {
                    Row(Modifier.fillMaxWidth().height(stripHeight), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (items.isNotEmpty()) Strip(activity, settings, items, Modifier.weight(1f).fillMaxHeight())
                        ImmichCard(
                            if (items.isEmpty()) Modifier.weight(1f).fillMaxHeight()
                            else Modifier.width(stripHeight * 1.6f).fillMaxHeight()
                        )
                    }
                }
            }
""")

edit(DB, "if (top.isNotEmpty()) DashStripRow(true)", "if (hasTop) DashStripRow(true)", 2)
edit(DB, "if (bottom.isNotEmpty()) DashStripRow(false)", "if (hasBottom) DashStripRow(false)", 2)

# ---------------------------------------------------------------- AGENTS.md
edit("AGENTS.md", "| `util/` |", """| `info/ImmichMemories.kt`, `ui/ImmichViews.kt` | Immich memories photo card, viewer and Settings → Photos (memories only, key encrypted) |
| `music/MusicCache.kt` | Network music saved on the tablet, next track fetched ahead, album art for network tracks |
| `util/` |""")


# ---------------------------------------------------------------- settings screen hook
exec(open(pathlib.Path(__file__).with_name("patch-photos-settings.py")).read())


# ---------------------------------------------------------------- apply
def main():
    out = {}
    errors = []
    for rel, items in edits.items():
        p = ROOT / rel
        text = p.read_text(encoding="utf-8")
        for old, new, count in items:
            n = text.count(old)
            if n != count:
                errors.append(f"{rel}: expected {count} match(es), found {n} for:\n{old[:300]}")
                continue
            text = text.replace(old, new)
        out[p] = text
    # Android: allow plain http:// for a home Immich server (e.g. http://<scrubbed-url-domain>).
    man = ROOT / "app/src/main/AndroidManifest.xml"
    m = man.read_text(encoding="utf-8")
    if "usesCleartextTraffic" not in m and "networkSecurityConfig" not in m:
        if m.count("<application") != 1:
            errors.append("AndroidManifest.xml: <application not found exactly once")
        else:
            out[man] = m.replace("<application", '<application\n        android:usesCleartextTraffic="true"', 1)
    elif 'usesCleartextTraffic="false"' in m:
        out[man] = m.replace('usesCleartextTraffic="false"', 'usesCleartextTraffic="true"')
    else:
        print("note: manifest already sets cleartext / a network security config; left as is")
    if errors:
        print("PATCH FAILED, nothing written:\n\n" + "\n\n".join(errors))
        sys.exit(1)
    for p, t in out.items():
        p.write_text(t, encoding="utf-8")
        print("patched", p.relative_to(ROOT))


main()
