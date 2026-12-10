package app.camdeck.rip

import org.json.JSONArray
import org.json.JSONObject

/** Where one disc is on its way from the drive to the network storage. */
enum class JobStage(val label: String, val active: Boolean) {
    READING("Reading the disc", true),
    RIPPING("Ripping", true),
    WAITING("Waiting for you to check the names", false),
    UPLOADING("Saving to the network", true),
    DONE("Done", false),
    FAILED("Needs attention", false),
    CANCELLED("Cancelled", false),
}

/** One audio track. [number] is the track number on the disc; the sectors are where it starts and ends. */
data class JobTrack(
    val number: Int,
    val startLba: Int,
    val endLba: Int,
    val ripped: Boolean = false,
    val uploaded: Boolean = false,
    val errorSectors: Int = 0,
)

/**
 * One disc. It is saved to a small file next to its temporary tracks after every change, so a restart picks up where it
 * stopped. Nothing here touches Android or the network, so every rule can be tested.
 */
data class RipJob(
    val id: String,
    val created: Long,
    val stage: JobStage,
    val message: String = "",
    val discId: String? = null,
    val leadOut: Int = 0,
    val tracks: List<JobTrack> = emptyList(),
    val meta: AlbumMeta = AlbumMeta(),
    /** True when the names did not come from an exact disc-ID match, so the user must look at them first. */
    val needsConfirm: Boolean = false,
    val confirmed: Boolean = false,
    /** True once the album lookup has finished (it runs while the disc is still being ripped). */
    val identDone: Boolean = false,
    val hasCover: Boolean = false,
    val coverNote: String = "",
    val coverUploaded: Boolean = false,
    val hasPhoto: Boolean = false,
    /** Not saved: how far the current rip is, 0..1 over the whole disc. */
    val progress: Float = 0f,
    /** Not saved: the track being ripped, 1-based, or 0. */
    val currentTrack: Int = 0,
    /** Upload attempts in a row that failed. */
    val failures: Int = 0,
) {
    val title: String get() = if (meta.identified) meta.artist + " - " + meta.album else "Unidentified disc"
    val ripDone: Boolean get() = tracks.isNotEmpty() && tracks.all { it.ripped }
    val tracksUploaded: Int get() = tracks.count { it.uploaded }
    val allUploaded: Boolean get() = tracks.isNotEmpty() && tracks.all { it.uploaded } && (!hasCover || coverUploaded)

    /** The names are waiting for the user's OK. */
    val needsAttention: Boolean get() = identDone && needsConfirm && !confirmed

    /** There is something to save to the network now: names are final and a ripped track (or the cover) is waiting. */
    val uploadable: Boolean
        get() = identDone && confirmed &&
            stage != JobStage.FAILED && stage != JobStage.CANCELLED && stage != JobStage.DONE &&
            (tracks.any { it.ripped && !it.uploaded } || (ripDone && hasCover && !coverUploaded))

    /** The stage this job should be in given what is finished. Failed, cancelled and done jobs stay as they are. */
    fun settled(): JobStage = when {
        stage == JobStage.FAILED || stage == JobStage.CANCELLED || stage == JobStage.DONE -> stage
        !ripDone || !identDone -> stage
        allUploaded -> JobStage.DONE
        needsConfirm && !confirmed -> JobStage.WAITING
        else -> JobStage.UPLOADING
    }

    fun touch(): RipJob = copy(stage = settled())

    fun statusLine(): String = when (stage) {
        JobStage.READING -> "Reading the disc"
        JobStage.RIPPING -> (if (currentTrack > 0) "Ripping track $currentTrack of ${tracks.size}" else "Ripping") + (if (!identDone) " \u00B7 finding the album" else "")
        JobStage.WAITING -> "Ripped. Check the names to save it"
        JobStage.UPLOADING -> "Saving to the network: $tracksUploaded of ${tracks.size} tracks"
        JobStage.DONE -> "Saved to the network"
        JobStage.FAILED -> message.ifBlank { "Needs attention" }
        JobStage.CANCELLED -> "Cancelled"
    }

    fun toJson(): JSONObject {
        val a = JSONArray()
        for (t in tracks) {
            a.put(JSONObject().put("n", t.number).put("s", t.startLba).put("e", t.endLba).put("r", t.ripped).put("u", t.uploaded).put("x", t.errorSectors))
        }
        return JSONObject()
            .put("id", id).put("created", created).put("stage", stage.name).put("message", message)
            .put("discId", discId ?: "").put("leadOut", leadOut).put("tracks", a).put("meta", meta.toJson())
            .put("needsConfirm", needsConfirm).put("confirmed", confirmed).put("identDone", identDone)
            .put("hasCover", hasCover).put("coverNote", coverNote).put("coverUploaded", coverUploaded)
            .put("hasPhoto", hasPhoto).put("failures", failures)
    }

    companion object {
        fun fromJson(o: JSONObject): RipJob {
            val ta = o.optJSONArray("tracks") ?: JSONArray()
            val tracks = (0 until ta.length()).mapNotNull { i ->
                ta.optJSONObject(i)?.let { t ->
                    JobTrack(t.optInt("n"), t.optInt("s"), t.optInt("e"), t.optBoolean("r"), t.optBoolean("u"), t.optInt("x"))
                }
            }
            val stage = try { JobStage.valueOf(o.optString("stage")) } catch (_: Exception) { JobStage.FAILED }
            return RipJob(
                id = o.getString("id"), created = o.optLong("created"), stage = stage, message = o.optString("message"),
                discId = o.optString("discId").ifBlank { null }, leadOut = o.optInt("leadOut"), tracks = tracks,
                meta = albumMetaFromJson(o.optJSONObject("meta")),
                needsConfirm = o.optBoolean("needsConfirm"), confirmed = o.optBoolean("confirmed"), identDone = o.optBoolean("identDone"),
                hasCover = o.optBoolean("hasCover"), coverNote = o.optString("coverNote"), coverUploaded = o.optBoolean("coverUploaded"),
                hasPhoto = o.optBoolean("hasPhoto"), failures = o.optInt("failures"),
            )
        }
    }
}

fun AlbumMeta.toJson(): JSONObject = JSONObject()
    .put("artist", artist).put("album", album).put("year", year)
    .put("tracks", JSONArray(tracks))
    .put("mbid", mbid).put("rg", releaseGroup)
    .put("disc", discNumber).put("discs", discCount)
    .put("src", source.name).put("note", note)

fun albumMetaFromJson(o: JSONObject?): AlbumMeta {
    if (o == null) return AlbumMeta()
    val a = o.optJSONArray("tracks")
    val titles = if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }
    val src = try { MetaSource.valueOf(o.optString("src")) } catch (_: Exception) { MetaSource.NONE }
    return AlbumMeta(
        artist = o.optString("artist"), album = o.optString("album"), year = o.optString("year"), tracks = titles,
        mbid = o.optString("mbid"), releaseGroup = o.optString("rg"),
        discNumber = o.optInt("disc", 1).coerceAtLeast(1), discCount = o.optInt("discs", 1).coerceAtLeast(1),
        source = src, note = o.optString("note"),
    )
}
