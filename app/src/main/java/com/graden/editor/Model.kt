package com.graden.editor

/** A source file on the device. All times are microseconds. */
data class MediaAsset(
    val id: Int,
    val uri: String,
    val name: String,
    val durationUs: Long,
    val width: Int,
    val height: Int,
    val fps: Float,
    val hasAudio: Boolean,
    val hdr: Boolean,
    val mime: String,
    /** Playback tier chosen by [DeviceProfiler] at import: 0 plays the original, higher plays a smaller proxy. */
    val tier: Int = 0,
    /**
     * For a reversed copy made by the Reverse tool: the asset it was made from, and the range of it that was
     * reversed. Time t in this copy is [revOutUs] - t in the original. -1 for ordinary files.
     */
    val reverseOf: Int = -1,
    val revInUs: Long = 0L,
    val revOutUs: Long = 0L,
    /**
     * For a MotionCam RAW recording: the recording itself ([uri] is then its developed master, which everything else
     * reads), and its colour calibration (see [McRawInfo.toJson]).
     */
    val raw: String? = null,
    val rawCal: String? = null,
    /** How the master was developed: at half resolution, and with the lens's shading corrected. */
    val rawHalf: Boolean = false,
    val rawShading: Boolean = true,
    /** The file says its picture uses full range (0–1023); most video is recorded in video levels (64–940). */
    val fullRange: Boolean = false,
    /** An HDR file's curve as the file says: HLG (else PQ). Read at import, so it is known before anything is drawn. */
    val hlg: Boolean = false,
    /** For a RAW recording: the full develop options ([DevelopOptions.toJson]); null: just [rawHalf] and [rawShading]. */
    val rawDev: String? = null,
    /** The file's size (bytes) and when it was made (ms since 1970), for sorting the media box; 0 unknown. */
    val bytes: Long = 0L,
    val dateMs: Long = 0L,
) {
    val isGif: Boolean get() = mime == "image/gif"
    val developOptions: DevelopOptions get() = DevelopOptions.of(rawDev, rawHalf, rawShading)
    val isReversed: Boolean get() = reverseOf >= 0
    val isRaw: Boolean get() = raw != null
    /** Audio-only files have no picture size. */
    val isAudio: Boolean get() = width == 0
    /** A still picture: it has no length of its own, so a clip of it can be stretched to any duration. */
    val isImage: Boolean get() = mime.startsWith("image/")
}

/**
 * A picture's place on the canvas. With all defaults it fits the canvas, centred. [x] and [y] move
 * its centre by fractions of the canvas width and height; [scale] is relative to fitting; [rot] is
 * in degrees. The crop values are fractions of the picture cut off each side.
 */
data class Tf(
    val x: Float = 0f,
    val y: Float = 0f,
    val scale: Float = 1f,
    val rot: Float = 0f,
    val cropL: Float = 0f,
    val cropT: Float = 0f,
    val cropR: Float = 0f,
    val cropB: Float = 0f,
    /** Mirrored left-to-right / top-to-bottom. */
    val flipH: Boolean = false,
    val flipV: Boolean = false,
) {
    val isIdentity: Boolean get() = this == Tf()
    val cropped: Boolean get() = cropL > 0f || cropT > 0f || cropR > 0f || cropB > 0f
}

