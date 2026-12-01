package com.graden.editor.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import com.graden.editor.Wave
import com.graden.editor.Wave.Companion.COARSE
import com.graden.editor.WaveformCache
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** How tall the graph stands (0 to 1) where the sound's peak is [v] (0 to 1), at source time [us]. */
internal fun interface WaveLevel { fun at(us: Double, v: Float): Float }

/** The graph's colour there. */
internal fun interface WaveInk { fun at(us: Double, v: Float): Color }

/**
 * The sound as one filled shape standing on [base], [height] tall at full scale, in two layers: its loudest moments as
 * a soft fill with a fine bright line along the top, and inside it a brighter body, how loud it is on the whole. Every graph of sound in the app is drawn by this.
 *
 * Points lie on a grid fixed to the clip ([x0]), so the shape never shimmers as it scrolls. Zoomed out, each stands for
 * the loudest moment it covers; zoomed in, the shape runs straight from one measurement to the next.
 */
internal fun DrawScope.drawWaveGraph(
    wave: Wave, inUs: Double, x0: Float, fromX: Float, toX: Float, base: Float, height: Float, usPerPx: Double,
    ink: WaveInk, level: WaveLevel, fill: Float = 0.44f, step: Float = max(1f, 0.45f * density), line: Float = 0.75f * density,
) {
    if (height < 1f || wave.peak.isEmpty() || usPerPx <= 0.0) return
    drawIntoCanvas { cv ->
        val canvas = cv.nativeCanvas
        // Only what can be seen: a long clip is recorded in tiles, and each needs just its own stretch.
        if (!canvas.getClipBounds(Buf.bounds)) return@drawIntoCanvas
        val from = max(fromX, Buf.bounds.left - 2 * step)
        val to = min(toX, Buf.bounds.right + 2 * step)
        if (to <= from) return@drawIntoCanvas
        val perUs = WaveformCache.FINE_PER_SEC / 1e6
        val span = step * usPerPx * perUs
        val far = span > COARSE * 2
        val peaks = if (far) wave.peakCoarse else wave.peak
        val body = if (far) wave.rmsCoarse else wave.rms
        val per = if (far) COARSE else 1
        val k0 = floor((from - x0) / step).toLong()
        val count = min(MAX_POINTS, ((to - from) / step).toInt() + 3)
        Buf.room(count)
        var n = 0
        while (n < count) {
            val gx = x0 + (k0 + n) * step
            val x = gx.coerceIn(from, to)
            val us = inUs + (x - x0) * usPerPx
            val at = us * perUs
            if (at >= wave.peak.size + 1) break
            val v = loudest(peaks, at / per, span / per)
            val h = max(0.5f * density, height * level.at(us, v).coerceIn(0f, 1f))
            val inner = min(h, height * level.at(us, min(v, loudest(body, at / per, span / per))).coerceIn(0f, 1f))
            val c = ink.at(us, v)
            val o = n * 4
            Buf.verts[o] = x; Buf.verts[o + 1] = base - h
            Buf.verts[o + 2] = x; Buf.verts[o + 3] = base
            Buf.colors[n * 2] = c.copy(alpha = c.alpha * fill).toArgb()
            Buf.colors[n * 2 + 1] = c.copy(alpha = c.alpha * fill * 0.55f).toArgb()
            Buf.inner[o] = x; Buf.inner[o + 1] = base - inner
            Buf.inner[o + 2] = x; Buf.inner[o + 3] = base
            n++
            if (gx >= to) break
        }
        if (n < 2) return@drawIntoCanvas
        canvas.drawVertices(
            android.graphics.Canvas.VertexMode.TRIANGLE_STRIP, n * 4, Buf.verts, 0, null, 0, Buf.colors, 0, null, 0, 0, Buf.fillPaint,
        )
        // The body, over the fill, with the same colours.
        canvas.drawVertices(
            android.graphics.Canvas.VertexMode.TRIANGLE_STRIP, n * 4, Buf.inner, 0, null, 0, Buf.colors, 0, null, 0, 0, Buf.fillPaint,
        )
        // The crest, one run of segments for each colour.
        Buf.linePaint.strokeWidth = line
        var i = 0
        while (i < n - 1) {
            val col = Buf.colors[i * 2]
            var m = 0
            while (i < n - 1 && Buf.colors[i * 2] == col) {
                val o = i * 4
                Buf.lines[m] = Buf.verts[o]; Buf.lines[m + 1] = Buf.verts[o + 1]
                Buf.lines[m + 2] = Buf.verts[o + 4]; Buf.lines[m + 3] = Buf.verts[o + 5]
                m += 4; i++
            }
            Buf.linePaint.color = col
            Buf.linePaint.alpha = min(255, ((col ushr 24) / fill).toInt())
            canvas.drawLines(Buf.lines, 0, m, Buf.linePaint)
        }
    }
}

/** One colour all along. */
internal fun DrawScope.drawWaveGraph(
    wave: Wave, inUs: Double, x0: Float, fromX: Float, toX: Float, base: Float, height: Float, usPerPx: Double,
    color: Color, level: WaveLevel, fill: Float = 0.44f, step: Float = max(1f, 0.45f * density), line: Float = 0.75f * density,
) = drawWaveGraph(wave, inUs, x0, fromX, toX, base, height, usPerPx, WaveInk { _, _ -> color }, level, fill, step, line)

/** The loudest value around [at] over [span]; between two values when [span] is less than one of them. */
private fun loudest(d: ByteArray, at: Double, span: Double): Float {
    if (span < 1.0) {
        val p = (at - 0.5).coerceIn(0.0, (d.size - 1).toDouble())
        val i = p.toInt()
        val a = (d[i].toInt() and 0xFF) / 255f
        val b = (d[min(d.size - 1, i + 1)].toInt() and 0xFF) / 255f
        return a + (b - a) * (p - i).toFloat()
    }
    val i0 = (at - span / 2).toInt().coerceIn(0, d.size - 1)
    val i1 = (at + span / 2).toInt().coerceIn(i0 + 1, d.size)
    var m = 0
    for (i in i0 until i1) { val v = d[i].toInt() and 0xFF; if (v > m) m = v }
    return m / 255f
}

private const val MAX_POINTS = 8000

/** Reused from draw to draw (all drawing is on the main thread). */
private object Buf {
    val bounds = android.graphics.Rect()
    var verts = FloatArray(0)
    var inner = FloatArray(0)
    var colors = IntArray(0)
    var lines = FloatArray(0)
    val fillPaint = android.graphics.Paint().apply { color = android.graphics.Color.WHITE; style = android.graphics.Paint.Style.FILL }
    val linePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE; strokeCap = android.graphics.Paint.Cap.ROUND }

    fun room(points: Int) {
        if (colors.size >= points * 2) return
        val p = points * 3 / 2
        verts = FloatArray(p * 4); inner = FloatArray(p * 4); colors = IntArray(p * 2); lines = FloatArray(p * 4)
    }
}

/** Heights on the timeline: a little compressed, nearer to how loud it sounds, so quiet speech does not lie flat. */
internal fun heardHeight(v: Float): Float = if (v <= 0f) 0f else v.coerceAtMost(1f).toDouble().pow(0.62).toFloat()
