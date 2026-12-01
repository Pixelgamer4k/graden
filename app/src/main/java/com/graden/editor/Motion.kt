package com.graden.editor

import org.json.JSONArray
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow

/**
 * One keyframe of a picture's motion. [srcUs] is a time in the clip's source, so a keyframe stays on the frame it was set
 * on through trims, splits and speed changes. [x], [y], [scale], [rot] are as in [Tf]; [opacity] 0..1. [ease] is how the
 * values travel from this keyframe to the next ([Ease]).
 */
data class Key(
    val srcUs: Long,
    val x: Float = 0f,
    val y: Float = 0f,
    val scale: Float = 1f,
    val rot: Float = 0f,
    val opacity: Float = 1f,
    val ease: Int = Ease.SMOOTH,
    /** The curve to the next keyframe, picked from a preset or shaped by hand; when null, [ease] is used. */
    val curve: KCurve? = null,
) {
    fun toJson(): JSONArray = JSONArray().put(srcUs).put(x.toDouble()).put(y.toDouble()).put(scale.toDouble()).put(rot.toDouble()).put(opacity.toDouble()).put(ease).apply {
        curve?.let { put(it.toJson()) }
    }
    companion object {
        fun fromJson(a: JSONArray) = Key(
            a.getLong(0), a.optDouble(1, 0.0).toFloat(), a.optDouble(2, 0.0).toFloat(), a.optDouble(3, 1.0).toFloat(),
            a.optDouble(4, 0.0).toFloat(), a.optDouble(5, 1.0).toFloat(), a.optInt(6, Ease.SMOOTH),
            when {
                a.optJSONArray(7) != null -> KCurve.fromJson(a.getJSONArray(7))
                // A build of 2026-11-28 kept a bezier's two handles here: redrawn as points.
                a.length() >= 11 -> KeyCurves.fromBezier(a.getDouble(7).toFloat(), a.getDouble(8).toFloat(), a.getDouble(9).toFloat(), a.getDouble(10).toFloat())
                else -> null
            },
        )
    }
}

/**
 * A timing curve from one keyframe to the next: points (time 0..1, how far along 0..1) from (0,0) to (1,1), joined by a
 * smooth curve that turns exactly at the points (a monotone cubic), so a point dragged up is the peak and nothing
 * overshoots between points by itself. Values may leave 0..1 to overshoot and settle.
 */
data class KCurve(val pts: List<Pair<Float, Float>>) {
    private val m: FloatArray by lazy { tangents() }

    private fun tangents(): FloatArray {
        val n = pts.size
        val out = FloatArray(n)
        if (n < 2) return out
        val h = FloatArray(n - 1) { (pts[it + 1].first - pts[it].first).coerceAtLeast(1e-4f) }
        val d = FloatArray(n - 1) { (pts[it + 1].second - pts[it].second) / h[it] }
        if (n == 2) { out[0] = d[0]; out[1] = d[0]; return out }
        for (i in 1 until n - 1) {
            out[i] = if (d[i - 1] * d[i] <= 0f) 0f else {
                val w1 = 2 * h[i] + h[i - 1]; val w2 = h[i] + 2 * h[i - 1]
                (w1 + w2) / (w1 / d[i - 1] + w2 / d[i])
            }
        }
        fun end(h0: Float, h1: Float, d0: Float, d1: Float): Float {
            var t = ((2 * h0 + h1) * d0 - h0 * d1) / (h0 + h1)
            if (t * d0 <= 0f) t = 0f else if (d0 * d1 < 0f && abs(t) > abs(3 * d0)) t = 3 * d0
            return t
        }
        out[0] = end(h[0], h[1], d[0], d[1])
        out[n - 1] = end(h[n - 2], h[n - 3], d[n - 2], d[n - 3])
        return out
    }

    /** How far along at time [t0] (0..1). */
    fun at(t0: Float): Float {
        val t = t0.coerceIn(0f, 1f)
        if (pts.size < 2) return t
        var i = pts.indexOfLast { it.first <= t }.coerceIn(0, pts.size - 2)
        if (i == pts.size - 1) i--
        val (x0, y0) = pts[i]; val (x1, y1) = pts[i + 1]
        val h = (x1 - x0).coerceAtLeast(1e-4f)
        val s = ((t - x0) / h).coerceIn(0f, 1f)
        val s2 = s * s; val s3 = s2 * s
        return ((2 * s3 - 3 * s2 + 1) * y0 + (s3 - 2 * s2 + s) * h * m[i] + (-2 * s3 + 3 * s2) * y1 + (s3 - s2) * h * m[i + 1]).coerceIn(0f, 1f)
    }

    fun near(o: KCurve, tol: Float = 0.003f) = pts.size == o.pts.size &&
        pts.indices.all { abs(pts[it].first - o.pts[it].first) < tol && abs(pts[it].second - o.pts[it].second) < tol }

    fun toJson(): JSONArray = JSONArray().apply { pts.forEach { put(it.first.toDouble()).put(it.second.toDouble()) } }