/** A trimmed range of an asset, sitting at [startUs] on its track. */
data class Clip(
    val id: Long,
    val assetId: Int,
    val inUs: Long,
    val outUs: Long,
    val startUs: Long = 0L,
    /** The transition into this clip from the clip that ends exactly where this one starts, if there is one. */
    val transition: Fx? = null,
    /** How this clip arrives and leaves on its own, where there is no transition. */
    val animIn: Fx? = null,
    val animOut: Fx? = null,
    /** Where the picture sits on the canvas, how big, how turned, and what is cropped off it. */
    val tf: Tf = Tf(),
    /** Volume, fades, pan, equaliser and pitch of the clip's sound. */
    val snd: Snd = Snd(),
    /** Playback speed: 2 plays the source range in half the time, 0.5 in twice the time. The pitch is kept. */
    val speed: Float = 1f,
    /** The colour grade, made on the Color page. */
    val grade: Grade = Grade(),
    /** The colour space the file is in, when set by hand (a camera log, say); null reads it from the file. */
    val cs: String? = null,
    /** Optical stabilisation, made on the Stabilize page; null: none. */
    val stab: Stab? = null,
    /** A caption ([assetId] is then [CAPTION_ASSET]): its text, on a caption layer. */
    val caption: Caption? = null,
    /** A cinema lens and its focus points, made on the Cinema page; null: none. */
    val cinema: Cinema? = null,
    /** How see-through the whole picture is (0..1), on top of any keyframed opacity. */
    val opacity: Float = 1f,
    /** Keyframed motion and opacity, by source time; empty: [tf] and [opacity] hold for the whole clip. */
    val keys: List<Key> = emptyList(),
    /**
     * A speed ramp: speeds (0.1..10) at evenly spaced points across the source the clip uses, joined smoothly; empty:
     * one speed, [speed], for the whole clip. With a ramp, [speed] is kept as its average.
     */
    val ramp: List<Float> = emptyList(),
    /** How the picture mixes with the lanes under it ([Blend]); Normal covers them. */
    val blend: Int = Blend.NORMAL,
    /** Beats marked in its sound, by source time in order, so they stay on the music through any trim, move or speed. */
    val beats: List<Long> = emptyList(),
) {
    /** The beats it plays, as times on the timeline. */
    val beatTimes: List<Long> get() = if (beats.isEmpty()) beats else beats.filter { it in inUs until outUs }.map { startUs + localOfSrc(it) }
    val isCaption: Boolean get() = caption != null
    /** How long the clip lasts on the timeline. */
    val durationUs: Long get() = if (ramp.isEmpty()) ((outUs - inUs) / speed).toLong() else Ramp.table(ramp, outUs - inUs).last().toLong()
    /** How much of the source it uses. */
    val srcLenUs: Long get() = outUs - inUs

    /** The source time shown [localUs] into the clip on the timeline. */
    fun srcAt(localUs: Long): Long = if (ramp.isEmpty()) inUs + (localUs * speed).toLong() else inUs + Ramp.srcOf(ramp, outUs - inUs, localUs)

    /** Where in the clip (timeline, from its start) source time [src] is shown. */
    fun localOfSrc(src: Long): Long = if (ramp.isEmpty()) ((src - inUs) / speed).toLong() else Ramp.localOf(ramp, outUs - inUs, src - inUs)

    /** The playback speed at [localUs] into the clip. */
    fun speedAt(localUs: Long): Float = if (ramp.isEmpty()) speed else Ramp.speedAtSrc(ramp, (srcAt(localUs) - inUs).toFloat() / (outUs - inUs).coerceAtLeast(1L))
    val endUs: Long get() = startUs + durationUs
}

/**
 * One lane. Track id 0 is V0, the base video layer, which always exists. [name] ("V1", "A2"…) is
 * given when the lane is created and stays with it wherever it is moved. Clips never overlap.
 */
/** A text layer ([captions]) is a visual lane of texts (captions and titles) only, drawn in its place among the others. */
data class Track(val id: Int, val video: Boolean, val clips: List<Clip>, val name: String = if (id == 0) "V0" else "", val captions: Boolean = false) {
    /** A lane of pictures (video, not captions). */
    val pictures: Boolean get() = video && !captions
    val endUs: Long get() = clips.maxOfOrNull { it.endUs } ?: 0L
    fun clipAt(us: Long): Clip? = clips.firstOrNull { us >= it.startUs && us < it.endUs }

    /** The clip whose picture the preview holds at [us]: the one there, or at the very end of a clip, that clip. */
    fun shownAt(us: Long): Clip? = clipAt(us) ?: clips.lastOrNull { it.endUs == us }
}

const val MIN_CLIP_US = 100_000L

/**
 * One caption, in source time ([startUs]..[endUs] of the file), with its kind, who says it ([speaker], -1 unknown) and,
 * for two people in quick succession, where the second one's line starts in [text] ([tintFrom], -1 none).
 */
class Cue(val startUs: Long, val endUs: Long, val text: String, val kind: Int, val speaker: Int = -1, val tintFrom: Int = -1) {
    companion object { const val SPEECH = 0; const val LYRICS = 1; const val MUSIC = 2 }
}

/** The asset id a caption clip carries: it has no file. */
const val CAPTION_ASSET = -1

