package com.graden.editor.export

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.graden.editor.Clip
import com.graden.editor.MediaAsset
import com.graden.editor.Snd
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * One clip's sound as it is heard on the timeline: the source range it plays (lengthened into a crossfade where there
 * is one), where that starts, at what speed and pitch, and the gain at every moment.
 */
private class Segment(
    val path: String,
    val asset: MediaAsset,
    val clip: Clip,
    val srcIn: Long,
    val srcOut: Long,
    val startUs: Long,
    val endUs: Long,
    val fadeInFrom: Long?,
    val fadeOutFrom: Long?,
    val xfadeUs: Long,
    val norm: Float,
    val duck: FloatArray?,
    val duckRate: Int,
) {
    /** Gain at timeline time [us], exactly as the preview computes it. */
    fun gain(us: Long): Float {
        val sn: Snd = clip.snd
        if (sn.muted) return 0f
        var e = sn.volume * norm
        if (sn.fadeInUs > 0) e *= ((us - clip.startUs).toFloat() / sn.fadeInUs).coerceIn(0f, 1f)
        if (sn.fadeOutUs > 0) e *= ((clip.endUs - us).toFloat() / sn.fadeOutUs).coerceIn(0f, 1f)
        fadeInFrom?.let { e *= ((us - it).toFloat() / xfadeUs).coerceIn(0f, 1f) }
        fadeOutFrom?.let { e *= (1f - (us - it).toFloat() / xfadeUs).coerceIn(0f, 1f) }
        duck?.takeIf { it.isNotEmpty() }?.let { d ->
            val pos = (us - clip.startUs).toDouble() * duckRate / 1e6
            val i = pos.toInt().coerceIn(0, d.size - 1); val j = (i + 1).coerceAtMost(d.size - 1)
            val f = (pos - i).toFloat().coerceIn(0f, 1f)
            e *= d[i] + (d[j] - d[i]) * f
        }
        return e
    }
}

/** Every clip's sound in the project, ready to mix. */
private fun segments(p: ExportProject): List<Segment> {
    val out = ArrayList<Segment>()
    for (t in p.tracks) {
        if (t.id in p.muted) continue
        val clips = t.clips.sortedBy { it.startUs }
        for (c in clips) {
            val a = p.assets[c.assetId] ?: continue
            if (a.isImage || !(a.hasAudio || a.isAudio)) continue
            val path = p.sources[a.id] ?: continue
            var srcIn = c.inUs
            var srcOut = c.outUs
            var start = c.startUs
            var fadeInFrom: Long? = null
            var fadeOutFrom: Long? = null
            var xf = 1L
            if (t.video) {
                val tIn = c.transition?.takeIf { tr -> tr.crossfade && clips.any { it.endUs == c.startUs } }
                if (tIn != null) {
                    val pre = minOf((tIn.durationUs / 2 * c.speed).toLong(), c.inUs)
                    srcIn -= pre
                    start -= (pre / c.speed).toLong()
                    fadeInFrom = c.startUs - tIn.durationUs / 2
                    xf = tIn.durationUs
                }
                val after = clips.firstOrNull { it.startUs == c.endUs && it.transition?.crossfade == true }
                if (after != null) {
                    srcOut = minOf(a.durationUs, srcOut + (after.transition!!.durationUs / 2 * c.speed).toLong())
                    fadeOutFrom = c.endUs - after.transition.durationUs / 2
                    xf = after.transition.durationUs
                }
            }
            val end = if (c.ramp.isEmpty()) start + ((srcOut - srcIn) / c.speed).toLong() else start + (c.localOfSrc(srcOut) - c.localOfSrc(srcIn))
            out += Segment(path, a, c, srcIn, srcOut, start, end, fadeInFrom, fadeOutFrom, xf, p.normGain[c.id] ?: 1f, p.duck[c.id], p.duckRate)
        }
    }
    return out.sortedBy { it.startUs }
}

/**
 * Reads one segment's sound forwards as 48 kHz stereo float: decoded, sped up or slowed with its pitch kept (Sonic, as
 * the player does), pitch-shifted if asked, then equalised and panned as in the preview.
 */
