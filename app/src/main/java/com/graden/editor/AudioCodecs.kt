package com.graden.editor

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap

/**
 * Sound in and out of compressed files, to the sample, the same on every device.
 *
 * AAC and MP3 are framed: a decoder needs the frame before to make the first one whole, and an encoder puts a stretch of
 * lead-in in front of what it is given. Left alone, sound starts a hair late or loses its first moment. Here the lead-in
 * is measured, not assumed, and taken off; decoding starts a little early and is cut back by the clock. Android's own
 * software codecs are used (every device has them, and all behave alike), any other only where those are missing.
 */
object AudioCodecs {
    const val AAC_FRAME = 1024

    fun decoder(mime: String): MediaCodec {
        val own = when (mime) {
            "audio/mp4a-latm" -> "c2.android.aac.decoder"
            "audio/mpeg" -> "c2.android.mp3.decoder"
            else -> null
        }
        if (own != null) runCatching { MediaCodec.createByCodecName(own) }.getOrNull()?.let { return it }
        return MediaCodec.createDecoderByType(mime)
    }

    fun aacEncoder(): MediaCodec =
        runCatching { MediaCodec.createByCodecName("c2.android.aac.encoder") }.getOrNull() ?: MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)

    /**
     * Takes the file's lead-in out of the decoder's hands (it would drop it again after every seek, sound and all) and
     * returns how much earlier, in µs, the sound is than the decoder's times say.
     */
    fun prepare(f: MediaFormat): Long {
        val delay = if (f.containsKey("encoder-delay")) f.getInteger("encoder-delay") else 0
        if (delay > 0) f.setInteger("encoder-delay", 0)
        if (f.containsKey("encoder-padding")) f.setInteger("encoder-padding", 0)
        // An MP4's times already leave the lead-in out; an MP3 has none, so its frames count from the lead-in's start.
        return if (f.getString(MediaFormat.KEY_MIME) == "audio/mpeg") delay * 1_000_000L / f.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 0L
    }

    /** Puts [ex] a little before [us], so the decoder is warm by then. An MP3 is stepped to frame by frame: a seek in one only guesses. */
    fun seek(ex: MediaExtractor, mime: String, us: Long) {
        val from = (us - 100_000L).coerceAtLeast(0L)
        if (mime != "audio/mpeg") { ex.seekTo(from, MediaExtractor.SEEK_TO_PREVIOUS_SYNC); return }
        ex.seekTo(0L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        while (ex.sampleTime in 0 until from && ex.advance()) Unit
    }

    /** How far an AAC encode of [rate] and [channels] has to be moved earlier: silence to feed it first, and whole packets to leave out. */
    class LeadIn(delay: Int, private val rate: Int) {
        /** Frames of silence to encode before the sound, so that all of the lead-in comes to whole packets. */
        val pad = (AAC_FRAME - delay % AAC_FRAME) % AAC_FRAME
        private val shift = (delay + pad).toLong()
        private var n = 0L

        /** The time of the next packet from the encoder, counted in samples; null for one that is only lead-in. */
        fun next(): Long? {
            val at = n++ * AAC_FRAME - shift
            return if (at < 0) null else at * 1_000_000L / rate
        }
    }

    fun leadIn(rate: Int, channels: Int) = LeadIn(encoderDelay(rate, channels), rate)

    private val delays = ConcurrentHashMap<String, Int>()

    /** The encoder's lead-in, in samples, measured once: noise goes through it and back, and is found again in what comes out. */
    private fun encoderDelay(rate: Int, channels: Int): Int =
        delays.getOrPut("$rate/$channels") { runCatching { measure(rate, channels) }.getOrNull() ?: 2 * AAC_FRAME }

    private fun measure(rate: Int, channels: Int): Int? {
        val lead = 4096; val len = 4096; val tail = 12288
        val rnd = java.util.Random(7)
        // Smoothed a little: the very top of the band is the first thing an encoder leaves out.
        val noise = FloatArray(len)
        var lp = 0f
        for (i in 0 until len) { lp += 0.35f * (rnd.nextFloat() * 2f - 1f - lp); noise[i] = lp * 0.8f }
        val total = lead + len + tail
        fun sample(i: Int) = if (i in lead until lead + len) (noise[i - lead] * 24000f).toInt().toShort() else 0
        val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 96_000 * channels)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
        }
        val packets = ArrayList<ByteArray>()
        var outFormat: MediaFormat? = null
        val info = MediaCodec.BufferInfo()
        val deadline = System.nanoTime() + 2_000_000_000L
        val enc = aacEncoder()
        try {
            enc.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc.start()
            var pos = 0
            var done = false
            while (System.nanoTime() < deadline) {
                if (!done) {
                    val i = enc.dequeueInputBuffer(2_000)
                    if (i >= 0) {
                        val b = enc.getInputBuffer(i)!!.order(ByteOrder.nativeOrder())
                        b.clear()
                        val n = minOf(total - pos, AAC_FRAME, b.capacity() / (2 * channels))
                        for (k in 0 until n) repeat(channels) { b.putShort(sample(pos + k)) }
                        enc.queueInputBuffer(i, 0, n * 2 * channels, pos * 1_000_000L / rate, if (n == 0) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        pos += n
                        done = n == 0
                    }
                }
                val o = enc.dequeueOutputBuffer(info, 2_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) outFormat = enc.outputFormat
                if (o < 0) continue
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    val b = enc.getOutputBuffer(o)!!
                    b.position(info.offset)
                    packets += ByteArray(info.size).also { b.get(it) }
                }
                enc.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        } finally { runCatching { enc.stop() }; enc.release() }
        val df = outFormat ?: return null
        val out = ArrayList<Float>(total + 8192)
        val dec = decoder(MediaFormat.MIMETYPE_AUDIO_AAC)
        try {
            prepare(df)
            dec.configure(df, null, null, 0)
            dec.start()
            var p = 0
            var ch = channels
            while (System.nanoTime() < deadline) {
                if (p <= packets.size) {
                    val i = dec.dequeueInputBuffer(2_000)
                    if (i >= 0) {
                        if (p == packets.size) dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        else {
                            val b = dec.getInputBuffer(i)!!
                            b.clear(); b.put(packets[p])
                            dec.queueInputBuffer(i, 0, packets[p].size, p * AAC_FRAME * 1_000_000L / rate, 0)
                        }
                        p++
                    }
                }
                val o = dec.dequeueOutputBuffer(info, 2_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) ch = dec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                if (o < 0) continue
                val b = dec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                b.position(info.offset); b.limit(info.offset + info.size)
                val s = b.asShortBuffer()
                val frames = s.remaining() / ch
                for (k in 0 until frames) out += s.get(k * ch) / 32768f
                dec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        } finally { runCatching { dec.stop() }; dec.release() }
        // Where the noise is in what came out: the shift at which the two match best.
        val x = out.toFloatArray()
        var best = -1; var bestSum = 0.0; var energy = 0.0
        for (d in 0..8192) {
            var sum = 0.0
            for (i in 0 until len) { val k = lead + i + d; if (k < x.size) sum += noise[i] * x[k] }
            if (sum > bestSum) { bestSum = sum; best = d }
        }
        for (v in noise) energy += v * v
        // A match that is hardly one is no measurement.
        return best.takeIf { it >= 0 && bestSum > 0.2 * energy * 24000 / 32768 }
    }
}
