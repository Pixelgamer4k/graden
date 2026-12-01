package com.graden.editor

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * A file's sound for drawing: [WaveformCache.FINE_PER_SEC] values a second of its loudest moment ([peak]) and of how
 * loud it is on the whole ([rms]).
 */
class Wave(val peak: ByteArray, val rms: ByteArray) {
    /** Both again with only the loudest of every [COARSE] values, for graphs of long stretches. */
    val peakCoarse by lazy { coarse(peak) }
    val rmsCoarse by lazy { coarse(rms) }

    private fun coarse(d: ByteArray) = ByteArray((d.size + COARSE - 1) / COARSE) { k ->
        var m = 0
        for (i in k * COARSE until minOf(d.size, (k + 1) * COARSE)) m = maxOf(m, d[i].toInt() and 0xFF)
        m.toByte()
    }

    companion object { const val COARSE = 32 }
}

/**
 * Audio peaks for drawing waveforms: one byte per 1/[PEAKS_PER_SEC] s, built once per file
 * in the background by decoding its audio track, then kept on disk.
 */
class WaveformCache(private val context: Context) {
    /** Bumped on the main thread when a waveform becomes available; read it in draw to redraw. */
    var version by mutableIntStateOf(0)
        private set

    private val dir = File(context.filesDir, "waves").apply { mkdirs() }
    // Keyed by the file, since asset ids repeat from one project to the next.
    private val peaks = ConcurrentHashMap<String, ByteArray>()
    private val requested = HashSet<String>()
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "waveform").apply { isDaemon = true; priority = Thread.MIN_PRIORITY + 1 } }
    private val main = Handler(Looper.getMainLooper())

    private val fine = ConcurrentHashMap<String, Wave>()

    /** The loudest moments, [PEAKS_PER_SEC] a second (measuring: pauses, ducking, normalizing). */
    fun get(a: MediaAsset): ByteArray? = peaks[a.uri]

    /** The same sound in full detail, for graphs. */
    fun wave(a: MediaAsset): Wave? = fine[a.uri]

    fun request(a: MediaAsset) {
        if (!a.hasAudio || !requested.add(a.uri)) return
        worker.execute {
            val name = "${a.uri.hashCode().toUInt()}_${a.durationUs}"
            val f = File(dir, "$name.wave")
            val data = if (f.exists()) f.readBytes() else build(Uri.parse(a.uri))?.also {
                f.writeBytes(it)
                File(dir, "$name.pk").delete() // the coarser file of earlier versions
            }
            if (data != null && data.size >= 2) {
                // Peak and average, one after the other.
                val n = data.size / 2
                val w = Wave(ByteArray(n) { data[it * 2] }, ByteArray(n) { data[it * 2 + 1] })
                val per = FINE_PER_SEC / PEAKS_PER_SEC
                fine[a.uri] = w
                peaks[a.uri] = ByteArray(n / per) { k -> (0 until per).maxOf { w.peak[k * per + it].toInt() and 0xFF }.toByte() }
                main.post { version++ }
            }
        }
    }

    private fun build(uri: Uri): ByteArray? {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(context, uri, null)
            var format: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    ex.selectTrack(i)
                    format = f
                    break
                }
            }
            val f = format ?: return null
            AudioCodecs.prepare(f)
            codec = AudioCodecs.decoder(f.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(f, null, null, 0)
            codec.start()
            var rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val out = ByteArrayOutputStream()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var peak = 0
            var sum = 0.0
            var inBucket = 0
            var frame = 0L
            var bucketEnd = 0L
            var idle = 0
            while (idle < 500) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(5000)
                    if (i >= 0) {
                        val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 5000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    rate = codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else if (o >= 0) {
                    idle = 0
                    if (bucketEnd == 0L) bucketEnd = (rate / FINE_PER_SEC).toLong()
                    val pcm = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
                    val frames = info.size / 2 / channels
                    var k = 0
                    // Every channel counts, so a sound on one side only is seen too.
                    for (n in 0 until frames) {
                        var v = 0
                        for (ch in 0 until channels) v = maxOf(v, abs(pcm.get(k++).toInt()))
                        if (v > peak) peak = v
                        sum += v.toDouble() * v
                        inBucket++
                        if (++frame >= bucketEnd) {
                            out.write(minOf(255, peak * 255 / 32768))
                            out.write(minOf(255, (sqrt(sum / inBucket) * 255 / 32768).toInt()))
                            peak = 0; sum = 0.0; inBucket = 0
                            // Counted from the start, so a rate that does not divide evenly never drifts.
                            bucketEnd = (out.size() / 2 + 1L) * rate / FINE_PER_SEC
                        }
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                } else idle++
            }
            return out.toByteArray()
        } catch (e: Exception) {
            return null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            ex.release()
        }
    }

    companion object {
        const val PEAKS_PER_SEC = 50
        const val FINE_PER_SEC = 300
    }
}