@OptIn(UnstableApi::class)
private class SegmentReader(context: Context, val seg: Segment, private val rate: Int) {
    private val ex = MediaExtractor()
    private val dec: MediaCodec
    private var inDone = false
    private var outDone = false
    private val info = MediaCodec.BufferInfo()
    private var inRate = 48_000
    private var inCh = 2
    private var floatPcm = false
    /** How much earlier the sound is than the decoder's times say (see AudioCodecs). */
    private var shiftUs = 0L
    /** Source frames given on so far, counted from the in point: what the next ones are lined up with. */
    private var given = 0L
    private var sonic = SonicAudioProcessor()
    private var sonicOn = false
    /** Stereo frames ready to be mixed. */
    private var fifo = FloatArray(0)
    private var fifoLen = 0
    private val chain = com.graden.editor.FxChain(rate)
    /** Frames the chain delays the sound by: the first ones out are dropped, so it lines up with the picture. */
    private var skip = chain.latencyFor(seg.clip.snd.fx)

    init {
        val path = seg.path
        if (path.startsWith("content:")) ex.setDataSource(context, Uri.parse(path), null)
        else ex.setDataSource(if (path.startsWith("file:")) Uri.parse(path).path!! else path)
        val tr = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
        ex.selectTrack(tr)
        val f = ex.getTrackFormat(tr)
        inRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        inCh = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val mime = f.getString(MediaFormat.KEY_MIME)!!
        shiftUs = com.graden.editor.AudioCodecs.prepare(f)
        dec = com.graden.editor.AudioCodecs.decoder(mime)
        dec.configure(f, null, null, 0)
        dec.start()
        com.graden.editor.AudioCodecs.seek(ex, mime, seg.srcIn + shiftUs)
        setUpSonic()
    }

    /**
     * Speed, pitch and sample-rate change for the sound as it is decoded at [inRate]: a new processor each time the
     * decoder says what it really gives. (The file's own rate can differ: HE-AAC files give their core rate, half the
     * real one. A processor told to change to "nothing to do" keeps its old setting, which played such files an
     * octave low at half speed.)
     */
    private fun setUpSonic() {
        val pitch = 2.0.pow(seg.clip.snd.pitch / 12.0).toFloat()
        // A speed ramp is followed by its own resampler (see rampFeed), which also converts the rate.
        sonicOn = seg.clip.ramp.isEmpty() && (seg.clip.speed != 1f || pitch != 1f || inRate != rate)
        runCatching { sonic.reset() }
        sonic = SonicAudioProcessor()
        if (sonicOn) {
            sonic.setSpeed(seg.clip.speed)
            sonic.setPitch(pitch)
            sonic.setOutputSampleRateHz(rate)
            sonic.configure(AudioProcessor.AudioFormat(inRate, 2, C.ENCODING_PCM_16BIT))
            sonic.flush()
            // A change too small for it to make (a speed of 1.00003, say) leaves it switched off; fed then, it crashes.
            sonicOn = sonic.isActive
        }
    }

    /** Fills [n] stereo frames into [dst] (interleaved); silence once the source has ended. */
    fun read(dst: FloatArray, n: Int) {
        while (fifoLen < n && !(outDone && (!sonicOn || sonic.isEnded))) pump()
        val take = minOf(n, fifoLen)
        System.arraycopy(fifo, 0, dst, 0, take * 2)
        java.util.Arrays.fill(dst, take * 2, n * 2, 0f)
        System.arraycopy(fifo, take * 2, fifo, 0, (fifoLen - take) * 2)
        fifoLen -= take
    }

