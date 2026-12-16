package app.camdeck.music

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Process
import android.os.SystemClock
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
 * players show a wrong length and seek badly. Ogg to MP3 is lossy to lossy, so the rate is kept high.
 *
 * Runs at background priority (the cameras come first on this tablet), one song at a time, and every problem becomes a [Failed]
 * (or [Cancelled] when the copy was stopped); nothing else is thrown.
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

    @Volatile private var probed = false
    @Volatile private var probeResult: String? = null

    /** null when the encoder library is in the app and starts; else a short reason. Asked once for each run of the app. */
    fun problem(): String? {
        if (!probed) {
            synchronized(this) {
                if (!probed) {
                    probeResult = try {
                        Encoder.open(44100).close()
                        null
                    } catch (e: Failed) {
                        e.message ?: "unknown reason"
                    }
                    probed = true
                }
            }
        }
        return probeResult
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

    private fun decodeAndEncode(context: Context, source: Uri, tag: Id3Tag.Fields, cover: ByteArray?, out: File, cancelled: () -> Boolean) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var pump: Pump? = null
        try {
            extractor.setDataSource(context, source, null)
            var found: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) {
                    extractor.selectTrack(i)
                    found = f
                    break
                }
            }
            val format = found ?: throw Failed("there is no audio in the file")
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
            var lastProgress = SystemClock.elapsedRealtime()
            BufferedOutputStream(FileOutputStream(out), 64 * 1024).use { os ->
                os.write(Id3Tag.build(tag, cover))
                while (!outputDone) {
                    if (cancelled()) throw Cancelled()
                    if (SystemClock.elapsedRealtime() - lastProgress > STALL_MS) throw Failed("the decoder stopped answering")
                    if (!inputDone) {
                        val i = dec.dequeueInputBuffer(POLL_US)
                        if (i >= 0) {
                            val buf = dec.getInputBuffer(i) ?: throw Failed("no decoder input buffer")
                            val n = extractor.readSampleData(buf, 0)
                            if (n < 0) {
                                dec.queueInputBuffer(i, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                dec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                            lastProgress = SystemClock.elapsedRealtime()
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
                        lastProgress = SystemClock.elapsedRealtime()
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
                        lastProgress = SystemClock.elapsedRealtime()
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
            try { extractor.release() } catch (_: Throwable) {}
        }
    }

    /** Takes decoded sound, makes it stereo, hands it to the encoder a piece at a time and writes what comes out. */
    private class Pump(private val os: OutputStream, rate: Int) {
        private val encoder = Encoder.open(rate)
        private val stereo = ShortArray(FRAMES_PER_CALL * 2)
        // LAME needs room for 1.25 x the samples plus 7200 bytes.
        private val mp3 = ByteArray((FRAMES_PER_CALL * 1.25).toInt() + 7200)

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
                if (bytes > 0) os.write(mp3, 0, bytes)
                done += n
            }
            frames += total
        }

        fun finish() {
            val bytes = encoder.flush(mp3)
            if (bytes > 0) os.write(mp3, 0, bytes)
        }

        fun close() = encoder.close()

        private fun sample(buf: ByteBuffer, at: Int, isFloat: Boolean): Short =
            if (isFloat) (buf.getFloat(at).coerceIn(-1f, 1f) * 32767f).toInt().toShort() else buf.getShort(at)
    }

    /** The LAME wrapper, reached by name (see the class comment). */
    private class Encoder private constructor(
        private val lame: Any,
        private val mEncode: Method,
        private val mFlush: Method,
        private val mClose: Method?,
    ) {
        /** [frames] = samples per channel in [pcm] (left, right, left, right ...). Returns the bytes written to [out]. */
        fun encode(pcm: ShortArray, frames: Int, out: ByteArray): Int = call(mEncode, pcm, frames, out)

        fun flush(out: ByteArray): Int = call(mFlush, out)

        fun close() {
            try { mClose?.invoke(lame) } catch (_: Throwable) {}
        }

        private fun call(m: Method, vararg args: Any): Int {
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
            fun open(rate: Int): Encoder {
                try {
                    val int = Int::class.javaPrimitiveType!!
                    val builderClass = Class.forName(BUILDER)
                    val builder = builderClass.getConstructor().newInstance()
                    builderClass.getMethod("setInSampleRate", int).invoke(builder, rate)
                    builderClass.getMethod("setOutChannels", int).invoke(builder, 2)
                    builderClass.getMethod("setOutBitrate", int).invoke(builder, KBPS)
                    builderClass.getMethod("setQuality", int).invoke(builder, QUALITY)
                    val modeClass = Class.forName("$BUILDER\$Mode")
                    val joint = modeClass.enumConstants?.firstOrNull { (it as Enum<*>).name == "JSTEREO" }
                        ?: throw Failed("the MP3 encoder has no joint-stereo mode", true)
                    builderClass.getMethod("setMode", modeClass).invoke(builder, joint)
                    val lame = builderClass.getMethod("build").invoke(builder) ?: throw Failed("the MP3 encoder didn't start", true)
                    val c = lame.javaClass
                    val close = try { c.getMethod("close") } catch (_: NoSuchMethodException) { null }
                    return Encoder(
                        lame,
                        c.getMethod("encodeBufferInterleaved", ShortArray::class.java, int, ByteArray::class.java),
                        c.getMethod("flush", ByteArray::class.java),
                        close,
                    )
                } catch (e: Failed) {
                    throw e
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
