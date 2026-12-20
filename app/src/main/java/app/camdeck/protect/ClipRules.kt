package app.camdeck.protect

import java.net.URLEncoder
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The pure rules for playing a UniFi detection's video: which stretch of recording is asked for, how long to wait for the console to
 * have written it, how big it may be, which saved clips are deleted, and what a failed try says. No Android classes, so it is unit tested
 * ([ClipRulesTest]). The code that uses them is [ProtectClips].
 *
 * Everything is bounded so a clip can't fill the tablet: one clip at a time, [MAX_BYTES] each, [MAX_FILES] and [BUDGET_BYTES] together,
 * nothing older than [MAX_AGE_MS], and none at all left after the app starts. See docs/clips.md.
 */
object ClipRules {
    /** The clip starts this long before the detection, so you see the person arrive. */
    const val PRE_ROLL_MS = 3_000L

    /** The console is given this long after the end of the stretch to have written it to disk before it is asked for. */
    const val GRACE_MS = 4_000L

    /** Never wait longer than this for a recording to be finished (a tablet clock that is ahead of the console's must not wait for ever). */
    const val MAX_WAIT_MS = 70_000L

    /** Clip lengths in seconds, as chosen in Settings. */
    val LENGTH_RANGE = 10..60
    const val DEFAULT_SECONDS = 20

    /** Free space on the tablet's storage that is always left alone, however small a clip is. */
    const val FREE_RESERVE_BYTES = 256L * 1024 * 1024

    /** One clip's file. A bigger answer is refused, and a download that grows past it is stopped. */
    const val MAX_BYTES = 80L * 1024 * 1024

    /** All saved clips together. */
    const val BUDGET_BYTES = 160L * 1024 * 1024

    /** At most this many saved clips. Only one is ever shown, so the others are only waiting to be deleted. */
    const val MAX_FILES = 3

    /** A clip older than this is deleted whatever else is true (the one being watched is the only exception). */
    const val MAX_AGE_MS = 10L * 60_000L

    /** After this many consecutive refusals, stop until credentials change or Clips is switched off and on. */
    const val AUTH_FAIL_LIMIT = 3

    /** The path of the console's video export (not part of the documented API; see docs/clips.md). */
    const val EXPORT_PATH = "/proxy/protect/api/video/export"

    /** UniFi OS local user login endpoint used to obtain a session cookie and CSRF token for video export. */
    const val LOGIN_PATH = "/api/auth/login"

    const val FILE_PREFIX = "clip_"
    const val FILE_SUFFIX = ".mp4"
    const val PART_SUFFIX = ".part"

    fun clampSeconds(value: Int): Int = value.coerceIn(LENGTH_RANGE.first, LENGTH_RANGE.last)

    /** The stretch of recording to ask for, in the epoch milliseconds the console uses. */
    data class Window(val startMs: Long, val endMs: Long) {
        val lengthMs: Long get() = endMs - startMs
    }

    /** [seconds] of recording, beginning [PRE_ROLL_MS] before the detection at [eventAt]. */
    fun window(eventAt: Long, seconds: Int): Window {
        val start = eventAt - PRE_ROLL_MS
        return Window(start, start + clampSeconds(seconds) * 1000L)
    }

    /** How long to wait from [now] before the console can be asked for [w]: 0 when it is ready, never more than [MAX_WAIT_MS]. */
    fun waitMs(w: Window, now: Long): Long = (w.endMs + GRACE_MS - now).coerceIn(0L, MAX_WAIT_MS)

    /** The query part of the export request. The camera id is encoded, the times are plain numbers. */
    fun query(cameraId: String, w: Window): String =
        "camera=" + URLEncoder.encode(cameraId, "UTF-8") + "&channel=0&start=" + w.startMs + "&end=" + w.endMs

    /** The clip's file name for one detection: only letters, digits, "-" and "_" are kept, so an odd id can't make an odd path. */
    fun fileName(detectionId: String): String {
        val safe = detectionId.filter { it.isLetterOrDigit() && it.code < 128 || it == '-' || it == '_' }.take(64).ifEmpty { "x" }
        return FILE_PREFIX + safe + FILE_SUFFIX
    }

    fun partName(detectionId: String): String = fileName(detectionId) + PART_SUFFIX

    enum class Verdict { OK, TOO_BIG, NO_ROOM }

    /** The announced size of a clip (0 or less when not announced, which is OK until bytes arrive) against the limits. */
    fun verdict(size: Long, usedByOthers: Long): Verdict = when {
        size > MAX_BYTES -> Verdict.TOO_BIG
        size > 0 && usedByOthers > BUDGET_BYTES - size -> Verdict.NO_ROOM
        else -> Verdict.OK
    }

    /** True when [nextBytes] more can be written and the [FREE_RESERVE_BYTES] are still left, with [usableBytes] free now. */
    fun fitsFreeSpace(nextBytes: Long, usableBytes: Long): Boolean =
        usableBytes >= FREE_RESERVE_BYTES && nextBytes.coerceAtLeast(0L) <= usableBytes - FREE_RESERVE_BYTES

    /** A console answer that says it is something other than a video (an error page, JSON) is refused; no type at all is accepted. */
    fun looksLikeVideo(contentType: String?): Boolean {
        val t = contentType?.trim()?.lowercase().orEmpty()
        if (t.isEmpty()) return true
        return t.startsWith("video/") || t.startsWith("application/octet-stream")
    }