    companion object {
        fun fromJson(a: JSONArray): KCurve? {
            val p = (0 until a.length() / 2).map { a.getDouble(it * 2).toFloat() to a.getDouble(it * 2 + 1).toFloat() }
            return if (p.size < 2) null else KCurve(p)
        }
    }
}

/** The ready-made curves, in families: eases, stronger eases, overshoots, stutters and springs. */
object KeyCurves {
    // A curve never takes the values past either keyframe: no zooming out beyond where it started or ended.
    const val YLO = 0f
    const val YHI = 1f
    val LINEAR = KCurve(listOf(0f to 0f, 1f to 1f))

    private val QUARTERS = listOf(0f, 0.25f, 0.5f, 0.75f, 1f)

    /** Points on [f]: its turning points, plus [base] places not too close to them. */
    private fun fromFn(base: List<Float> = QUARTERS, f: (Float) -> Float): KCurve {
        val n = 600
        val turns = (1 until n).map { it.toFloat() / n }.filter { t ->
            val a = f(t - 1f / n); val b = f(t); val c = f(t + 1f / n); (b - a) * (c - b) < 0f
        }
        val xs = (listOf(0f, 1f) + turns).toMutableList()
        for (b in base) if (xs.none { abs(it - b) < 0.09f }) xs += b
        return KCurve(xs.sorted().map { t -> t to (if (t == 0f) 0f else if (t == 1f) 1f else f(t).coerceIn(YLO, YHI)) })
    }

    private fun pw(t: Float, e: Float) = t.toDouble().pow(e.toDouble()).toFloat()
    private fun inOut(f: (Float) -> Float): (Float) -> Float = { t -> if (t < 0.5f) f(t * 2) / 2 else 1f - f((1 - t) * 2) / 2 }
    private fun out(f: (Float) -> Float): (Float) -> Float = { t -> 1f - f(1f - t) }
    private val sine: (Float) -> Float = { t -> 1f - cos(t * PI.toFloat() / 2) }
    private val quad: (Float) -> Float = { t -> t * t }
    private val cubic: (Float) -> Float = { t -> t * t * t }
    private val quart: (Float) -> Float = { t -> pw(t, 4f) }
    private val circ: (Float) -> Float = { t -> 1f - kotlin.math.sqrt((1f - t * t).coerceAtLeast(0f)) }
    private val back: (Float) -> Float = { t -> val c = 1.70158f; (c + 1) * t * t * t - c * t * t }

    /**
     * A bounce: reaches the end, falls back and comes again, each fall smaller, and settles; [k] = 1..6, more bounces
     * each. It never goes past the end, so a zoom never runs beyond its keyframe.
     */
    private fun damp(k: Int): KCurve {
        val first = 0.5f / (k + 1.2f)
        val step = (1f - first) / (k + 0.5f)
        val r = 0.45f + 0.07f * k
        val pts = mutableListOf(0f to 0f, first * 0.5f to 0.6f, first to 1f)
        for (j in 0 until k) {
            val hit = first + step * (j + 1)
            pts += (hit - step / 2) to 1f - 0.32f * r.toDouble().pow(j).toFloat()
            if (hit < 0.97f) pts += hit to 1f
        }
        if (pts.last().first < 1f) pts += 1f to 1f
        return KCurve(pts)
    }

    val PRESETS: List<Pair<String, KCurve>> = listOf(
        "Ease" to fromFn(f = inOut(sine)),
        "EaseIn" to fromFn(f = quad),
        "EaseOut" to fromFn(f = out(quad)),
        "Cubic" to fromFn(f = inOut(cubic)),
        "CubicIn" to fromFn(f = cubic),
        "CubicOut" to fromFn(f = out(cubic)),
        "Quart" to fromFn(f = inOut(quart)),
        "QuartIn" to fromFn(f = quart),
        "QuartOut" to fromFn(f = out(quart)),
        "Circ" to fromFn(f = inOut(circ)),
        "CircIn" to fromFn(f = circ),
        "CircOut" to fromFn(f = out(circ)),
        "Back" to fromFn(f = inOut(back)),
        "BackIn" to fromFn(f = back),
        "BackOut" to fromFn(f = out(back)),
        "Stutter1" to KCurve(listOf(0f to 0f, 0.35f to 0.55f, 0.58f to 0.42f, 1f to 1f)),
        "Stutter2" to KCurve(listOf(0f to 0f, 0.3f to 0.5f, 0.56f to 0.3f, 1f to 1f)),
        "Stutter3" to KCurve(listOf(0f to 0f, 0.26f to 0.55f, 0.6f to 0.18f, 1f to 1f)),
    ) + (1..6).map { "Damp$it" to damp(it) }