    private fun pump() {
        if (!inDone) {
            val i = dec.dequeueInputBuffer(2_000)
            if (i >= 0) {
                val n = ex.readSampleData(dec.getInputBuffer(i)!!, 0)
                if (n < 0 || ex.sampleTime > seg.srcOut + shiftUs + 100_000) {
                    dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    inDone = true
                } else {
                    dec.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                    ex.advance()
                }
            }
        }
        if (outDone) {
            if (sonicOn && !sonic.isEnded) drainSonic()
            return
        }
        val o = dec.dequeueOutputBuffer(info, 2_000)
        if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            val f = dec.outputFormat
            inRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            inCh = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
            setUpSonic()
            return
        }
        if (o < 0) return
        val buf = dec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
        buf.position(info.offset)
        buf.limit(info.offset + info.size)
        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
        // Frames of this buffer to keep: those from the segment's in point to its out point.
        val bytesPer = if (floatPcm) 4 else 2
        val frames = info.size / bytesPer / inCh
        val frameUs = 1_000_000.0 / inRate
        var first = 0
        var last = frames
        val at = info.presentationTimeUs - shiftUs
        if (at < seg.srcIn) first = ((seg.srcIn - at) / frameUs).roundToInt().coerceIn(0, frames)
        val endAt = at + (frames * frameUs).toLong()
        if (endAt > seg.srcOut) last = ((seg.srcOut - at) / frameUs).roundToInt().coerceIn(first, frames)
        if (at >= seg.srcOut) last = first
        // Where this stretch really begins; before it, anything the decoder did not give (its first frames, a hole in the
        // file) is silence, so what follows stays in its place.
        val begins = ((at - seg.srcIn) / frameUs + first).roundToInt()
        val hole = (begins - given).toInt().let { if (last > first && it > (if (given == 0L) 0 else inRate / 200)) it.coerceAtMost(inRate * 600) else 0 }
        given += hole + (last - first)
        val stereo = ShortArray((hole + last - first) * 2)
        for (f in first until last) {
            var l: Float
            var r: Float
            if (floatPcm) {
                l = buf.getFloat(info.offset + (f * inCh) * 4)
                r = if (inCh > 1) buf.getFloat(info.offset + (f * inCh + 1) * 4) else l
            } else {
                l = buf.getShort(info.offset + (f * inCh) * 2) / 32768f
                r = if (inCh > 1) buf.getShort(info.offset + (f * inCh + 1) * 2) / 32768f else l
            }
            stereo[(hole + f - first) * 2] = (l.coerceIn(-1f, 0.99997f) * 32768f).toInt().toShort()
            stereo[(hole + f - first) * 2 + 1] = (r.coerceIn(-1f, 0.99997f) * 32768f).toInt().toShort()
        }
        dec.releaseOutputBuffer(o, false)
        if (sonicOn) {
            if (stereo.isNotEmpty()) {
                val bb = ByteBuffer.allocateDirect(stereo.size * 2).order(ByteOrder.nativeOrder())
                bb.asShortBuffer().put(stereo)
                sonic.queueInput(bb)
                drainSonic()
            }
            if (eos || at >= seg.srcOut) {
                sonic.queueEndOfStream()
                outDone = true
                drainSonic()
            }
        } else if (seg.clip.ramp.isNotEmpty()) {
            val end = eos || at >= seg.srcOut
            rampFeed(FloatArray(stereo.size) { stereo[it] / 32768f }, end)
            if (end) outDone = true
        } else {
            push(FloatArray(stereo.size) { stereo[it] / 32768f })
            if (eos || at >= seg.srcOut) outDone = true
        }
        if (eos) outDone = true
    }

    // A speed ramp: the decoded sound (from the segment's in point) is read at the speed the ramp has at each moment,
    // like tape, so it speeds up and slows down with the picture.
    private var rIn = FloatArray(0)
    private var rLen = 0
    private var rBase = 0L
    private var rOut = 0L
    private val rLocal0 = seg.startUs - seg.clip.startUs
    private val rLocalEnd = seg.endUs - seg.clip.startUs

    private fun rampFeed(f: FloatArray, last: Boolean) {
        val add = f.size / 2
        if ((rLen + add) * 2 > rIn.size) rIn = rIn.copyOf(maxOf(rIn.size * 2, (rLen + add) * 2 + 8192))
        System.arraycopy(f, 0, rIn, rLen * 2, f.size)
        rLen += add
        var out = FloatArray(maxOf(4096, add * 4) * 2)
        var n = 0
        var keepFrom = rLen
        while (true) {
            if (n * 2 + 2 > out.size) out = out.copyOf(out.size * 2)
            val local = rLocal0 + (rOut * 1_000_000L / rate)
            if (local >= rLocalEnd) break
            val pos = (seg.clip.srcAt(local) - seg.srcIn).toDouble() * inRate / 1e6 - rBase
            val i = kotlin.math.floor(pos).toInt()
            if (i + 1 >= rLen && !last) { keepFrom = (i - 1).coerceIn(0, rLen); break }
            val a = i.coerceIn(0, maxOf(rLen - 1, 0)); val b = (i + 1).coerceIn(0, maxOf(rLen - 1, 0))
            val t = (pos - i).toFloat().coerceIn(0f, 1f)
            if (rLen > 0 && i >= 0 && i < rLen) {
                out[n * 2] = rIn[a * 2] + (rIn[b * 2] - rIn[a * 2]) * t
                out[n * 2 + 1] = rIn[a * 2 + 1] + (rIn[b * 2 + 1] - rIn[a * 2 + 1]) * t
            }
            n++; rOut++
            keepFrom = (i - 1).coerceIn(0, rLen)
        }
        // What has been read past is let go.
        if (keepFrom > 0) {
            System.arraycopy(rIn, keepFrom * 2, rIn, 0, (rLen - keepFrom) * 2)
            rLen -= keepFrom
            rBase += keepFrom
        }
        if (n > 0) push(out.copyOf(n * 2))
    }

    private fun drainSonic() {
        val out = sonic.output
        if (!out.hasRemaining()) return
        val s = out.order(ByteOrder.nativeOrder()).asShortBuffer()
        val f = FloatArray(s.remaining())
        for (i in f.indices) f[i] = s.get() / 32768f
        push(f)
    }

    private fun push(input: FloatArray) {
        val sn = seg.clip.snd
        var stereo = input
        val n0 = stereo.size / 2
        chain.process(stereo, n0, sn.bass, sn.mid, sn.treble, sn.pan, sn.fx, monoSource = inCh == 1)
        if (skip > 0) {
            val drop = minOf(skip, n0)
            skip -= drop
            stereo = stereo.copyOfRange(drop * 2, stereo.size)
        }
        val frames = stereo.size / 2
        if ((fifoLen + frames) * 2 > fifo.size) fifo = fifo.copyOf(maxOf(fifo.size * 2, (fifoLen + frames) * 2 + 8192))
        System.arraycopy(stereo, 0, fifo, fifoLen * 2, stereo.size)
        fifoLen += frames
    }

    fun release() {
        runCatching { dec.stop() }
        runCatching { dec.release() }
        runCatching { ex.release() }
        runCatching { sonic.reset() }
    }
}

