package com.graden.editor.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.graden.editor.Clip
import com.graden.editor.EditorViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Which edge of the clip a drag holds. */
internal enum class Edge2 { NONE, IN, OUT }

/**
 * The trim page's timeline, made as the editor's own: the playhead stays in the middle and the timeline runs under it,
 * every layer in its place, the lane being trimmed as tall as there, the others slimmer. Drag to scroll (a flick carries on), pinch
 * to zoom down to single frames, tap any clip to trim that one instead; scrolling on to a neighbour takes it up too.
 *
 * Pulling an edge holds the timeline still under the finger: the edge snaps to whole frames and catches on the
 * playhead, the neighbours, other layers' cuts, beats and flags, pushes a neighbour it runs into, scrolls along at the
 * sides, and moves a tenth as fast once the finger is drawn down below the timeline.
 */
@Composable
internal fun TrimTimeline(vm: EditorViewModel, modifier: Modifier, onEdge: (Edge2) -> Unit) {
    val session = vm.trimSession ?: return
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val edgeNow by rememberUpdatedState(onEdge)
    val g = remember(density) {
        with(density) {
            Geo(
                dp = 1.dp.toPx(), rulerH = 30.dp.toPx(), headerW = 0f, handleW = 18.dp.toPx(), corner = 6.dp.toPx(),
                minTick = 44.dp.toPx(), minPps = 0.5f.dp.toPx(), maxPps = 1600.dp.toPx(), basePps = 48.dp.toPx(),
            )
        }
    }
    val paints = remember(density) { Paints(density) }
    val icons = ClipIcons(rememberVectorPainter(Lucide.Film), rememberVectorPainter(Lucide.Music), rememberVectorPainter(Lucide.Image))
    val path = remember { Path() }
    val nodes = remember { ClipNodes() }
    val thumbsDone = remember { HashSet<Long>() }
    val thumbTick = remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        var seen = -1
        while (true) { delay(330); val v = vm.thumbs.version; if (v != seen) { seen = v; thumbTick.intValue++ } }
    }
    val decay = remember(density) { splineBasedDecay<Float>(density) }
    val motion = remember { arrayOfNulls<Job>(1) }

    var pps by remember { mutableFloatStateOf(0f) }
    /** The timeline's time under the playhead when it is not simply where the clip's own playhead is. */
    var free by remember { mutableStateOf<Double?>(null) }
    var holding by remember { mutableStateOf(Edge2.NONE) }
    var fine by remember { mutableStateOf(false) }
    var caughtAt by remember { mutableStateOf<Long?>(null) }
    var lenWas by remember { mutableStateOf(0L) }

    val touching = remember { booleanArrayOf(false) }
    // Moved from elsewhere (play, the frame steps, undo): the timeline goes back to following the clip's own playhead.
    LaunchedEffect(Unit) {
        androidx.compose.runtime.snapshotFlow { Triple(vm.trimPos, vm.trimPlaying, vm.trimSession) }.collect {
            if (vm.trimPlaying || (!touching[0] && motion[0]?.isActive != true)) free = null
        }
    }

    fun shown(): Double = free ?: (vm.trimStartUs + vm.trimLocalOf(vm.trimPos)).toDouble()
    fun inside(us: Double) = us >= vm.trimStartUs && us <= vm.trimEndUs

    /** Puts timeline time [us] under the playhead; the picture follows while that is inside the clip. */
    fun show(us: Double) {
        if (inside(us)) {
            vm.trimSeek(vm.trimSrcOfLocal((us - vm.trimStartUs).roundToLong()).coerceIn(vm.trimIn, vm.trimOut), fast = true)
            free = us
        } else free = us
    }

    /** Runs the timeline smoothly from where it is to where the clip's playhead is now. */
    fun glide(from: Double) {
        motion[0]?.cancel()
        free = from
        motion[0] = scope.launch {
            val to = (vm.trimStartUs + vm.trimLocalOf(vm.trimPos)).toDouble()
            Animatable(0f).animateTo(1f, spring(0.95f, 500f)) { free = from + (to - from) * value }
            free = null
        }
    }

    fun take(c: Clip, at: Double): Boolean {
        val from = shown()
        val keep = from >= c.startUs && from < c.endUs
        if (!vm.trimSwitchTo(c.id, (if (keep) from else at).roundToLong())) return false
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        glide(from)
        return true
    }

    /** After scrolling: the exact frame; or, come to rest on a neighbour, that clip. */
    fun settle() {
        val at = shown()
        if (inside(at)) { vm.trimSettle(); free = null; return }
        val c = vm.trimLaneNow().firstOrNull { at >= it.startUs && at < it.endUs && vm.canTrim(it.id) }
        if (c != null) take(c, at)
    }

    BoxWithConstraints(modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xFF0C0D11)).border(1.dp, Color(0x12FFFFFF), RoundedCornerShape(14.dp))) {
        val w = constraints.maxWidth.toFloat()
        val hAll = constraints.maxHeight.toFloat()
        if (pps <= 0f && w > 0f) pps = (0.62f * w / (vm.trimLengthUs.coerceAtLeast(1L) / 1e6f)).coerceIn(g.minPps, g.maxPps)
        // The layers from the top down, as in the editor: this one tall, the others as slim bars.
        val order = vm.tracks.asReversed()
        val others = order.size - 1
        val room = hAll - g.rulerH - 10 * g.dp
        val gap = 3 * g.dp
        val slim = if (others == 0) 0f else ((room * 0.5f - gap * others) / others).coerceIn(5 * g.dp, 40 * g.dp)
        val main = (room - others * (slim + gap)).coerceIn(30 * g.dp, 66 * g.dp)
        val used = main + others * (slim + gap)
        val rows = ArrayList<Triple<Int, Float, Float>>()
        var y = g.rulerH + 4 * g.dp + ((room - used) / 2).coerceAtLeast(0f)
        for (t in order) { val h = if (t.id == session.trackId) main else slim; rows += Triple(t.id, y, h); y += h + gap }
        val rowsNow by rememberUpdatedState(rows)

        Canvas(Modifier.fillMaxSize().pointerInput(session) {
            awaitEachGesture {
                touching[0] = false
                val down = awaitFirstDown()
                touching[0] = true
                motion[0]?.cancel()
                if (vm.trimPlaying) vm.trimTogglePlay()
                val cx = size.width / 2f
                fun x(us: Double) = cx + ((us - shown()) / 1e6 * pps).toFloat()
                val usPerPx = 1e6 / pps
                val row = rowsNow.firstOrNull { it.first == session.trackId }
                val left = x(vm.trimStartUs.toDouble()); val right = x(vm.trimEndUs.toDouble())
                val px = down.position.x
                val onRow = row != null && down.position.y > row.second - 12 * g.dp && down.position.y < row.second + row.third + 14 * g.dp
                // Inside reach is short on a short clip, so its middle can still be tapped.
                val inner = min(9 * g.dp, (right - left) / 4)
                val nearIn = onRow && px > left - 28 * g.dp && px < left + inner
                val nearOut = onRow && px < right + 28 * g.dp && px > right - inner
                val edge = when {
                    nearIn && nearOut -> if (abs(px - left) < abs(px - right)) Edge2.IN else Edge2.OUT
                    nearIn -> Edge2.IN
                    nearOut -> Edge2.OUT
                    else -> Edge2.NONE
                }
                if (edge != Edge2.NONE) {
                    edgeNow(edge)
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    var view0 = shown()
                    free = view0
                    holding = edge
                    lenWas = vm.trimLengthUs
                    val len0 = vm.trimLengthUs
                    val isIn = edge == Edge2.IN
                    // On V0 the clip keeps its start, so for a start pulled inwards the timeline gives way instead: the
                    // edge stays under the finger either way.
                    val rolls = session.onV0 && isIn
                    var edgeUs = (if (isIn) vm.trimStartUs else vm.trimEndUs).toDouble()
                    val fixed = if (isIn) vm.trimEndUs else vm.trimStartUs
                    val meet = if (isIn) session.prev?.endUs?.takeIf { !session.onV0 } else session.next?.startUs?.takeIf { !session.onV0 }
                    val catches = if (rolls) LongArray(0) else vm.trimCatches()
                    var pushing = false
                    var finger = down.position
                    fun move() {
                        val reach = (if (fine) 3f else 6f) * g.dp * usPerPx
                        var best: Long? = null
                        var bestD = reach
                        fun consider(t: Long) { val d = abs(t - edgeUs); if (d < bestD) { bestD = d; best = t } }
                        if (vm.snapEnabled) { consider(view0.roundToLong()); for (c in catches) consider(c) }
                        meet?.let(::consider)
                        if (best != null && best != caughtAt) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        caughtAt = best
                        val at = best ?: edgeUs.roundToLong()
                        val len = if (isIn) fixed - at else at - fixed
                        val push = meet != null && (if (isIn) at < meet else at > meet)
                        if (push && !pushing) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        pushing = push
                        if (vm.trimBySpeed) vm.setTrimLengthBySpeed(len, fromLeft = isIn)
                        else if (isIn) vm.setTrimIn(vm.trimOut - (len * vm.trimAvgSpeed.toDouble()).roundToLong(), snap = best == null)
                        else vm.setTrimOut(vm.trimIn + (len * vm.trimAvgSpeed.toDouble()).roundToLong(), snap = best == null)
                        free = if (rolls) view0 + (vm.trimLengthUs - len0) else view0
                    }
                    // At either side the timeline runs along by itself, faster the nearer the finger is to the edge.
                    val run = scope.launch {
                        var last = 0L
                        var armed = false
                        while (true) withFrameNanos { now ->
                            val v = edgeScrollSpeed(finger.x, 0f, size.width.toFloat(), 44 * g.dp, g.dp)
                            if (v == 0f) armed = true
                            if (last != 0L && armed && v != 0f && !rolls) {
                                val d = v * 0.6 * (now - last) / 1e9 / pps * 1e6
                                view0 = (view0 + d).coerceAtLeast(0.0)
                                edgeUs += d
                                move()
                            }
                            last = now
                        }
                    }
                    var moved = false
                    while (true) {
                        val ch = awaitPointerEvent().changes.firstOrNull { it.pressed } ?: break
                        val d = ch.positionChange()
                        finger = ch.position
                        ch.consume()
                        val f = ch.position.y > size.height + 26 * g.dp
                        if (f != fine) { fine = f; haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
                        if (d.x != 0f) { moved = true; edgeUs += d.x * usPerPx * (if (f) 0.1 else 1.0); move() }
                    }
                    run.cancel()
                    fine = false; caughtAt = null; holding = Edge2.NONE
                    val view = free ?: view0
                    if (moved) vm.trimMark()
                    touching[0] = false
                    if (inside(view)) {
                        // The playhead is still in the clip: it stays, showing its own frame again.
                        vm.trimSeek(vm.trimSrcOfLocal((view - vm.trimStartUs).roundToLong()).coerceIn(vm.trimIn, vm.trimOut))
                        free = null
                    } else {
                        // The edge has passed the playhead: the playhead comes back to the edge.
                        vm.trimSeek(if (view < vm.trimStartUs) vm.trimIn else vm.trimOut)
                        glide(view)
                    }
                    return@awaitEachGesture
                }

                // Scroll, zoom or tap.
                val tracker = VelocityTracker()
                tracker.addPosition(down.uptimeMillis, down.position)
                var raw = shown()
                var moved = false
                var pinched = false
                var total = 0f
                var lastMove = down.uptimeMillis
                val end = (vm.tracks.maxOfOrNull { it.endUs } ?: 0L).coerceAtLeast(vm.trimEndUs).toDouble()
                var caught: Long? = null
                val marks = vm.trimCatches()
                while (true) {
                    val ev = awaitPointerEvent()
                    val on = ev.changes.filter { it.pressed }
                    if (on.isEmpty()) break
                    if (on.size >= 2) {
                        pinched = true; moved = true
                        pps = (pps * ev.calculateZoom()).coerceIn(g.minPps, g.maxPps)
                        raw = (raw - ev.calculatePan().x / pps * 1e6).coerceIn(0.0, end)
                        show(raw)
                        ev.changes.forEach { it.consume() }
                        continue
                    }
                    val ch = on[0]
                    val dx = ch.positionChange().x
                    total += dx
                    if (!moved && abs(total) > viewConfiguration.touchSlop) moved = true
                    if (moved) {
                        raw = (raw - dx / pps * 1e6).coerceIn(0.0, end)
                        // A light catch of the playhead on the clip's edges, cuts, beats and flags.
                        val reach = 2.5 * g.dp / pps * 1e6
                        val at = if (!vm.snapEnabled) null else (marks.asSequence() + sequenceOf(vm.trimStartUs, vm.trimEndUs)).minByOrNull { abs(it - raw) }?.takeIf { abs(it - raw) < reach }
                        if (at != null && at != caught) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        caught = at
                        show(at?.toDouble() ?: raw)
                        tracker.addPosition(ch.uptimeMillis, ch.position)
                        if (abs(dx) > 0.5f) lastMove = ch.uptimeMillis
                        ch.consume()
                    }
                }
                if (!moved) {
                    val at = shown() + (down.position.x - cx) / pps * 1e6
                    val r = rowsNow.firstOrNull { down.position.y >= it.second - gap && down.position.y <= it.second + it.third + gap }
                    val lane = if (r?.first == session.trackId) vm.trimLaneNow() else vm.tracks.firstOrNull { it.id == r?.first }?.clips ?: emptyList()
                    val c = lane.firstOrNull { at >= it.startUs && at < it.endUs }
                    if (c != null && c.id != session.orig.id) {
                        if (!vm.canTrim(c.id) || !take(c, at)) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    } else if (inside(at)) {
                        val from = shown()
                        vm.trimSeek(vm.trimSrcOfLocal((at - vm.trimStartUs).roundToLong()).coerceIn(vm.trimIn, vm.trimOut))
                        glide(from)
                    } else if (free != null) settle()
                    touching[0] = false
                    return@awaitEachGesture
                }
                val v = tracker.calculateVelocity().x
                if (!pinched && android.os.SystemClock.uptimeMillis() - lastMove < 60L && abs(v) > 380 * g.dp) {
                    motion[0] = scope.launch {
                        var last = 0f
                        AnimationState(0f, -v).animateDecay(decay) {
                            val d = value - last
                            last = value
                            val next = (raw + d / pps * 1e6).coerceIn(0.0, end)
                            if (next == raw && abs(d) > 1f) cancelAnimation()
                            raw = next
                            show(raw)
                        }
                        settle()
                    }
                } else settle()
                touching[0] = false
            }
        }) {
            vm.waves.version
            val thumbVersion = thumbTick.intValue
            val cx = size.width / 2
            val usPerPx = 1e6 / pps
            val ph = shown()
            fun xOf(us: Long) = cx + ((us - ph) / usPerPx).toFloat()
            val tL = (ph - cx * usPerPx).toLong(); val tR = (ph + cx * usPerPx).toLong()
            val tint = if (vm.trimBySpeed) SpeedBlue else Palette.Accent
            val fps = session.asset.fps.coerceAtLeast(1f)

            // ---- the ruler, down to single frames.
            val frameUs = 1e6 / vm.fps.coerceAtLeast(1f)
            val stepUs: Double = if (frameUs / usPerPx >= g.minTick) frameUs
            else (listOf(2, 5, 10).map { it * frameUs }.firstOrNull { it / usPerPx >= g.minTick && it < 400_000.0 })
                ?: ((RULER_STEPS.firstOrNull { it >= 0.5f && it * pps >= g.minTick } ?: RULER_STEPS.last()) * 1e6)
            val parts = if (stepUs == frameUs) 1 else 5
            drawRect(Brush.verticalGradient(listOf(Color(0xFF191A21), Color(0xFF131419)), 0f, g.rulerH), Offset.Zero, Size(size.width, g.rulerH))
            var k = max(0L, (tL / stepUs).toLong())
            drawIntoCanvas { c ->
                while (k * stepUs <= tR + stepUs) {
                    val at = k * stepUs
                    val tx = cx + ((at - ph) / usPerPx).toFloat()
                    drawLine(Palette.Grid, Offset(tx, g.rulerH), Offset(tx, size.height), 1f)
                    drawLine(Palette.Tick, Offset(tx, g.rulerH - 8 * g.dp), Offset(tx, g.rulerH), 1f)
                    for (p in 1 until parts) { val xm = tx + (stepUs * p / parts / usPerPx).toFloat(); drawLine(Palette.Tick.copy(alpha = 0.7f), Offset(xm, g.rulerH - 4 * g.dp), Offset(xm, g.rulerH), 1f) }
                    val us = at.roundToLong()
                    val whole = abs(us - (us / 1e6).roundToLong() * 1_000_000L) < 2_000L
                    val sec = (us / 1e6).roundToLong()
                    val label = if (whole) "%02d:%02d".format(sec / 60, sec % 60) else "${((us % 1_000_000L) / frameUs).roundToInt()}f"
                    c.nativeCanvas.drawText(label, tx + 4 * g.dp, g.rulerH - 11 * g.dp, if (whole) paints.ruler else paints.rulerMinor)
                    k++
                }
            }
            drawLine(Palette.Line, Offset(0f, g.rulerH), Offset(size.width, g.rulerH), 1f)

            // ---- the layers.
            val mine = vm.trimLaneNow()
            val me = mine.firstOrNull { it.id == session.orig.id } ?: return@Canvas
            clipRect(top = g.rulerH) {
                var audioIndex = 0
                for ((id, top, h) in rows) {
                    val tr = vm.tracks.firstOrNull { it.id == id } ?: continue
                    val isMine = id == session.trackId
                    val alt = if (!tr.video) audioIndex++ % 2 == 1 else false
                    drawRect(Color.Black.copy(alpha = 0.35f), Offset(0f, top - g.dp), Size(size.width, h + 2 * g.dp))
                    drawRect(if (isMine) Color(0xFF1A1B22) else Color(0xFF131419), Offset(0f, top), Size(size.width, h))
                    val clips = (if (isMine) mine else tr.clips).sortedBy { it.startUs }
                    // Gaps on this lane, dashed and timed.
                    if (isMine) for (i in 0 until clips.size - 1) {
                        val gl = xOf(clips[i].endUs); val gr = xOf(clips[i + 1].startUs)
                        if (gr - gl < 4 * g.dp || gr < 0f || gl > size.width) continue
                        drawLine(Color.White.copy(alpha = 0.3f), Offset(gl, top + h / 2), Offset(gr, top + h / 2), g.dp, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4 * g.dp, 4 * g.dp)))
                        val text = "%.2fs".format((clips[i + 1].startUs - clips[i].endUs) / 1e6)
                        val tw = paints.rulerMinor.measureText(text)
                        if (gr - gl > tw + 16 * g.dp) drawIntoCanvas { it.nativeCanvas.drawText(text, (gl + gr - tw) / 2, top + h / 2 - 6 * g.dp, paints.rulerMinor) }
                    }
                    for (c in clips) {
                        val x0 = xOf(c.startUs); val x1 = xOf(c.endUs) - 2 * g.dp
                        if (x1 < -20 * g.dp || x0 > size.width + 20 * g.dp) continue
                        val on = c.id == me.id
                        if (c.isCaption || (!isMine && h < 12 * g.dp)) {
                            drawRoundRect(if (c.isCaption) Color(0xFF5A4A86) else if (tr.video) Color(0xFF2E4775) else Color(0xFF2A6350), Offset(x0, top + 1f), Size(max(2f, x1 - x0), h - 2f), CornerRadius(3 * g.dp))
                            continue
                        }
                        val a = vm.assets[c.assetId]
                        val wave = a?.let(vm.waves::wave)
                        var missing = false
                        val thumb: ((Long) -> androidx.compose.ui.graphics.ImageBitmap?)? = if (!tr.video || h < 12 * g.dp) null else a?.takeIf { !it.isAudio }?.let { asset ->
                            val proxy = vm.proxies[asset.id]
                            if (asset.isImage || proxy != null) { us -> vm.thumbs.get(asset, us, proxy).also { if (it == null) missing = true } } else null
                        }
                        val norm = if (c.snd.normalize) vm.normalizeGain(c) else 1f
                        val bh = h - 2 * g.dp
                        val key = ClipDrawKey(
                            c.copy(startUs = 0L, transition = null, animIn = null, animOut = null, tf = com.graden.editor.Tf(), grade = com.graden.editor.Grade(), beats = emptyList()),
                            a, wave, tr.video, alt, ((x1 - x0) * 2).roundToInt(), (bh * 2).roundToInt(), norm, usPerPx, if (c.id in thumbsDone) -1 else thumbVersion, on,
                        )
                        val cached = !(on && holding != Edge2.NONE) && nodes.draw(this, c.id, key, x0, top + g.dp, x1 - x0, bh) {
                            missing = false
                            drawClipBlock(g, paints, path, icons, a, wave, tr.video, alt, c.inUs, c.durationUs, 0f, x1 - x0, 0f, bh, usPerPx, false, c.snd, norm, c.speed, null, thumb, c.blend, on)
                            if (missing || thumb == null) thumbsDone.remove(c.id) else thumbsDone.add(c.id)
                        }
                        if (!cached) drawClipBlock(g, paints, path, icons, a, wave, tr.video, alt, c.inUs, c.durationUs, x0, x1, top + g.dp, bh, usPerPx, false, c.snd, norm, c.speed, null, thumb, c.blend, on)
                        // The others step back, so the one being worked on stands out.
                        if (!on) drawRoundRect(Color.Black.copy(alpha = if (isMine) 0.28f else 0.42f), Offset(x0, top + g.dp), Size(x1 - x0, bh), CornerRadius(g.corner))
                        val pushed = isMine && ((c.id == session.prev?.id && vm.trimPushing(prev = true)) || (c.id == session.next?.id && vm.trimPushing(prev = false))) && !session.onV0
                        if (pushed) drawRoundRect(tint, Offset(x0, top + g.dp), Size(x1 - x0, bh), CornerRadius(g.corner), style = Stroke(1.6f * g.dp))
                    }
                }
                // What the source still has on either side of the clip, as faint outlines, so it shows how far an edge can go.
                val row = rows.first { it.first == session.trackId }
                val top = row.second; val h = row.third
                val x0 = xOf(me.startUs); val x1 = xOf(me.endUs)
                if (!vm.trimBySpeed) {
                    val spareL = (vm.trimIn / vm.trimAvgSpeed / usPerPx).toFloat()
                    val spareR = ((session.asset.durationUs - vm.trimOut) / vm.trimAvgSpeed / usPerPx).toFloat()
                    val dash = Stroke(g.dp, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3 * g.dp, 3 * g.dp)))
                    if (spareL > 2 * g.dp) drawRoundRect(tint.copy(alpha = 0.4f), Offset(max(x0 - spareL, -50f), top + g.dp), Size(x0 - max(x0 - spareL, -50f), h - 2 * g.dp), CornerRadius(g.corner), style = dash)
                    if (spareR > 2 * g.dp) drawRoundRect(tint.copy(alpha = 0.4f), Offset(x1, top + g.dp), Size(min(spareR, size.width + 50f - x1).coerceAtLeast(0f), h - 2 * g.dp), CornerRadius(g.corner), style = dash)
                }
                drawSelection(g, path, x0, x1 - 2 * g.dp, top - g.dp, h + 2 * g.dp, when (holding) { Edge2.IN -> -1; Edge2.OUT -> 1; else -> 0 }, if (holding == Edge2.NONE) tint else Color.White)
            }

            // ---- beats and flags, to cut on.
            for (b in vm.beatList) { val bx = xOf(b.timeUs); if (bx > -2 && bx < size.width + 2) { drawLine(BeatRed.copy(alpha = 0.5f), Offset(bx, g.rulerH - 4 * g.dp), Offset(bx, size.height), 0.8f * g.dp); drawCircle(BeatRed, 2.2f * g.dp, Offset(bx, g.rulerH - 3 * g.dp)) } }
            for (m in vm.markers) { val bx = xOf(m); if (bx > -2 && bx < size.width + 2) { drawLine(FlagBlue.copy(alpha = 0.5f), Offset(bx, g.rulerH - 8 * g.dp), Offset(bx, size.height), 0.8f * g.dp); drawRect(FlagBlue, Offset(bx, g.rulerH - 8 * g.dp), Size(5 * g.dp, 4 * g.dp)) } }

            // ---- the layers' names, in the corner, out of the clips' way.
            drawRect(Brush.horizontalGradient(listOf(Color(0xFF0C0D11), Color(0xB30C0D11), Color.Transparent), 0f, 34 * g.dp), Offset(0f, g.rulerH), Size(34 * g.dp, size.height - g.rulerH))
            for ((id, top, h) in rows) if (h >= 9 * g.dp) {
                val p = paints.beat
                p.textSize = min(10 * g.dp, h * 0.62f)
                p.color = (if (id == session.trackId) tint else Color(0xFF8B8F9B)).toArgb()
                drawIntoCanvas { it.nativeCanvas.drawText(vm.labelOf(id), 5 * g.dp, top + h / 2 + p.textSize * 0.35f, p) }
            }

            // ---- where an edge has caught, and while one is pulled: how long the clip is and by how much it changed.
            caughtAt?.let { c ->
                val gx = if (c == free?.roundToLong()) cx else xOf(c)
                drawLine(Color.White.copy(alpha = 0.18f), Offset(gx, g.rulerH), Offset(gx, size.height), 4 * g.dp)
                drawLine(Color.White, Offset(gx, g.rulerH), Offset(gx, size.height), 1.2f * g.dp)
            }

            // ---- the playhead, as the editor's.
            drawLine(Palette.Accent.copy(alpha = 0.16f), Offset(cx, g.rulerH), Offset(cx, size.height), 5 * g.dp)
            val capH = 17 * g.dp
            val capTop = 2 * g.dp
            val tipY = capTop + capH + 6.5f * g.dp
            drawLine(Palette.Accent, Offset(cx, tipY - g.dp), Offset(cx, size.height), 1.3f * g.dp)
            path.rewind()
            path.moveTo(cx - 4 * g.dp, capTop + capH + 1.5f * g.dp); path.lineTo(cx + 4 * g.dp, capTop + capH + 1.5f * g.dp); path.lineTo(cx, tipY - 1.5f * g.dp); path.close()
            drawPath(path, Palette.Accent)
            drawPath(path, Palette.Accent, style = Stroke(2.4f * g.dp, join = StrokeJoin.Round))
            val tc = vm.tc(ph.roundToLong().coerceAtLeast(0L))
            val tw = paints.bubble.measureText(tc)
            drawRoundRect(Color(0xF21A1B21), Offset(cx - tw / 2 - 8 * g.dp, capTop), Size(tw + 16 * g.dp, capH), CornerRadius(capH / 2))
            drawRoundRect(Palette.Accent.copy(alpha = 0.55f), Offset(cx - tw / 2 - 8 * g.dp, capTop), Size(tw + 16 * g.dp, capH), CornerRadius(capH / 2), style = Stroke(g.dp))
            drawIntoCanvas { it.nativeCanvas.drawText(tc, cx - tw / 2, capTop + 12.2f * g.dp, paints.bubble) }

            if (holding != Edge2.NONE) {
                val diff = vm.trimLengthUs - lenWas
                val frames = (diff / (1e6 / fps)).roundToInt()
                val label = "%.2fs".format(vm.trimLengthUs / 1e6) + (if (vm.trimBySpeed) "  " + speedLabel(vm.trimAvgSpeed) else "  " + (if (frames >= 0) "+" else "−") + abs(frames) + "f") + if (fine) "  FINE" else ""
                val lw = paints.name.measureText(label)
                val ex = xOf(if (holding == Edge2.IN) me.startUs else me.endUs)
                val bx = (ex - lw / 2 - 10 * g.dp).coerceIn(4 * g.dp, max(4 * g.dp, size.width - lw - 24 * g.dp))
                val row = rows.first { it.first == session.trackId }
                val below = row.second + row.third + 5 * g.dp
                val by = if (below + 22 * g.dp < size.height) below else row.second + row.third - 26 * g.dp
                drawRoundRect(Color(0xF2202229), Offset(bx, by), Size(lw + 20 * g.dp, 22 * g.dp), CornerRadius(8 * g.dp))
                drawRoundRect((if (fine) Palette.Accent else tint).copy(alpha = 0.7f), Offset(bx, by), Size(lw + 20 * g.dp, 22 * g.dp), CornerRadius(8 * g.dp), style = Stroke(g.dp))
                drawIntoCanvas { it.nativeCanvas.drawText(label, bx + 10 * g.dp, by + 15.5f * g.dp, paints.name) }
            }
            nodes.endFrame()
        }
    }
}
