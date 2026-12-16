package app.camdeck.music

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Process
import android.os.SystemClock
import app.camdeck.util.EventLog
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Turns one song Zemer saved (an Ogg file) into an MP3 file with its tags and cover inside ([Id3Tag]): Android decodes the Ogg
 * ([MediaExtractor] and [MediaCodec], the same decoder the tablet plays it with), the LAME MP3 encoder makes the MP3, and the tag
 * is written first. The result goes to a file the copy ([ZemerNasCopy]) then checks and uploads.
 *
 * Android has no MP3 encoder of its own, so this needs the LAME wrapper library `com.github.naman14:TAndroidLame` (see
 * `app/build.gradle.kts`). Its classes are looked up by name when first needed, so a wrong or missing library can never stop the app
 * from building or starting: [problem] says why MP3 is not available and the copy then copies the original Ogg files as before.
 *
 * 256 kbps constant bit rate on purpose: a variable-rate file needs a header that this wrapper does not write, and without it
 * players show a wrong length and seek badly. Ogg to MP3 is lossy to lossy, so the rate is kept high. The empty summary frame
 * LAME leaves at the start (it is only filled in by a call the wrapper doesn't make) is left out ([Mp3Head]).
 *
 * The wrapper has ONE encoder for the whole app (its native code keeps it in a single global, read Dec 15 from
 * naman14/TAndroidLame `AndroidLame.c`), and closing it twice, or using it after closing, frees memory twice and would crash the app
 * in native code, where no Kotlin `catch` helps. So [Encoder] allows one open encoder at a time ([Encoder.open] waits for nothing:
 * it fails instead) and closes each one exactly once.
 *
 * Runs at background priority (the cameras come first on this tablet), one song at a time, and every problem becomes a [Failed]
 * (or [Cancelled] when the copy was stopped); nothing else is thrown.
 *
 * The "decoder stopped answering" timer ([STALL_MS]) counts only time the tablet was awake ([SystemClock.uptimeMillis]). It used to count
 * time asleep too, so a tablet that slept for 20 s in the middle of a song (screen off) failed that song as if the decoder had hung.
 *
 * Dec 16: "there is no audio in the file" now says what the decoder did find (no tracks at all, or which types of track), the file's
 * size ([noAudioText]) and, from its first bytes, what kind of file it looks like ([AudioSniff]). Many songs failed that way in one second
 * each in a Recopy as MP3 run, and the bare message could not say whether the files are empty, cut short, not Ogg at all, or in a form
 * this tablet's extractor doesn't read.
 *
 * Dec 16 (later): the log then showed the failing files are 1 to 8 MB, so not empty or cut short, and that the extractor found NO tracks in
 * them. The extractor is first given the song's address ([Uri]); when that finds no audio track it is tried again with a file descriptor
 * of the same song, and then with a copy of the song in the app's cache folder ([findAudio]). A song that opens one of those ways is
 * converted as usual (and the log says which way it was); one that opens none still ends as "there is no audio in the file", now saying
 * all three ways were tried. This is a guess at a cause, not a known one: it only acts on songs that would have failed anyway.
 */
object Mp3Convert {
    /** The song couldn't be turned into an MP3. The copy then copies the original file instead. [encoder] is true when the cause is the encoder library. */
    class Failed(message: String, val encoder: Boolean = false, cause: Throwable? = null) : IOException(message, cause)

    /** The copy was stopped (switched off, or Shabbos began). */
    class Cancelled : IOException("Cancelled")

    const val KBPS = 256
    private const val QUALITY = 5
    private const val FRAMES_PER_CALL = 4096
    private const val STALL_MS = 20_000L
    private const val POLL_US = 10_000L

    /** At least this share of the song's length must come out of the decoder, else the MP3 would be cut short and is not used. */
    private const val MIN_SHARE = 0.97
    private const val BUILDER = "com.naman14.androidlame.LameBuilder"
    private const val LAME = "com.naman14.androidlame.AndroidLame"

    /** How many songs opened a second or third way get a line in the log in one run of the app (so the log isn't flooded). */
    private const val RESCUE_LOGS = 5

    @Volatile private var probed = false
    @Volatile private var probeResult: String? = null
    @Volatile private var rescueLogged = 0

    /** null when the encoder library is in the app and starts; else a short reason. Asked once for each run of the app. */
    fun problem(): String? {
        if (!probed) {
            synchronized(this) {
                if (!probed) {
                    try {
                        Encoder.open(44100).close()
                        probeResult = null
                        probed = true
                    } catch (e: Failed) {
                        // Only a problem with the library itself is remembered; "in use" is asked again next time.
                        if (e.encoder) {
                            probeResult = e.message ?: "unknown reason"
                            probed = true
                        }
                    }
                }
            }
        }
        return probeResult
    }

    /** What the first bytes of [source] look like ([AudioSniff]), or "" when they can't be read. Never throws. */
    private fun looksLike(context: Context, source: Uri): String = try {
        context.contentResolver.openInputStream(source)?.use { ins ->
            val b = ByteArray(16)
            var n = 0
            while (n < b.size) {
                val r = ins.read(b, n, b.size - n)
                if (r < 0) break
                n += r
            }
            AudioSniff.kind(b, n)
        }.orEmpty()
    } catch (_: Exception) {
        ""
    }

    /**
     * The words for a file with no audio track: how many tracks the extractor found, their types when there are some, the file's size
     * as the tablet reports it (an empty or cut-off file shows as 0 or a few KB) and what its first bytes look like. Never throws.
     */
    internal fun noAudioText(context: Context, source: Uri, trackCount: Int, types: List<String>): String {
        val size = try {
            context.contentResolver.openAssetFileDescriptor(source, "r")?.use { it.length } ?: -1L
        } catch (_: Exception) {
            -1L
        }
        val found = if (trackCount <= 0) "the decoder found no tracks in it" else "it has $trackCount track(s), none of them audio (" + types.joinToString() + ")"
        val kind = looksLike(context, source)
        return "there is no audio in the file: $found" + (if (size >= 0L) ", ${size / 1024} KB" else "") + (if (kind.isNotEmpty()) ", it looks like $kind" else "")
    }

    /**
     * Decodes [source] and writes the MP3 (tag, then audio) to [out]. [cancelled] is asked often; true stops with [Cancelled].
     * Throws [Failed] when anything goes wrong, including a song that decodes much shorter than it should.
     */
    fun convert(context: Context, source: Uri, tag: Id3Tag.Fields, cover: ByteArray?, out: File, cancelled: () -> Boolean) {
        val tid = Process.myTid()
        val oldPriority = try { Process.getThreadPriority(tid) } catch (_: Exception) { Process.THREAD_PRIORITY_DEFAULT }
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        } catch (_: Exception) {
        }
        try {
            decodeAndEncode(context, source, tag, cover, out, cancelled)
        } catch (e: Failed) {
            throw e
        } catch (e: Cancelled) {
            throw e
        } catch (e: Exception) {
            throw Failed(e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""), false, e)
        } catch (e: LinkageError) {
            throw Failed("the MP3 encoder couldn't load (" + e.javaClass.simpleName + ")", true, e)
        } catch (e: OutOfMemoryError) {
            throw Failed("out of memory", false, e)
        } finally {
            try {
                Process.setThreadPriority(oldPriority)
            } catch (_: Exception) {
            }
        }
    }

    /** The audio track [extractor] found, already selected, with the types of every track it saw; format is null when there is none. */
    private class Found(val format: MediaFormat?, val seen: List<String>)

    private fun scan(extractor: MediaExtractor): Found {
        val seen = ArrayList<String>()
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            val type = f.getString(MediaFormat.KEY_MIME) ?: ""
            seen += type.ifBlank { "unknown" }
            if (type.startsWith("audio/")) {
                extractor.selectTrack(i)
                return Found(f, seen)
            }
        }
        return Found(null, seen)
    }

    /** Which way the extractor was given the song. */
    private enum class Way(val text: String) { ADDRESS("its address"), DESCRIPTOR("a file descriptor"), COPY("a copy in the cache") }

    /** What [findAudio] opened: the extractor to read from, the audio track, the way that worked, and the copy to delete afterwards (if one was made). */
    private class Opened(val extractor: MediaExtractor, val found: Found, val way: Way, val copy: File?)

    /**
     * Opens [source] for reading its audio. First by its address, as always. When that finds no audio track the song is tried again through
     * a file descriptor (`openAssetFileDescriptor`), and then from a copy in the app's cache folder; the first way that finds an audio track
     * wins. Only a song that found no audio the first way goes further, so a song that opened before behaves exactly as before. When no way
     * finds audio the last extractor is returned with `found.format == null`. The caller releases [Opened.extractor] and deletes
     * [Opened.copy]. If the first open throws, its extractor is released here and the error goes on to the caller (a [Failed] there).
     */
    private fun findAudio(context: Context, source: Uri): Opened {
        var extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, source, null)
        } catch (e: Throwable) {
            try { extractor.release() } catch (_: Throwable) {}
            throw e
        }
        var found = scan(extractor)
        if (found.format != null) return Opened(extractor, found, Way.ADDRESS, null)

        // The next way: a new extractor for each, so a half-open one never carries over. [extractor] is the last one tried.
        fun again(open: (MediaExtractor) -> Unit): Boolean {
            val next = MediaExtractor()
            try {
                open(next)
            } catch (_: Exception) {
                try { next.release() } catch (_: Throwable) {}
                return false
            }
            try { extractor.release() } catch (_: Throwable) {}
            extractor = next
            found = scan(next)
            return found.format != null
        }

        val viaDescriptor = again { ex ->
            val afd = context.contentResolver.openAssetFileDescriptor(source, "r") ?: throw IOException("no descriptor")
            afd.use {
                // A length of -1 means "unknown": the whole file from its start.
                if (it.length >= 0L) ex.setDataSource(it.fileDescriptor, it.startOffset, it.length) else ex.setDataSource(it.fileDescriptor)
            }
        }
        if (viaDescriptor) return Opened(extractor, found, Way.DESCRIPTOR, null)

        var copy: File? = null
        val viaCopy = again { ex ->
            val f = File(context.cacheDir, "mp3src_" + System.nanoTime())
            copy = f
            val ins = context.contentResolver.openInputStream(source) ?: throw IOException("can't open")
            ins.use { i -> FileOutputStream(f).use { o -> i.copyTo(o, 64 * 1024) } }
            ex.setDataSource(f.path)
        }
        if (viaCopy) return Opened(extractor, found, Way.COPY, copy)
        // Nothing found audio. The last extractor goes back so its track count can be said; a copy that was made is not needed.
        try { copy?.delete() } catch (_: Exception) {}
        return Opened(extractor, found, Way.COPY, null)
    }

    private fun decodeAndEncode(context: Context, source: Uri, tag: Id3Tag.Fields, cover: ByteArray?, out: File, cancelled: () -> Boolean) {
        var extractor: MediaExtractor? = null
        var copy: File? = null
        var codec: MediaCodec? = null
        var pump: Pump? = null
        try {
            val opened = findAudio(context, source)
            extractor = opened.extractor
            copy = opened.copy
            val format = opened.found.format
                ?: throw Failed(noAudioText(context, source, opened.extractor.trackCount, opened.found.seen) +
                    "; also tried it through a file descriptor and from a copy in the cache")
            if (opened.way != Way.ADDRESS && rescueLogged < RESCUE_LOGS) {
                rescueLogged++
                EventLog.log("ZemerNAS", "A song found no audio by its address and opened through " + opened.way.text)
            }
            val ex = opened.extractor
            val mime = format.getString(MediaFormat.KEY_MIME) ?: throw Failed("unknown audio type")
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            if (channels < 1) throw Failed("no audio channels")
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            val dec = MediaCodec.createDecoderByType(mime)
            codec = dec
            dec.configure(format, null, null, 0)
            dec.start()

            val info = MediaCodec.BufferInfo()
            var isFloat = false
            var inputDone = false
            var outputDone = false
            // Awake time only: time the tablet slept is not the decoder hanging.
            var lastProgress = SystemClock.uptimeMillis()
            BufferedOutputStream(FileOutputStream(out), 64 * 1024).use { os ->
                os.write(Id3Tag.build(tag, cover))
                while (!outputDone) {
                    if (cancelled()) throw Cancelled()
                    if (SystemClock.uptimeMillis() - lastProgress > STALL_MS) throw Failed("the decoder stopped answering")
                    if (!inputDone) {
                        val i = dec.dequeueInputBuffer(POLL_US)
                        if (i >= 0) {
                            val buf = dec.getInputBuffer(i) ?: throw Failed("no decoder input buffer")
                            val n = ex.readSampleData(buf, 0)
                            if (n < 0) {
                                dec.queueInputBuffer(i, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                dec.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                                ex.advance()
                            }
                            lastProgress = SystemClock.uptimeMillis()
                        }
                    }
                    val o = dec.dequeueOutputBuffer(info, POLL_US)
                    if (o >= 0) {
                        if (info.size > 0) {
                            val buf = dec.getOutputBuffer(o) ?: throw Failed("no decoder output buffer")
                            val p = pump ?: Pump(os, rate).also { pump = it }
                            p.push(buf, info.offset, info.size, channels, isFloat)
                        }
                        dec.releaseOutputBuffer(o, false)
                        lastProgress = SystemClock.uptimeMillis()
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    } else if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val nf = dec.outputFormat
                        val newRate = nf.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        if (pump != null && newRate != rate) throw Failed("the sample rate changed in the middle of the song")
                        rate = newRate
                        channels = nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        if (channels < 1) throw Failed("no audio channels")
                        isFloat = nf.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            nf.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        lastProgress = SystemClock.uptimeMillis()
                    }
                }
                val p = pump ?: throw Failed("nothing was decoded")
                p.finish()
                if (p.frames <= 0) throw Failed("nothing was decoded")
                if (durationUs > 0) {
                    val expected = durationUs / 1_000_000.0 * rate
                    if (p.frames < expected * MIN_SHARE) throw Failed("only ${p.frames} of about ${expected.toLong()} samples were decoded")
                }
            }
        } finally {
            try { pump?.close() } catch (_: Throwable) {}
            try { codec?.stop() } catch (_: Throwable) {}
            try { codec?.release() } catch (_: Throwable) {}
            try { extractor?.release() } catch (_: Throwable) {}
            try { copy?.delete() } catch (_: Throwable) {}
        }
    }

    /** Takes decoded sound, makes it stereo, hands it to the encoder a piece at a time and writes what comes out. */
    private class Pump(os: OutputStream, rate: Int) {
        private val sink = Mp3Head.Filter(os)
        private val stereo = ShortArray(FRAMES_PER_CALL * 2)
        // LAME needs room for 1.25 x the samples plus 7200 bytes.
        private val mp3 = ByteArray((FRAMES_PER_CALL * 1.25).toInt() + 7200)
        // Last: once it is open nothing else here can fail, so it is always closed by [close].
        private val encoder = Encoder.open(rate)

        /** Sample frames (one sample per channel) decoded so far. */
        var frames = 0L

        fun push(buf: ByteBuffer, offset: Int, size: Int, channels: Int, isFloat: Boolean) {
            val bytesPer = if (isFloat) 4 else 2
            val total = size / (bytesPer * channels)
            buf.order(ByteOrder.LITTLE_ENDIAN)
            var done = 0
            while (done < total) {
                val n = minOf(FRAMES_PER_CALL, total - done)
                for (f in 0 until n) {
                    val at = offset + (done + f) * channels * bytesPer
                    val left = sample(buf, at, isFloat)
                    // One channel is played on both sides; more than two keep the first two.
                    val right = if (channels > 1) sample(buf, at + bytesPer, isFloat) else left
                    stereo[2 * f] = left
                    stereo[2 * f + 1] = right
                }
                val bytes = encoder.encode(stereo, n, mp3)
                if (bytes > 0) sink.write(mp3, 0, bytes)
                done += n
            }
            frames += total
        }

        fun finish() {
            val bytes = encoder.flush(mp3)
            if (bytes > 0) sink.write(mp3, 0, bytes)
            sink.finish()
        }

        fun close() = encoder.close()

        private fun sample(buf: ByteBuffer, at: Int, isFloat: Boolean): Short =
            if (isFloat) (buf.getFloat(at).coerceIn(-1f, 1f) * 32767f).toInt().toShort() else buf.getShort(at)
    }

    /**
     * The LAME wrapper, reached by name (see the class comment). One open at a time ([busy]); [close] is safe to call more than once
     * and only reaches the native code the first time; nothing reaches it after that.
     */
    private class Encoder private constructor(
        private val lame: Any,
        private val mEncode: Method,
        private val mFlush: Method,
        private val mClose: Method,
    ) {
        private var closed = false

        /** [frames] = samples per channel in [pcm] (left, right, left, right ...). Returns the bytes written to [out]. */
        fun encode(pcm: ShortArray, frames: Int, out: ByteArray): Int = call(mEncode, pcm, frames, out)

        fun flush(out: ByteArray): Int = call(mFlush, out)

        fun close() {
            synchronized(LOCK) {
                if (closed) return
                closed = true
                try { mClose.invoke(lame) } catch (_: Throwable) {}
                busy = false
            }
        }

        private fun call(m: Method, vararg args: Any): Int {
            if (closed) throw Failed("the MP3 encoder was already closed", true)
            val r = try {
                m.invoke(lame, *args)
            } catch (e: InvocationTargetException) {
                val t = e.targetException
                throw Failed("MP3 encoder error (" + (t?.javaClass?.simpleName ?: "unknown") + ")", true, t)
            }
            val n = (r as? Number)?.toInt() ?: throw Failed("the MP3 encoder gave no answer", true)
            if (n < 0) throw Failed("MP3 encoder error $n", true)
            return n
        }

        companion object {
            private val LOCK = Any()

            /** True while an encoder is open: the wrapper has only one, shared by everything in the app. */
            private var busy = false

            fun open(rate: Int): Encoder {
                synchronized(LOCK) {
                    if (busy) throw Failed("the MP3 encoder is already in use", false)
                    val e = start(rate)
                    busy = true
                    return e
                }
            }

            private fun start(rate: Int): Encoder {
                try {
                    val int = Int::class.javaPrimitiveType!!
                    val builderClass = Class.forName(BUILDER)
                    // Everything is looked up before the native encoder is made, so a missing name can't leave one open (and leaked).
                    // Public names in TAndroidLame 1.1 (AndroidLame.java): encodeBufferInterLeaved, with a capital L. The lower-case
                    // encodeBufferInterleaved is the private native method behind it, which getMethod can't see.
                    val lameClass = Class.forName(LAME)
                    val encode = lameClass.getMethod("encodeBufferInterLeaved", ShortArray::class.java, int, ByteArray::class.java)
                    val flush = lameClass.getMethod("flush", ByteArray::class.java)
                    val close = lameClass.getMethod("close")
                    val build = builderClass.getMethod("build")
                    val builder = builderClass.getConstructor().newInstance()
                    builderClass.getMethod("setInSampleRate", int).invoke(builder, rate)
                    builderClass.getMethod("setOutChannels", int).invoke(builder, 2)
                    builderClass.getMethod("setOutBitrate", int).invoke(builder, KBPS)
                    builderClass.getMethod("setQuality", int).invoke(builder, QUALITY)
                    val modeClass = Class.forName("$BUILDER\$Mode")
                    val joint = modeClass.enumConstants?.firstOrNull { (it as Enum<*>).name == "JSTEREO" }
                        ?: throw Failed("the MP3 encoder has no joint-stereo mode", true)
                    builderClass.getMethod("setMode", modeClass).invoke(builder, joint)
                    val lame = build.invoke(builder) ?: throw Failed("the MP3 encoder didn't start", true)
                    return Encoder(lame, encode, flush, close)
                } catch (e: Failed) {
                    throw e
                } catch (e: InvocationTargetException) {
                    // Thrown inside the library, e.g. its native part isn't there for this tablet's processor.
                    val t = e.targetException ?: e
                    throw Failed("the MP3 encoder couldn't start (" + t.javaClass.simpleName + ")", true, t)
                } catch (e: ReflectiveOperationException) {
                    throw Failed("the MP3 encoder isn't in this build (" + e.javaClass.simpleName + ")", true, e)
                } catch (e: LinkageError) {
                    throw Failed("the MP3 encoder couldn't load (" + e.javaClass.simpleName + ")", true, e)
                } catch (e: RuntimeException) {
                    throw Failed("the MP3 encoder couldn't start (" + e.javaClass.simpleName + ")", true, e)
                }
            }
        }
    }
}