/** Integrated loudness (ITU-R BS.1770-4 / EBU R128): K-weighting, 400 ms blocks overlapping by 75%, two gates. */
private class Loudness(rate: Int) {
    private val pre = DoubleArray(5)
    private val rlb = DoubleArray(5)
    private val zs = Array(2) { DoubleArray(4) }
    private val blocks = ArrayList<Double>()
    private val step = rate / 10
    private val acc = DoubleArray(4)
    private var inStep = 0
    private var stepIndex = 0

    init {
        // The standard's coefficients, designed for any rate (Brecht De Man's formulation).
        val fs = rate.toDouble()
        run {
            val f0 = 1681.974450955533; val g = 3.999843853973347; val q = 0.7071752369554196
            val k = kotlin.math.tan(PI * f0 / fs); val vh = 10.0.pow(g / 20); val vb = vh.pow(0.4996667741545416)
            val a0 = 1 + k / q + k * k
            pre[0] = (vh + vb * k / q + k * k) / a0; pre[1] = 2 * (k * k - vh) / a0; pre[2] = (vh - vb * k / q + k * k) / a0
            pre[3] = 2 * (k * k - 1) / a0; pre[4] = (1 - k / q + k * k) / a0
        }
        run {
            val f0 = 38.13547087602444; val q = 0.5003270373238773
            val k = kotlin.math.tan(PI * f0 / fs)
            val a0 = 1 + k / q + k * k
            rlb[0] = 1.0; rlb[1] = -2.0; rlb[2] = 1.0
            rlb[3] = 2 * (k * k - 1) / a0; rlb[4] = (1 - k / q + k * k) / a0
        }
    }

