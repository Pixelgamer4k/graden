package com.graden.editor.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.graden.editor.EditorViewModel

/**
 * The clip's own actions, shown after a second tap on a selected clip (its frame turns accent): one slim lit bar with a
 * small pointer to its clip. Keyframe (◆+ adds one at the playhead with what is shown there; on a keyframe it is ◆− and
 * takes it away), Curve, Lock (the clip's layer), Duplicate and Delete.
 *
 * It lives in the lanes' area of the timeline: above its clip if there is room under the ruler, else below it, and on a
 * timeline too short for either, along its bottom edge. It follows the visible part of the clip sideways. [laneTop] and
 * [laneH] are the clip's lane inside the timeline, in pixels, read as it is placed so it moves without recomposing.
 */
@Composable
internal fun ClipActionBar(vm: EditorViewModel, l: com.graden.editor.EditorViewModel.Located, show: Boolean, rulerH: Float, headerW: Float, laneTop: () -> Float, laneH: () -> Float) {
    val picture = vm.motionClip() != null
    // 1: the pointer is at the bottom (the bar is above its clip); -1: at the top; 0: none.
    var side by remember { mutableIntStateOf(1) }
    var tipX by remember { mutableFloatStateOf(0f) }
    AnimatedVisibility(
        show,
        Modifier.layout { m, c ->
            val p = m.measure(c.copy(minWidth = 0, minHeight = 0))
            val w = c.maxWidth; val h = c.maxHeight
            layout(w, h) {
                val gap = 1.dp.toPx()
                val pps = vm.pxPerSec / 1e6f
                val x0 = w / 2f + (l.startUs - vm.playheadUs) * pps
                val x1 = x0 + l.clip.durationUs * pps
                val lo = headerW + 4.dp.toPx(); val hi = w - 4.dp.toPx()
                val mid = (x0.coerceIn(lo, hi) + x1.coerceIn(lo, hi)) / 2f
                val x = (mid - p.width / 2f).coerceIn(lo, (hi - p.width).coerceAtLeast(lo))
                val top = laneTop(); val bottom = top + laneH()
                val above = top - p.height - gap
                val below = bottom + gap
                val y: Float
                when {
                    above >= rulerH -> { y = above; side = 1 }
                    below + p.height <= h -> { y = below; side = -1 }
                    else -> { y = (h - p.height).toFloat().coerceAtLeast(rulerH); side = 0 }
                }
                tipX = (mid - x).coerceIn(24.dp.toPx(), (p.width - 24.dp.toPx()).coerceAtLeast(24.dp.toPx()))
                p.place(x.toInt(), y.toInt())
            }
        },
        enter = scaleIn(spring(0.7f, 620f), 0.8f, TransformOrigin(0.5f, if (side >= 0) 1f else 0f)) + fadeIn(tween(110)),
        exit = scaleOut(tween(120), 0.9f, TransformOrigin(0.5f, if (side >= 0) 1f else 0f)) + fadeOut(tween(110)),
    ) {
        val shape = RoundedCornerShape(15.dp)
        Row(
            Modifier.padding(horizontal = 4.dp, vertical = 7.dp)
                .drawBehind {
                    // The pointer, behind the bar so its edge runs on from it.
                    if (side != 0) {
                        val x = tipX - 4.dp.toPx(); val r = 7.dp.toPx(); val t = 6.dp.toPx()
                        val y = if (side > 0) size.height - 1f else 1f
                        val path = Path().apply { moveTo(x - r, y); lineTo(x, y + t * side); lineTo(x + r, y); close() }
                        drawPath(path, if (side > 0) Color(0xFF31343F) else Color(0xFF474B59))
                    }
                }
                .shadow(16.dp, shape, ambientColor = Color.Black, spotColor = Color.Black).clip(shape)
                .background(BarFill).border(1.dp, BarRim, shape)
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(horizontal = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (picture) {
                val onKey = vm.keyHere() != null
                Action(null, if (onKey) "Remove" else "Keyframe", ink = Palette.Accent, diamond = if (onKey) -1 else 1) { vm.toggleKey() }
                // Only between two keyframes is there a stretch to shape; elsewhere it stays greyed.
                Action(null, "Curve", curve = true, enabled = vm.curveSegment() != null) { vm.openCurve() }
                Seam()
            }
            Action(Lucide.Lock, "Lock") { vm.toggleLock(l.trackId) }
            Action(Lucide.Copy, "Duplicate") { vm.duplicateSelected() }
            Seam()
            Action(Lucide.Trash, "Delete", ink = Color(0xFFFF7B74)) { vm.deleteSelected() }
        }
    }
}

// A step lighter than the lanes and the panels, so the bar reads as lying on top of them.
private val BarFill = Brush.verticalGradient(listOf(Color(0xFF474B59), Color(0xFF31343F)))
private val BarRim = Brush.verticalGradient(listOf(Color(0x66FFFFFF), Color(0x1FFFFFFF)))

/** A thin line between groups of actions. */
@Composable
private fun Seam() = Box(Modifier.width(1.dp).height(24.dp).background(Color(0x24FFFFFF)))

@Composable
private fun Action(icon: ImageVector?, label: String, ink: Color = Color(0xFFF1F2F5), diamond: Int = 0, curve: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val tint = if (enabled) ink else ink.copy(alpha = 0.32f)
    Column(
        Modifier.width(51.dp).height(42.dp).clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
            if (curve) CurveGlyph(tint)
            else if (diamond != 0) KeyDiamond(tint, plus = diamond > 0)
            else if (icon != null) Icon(icon, label, tint = tint, modifier = Modifier.size(17.dp))
        }
        Text(label, color = tint, fontSize = 9.5.sp, lineHeight = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 2.dp))
    }
}

/** A keyframe: a diamond with a plus (add) or a minus (remove) inside. */
@Composable
private fun KeyDiamond(ink: Color, plus: Boolean) {
    Canvas(Modifier.size(18.dp)) {
        val cx = size.width / 2; val cy = size.height / 2
        val ry = size.height * 0.48f // a gem: taller than it is wide, not a turned square
        val rx = ry * 0.72f
        val s = 1.5.dp.toPx()
        val d = Path().apply { moveTo(cx, cy - ry); lineTo(cx + rx, cy); lineTo(cx, cy + ry); lineTo(cx - rx, cy); close() }
        drawPath(d, ink, style = Stroke(s, join = StrokeJoin.Round))
        val a = rx * 0.48f
        drawLine(ink, Offset(cx - a, cy), Offset(cx + a, cy), s, StrokeCap.Round)
        if (plus) drawLine(ink, Offset(cx, cy - a), Offset(cx, cy + a), s, StrokeCap.Round)
    }
}

/** A small ease curve between two keyframe dots. */
@Composable
private fun CurveGlyph(ink: Color) {
    Canvas(Modifier.size(18.dp)) {
        val w = size.width; val h = size.height
        val s = 1.5.dp.toPx()
        val a = Offset(w * 0.12f, h * 0.84f); val b = Offset(w * 0.88f, h * 0.16f)
        val p = Path().apply { moveTo(a.x, a.y); cubicTo(w * 0.62f, a.y, w * 0.38f, b.y, b.x, b.y) }
        drawPath(p, ink, style = Stroke(s, cap = StrokeCap.Round))
        drawCircle(ink, 2.dp.toPx(), a)
        drawCircle(ink, 2.dp.toPx(), b)
    }
}