    /** The curve a keyframe plays now: its own, else the one its older [Ease] setting stands for. */
    fun of(k: Key): KCurve = k.curve ?: when (k.ease) {
        Ease.LINEAR -> LINEAR
        Ease.IN -> fromFn(f = cubic)
        Ease.OUT -> fromFn(f = out(cubic))
        Ease.HOLD -> KCurve(listOf(0f to 0f, 0.98f to 0f, 1f to 1f))
        Ease.BOUNCE -> fromFn(f = out(back))
        else -> fromFn(f = inOut(sine))
    }

    /** The preset's name, or null for a curve shaped by hand. */
    fun nameOf(c: KCurve): String? = PRESETS.firstOrNull { it.second.near(c) }?.first

    fun fromBezier(x1: Float, y1: Float, x2: Float, y2: Float): KCurve {
        fun b(p1: Float, p2: Float, s: Float): Float { val u = 1f - s; return 3f * u * u * s * p1 + 3f * u * s * s * p2 + s * s * s }
        val f = { t: Float ->
            var lo = 0f; var hi = 1f
            repeat(30) { val s = (lo + hi) / 2; if (b(x1, x2, s) < t) lo = s else hi = s }
            b(y1, y2, (lo + hi) / 2)
        }
        return fromFn(f = f)
    }
}

/** How a value travels between two keyframes, before a curve is picked. */
object Ease {
    const val LINEAR = 0
    const val SMOOTH = 1
    const val IN = 2
    const val OUT = 3
    const val HOLD = 4
    const val BOUNCE = 5
    val NAMES = listOf("Linear", "Smooth", "Ease in", "Ease out", "Hold", "Bounce")

    fun apply(kind: Int, t0: Float): Float {
        val t = t0.coerceIn(0f, 1f)
        return when (kind) {
            LINEAR -> t
            IN -> t * t * t
            OUT -> 1f - (1f - t).pow(3)
            HOLD -> if (t < 1f) 0f else 1f
            BOUNCE -> {
                // Overshoots a little and settles, as a spring would.
                val s = 1.70158f * 1.3f
                val u = t - 1f
                1f + u * u * ((s + 1f) * u + s)
            }
            else -> (1f - cos(t * PI.toFloat())) / 2f
        }
    }
}

/** The motion of a clip at [localUs] on the timeline: its keyframes if it has any, else its fixed place. */
fun Clip.tfAt(localUs: Long): Tf {
    if (keys.isEmpty()) return tf
    val k = keyAt(srcAt(localUs))
    return tf.copy(x = k.x, y = k.y, scale = k.scale, rot = k.rot)
}

/** The opacity at [localUs], keyframes included. */
fun Clip.opacityAt(localUs: Long): Float = if (keys.isEmpty()) opacity else keyAt(srcAt(localUs)).opacity * opacity

/** The keyframed values at source time [src], between the keyframes either side. */
fun Clip.keyAt(src: Long): Key {
    val ks = keys
    if (src <= ks.first().srcUs) return ks.first()
    if (src >= ks.last().srcUs) return ks.last()
    val i = ks.indexOfLast { it.srcUs <= src }
    val a = ks[i]
    val b = ks[i + 1]
    val p = (src - a.srcUs).toFloat() / (b.srcUs - a.srcUs).coerceAtLeast(1L)
    val t = (a.curve?.at(p) ?: Ease.apply(a.ease, p)).coerceIn(0f, 1f)
    fun l(p: Float, q: Float) = p + (q - p) * t
    return Key(src, l(a.x, b.x), l(a.y, b.y), l(a.scale, b.scale), l(a.rot, b.rot), l(a.opacity, b.opacity).coerceIn(0f, 1f), a.ease, a.curve)
}

/** The keyframe within half a frame of source time [src], if any. */
fun Clip.keyNear(src: Long, tolUs: Long = 20_000L): Key? = keys.firstOrNull { kotlin.math.abs(localOfSrc(it.srcUs) - localOfSrc(src)) <= tolUs }

fun keysJson(ks: List<Key>): JSONArray? = if (ks.isEmpty()) null else JSONArray().apply { ks.forEach { put(it.toJson()) } }
fun keysFrom(a: JSONArray?): List<Key> = if (a == null) emptyList() else (0 until a.length()).map { Key.fromJson(a.getJSONArray(it)) }.sortedBy { it.srcUs }


/** The clip with the keyframe at [localUs] (the one there, else a new one with the values shown there) changed by [f]. */
fun Clip.withKeyAt(localUs: Long, f: (Key) -> Key): Clip {
    val src = srcAt(localUs.coerceIn(0L, (durationUs - 1).coerceAtLeast(0L)))
    val near = keyNear(src)
    val base = near ?: if (keys.isEmpty()) Key(src, tf.x, tf.y, tf.scale, tf.rot, 1f) else keyAt(src).copy(srcUs = src)
    val nk = f(base).copy(srcUs = near?.srcUs ?: src)
    return copy(keys = (keys.filter { it !== near } + nk).sortedBy { it.srcUs })
}

/** The timeline position (within the clip) of keyframe [k]. */
fun Clip.localOf(k: Key): Long = localOfSrc(k.srcUs)