    fun add(x: FloatArray, frames: Int) {
        for (f in 0 until frames) {
            var sum = 0.0
            for (c in 0..1) {
                val z = zs[c]
                var v = x[f * 2 + c].toDouble()
                var y = pre[0] * v + z[0]; z[0] = pre[1] * v - pre[3] * y + z[1]; z[1] = pre[2] * v - pre[4] * y; v = y
                y = rlb[0] * v + z[2]; z[2] = rlb[1] * v - rlb[3] * y + z[3]; z[3] = rlb[2] * v - rlb[4] * y
                sum += y * y
            }
            acc[stepIndex % 4] += sum
            if (++inStep == step) {
                inStep = 0
                stepIndex++
                if (stepIndex >= 4) blocks += acc.sum() / (step * 4)
                acc[stepIndex % 4] = 0.0
            }
        }
    }

    /** Integrated loudness in LUFS, or null if the mix is silent. */
    fun integrated(): Double? {
        fun lufs(ms: Double) = -0.691 + 10 * log10(ms)
        val abs = blocks.filter { it > 0 && lufs(it) > -70 }
        if (abs.isEmpty()) return null
        val rel = lufs(abs.average()) - 10
        val gated = abs.filter { lufs(it) > rel }
        return if (gated.isEmpty()) null else lufs(gated.average())
    }
}

/**
 * Mixes the project's sound into AAC, written to [out] as (time, flags, size, bytes) records; returns the stream's
 * format, or null if there is no sound at all. With [loudnessTarget] the mix is measured first and brought to it.
 */
