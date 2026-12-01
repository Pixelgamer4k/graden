package com.graden.editor.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.graden.editor.Clip
import com.graden.editor.EditorViewModel
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Mark beats: the clip's own sound along a timeline of its own, under the editor's whole timeline. The big key marks a
 * beat at the playhead, also while it plays (at half speed, if that is easier to follow); right on a beat it takes that
 * one away. Every beat shows here as a number and on the editor's timeline as a small note, and the magnet catches it.
 */
@Composable
internal fun ColumnScope.BeatsDock(vm: EditorViewModel) {
    val clip = vm.beatsClip()
    LaunchedEffect(vm.beatsClipId, clip == null) { if (vm.beatsClipId != null && clip == null) vm.closeBeats() }
    // Another clip with sound tapped on the timeline above: its beats instead.
    val sel = vm.selectedClipId
    LaunchedEffect(sel) {
        if (sel != null && vm.beatsClipId != null && sel != vm.beatsClipId && vm.locate(sel)?.clip?.let(vm::canBeat) == true) vm.openBeats(sel)
    }
    var last by remember { mutableStateOf(clip) }
    if (clip != null) last = clip
    val c = last ?: return
    val list = vm.beats[c.id] ?: emptyList()
    val name = vm.assets[c.assetId]?.name ?: ""
    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
        val short = maxHeight < 250.dp
        val narrow = maxWidth < 350.dp
        Column(Modifier.fillMaxSize()) {
            DockHeader(
                "Beats", (if (list.isEmpty()) "None yet" else if (list.size == 1) "1 beat" else "${list.size} beats") + (if (narrow) "" else " · $name"),
                onCancel = null, onDone = { vm.closeBeats() },
            ) {
                if (short) SoonChip { vm.say("Auto beats is coming soon") }
                RateSwitch(vm)
            }
            if (!short) AutoBeats { vm.say("Auto beats is coming soon") }
            BeatStrip(vm, c, list, Modifier.fillMaxWidth().weight(1f).padding(horizontal = 10.dp, vertical = 4.dp))
            Keys(vm, c, list, if (short) 46.dp else 56.dp)
        }
    }
}

/** Half speed or full. */
@Composable
private fun RateSwitch(vm: EditorViewModel) {
    Row(Modifier.height(34.dp).clip(RoundedCornerShape(11.dp)).background(Color(0xFF0F1014)).border(1.dp, Kit.Rim, RoundedCornerShape(11.dp)).padding(3.dp)) {
        for ((r, label) in listOf(0.5f to "0.5×", 1f to "1×")) {
            val on = vm.playRate == r
            Box(
                Modifier.width(40.dp).height(28.dp).then(if (on) Modifier.raised(RoundedCornerShape(9.dp)) else Modifier.clip(RoundedCornerShape(9.dp))).clickable { vm.choosePlayRate(r) },
                contentAlignment = Alignment.Center,
            ) { Text(label, color = if (on) Palette.Accent else Kit.Dim, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, maxLines = 1, softWrap = false) }
        }
    }
}

@Composable
private fun AutoBeats(onClick: () -> Unit) {
    val shape = RoundedCornerShape(13.dp)
    Row(
        Modifier.padding(horizontal = 12.dp, vertical = 3.dp).fillMaxWidth().height(40.dp).clip(shape).background(Color(0x14FFFFFF)).border(1.dp, Kit.Rim, shape)
            .clickable(onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Lucide.Sparkles, null, tint = Kit.Dim, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(10.dp))
        Text("Auto beats", color = Kit.Dim, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        SoonTag()
    }
}

@Composable
private fun SoonChip(onClick: () -> Unit) {
    Row(Modifier.height(34.dp).clip(RoundedCornerShape(11.dp)).background(Color(0x14FFFFFF)).clickable(onClick = onClick).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Lucide.Sparkles, "Auto beats", tint = Kit.Dim, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(5.dp))
        SoonTag()
    }
}

