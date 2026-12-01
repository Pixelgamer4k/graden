package com.graden.editor.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.graden.editor.EditorViewModel
import com.graden.editor.Ramp
import androidx.compose.animation.core.animateDecay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.roundToInt

/** Normal or Curve, the two ways of setting speed: a small switch with a lit, sliding thumb. */
@Composable
internal fun ModeSwitch(labels: List<String>, index: Int, tint: Color, onChange: (Int) -> Unit) {
    val segW = 74.dp
    val x by androidx.compose.animation.core.animateDpAsState(segW * index, androidx.compose.animation.core.spring(0.8f, 500f), label = "mode")
    Box(Modifier.width(segW * labels.size + 8.dp).height(34.dp).well(sq(11)).padding(4.dp)) {
        Box(Modifier.offset(x = x).width(segW).height(26.dp).gloss(sq(8), on = true, tint = tint, elevation = 2.dp))
        Row {
            labels.forEachIndexed { i, l ->
                Box(Modifier.width(segW).height(26.dp).clickable { onChange(i) }, contentAlignment = Alignment.Center) {
                    Text(l, color = if (i == index) Color(0xFF15161C) else Palette.Text, fontSize = 12.sp, fontWeight = if (i == index) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
    }
}

/**
 * The speed curve: ready-made shapes, and the curve itself, drawn over the clip's own filmstrip with the time it will
 * take on the timeline along the top. Points can be dragged anywhere (they catch lightly on 1× and the round speeds,
 * with a tick); the playhead runs through all of it.
 */
@Composable
internal fun ColumnScope.SpeedCurveSection(vm: EditorViewModel, graphModifier: Modifier) {
    val selected = remember { mutableIntStateOf(-1) }
    CurvePresets(vm, selected)
    Spacer(Modifier.height(6.dp))
    CurveGraph(vm, selected, graphModifier.heightIn(min = 120.dp))
    Spacer(Modifier.height(6.dp))
    CurveTools(vm, selected)
}

/** The curve's points, or a flat line at the current speed when there is no curve yet. */
private fun pointsOf(vm: EditorViewModel): List<Pair<Float, Float>> =
    Ramp.points(vm.trimRamp).ifEmpty { listOf(0f to vm.trimSpeed, 1f to vm.trimSpeed) }

private val CUSTOM: List<Float> get() = Ramp.free(listOf(0f to 1f, 0.25f to 1f, 0.5f to 1f, 0.75f to 1f, 1f to 1f))

@Composable
private fun CurvePresets(vm: EditorViewModel, selected: androidx.compose.runtime.MutableIntState) {
    val all = listOf("Custom" to CUSTOM) + Ramp.PRESETS
    val match = Ramp.PRESETS.indexOfFirst { it.second == vm.trimRamp }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        all.forEachIndexed { i, (name, r) ->
            val on = if (i == 0) match < 0 else match == i - 1
            Column(
                Modifier.width(58.dp).gloss(sq(11), on = on, tint = SpeedBlue, elevation = if (on) 4.dp else 2.dp)
                    .clickable {
                        // Custom keeps a curve already being shaped by hand; otherwise it starts flat at 1×.
                        if (i != 0 || match >= 0 || vm.trimRamp.isEmpty()) vm.shapeTrimRamp(r)
                        selected.intValue = -1
                        vm.trimMark()
                    }
                    .padding(top = 6.dp, bottom = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val ink = if (on) Color(0xFF15161C) else SpeedBlue
                Canvas(Modifier.width(42.dp).height(18.dp)) {
                    val w = size.width; val h = size.height
                    fun y(v: Float) = h - ((ln(v) - ln(0.1f)) / (ln(10f) - ln(0.1f))) * h
                    drawLine(ink.copy(alpha = 0.25f), Offset(0f, y(1f)), Offset(w, y(1f)), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 3f)))
                    val p = Path()
                    for (k in 0..40) { val u = k / 40f; val yy = y(Ramp.speedAtSrc(r, u)); if (k == 0) p.moveTo(0f, yy) else p.lineTo(u * w, yy) }
                    drawPath(p, ink, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                Text(name, color = if (on) Color(0xFF15161C) else Palette.Text, fontSize = 9.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, maxLines = 1, modifier = Modifier.padding(top = 3.dp))
            }
        }
    }
}

private val SPEED_MARKS = listOf(0.1f, 0.25f, 0.5f, 1f, 2f, 4f, 10f)
private val CATCH = listOf(0.25f, 0.5f, 1f, 2f, 4f)

@Composable
private fun CurveGraph(vm: EditorViewModel, selected: androidx.compose.runtime.MutableIntState, modifier: Modifier) {
    val t = vm.trimSession ?: return
    val a = t.asset
    val haptics = LocalHapticFeedback.current
    // The playhead stays in the middle, as on the timelines, and the curve runs under it. [zoom]: 1 shows the whole clip.
    var zoom by remember { mutableFloatStateOf(1f) }
    // The place held under the playhead while a point is moved (the picture shows the point meanwhile), or while gliding.
    var held by remember { androidx.compose.runtime.mutableStateOf<Float?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val motion = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    val decay = androidx.compose.animation.rememberSplineBasedDecay<Float>()
    LaunchedEffect(t.orig.id) { held = null; selected.intValue = -1 }
    val srcLen = (vm.trimOut - vm.trimIn).coerceAtLeast(1L)
    val playU = held ?: ((vm.trimPos - vm.trimIn).toFloat() / srcLen).coerceIn(0f, 1f)
    val playNow by androidx.compose.runtime.rememberUpdatedState(playU)
    val lenNow by androidx.compose.runtime.rememberUpdatedState(srcLen)
    fun go(u: Float, fast: Boolean) { vm.trimSeek(vm.trimIn + (u.coerceIn(0f, 1f) * lenNow).toLong().coerceAtMost(lenNow - 1), fast) }
    fun glideTo(u: Float) {
        val from = playNow
        go(u, fast = false)
        held = from
        motion[0]?.cancel()
        motion[0] = scope.launch { androidx.compose.animation.core.Animatable(from).animateTo(u, androidx.compose.animation.core.spring(0.95f, 500f)) { held = value }; held = null }
    }

    Canvas(
        modifier.padding(horizontal = 12.dp)
            .well(sq(16))
            .pointerInput(t.orig.id) {
                val rulerH = 24.dp.toPx(); val stripH = 32.dp.toPx(); val padX = 36.dp.toPx(); val gTop = rulerH + 8.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val w = size.width.toFloat(); val h = size.height.toFloat()
                    val gBot = h - stripH - 8.dp.toPx()
                    val fit = (w - 2 * padX) * 0.78f
                    motion[0]?.cancel()
                    var centre = playNow
                    fun xOf(u: Float) = w / 2 + (u - centre) * fit * zoom
                    fun uOf(x: Float) = (centre + (x - w / 2) / (fit * zoom)).coerceIn(0f, 1f)
                    fun yOf(v: Float) = gBot - ((ln(v) - ln(0.1f)) / (ln(10f) - ln(0.1f))) * (gBot - gTop)
                    fun vOf(y: Float) = exp(ln(0.1f) + (1f - (y - gTop) / (gBot - gTop)) * (ln(10f) - ln(0.1f))).coerceIn(0.1f, 10f)
                    if (vm.trimPlaying) vm.trimTogglePlay()
                    val pts = pointsOf(vm)
                    val hit = pts.indices.minByOrNull { hypot(xOf(pts[it].first) - down.position.x, yOf(pts[it].second) - down.position.y) }
                        ?.takeIf { hypot(xOf(pts[it].first) - down.position.x, yOf(pts[it].second) - down.position.y) < 26.dp.toPx() }
                    // 0 not yet known, 1 moving a point, 2 scrubbing, 3 pinching.
                    var mode = if (hit != null) 1 else 0
                    var caught: Float? = null
                    if (hit != null) {
                        selected.intValue = hit
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        held = centre
                    }
                    val tracker = androidx.compose.ui.input.pointer.util.VelocityTracker()
                    var lastMove = down.uptimeMillis
                    var touched = false
                    // The finger's offset from the point's centre, so the point does not jump to the finger.
                    val grabDx = hit?.let { xOf(pts[it].first) - down.position.x } ?: 0f
                    val grabDy = hit?.let { yOf(pts[it].second) - down.position.y } ?: 0f
                    var working = pts
                    while (true) {
                        val ev = awaitPointerEvent()
                        val pressed = ev.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        if (pressed.size >= 2) {
                            mode = 3
                            zoom = (zoom * ev.calculateZoom()).coerceIn(0.6f, 40f)
                            centre = (centre - ev.calculatePan().x / (fit * zoom)).coerceIn(0f, 1f)
                            held = centre
                            go(centre, fast = true)
                            ev.changes.forEach { it.consume() }
                            continue
                        }
                        val ch = pressed[0]
                        when (mode) {
                            0 -> if (hypot(ch.position.x - down.position.x, ch.position.y - down.position.y) > viewConfiguration.touchSlop) mode = 2
                            1 -> {
                                val i = hit!!
                                val px = ch.position.x + grabDx
                                val py = ch.position.y + grabDy
                                // The ends stay at the clip's ends; points between keep their order.
                                val gap = 0.012f
                                val u = when (i) {
                                    0 -> 0f
                                    working.size - 1 -> 1f
                                    else -> uOf(px).coerceIn(working[i - 1].first + gap, working[i + 1].first - gap)
                                }
                                var v = vOf(py)
                                // A light catch on 1× and the round speeds: close enough and it sits exactly on them.
                                val near = CATCH.firstOrNull { abs(yOf(it) - py) < 5.dp.toPx() }
                                if (near != null) v = near
                                if (near != caught) { if (near != null) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); caught = near }
                                working = working.toMutableList().also { it[i] = u to v }
                                touched = true
                                vm.shapeTrimRamp(Ramp.free(working))
                                go(u, fast = true)
                            }
                            2 -> {
                                val dx = ch.position.x - ch.previousPosition.x
                                centre = (centre - dx / (fit * zoom)).coerceIn(0f, 1f)
                                held = centre
                                go(centre, fast = true)
                                tracker.addPosition(ch.uptimeMillis, ch.position)
                                if (abs(dx) > 0.5f) lastMove = ch.uptimeMillis
                            }
                        }
                        ch.consume()
                    }
                    when (mode) {
                        0 -> { selected.intValue = -1; glideTo(uOf(down.position.x)) }
                        // The playhead stays where it was; a point only tapped brings it there.
                        1 -> if (touched) { vm.trimMark(); go(centre, fast = false); held = null } else glideTo(pts[hit!!].first)
                        2 -> {
                            val v = tracker.calculateVelocity().x
                            if (android.os.SystemClock.uptimeMillis() - lastMove < 60L && abs(v) > 380.dp.toPx()) motion[0] = scope.launch {
                                var last = 0f
                                androidx.compose.animation.core.AnimationState(0f, -v).animateDecay(decay) {
                                    val d = value - last
                                    last = value
                                    val next = (centre + d / (fit * zoom)).coerceIn(0f, 1f)
                                    if (next == centre && abs(d) > 1f) cancelAnimation()
                                    centre = next
                                    held = centre
                                    go(centre, fast = true)
                                }
                                go(centre, fast = false)
                                held = null
                            } else { go(centre, fast = false); held = null }
                        }
                        3 -> { go(centre, fast = false); held = null }
                    }
                }
            }
    ) {
        val w = size.width; val h = size.height
        val rulerH = 24.dp.toPx(); val stripH = 32.dp.toPx(); val padX = 36.dp.toPx(); val gTop = rulerH + 8.dp.toPx()
        val gBot = h - stripH - 8.dp.toPx()
        val fit = (w - 2 * padX) * 0.78f
        val span = w / (fit * zoom)
        val u0 = playU - span / 2
        fun xOf(u: Float) = w / 2 + (u - playU) * fit * zoom
        fun yOf(v: Float) = gBot - ((ln(v) - ln(0.1f)) / (ln(10f) - ln(0.1f))) * (gBot - gTop)
        val ramp = vm.trimRamp
        val pts = pointsOf(vm)
        fun speedAt(u: Float) = if (ramp.isEmpty()) vm.trimSpeed else Ramp.speedAtSrc(ramp, u)
        val small = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 9.5.sp.toPx(); typeface = android.graphics.Typeface.MONOSPACE; color = Palette.TextDim.toArgb()
        }

        // ---- the ruler: time on the timeline, so the ticks crowd where the clip runs fast and spread where it is slow.
        drawRect(Color.White.copy(alpha = 0.03f), Offset(0f, 0f), Size(w, rulerH))
        drawLine(Color.White.copy(alpha = 0.07f), Offset(0f, rulerH), Offset(w, rulerH), 1f)
        val total = vm.trimLengthUs.coerceAtLeast(1L)
        val visUs = (vm.trimLocalOf(vm.trimIn + ((u0 + span).coerceIn(0f, 1f) * srcLen).toLong()) - vm.trimLocalOf(vm.trimIn + (u0.coerceIn(0f, 1f) * srcLen).toLong())).coerceAtLeast(1L)
        val visW = (xOf(1f).coerceAtMost(w) - xOf(0f).coerceAtLeast(0f)).coerceAtLeast(1f)
        val steps = longArrayOf(20_000, 50_000, 100_000, 250_000, 500_000, 1_000_000, 2_000_000, 5_000_000, 10_000_000, 30_000_000, 60_000_000)
        val step = steps.firstOrNull { visUs / it <= visW / 64.dp.toPx() } ?: steps.last()
        val minor = step / 5
        var lastLabel = -1e9f
        var tt = 0L
        clipRect(0f, 0f, w, rulerH) {
            while (tt <= total) {
                val u = (vm.trimSrcOfLocal(tt) - vm.trimIn).toFloat() / srcLen
                val x = xOf(u)
                if (x > w + 2) break
                if (x >= -2) {
                    val major = tt % step == 0L
                    drawLine(Color.White.copy(alpha = if (major) 0.45f else 0.16f), Offset(x, rulerH - (if (major) 8.dp else 4.dp).toPx()), Offset(x, rulerH), 1.dp.toPx())
                    if (major && x - lastLabel > 46.dp.toPx()) {
                        val s = if (step < 1_000_000) "%.2fs".format(tt / 1e6) else if (tt >= 60_000_000) "%d:%02d".format(tt / 60_000_000, tt / 1_000_000 % 60) else "%ds".format(tt / 1_000_000)
                        drawIntoCanvas { it.nativeCanvas.drawText(s, x + 3.dp.toPx(), 11.dp.toPx(), small) }
                        lastLabel = x
                    }
                }
                tt += minor
            }
        }

        // ---- the graph: speed in doublings, 1× marked.
        for (m in SPEED_MARKS) {
            val y = yOf(m)
            val one = m == 1f
            drawLine(
                Color.White.copy(alpha = if (one) 0.28f else 0.06f), Offset(padX - 6.dp.toPx(), y), Offset(w, y), (if (one) 1.2f else 1f).dp.toPx(),
                pathEffect = if (one) PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())) else null,
            )
            small.color = (if (one) Palette.Text else Palette.TextDim).copy(alpha = if (one) 0.8f else 0.55f).toArgb()
            drawIntoCanvas { it.nativeCanvas.drawText(speedLabel(m), 5.dp.toPx(), y + 3.5f.dp.toPx(), small) }
        }
        // The curve, sampled at every couple of pixels.
        val curve = Path(); val fill = Path()
        val xL = xOf(0f).coerceAtLeast(0f); val xR = xOf(1f).coerceAtMost(w)
        var first = true
        var x = xL
        while (true) {
            val u = (playU + (x - w / 2) / (fit * zoom)).coerceIn(0f, 1f)
            val y = yOf(speedAt(u))
            if (first) { curve.moveTo(x, y); fill.moveTo(x, yOf(1f)); fill.lineTo(x, y); first = false } else { curve.lineTo(x, y); fill.lineTo(x, y) }
            if (x >= xR) break
            x = (x + 2f).coerceAtMost(xR)
        }
        fill.lineTo(xR, yOf(1f)); fill.close()
        // Faster than 1× is lit blue above the line, slower is warm below it.
        clipRect(0f, gTop, w, yOf(1f)) { drawPath(fill, Brush.verticalGradient(listOf(SpeedBlue.copy(alpha = 0.34f), SpeedBlue.copy(alpha = 0.06f)), gTop, yOf(1f))) }
        clipRect(0f, yOf(1f), w, gBot) { drawPath(fill, Brush.verticalGradient(listOf(Palette.Accent.copy(alpha = 0.06f), Palette.Accent.copy(alpha = 0.3f)), yOf(1f), gBot)) }
        drawPath(curve, SpeedBlue.copy(alpha = 0.22f), style = Stroke(7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(curve, SpeedBlue, style = Stroke(2.4f.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

        // ---- the filmstrip under it, the source laid out exactly as the curve's places.
        val sTop = h - stripH - 4.dp.toPx()
        val strip = RoundRect(4.dp.toPx(), sTop, w - 4.dp.toPx(), sTop + stripH, CornerRadius(10.dp.toPx()))
        val stripPath = Path().apply { addRoundRect(strip) }
        clipPath(stripPath) {
            drawRect(Color(0xFF1A1B21), Offset(strip.left, strip.top), Size(strip.width, strip.height))
            if (!a.isAudio) {
                vm.thumbs.version
                val tileW = stripH * (a.width.toFloat() / a.height.coerceAtLeast(1)).coerceIn(0.5f, 1.8f)
                var tx = xOf(0f) + ((strip.left - xOf(0f)) / tileW).toInt().coerceAtLeast(0) * tileW
                var guard = 0
                while (tx < minOf(strip.right, xOf(1f)) && guard++ < 80) {
                    if (tx + tileW > strip.left) {
                        val u = (playU + (tx + tileW / 2 - w / 2) / (fit * zoom)).coerceIn(0f, 1f)
                        val img = vm.thumbs.get(a, (vm.trimIn + (u * srcLen).toLong()).coerceAtMost(a.durationUs - 1), vm.proxies[a.id])
                        if (img != null) {
                            val dstA = tileW / stripH
                            val srcA = img.width.toFloat() / img.height
                            val swi = if (dstA > srcA) img.width else maxOf(1, (img.height * dstA).toInt())
                            val shi = if (dstA > srcA) maxOf(1, (img.width / dstA).toInt()) else img.height
                            drawImage(img, IntOffset((img.width - swi) / 2, (img.height - shi) / 2), IntSize(swi, shi), IntOffset(tx.roundToInt(), sTop.roundToInt()), IntSize(ceil(tileW).toInt() + 1, stripH.roundToInt()), filterQuality = FilterQuality.Low)
                        }
                    }
                    tx += tileW
                }
            }
            // Outside the clip (the ends when zoomed out a little past them): dimmed.
            if (xOf(0f) > strip.left) drawRect(Color.Black.copy(alpha = 0.6f), Offset(strip.left, sTop), Size(xOf(0f) - strip.left, stripH))
            if (xOf(1f) < strip.right) drawRect(Color.Black.copy(alpha = 0.6f), Offset(xOf(1f), sTop), Size(strip.right - xOf(1f), stripH))
            // A shade on top, so it sits under the graph rather than on it.
            drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.35f), Color.Transparent), sTop, sTop + 8.dp.toPx()), Offset(strip.left, sTop), Size(strip.width, 8.dp.toPx()))
        }
        drawRoundRect(Color.White.copy(alpha = 0.1f), Offset(strip.left, strip.top), Size(strip.width, strip.height), CornerRadius(10.dp.toPx()), style = Stroke(1.dp.toPx()))

        // ---- the playhead, through ruler, graph and filmstrip.
        val phx = xOf(playU)
        if (phx in -2f..w + 2f) {
            drawLine(Color.Black.copy(alpha = 0.35f), Offset(phx + 1f, 0f), Offset(phx + 1f, h), 3.dp.toPx())
            drawLine(Palette.Accent.copy(alpha = 0.16f), Offset(phx, 0f), Offset(phx, h), 5.dp.toPx())
            drawLine(Palette.Accent, Offset(phx, 0f), Offset(phx, h), 1.5f.dp.toPx())
            val py = yOf(speedAt(playU))
            drawCircle(Color.White, 4.dp.toPx(), Offset(phx, py))
            drawCircle(SpeedBlue, 2.dp.toPx(), Offset(phx, py))
        }

        // ---- the points: lit beads; the selected one bigger, with its speed above it.
        val tag = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 11.sp.toPx(); typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
            color = Color(0xFF0F1014).toArgb(); textAlign = android.graphics.Paint.Align.CENTER
        }
        if (ramp.isNotEmpty()) pts.forEachIndexed { i, (u, v) ->
            val px = xOf(u); val py = yOf(v)
            if (px < -12 || px > w + 12) return@forEachIndexed
            val sel = i == selected.intValue
            val r = (if (sel) 8.5f else 6.5f).dp.toPx()
            drawCircle(Color.Black.copy(alpha = 0.45f), r + 1.5f.dp.toPx(), Offset(px, py + 1.5f.dp.toPx()))
            drawCircle(Brush.verticalGradient(listOf(Color.White, Color(0xFFCFD6E6)), py - r, py + r), r, Offset(px, py))
            drawCircle(if (sel) SpeedBlue else SpeedBlue.copy(alpha = 0.9f), r * 0.55f, Offset(px, py))
            if (sel) {
                val label = speedLabel(v)
                val tw = tag.measureText(label) + 12.dp.toPx()
                val by = (py - r - 26.dp.toPx()).coerceAtLeast(gTop - 6.dp.toPx())
                val bx = (px - tw / 2).coerceIn(2.dp.toPx(), w - tw - 2.dp.toPx())
                drawRoundRect(SpeedBlue, Offset(bx, by), Size(tw, 19.dp.toPx()), CornerRadius(6.dp.toPx()))
                drawIntoCanvas { it.nativeCanvas.drawText(label, bx + tw / 2, by + 13.5f.dp.toPx(), tag) }
            }
        }
    }
}