/**
 * A text on the picture: a caption made from the sound, or a title, heading or any words added by hand. Captions and
 * texts are the same thing, on visual layers like any picture. [text]: its words (a line break where it is split);
 * [kind]: what it says ([Cue] speech, sung lyrics shown with 𝄞, or music alone; [TEXT] for words added by hand).
 * [tintFrom]: two speakers, from this character on the second one's line (-1: one speaker). [size]: [SIZES] 0..4,
 * times [scale]. [x], [y]: where its centre is on the video (0..1 of its width and height); NaN: the subtitle place,
 * centred near the bottom. [rot]: turned, degrees. [look]: font, colours, edge, box. [animIn], [animOut]: how it
 * arrives and leaves ([TextAnim] ids; "none" by default) and in how long.
 */
data class Caption(
    val text: String,
    val kind: Int = Cue.SPEECH,
    val tintFrom: Int = -1,
    val size: Int = 2,
    val scale: Float = 1f,
    val x: Float = Float.NaN,
    val y: Float = Float.NaN,
    val rot: Float = 0f,
    val look: TextLook = TextLook(),
    val animIn: String = TextAnim.NONE,
    val animOut: String = TextAnim.NONE,
    val inUs: Long = 400_000L,
    val outUs: Long = 400_000L,
) {
    val placed: Boolean get() = !x.isNaN() && !y.isNaN()
    /** Made from the sound (speech, lyrics, music), however it was edited, moved or restyled since; else added by hand.
     *  An export can write these out as a subtitle file and leave them off the picture. */
    val fromSound: Boolean get() = kind != TEXT
    companion object {
        const val TEXT = 3
        val SIZES = listOf("Very small", "Small", "Normal", "Large", "Very large")
        val SCALES = floatArrayOf(0.72f, 0.86f, 1f, 1.18f, 1.38f)
    }
}

/**
 * How a text looks. Colours are ARGB; widths and sizes are fractions of the text's size, so a look is the same at any
 * size. [font]: a [TextFonts] id; [weight] 100..900. [stroke]: edge width (0 none); [shadow]: shadow softness (0 none);
 * [box]: a box behind each line (alpha 0: none) with corners [boxRound]. [align]: 0 left, 1 centre, 2 right.
 * [letter]: extra space between letters (em); [line]: line height. [caps]: all capitals. [decor]: a line or frame
 * drawn with it ([DECOR_*]) in [decorColor]. [sub]: lines after the first at this size, in [subColor] (a subtitle
 * under a title; 1: the same).
 */
data class TextLook(
    val font: String = "inter",
    val weight: Int = 600,
    val italic: Boolean = false,
    val color: Int = 0xFFFFFFFF.toInt(),
    val stroke: Float = 0.13f,
    val strokeColor: Int = 0xD7000000.toInt(),
    val shadow: Float = 0.10f,
    val shadowColor: Int = 0x96000000.toInt(),
    val box: Int = 0,
    val boxRound: Float = 0.22f,
    val align: Int = 1,
    val letter: Float = 0f,
    val line: Float = 1.08f,
    val caps: Boolean = false,
    val decor: Int = DECOR_NONE,
    val decorColor: Int = 0xFFFFFFFF.toInt(),
    val sub: Float = 1f,
    val subColor: Int = 0xFFB4B8C2.toInt(),
    val opacity: Float = 1f,
) {
    companion object {
        const val DECOR_NONE = 0
        /** A bar under the text. */
        const val DECOR_UNDERLINE = 1
        /** Thin lines above and below. */
        const val DECOR_RULES = 2
        /** A thin frame around it. */
        const val DECOR_FRAME = 3
        /** A bar at its left, as on a lower third. */
        const val DECOR_SIDEBAR = 4
    }
}

fun timecode(us: Long, fps: Float): String {
    val f = fps.toInt().coerceAtLeast(1).let { if (fps - it > 0.5f) it + 1 else it }
    val frames = us * f / 1_000_000L
    val ff = frames % f
    val s = frames / f
    val h = s / 3600
    val m = (s / 60) % 60
    val sec = s % 60
    return if (h > 0) "%02d:%02d:%02d:%02d".format(h, m, sec, ff) else "%02d:%02d:%02d".format(m, sec, ff)
}

/**
 * Speed ramps. A ramp is speeds at evenly spaced points over the clip's source; between them the speed eases smoothly.
 * Timeline time is the integral of 1/speed over the source, kept as a table per ramp and length.
 */