@Composable
private fun SoonTag() = Text(
    "SOON", color = Kit.Ink, fontSize = 8.sp, lineHeight = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp,
    modifier = Modifier.clip(RoundedCornerShape(5.dp)).background(Palette.Accent).padding(horizontal = 5.dp, vertical = 2.dp),
)

/** Clear, the beat before, the beat key, the beat after, play. */
@Composable
private fun Keys(vm: EditorViewModel, c: Clip, list: List<EditorViewModel.Beat>, big: Dp) {
    val view = LocalView.current
    val here by remember(c.id) { derivedStateOf { if (vm.isPlaying) null else vm.beatHere() } }
    val inside by remember(c.id) { derivedStateOf { vm.beatsClip()?.let { vm.playheadUs >= it.startUs && vm.playheadUs < it.endUs } == true } }
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
    ) {
        BarKey(Lucide.RotateCcw, "Clear all beats", 40.dp, enabled = list.isNotEmpty()) { vm.clearBeats() }
        BarKey(Lucide.PrevCut, "Previous beat", 40.dp, enabled = list.isNotEmpty()) { vm.jumpBeat(false) }
        BeatKey(here?.n, big, inside || here != null) {
            view.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            val b = here
            if (b != null) vm.removeBeat(b.clipId, b.srcUs) else vm.addBeat()
        }
        BarKey(Lucide.NextCut, "Next beat", 40.dp, enabled = list.isNotEmpty()) { vm.jumpBeat(true) }
        PlayKey(vm.isPlaying, 42.dp) { vm.playBeats() }
    }
}

private val RedFill = Brush.verticalGradient(listOf(Color(0xFFFF7B78), Color(0xFFE8474C), Color(0xFFC9343C)))
private val RedRim = Brush.verticalGradient(listOf(Color(0x80FFFFFF), Color(0x14FFFFFF)))

/** The key that marks a beat; on a beat ([n]) it deletes it. It answers on touch down, so a beat lands when the finger does. */
@Composable
private fun BeatKey(n: Int?, side: Dp, enabled: Boolean, onHit: () -> Unit) {
    val hit by rememberUpdatedState(onHit)
    val can by rememberUpdatedState(enabled)
    var down by remember { mutableStateOf(false) }
    val k by animateFloatAsState(if (down) 0.9f else 1f, spring(0.55f, 900f), label = "beat")
    val del = n != null
    Box(
        Modifier.size(side * 1.5f, side).graphicsLayer { scaleX = k; scaleY = k; alpha = if (enabled) 1f else 0.45f }
            .shadow(9.dp, CircleShape, ambientColor = Color.Black, spotColor = if (del) Color.Black else BeatRed)
            .clip(CircleShape).then(if (del) Modifier.background(Kit.RaisedFill).border(1.dp, BeatRed.copy(alpha = 0.7f), CircleShape) else Modifier.background(RedFill).border(1.dp, RedRim, CircleShape))
            .drawWithContent {
                drawContent()
                drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = if (del) 0.06f else 0.22f), Color.Transparent), 0f, size.height * 0.55f), size = size.copy(height = size.height * 0.55f))
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val d = awaitFirstDown()
                    d.consume()
                    if (!can) return@awaitEachGesture
                    down = true
                    hit()
                    while (true) { val e = awaitPointerEvent(); e.changes.forEach { it.consume() }; if (e.changes.none { it.pressed }) break }
                    down = false
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (del) Lucide.Trash else Lucide.Music, if (del) "Delete beat $n" else "Mark a beat", tint = if (del) BeatRed else Color.White, modifier = Modifier.size(side * 0.4f))
            if (n != null) {
                Spacer(Modifier.width(5.dp))
                Text("$n", color = BeatRed, fontSize = 15.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            }
        }
    }
}

/**
 * The clip on a timeline of its own, the playhead fixed in the middle: its sound, its beats as numbers in red, and a
 * ruler counting from the clip's start. Drag to move through it, pinch to zoom, tap a number to go to that beat.
 */