@OptIn(UnstableApi::class)
fun mixAudio(
    context: Context, p: ExportProject, bitrate: Int, rate: Int, loudnessTarget: Float?, out: File,
    progress: (Float) -> Unit, cancelled: () -> Boolean,
): MediaFormat? {
    val segs = segments(p)
    if (segs.isEmpty() || p.totalUs <= 0) return null
    val totalFrames = (p.totalUs * rate / 1_000_000L).toInt()

    /** Runs the mix once, handing each chunk to [sink]. */
    fun run(gainDb: Double, share: Float, offset: Float, sink: (FloatArray, Int, Long) -> Unit) {
        val gain = 10.0.pow(gainDb / 20).toFloat()
        val chunk = 4800
        val mix = FloatArray(chunk * 2)
        val tmp = FloatArray(chunk * 2)
        val open = HashMap<Segment, SegmentReader>()
        var next = 0
        var pos = 0
        try {
            while (pos < totalFrames) {
                if (cancelled()) return
                val n = minOf(chunk, totalFrames - pos)
                val t0 = pos * 1_000_000L / rate
                val t1 = (pos + n) * 1_000_000L / rate
                while (next < segs.size && segs[next].startUs < t1) {
                    val s = segs[next++]
                    if (s.endUs > t0) runCatching { SegmentReader(context, s, rate) }.getOrNull()?.let { open[s] = it }
                }
                java.util.Arrays.fill(mix, 0f)
                for ((s, r) in open) {
                    // Where in this chunk the segment's sound begins (it starts at s.startUs on the timeline).
                    val from = (((s.startUs - t0) * rate) / 1_000_000L).toInt().coerceIn(0, n)
                    val to = (((s.endUs - t0) * rate) / 1_000_000L).toInt().coerceIn(from, n)
                    if (to <= from) continue
                    r.read(tmp, to - from)
                    for (f in from until to) {
                        val us = t0 + f * 1_000_000L / rate
                        val g = s.gain(us)
                        mix[f * 2] += tmp[(f - from) * 2] * g
                        mix[f * 2 + 1] += tmp[(f - from) * 2 + 1] * g
                    }
                }
                for ((s, r) in open.entries.toList()) if (s.endUs <= t1) { r.release(); open.remove(s) }
                if (gain != 1f) for (i in 0 until n * 2) mix[i] *= gain
                sink(mix, n, t0)
                pos += n
                progress(offset + share * pos / totalFrames)
            }
        } finally {
            open.values.forEach { it.release() }
        }
    }

    var gainDb = 0.0
    if (loudnessTarget != null) {
        val meter = Loudness(rate)
        run(0.0, 0.3f, 0f) { m, n, _ -> meter.add(m, n) }
        if (cancelled()) return null
        meter.integrated()?.let { gainDb = (loudnessTarget - it).coerceIn(-30.0, 30.0) }
    }

    val leadIn = com.graden.editor.AudioCodecs.leadIn(rate, 2)
    val enc = com.graden.editor.AudioCodecs.aacEncoder()
    val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 2).apply {
        setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4800 * 4 * 2)
    }
    enc.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
    enc.start()
    var outFormat: MediaFormat? = null
    val info = MediaCodec.BufferInfo()
    DataOutputStream(out.outputStream().buffered(1 shl 16)).use { w ->
        fun drain(wait: Long) {
            while (true) {
                val o = enc.dequeueOutputBuffer(info, wait)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { outFormat = enc.outputFormat; continue }
                if (o < 0) return
                val b = enc.getOutputBuffer(o)!!
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    val at = leadIn.next()
                    if (at != null && at < p.totalUs) {
                        val bytes = ByteArray(info.size)
                        b.position(info.offset); b.get(bytes)
                        w.writeLong(at); w.writeInt(info.flags); w.writeInt(info.size); w.write(bytes)
                    }
                }
                val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                enc.releaseOutputBuffer(o, false)
                if (end) return
            }
        }
        val pcm = ShortArray(4800 * 2)
        /** Gives the encoder the first [n] frames of [pcm]. */
        fun encode(n: Int, t0: Long) {
            var off = 0
            while (off < n) {
                val i = enc.dequeueInputBuffer(10_000)
                if (i < 0) { drain(0); continue }
                val ib = enc.getInputBuffer(i)!!.order(ByteOrder.nativeOrder())
                ib.clear()
                val frames = minOf(n - off, ib.capacity() / 4)
                ib.asShortBuffer().put(pcm, off * 2, frames * 2)
                enc.queueInputBuffer(i, 0, frames * 4, t0 + off * 1_000_000L / rate, 0)
                off += frames
                drain(0)
            }
        }
        val padUs = leadIn.pad * 1_000_000L / rate
        encode(leadIn.pad, 0L)
        run(gainDb, if (loudnessTarget != null) 0.7f else 1f, if (loudnessTarget != null) 0.3f else 0f) { m, n, t0 ->
            for (i in 0 until n * 2) {
                // A gentle limiter above −0.9 dBFS instead of hard clipping.
                var v = m[i]
                val av = kotlin.math.abs(v)
                if (av > 0.9f) v = kotlin.math.sign(v) * (0.9f + 0.1f * tanh((av - 0.9f) / 0.1f))
                pcm[i] = (v.coerceIn(-1f, 0.99997f) * 32767f).toInt().toShort()
            }
            encode(n, padUs + t0)
        }
        while (true) {
            val i = enc.dequeueInputBuffer(10_000)
            if (i >= 0) { enc.queueInputBuffer(i, 0, 0, padUs + p.totalUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM); break }
            drain(0)
        }
        drain(10_000)
    }
    enc.stop()
    enc.release()
    return if (cancelled()) null else outFormat
}

/** Reads back what [mixAudio] wrote, one encoded sample at a time. */
class AudioSamples(file: File) : AutoCloseable {
    private val r = DataInputStream(file.inputStream().buffered(1 shl 16))
    var timeUs = Long.MAX_VALUE
        private set
    var flags = 0
        private set
    var data = ByteArray(0)
        private set

    /** Moves to the next sample; false at the end. */
    fun next(): Boolean = try {
        timeUs = r.readLong(); flags = r.readInt()
        val n = r.readInt()
        data = ByteArray(n)
        r.readFully(data)
        true
    } catch (e: java.io.EOFException) {
        timeUs = Long.MAX_VALUE
        false
    }

    override fun close() = r.close()
}