/** Under the graph: the speed at the playhead and the clip's length, and adding or taking away a point. */
@Composable
private fun CurveTools(vm: EditorViewModel, selected: androidx.compose.runtime.MutableIntState) {
    val srcLen = (vm.trimOut - vm.trimIn).coerceAtLeast(1L)
    val playU = ((vm.trimPos - vm.trimIn).toFloat() / srcLen).coerceIn(0f, 1f)
    val pts = pointsOf(vm)
    // The point under the playhead (within a hair), which the button takes away.
    val here = if (vm.trimRamp.isEmpty()) -1 else pts.indexOfFirst { abs(it.first - playU) < 0.006f }
    val sel = selected.intValue.takeIf { it in pts.indices && vm.trimRamp.isNotEmpty() } ?: here
    val canRemove = sel > 0 && sel < pts.size - 1
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(speedLabel(vm.trimSpeedAtSrc(vm.trimPos)), color = SpeedBlue, fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            Text(curveSecs(vm.trimLocalOf(vm.trimPos).coerceAtLeast(0L)) + " / " + curveSecs(vm.trimLengthUs), color = Palette.TextDim, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace)
        }
        CurveButton(Lucide.Plus, "Point", enabled = here < 0) {
            val v = vm.trimSpeedAtSrc(vm.trimPos)
            val list = (pts + (playU to v)).sortedBy { it.first }
            vm.shapeTrimRamp(Ramp.free(list))
            selected.intValue = list.indexOfFirst { it.first == playU }
            vm.trimMark()
        }
        Spacer(Modifier.width(7.dp))
        CurveButton(Lucide.Minus, "Remove", enabled = canRemove) {
            vm.shapeTrimRamp(Ramp.free(pts.filterIndexed { i, _ -> i != sel }))
            selected.intValue = -1
            vm.trimMark()
        }
        Spacer(Modifier.width(7.dp))
        CurveButton(Lucide.RotateCcw, "Flat") {
            vm.shapeTrimRamp(CUSTOM)
            selected.intValue = -1
            vm.trimMark()
        }
    }
}

@Composable
private fun CurveButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.alpha(if (enabled) 1f else 0.35f).gloss(sq(10)).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, label, tint = SpeedBlue, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, color = Palette.Text, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
    }
}

private fun curveSecs(us: Long) = "%.2fs".format(us / 1e6)