    /** One file in the clip folder, as the sweep sees it. */
    data class ClipFile(val name: String, val size: Long, val modifiedMs: Long)

    /**
     * Which files to delete. Only files this feature made ([FILE_PREFIX]) are ever touched.
     *
     * - [wipeAll] (the app has just started, so nothing can be in use, or Clips was switched off): every one of them, and every half-written one.
     * - Otherwise: a half-written file nobody is writing to ([writing] is the one in progress), any clip older than [MAX_AGE_MS], then the oldest
     *   until at most [MAX_FILES] and [BUDGET_BYTES] are left. [keep] (the clip on screen) is never deleted by the count and size rules or by age.
     */
    fun toDelete(files: List<ClipFile>, now: Long, keep: String?, writing: String?, wipeAll: Boolean): List<String> {
        val ours = files.filter { it.name.startsWith(FILE_PREFIX) }
        if (wipeAll) return ours.map { it.name }
        val doomed = LinkedHashSet<String>()
        for (f in ours) {
            when {
                f.name == keep || f.name == writing -> {}
                f.name.endsWith(PART_SUFFIX) -> doomed += f.name
                f.name.endsWith(FILE_SUFFIX) && now - f.modifiedMs > MAX_AGE_MS -> doomed += f.name
                !f.name.endsWith(FILE_SUFFIX) -> doomed += f.name
            }
        }
        // What is left, oldest first; the clip on screen counts toward the limits but can't be removed.
        val left = ours.filter { it.name !in doomed && it.name.endsWith(FILE_SUFFIX) }.sortedBy { it.modifiedMs }
        var count = left.size
        var bytes = left.sumOf { it.size.coerceAtLeast(0L) }
        for (f in left) {
            if (count <= MAX_FILES && bytes <= BUDGET_BYTES) break
            if (f.name == keep) continue
            doomed += f.name
            count--
            bytes -= f.size.coerceAtLeast(0L)
        }
        return doomed.toList()
    }

    /** Why a try failed, in the few kinds that need different words. */
    enum class Failure { AUTH, LOCKED, CONSOLE_CHANGED, NOT_FOUND, SERVER, NETWORK, TOO_BIG, NO_ROOM, NOT_VIDEO, EMPTY, OTHER }

    fun failureOfHttp(code: Int): Failure = when {
        code == 401 || code == 403 -> Failure.AUTH
        code == 400 || code == 404 -> Failure.NOT_FOUND
        else -> Failure.SERVER
    }

    /** Only unexpired cookies applicable to the same HTTPS export URL may be sent. Honor path/domain and deletion. */
    fun cookieHeader(setCookies: List<String>, origin: String): String {
        val login = (origin + LOGIN_PATH).toHttpUrlOrNull() ?: return ""
        val export = (origin + EXPORT_PATH).toHttpUrlOrNull() ?: return ""
        if (!login.isHttps || !export.isHttps) return ""
        val byScope = LinkedHashMap<Triple<String, String, String>, Cookie>()
        for (raw in setCookies) {
            val cookie = Cookie.parse(login, raw) ?: continue
            val key = Triple(cookie.name, cookie.domain, cookie.path)
            if (cookie.value.isEmpty() || cookie.expiresAt <= System.currentTimeMillis()) byScope.remove(key)
            else byScope[key] = cookie
        }
        return byScope.values.filter { it.matches(export) }.sortedByDescending { it.path.length }
            .joinToString("; ") { "${it.name}=${it.value}" }
    }

    /** What the person reads when a clip couldn't be had. The picture stays; these are plain words, with no codes. */
    fun message(f: Failure): String = message(f, usingLocalUser = false)

    fun message(f: Failure, usingLocalUser: Boolean): String = when (f) {
        Failure.AUTH -> if (usingLocalUser) {
            "UniFi refused the local user login or video export. Check the password and Protect recording permissions in Settings."
        } else {
            "UniFi didn't allow the video with this API key. Add a UniFi local user under Settings \u2192 Cameras \u2192 Detections \u2192 Video clips."
        }
        Failure.LOCKED -> "The saved local password could not be unlocked. Re-enter or remove it in Video clips settings."
        Failure.CONSOLE_CHANGED -> "The console address or certificate setting changed. Save the local user for this console again."
        Failure.NOT_FOUND -> "UniFi has no recording of that moment (it may be too old, or the camera isn't recording)."
        Failure.SERVER -> "The UniFi console couldn't give the video right now."
        Failure.NETWORK -> "Couldn't reach the UniFi console to get the video."
        Failure.TOO_BIG -> "The video is too big to keep on the tablet. Try a shorter clip length in Settings."
        Failure.NO_ROOM -> "There isn't enough free space on the tablet for the video."
        Failure.NOT_VIDEO -> "The console answered with something that isn't a video."
        Failure.EMPTY -> "The console sent an empty video."
        Failure.OTHER -> "The video couldn't be loaded."
    }

    /** Bound repeated authentication failures even after a previously successful clip. */
    fun stopAsking(authFailsInARow: Int): Boolean = authFailsInARow >= AUTH_FAIL_LIMIT

    /** "12 MB" / "340 KB" for the progress text. */
    fun sizeText(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L)
        return if (b >= 1024L * 1024) "${b / (1024L * 1024)} MB" else "${b / 1024L} KB"
    }
}