object Ramp {
    const val STEPS = 256
    private val cache = object : LinkedHashMap<Pair<List<Float>, Long>, FloatArray>(32, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<Pair<List<Float>, Long>, FloatArray>?) = size > 64
    }

    /**
     * A curve is stored as a flat list. Free form (what the curve editor makes): [FREE, u0, s0, u1, s1, ...] with
     * points at any place u (0..1, the first at 0 and the last at 1) through the source. The older even form is just
     * speeds at evenly spaced places, and is still read.
     */
    const val FREE = -1f

    fun isFree(r: List<Float>) = r.size >= 5 && r[0] == FREE

    /** A curve with the same speed all through: no curve at all. */
    fun isFlat(r: List<Float>): Boolean { val sp = points(r).map { it.second }; return sp.isEmpty() || sp.all { kotlin.math.abs(it - sp[0]) < 1e-3f } }

    /**
     * A curve as read from a saved project: the free form keeps its marker and places, speeds are kept to 0.1..10.
     * Projects saved by 0.5.x builds that clamped every number (turning the marker and the first place into 0.1) are
     * put back as they were meant to be.
     */
    fun read(raw: List<Float>): List<Float> {
        val sp = { v: Float -> v.coerceIn(0.1f, 10f) }
        val r = when {
            raw.size >= 5 && raw[0] == FREE -> raw
            raw.size >= 5 && raw.size % 2 == 1 && raw[0] == 0.1f && raw[1] == 0.1f && raw[raw.size - 2] == 1f &&
                (1 until raw.size step 2).map { raw[it] }.zipWithNext().all { (a, b) -> b >= a } -> listOf(FREE, 0f) + raw.drop(2)
            else -> return raw.map(sp)
        }
        return r.mapIndexed { i, v -> if (i == 0) FREE else if (i % 2 == 1) v.coerceIn(0f, 1f) else sp(v) }.let { if (isFlat(it)) emptyList() else it }
    }

    /** The curve's points as (place 0..1, speed). */
    fun points(r: List<Float>): List<Pair<Float, Float>> = when {
        r.isEmpty() -> emptyList()
        isFree(r) -> (0 until (r.size - 1) / 2).map { r[1 + it * 2] to r[2 + it * 2] }
        r.size == 1 -> listOf(0f to r[0], 1f to r[0])
        else -> r.mapIndexed { i, v -> i / (r.size - 1).toFloat() to v }
    }

    /** Points into the stored form: sorted, ends pinned to 0 and 1, speeds within 0.1..10. */
    fun free(pts: List<Pair<Float, Float>>): List<Float> {
        if (pts.size < 2) return emptyList()
        val p = pts.sortedBy { it.first }.toMutableList()
        p[0] = 0f to p[0].second; p[p.size - 1] = 1f to p[p.size - 1].second
        val out = ArrayList<Float>(1 + p.size * 2); out += FREE
        for ((u, v) in p) { out += u.coerceIn(0f, 1f); out += v.coerceIn(0.1f, 10f) }
        return out
    }

    /**
     * The speed at fraction [u] (0..1) of the source. Free curves are a monotone cubic through the points in log
     * speed (2× and ½× are the same distance from 1×), so the line passes exactly through every point and never
     * overshoots between them. The even form keeps its original smooth steps.
     */
    fun speedAtSrc(r: List<Float>, u: Float): Float {
        if (r.isEmpty()) return 1f
        if (!isFree(r)) {
            if (r.size == 1) return r[0]
            val x = u.coerceIn(0f, 1f) * (r.size - 1)
            val i = x.toInt().coerceAtMost(r.size - 2)
            val t = x - i
            val e = t * t * (3 - 2 * t)
            return (r[i] + (r[i + 1] - r[i]) * e).coerceIn(0.1f, 10f)
        }
        val n = (r.size - 1) / 2
        fun px(i: Int) = r[1 + i * 2]
        fun py(i: Int) = kotlin.math.ln(r[2 + i * 2].coerceIn(0.1f, 10f))
        val x = u.coerceIn(0f, 1f)
        if (n == 1) return kotlin.math.exp(py(0))
        var k = 0
        while (k < n - 2 && x > px(k + 1)) k++
        val x0 = px(k); val x1 = px(k + 1)
        val h = (x1 - x0).coerceAtLeast(1e-6f)
        val y0 = py(k); val y1 = py(k + 1)
        fun slope(i: Int) = (py(i + 1) - py(i)) / (px(i + 1) - px(i)).coerceAtLeast(1e-6f)
        // Fritsch–Carlson tangents: zero at a peak or valley, harmonic mean elsewhere.
        fun tangent(i: Int): Float {
            if (i == 0) return slope(0)
            if (i == n - 1) return slope(n - 2)
            val a = slope(i - 1); val b = slope(i)
            return if (a * b <= 0f) 0f else 2f * a * b / (a + b)
        }
        val m0 = tangent(k); val m1 = tangent(k + 1)
        val t = (x - x0) / h
        val t2 = t * t; val t3 = t2 * t
        val y = (2 * t3 - 3 * t2 + 1) * y0 + (t3 - 2 * t2 + t) * h * m0 + (-2 * t3 + 3 * t2) * y1 + (t3 - t2) * h * m1
        return kotlin.math.exp(y).coerceIn(0.1f, 10f)
    }

    /** The part of curve [r] between places [a] and [b] of the source, as a curve of its own (for a split). */
    fun slice(r: List<Float>, a: Float, b: Float): List<Float> {
        if (r.isEmpty()) return r
        val inner = points(r).filter { it.first > a && it.first < b }.map { (it.first - a) / (b - a) to it.second }
        return free(listOf(0f to speedAtSrc(r, a)) + inner + listOf(1f to speedAtSrc(r, b)))
    }

    /** Timeline µs at each of [STEPS]+1 even steps through the source. */
    fun table(r: List<Float>, srcLen: Long): FloatArray = synchronized(cache) {
        cache.getOrPut(r to srcLen) {
            val t = FloatArray(STEPS + 1)
            val du = srcLen.toFloat() / STEPS
            for (i in 1..STEPS) {
                val um = (i - 0.5f) / STEPS
                t[i] = t[i - 1] + du / speedAtSrc(r, um)
            }
            t
        }
    }

    fun srcOf(r: List<Float>, srcLen: Long, local: Long): Long {
        val t = table(r, srcLen)
        val l = local.toFloat()
        if (l <= 0f) return (l * speedAtSrc(r, 0f)).toLong()
        if (l >= t[STEPS]) return srcLen + ((l - t[STEPS]) * speedAtSrc(r, 1f)).toLong()
        var lo = 0; var hi = STEPS
        while (hi - lo > 1) { val m = (lo + hi) / 2; if (t[m] <= l) lo = m else hi = m }
        val f = (l - t[lo]) / (t[hi] - t[lo]).coerceAtLeast(1e-3f)
        return ((lo + f) / STEPS * srcLen).toLong()
    }

    fun localOf(r: List<Float>, srcLen: Long, src: Long): Long {
        val t = table(r, srcLen)
        if (src <= 0) return (src / speedAtSrc(r, 0f)).toLong()
        if (src >= srcLen) return (t[STEPS] + (src - srcLen) / speedAtSrc(r, 1f)).toLong()
        val x = src.toFloat() / srcLen * STEPS
        val i = x.toInt().coerceAtMost(STEPS - 1)
        return (t[i] + (t[i + 1] - t[i]) * (x - i)).toLong()
    }

    /** Ready-made curves: the shapes other editors offer, plus the plain S and U shapes. */
    val PRESETS: List<Pair<String, List<Float>>> = listOf(
        "Montage" to free(listOf(0f to 1f, 0.25f to 3f, 0.5f to 0.4f, 0.75f to 3f, 1f to 1f)),
        "Hero" to free(listOf(0f to 1.5f, 0.3f to 1.5f, 0.5f to 0.25f, 0.7f to 1.5f, 1f to 1.5f)),
        "Bullet" to free(listOf(0f to 1.5f, 0.2f to 0.2f, 0.8f to 0.2f, 1f to 1.5f)),
        "Jump cut" to free(listOf(0f to 1f, 0.4f to 1f, 0.5f to 6f, 0.6f to 1f, 1f to 1f)),
        "Flash in" to free(listOf(0f to 5f, 0.3f to 1f, 1f to 1f)),
        "Flash out" to free(listOf(0f to 1f, 0.7f to 1f, 1f to 5f)),
        "S curve" to free(listOf(0f to 0.4f, 0.2f to 0.45f, 0.5f to 1.2f, 0.8f to 3f, 1f to 3.2f)),
        "U curve" to free(listOf(0f to 3f, 0.25f to 1.2f, 0.5f to 0.35f, 0.75f to 1.2f, 1f to 3f)),
        "Hill" to free(listOf(0f to 0.4f, 0.5f to 3f, 1f to 0.4f)),
        "Slow end" to free(listOf(0f to 1f, 0.5f to 1f, 1f to 0.25f)),
        "Speed up" to free(listOf(0f to 0.5f, 1f to 5f)),
    )
}