@Composable
private fun BeatStrip(vm: EditorViewModel, c: Clip, list: List<EditorViewModel.Beat>, modifier: Modifier) {
    var pps by remember { mutableFloatStateOf(0f) }
    val beatsNow by rememberUpdatedState(list)
    val clipNow by rememberUpdatedState(c)
    val view = LocalView.current
    val text = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textAlign = android.graphics.Paint.Align.CENTER } }
    val shape = RoundedCornerShape(14.dp)
    Canvas(
        modifier.clip(shape).background(Color(0xFF0F1014)).border(1.dp, Color(0x12FFFFFF), shape)
            .pointerInput(Unit) {
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val first = awaitFirstDown()
                    var moved = false
                    var upward = false
                    var total = Offset.Zero
                    while (true) {
                        val ev = awaitPointerEvent()
                        val on = ev.changes.filter { it.pressed }
                        if (on.isEmpty()) break
                        if (upward) continue
                        if (on.size >= 2) {
                            if (!moved) { moved = true; vm.scrubStart() }
                            pps = (pps * ev.calculateZoom()).coerceIn(12f * density, 900f * density)
                            ev.changes.forEach { it.consume() }
                            continue
                        }
                        val d = on[0].positionChange()
                        total += d
                        if (!moved) {
                            // Up and down belongs to the panel (pulling it away).
                            if (abs(total.y) > slop && abs(total.y) > abs(total.x)) { upward = true; continue }
                            if (abs(total.x) > slop) { moved = true; vm.scrubStart() }
                        }
                        if (moved) {
                            val k = clipNow
                            val want = (vm.playheadUs - d.x / pps * 1e6f).toLong().coerceIn(k.startUs, max(k.startUs, k.endUs - 1_000L))
                            vm.scrubBy(want - vm.playheadUs)
                            on[0].consume()
                        }
                    }
                    if (moved) vm.scrubEnd()
                    else if (!upward && pps > 0f) {
                        // A tap: on a number, to that beat; anywhere else, to that time.
                        val k = clipNow
                        fun x(us: Long) = size.width / 2f + (us - vm.playheadUs) / 1e6f * pps
                        val near = beatsNow.minByOrNull { abs(x(it.timeUs) - first.position.x) }?.takeIf { abs(x(it.timeUs) - first.position.x) < 18.dp.toPx() }
                        view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        if (near != null && first.position.y < 34.dp.toPx()) vm.seek(near.timeUs)
                        else vm.seek((vm.playheadUs + ((first.position.x - size.width / 2f) / pps * 1e6f).toLong()).coerceIn(k.startUs, max(k.startUs, k.endUs - 1_000L)))
                    }
                }
            },
    ) {
        vm.waves.version
        if (pps == 0f) pps = 64f * density * 1f
        val dp = density
        val w = size.width
        val cx = w / 2
        val ph = vm.playheadUs
        val usPerPx = 1e6 / pps
        fun xOf(us: Long) = cx + ((us - ph) / usPerPx).toFloat()
        val rulerH = min(18 * dp, size.height * 0.2f)
        val headH = min(22 * dp, size.height * 0.28f)
        val top = headH
        val h = size.height - headH - rulerH
        val x0 = xOf(c.startUs)
        val x1 = xOf(c.endUs)
        val a = vm.assets[c.assetId]
        // The clip.
        val r = CornerRadius(7 * dp)
        val vx0 = max(x0, -8 * dp); val vx1 = min(x1, w + 8 * dp)
        if (vx1 > vx0 && h > 4 * dp) {
            val body = if (a?.isAudio == true) Color(0xFF17372C) else Color(0xFF1B2A47)
            val clipPath = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(vx0, top, vx1, top + h, r)) }
            drawPath(clipPath, body)
            val wave = a?.let(vm.waves::wave)
            if (wave != null) {
                val vol = if (c.snd.muted) 0f else 1f
                val ink = if (a.isAudio) Color(0xFF6FD9A6) else Color(0xFF86AEFF)
                drawContext.canvas.save()
                drawContext.canvas.clipPath(clipPath)
                drawWaveGraph(wave, c.inUs.toDouble(), x0, vx0, vx1, top + h, h - 4 * dp, usPerPx * c.speed, ink, WaveLevel { _, v -> heardHeight(v * max(vol, 0.25f)) })
                drawContext.canvas.restore()
            }
            drawPath(clipPath, Color.White.copy(alpha = 0.10f), style = Stroke(dp))
        }
        val canvas = drawContext.canvas.nativeCanvas
        // The ruler, from the clip's start.
        val step = STEPS.firstOrNull { it * pps >= 52 * dp } ?: STEPS.last()
        val stepUs = (step * 1e6).toLong()
        text.textSize = min(9.5f * dp, rulerH * 0.6f)
        text.typeface = android.graphics.Typeface.MONOSPACE
        text.color = Color(0xFF8B8F9B).toArgb()
        var k = max(0L, ((0 - cx) * usPerPx + ph - c.startUs).toLong() / stepUs)
        while (k * stepUs <= c.durationUs) {
            val x = xOf(c.startUs + k * stepUs)
            if (x > w + 30 * dp) break
            val s = k * stepUs / 1e6
            canvas.drawText(if (step < 1.0) "%.1f".format(s) else "%d:%02d".format((s / 60).toInt(), (s % 60).toInt()), x, size.height - rulerH * 0.3f, text)
            val mid = xOf(c.startUs + k * stepUs + stepUs / 2)
            if (mid < x1) drawCircle(Color(0xFF50535E), 1.1f * dp, Offset(mid, size.height - rulerH * 0.5f))
            k++
        }
        // The playhead, under the numbers.
        drawLine(Palette.Accent.copy(alpha = 0.2f), Offset(cx, 0f), Offset(cx, size.height), 5 * dp)
        drawLine(Palette.Accent, Offset(cx, 0f), Offset(cx, size.height), 1.6f * dp)
        // The beats: a red line, and its number above. Far apart they are round tags; crowded, only small ticks stay.
        text.typeface = android.graphics.Typeface.DEFAULT_BOLD
        val here = list.minByOrNull { abs(it.timeUs - ph) }?.takeIf { abs(it.timeUs - ph) < 20_000L }
        var free = -1e9f
        for (b in list) {
            val x = xOf(b.timeUs)
            if (x < -20 * dp || x > w + 20 * dp) continue
            val on = b === here
            drawLine(BeatRed.copy(alpha = if (on) 1f else 0.75f), Offset(x, headH - 3 * dp), Offset(x, top + h), (if (on) 1.8f else 1.2f) * dp)
            val label = "${b.n}"
            text.textSize = min(10.5f * dp, headH * 0.5f)
            val tagH = min(17 * dp, headH - 3 * dp)
            val tagW = max(tagH, text.measureText(label) + 8 * dp)
            if (!on && x - tagW / 2 < free) { drawCircle(BeatRed, 1.8f * dp, Offset(x, headH - 4 * dp)); continue }
            free = x + tagW / 2 + 1.5f * dp
            drawRoundRect(BeatRed, Offset(x - tagW / 2, 2 * dp), Size(tagW, tagH), CornerRadius(tagH / 2))
            if (on) drawRoundRect(Color.White, Offset(x - tagW / 2, 2 * dp), Size(tagW, tagH), CornerRadius(tagH / 2), style = Stroke(1.5f * dp))
            text.color = Color.White.toArgb()
            canvas.drawText(label, x, 2 * dp + tagH / 2 + text.textSize * 0.35f, text)
        }
    }
}

private val STEPS = doubleArrayOf(0.1, 0.2, 0.5, 1.0, 2.0, 5.0, 10.0, 30.0, 60.0, 300.0)
