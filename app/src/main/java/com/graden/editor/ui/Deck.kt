package com.graden.editor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.graden.editor.EditorViewModel

/*
 * The playback deck and the page bars: one make for the editor and for every page (Color, Sound, Stabilize, Cinema), so
 * play, the frame steps, undo and redo are the same raised, lit buttons wherever they are.
 */

/**
 * Sizes for a deck, as fractions of the room it has rather than fixed dp: it keeps the same proportions on every phone,
 * smaller on narrow screens and larger on wide ones, and ignores the system font size.
 */
internal class DeckUnit(val u: Dp, private val density: Density) {
    fun dp(v: Float) = u * v
    fun sp(v: Float) = with(density) { (u * v).toPx().toSp() / fontScale }
}

/** A transport button: raised, lit from above, as a hardware button; the quiet ones (undo, redo) sit flat in a raised group of their own. */
@Composable
internal fun DeckButton(icon: ImageVector, label: String, k: DeckUnit, enabled: Boolean = true, filled: Boolean = true, side: Float = if (filled) 42f else 36f, onClick: () -> Unit) {
    Box(
        Modifier.size(k.dp(side)).then(if (filled) Modifier.raised(RoundedCornerShape(k.dp(side * 0.31f))) else Modifier.clip(RoundedCornerShape(k.dp(11f))))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = if (enabled) Color(0xFFE4E5EA) else Color(0xFFC9CBD3).copy(alpha = 0.28f), modifier = Modifier.size(k.dp(side * 0.5f)))
    }
}

/** Play: the one button used constantly, so it is the one that stands out. */
@Composable
internal fun PlayKey(playing: Boolean, side: Dp, label: String = if (playing) "Pause" else "Play", onClick: () -> Unit) {
    Box(Modifier.size(side).raised(CircleShape, on = true, elevation = side * 0.15f).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(if (playing) Lucide.Pause else Lucide.Play, label, tint = Kit.Ink, modifier = Modifier.padding(start = if (playing) 0.dp else side * 0.04f).size(side * 0.44f))
    }
}

/**
 * A timecode, drawn rather than laid out: [text] is read only while drawing, so digits changing every frame cost one
 * small redraw, with no recomposition, measuring or layout.
 */
@Composable
internal fun DeckTime(color: Color, size: Float, k: DeckUnit, text: () -> String) {
    val density = LocalDensity.current
    val px = with(density) { k.dp(size).toPx() }
    val paint = remember(px, color) {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
            textSize = px
            this.color = color.toArgb()
        }
    }
    val width = with(density) { (paint.measureText("00:00:00") + 2f).toDp() }
    Box(Modifier.width(width).height(k.dp(size + 4f)).drawBehind {
        drawContext.canvas.nativeCanvas.drawText(text(), 0f, this.size.height / 2 - (paint.ascent() + paint.descent()) / 2, paint)
    })
}

/** A deck for a page: a raised panel with [left] at its start, playback in the middle and [right] at its end. */
@Composable
internal fun PageDeck(
    modifier: Modifier = Modifier, left: @Composable (DeckUnit) -> Unit, right: @Composable RowScope.(DeckUnit) -> Unit = {}, keys: @Composable RowScope.(DeckUnit) -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
        // Capped, so in a wide panel it stays the size of a hand.
        val k = DeckUnit(maxWidth.coerceAtMost(440.dp) / 384f, LocalDensity.current)
        Row(Modifier.fillMaxWidth().height(k.dp(54f)).panel(RoundedCornerShape(k.dp(18f))).padding(start = k.dp(13f), end = k.dp(10f)), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) { left(k) }
            Row(horizontalArrangement = Arrangement.spacedBy(k.dp(6f)), verticalAlignment = Alignment.CenterVertically) { keys(k) }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) { right(k) }
        }
    }
}

/** How tall a [PageDeck] is in a panel [width] wide. */
internal fun pageDeckHeight(width: Dp): Dp = ((width - 16.dp).coerceAtMost(440.dp) / 384f) * 54f + 8.dp

/** Color's, Cinema's and Sound's deck: the time, the HDR switch and which clip this is; the cuts, the frames and play. */
@Composable
internal fun ColorTransport(vm: EditorViewModel, undo: Boolean = true) {
    // Which clip of the project this is, counting the pictures on every layer in time order.
    val all by remember { derivedStateOf { vm.tracks.filter { it.pictures }.flatMap { it.clips }.sortedBy { it.startUs } } }
    val at by remember { derivedStateOf { vm.gradeTarget?.let { t -> all.indexOfFirst { it.id == t.clip.id } } ?: -1 } }
    PageDeck(
        left = { k ->
            Column(verticalArrangement = Arrangement.spacedBy(k.dp(3f))) {
                DeckTime(Palette.Accent, 12.5f, k) { vm.tc(vm.playheadUs) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HdrToggle(vm, k.sp(8.5f), k.dp(6f), k.dp(1.5f))
                    if (com.graden.editor.GradeGl.hdrSupported) Spacer(Modifier.width(k.dp(6f)))
                    Text(if (at >= 0) "${at + 1}/${all.size}" else "–/${all.size}", color = Palette.TextDim, fontSize = k.sp(10f), lineHeight = k.sp(12f), fontFamily = FontFamily.Monospace, maxLines = 1, softWrap = false)
                }
            }
        },
        right = { k -> if (undo) UndoRedo(vm, k) },
    ) { k ->
        DeckButton(Lucide.PrevCut, "Previous cut", k, side = 33f) { vm.jumpClip(-1) }
        DeckButton(Lucide.FrameBack, "Back one frame", k, side = 33f) { vm.stepFrames(-1) }
        PlayKey(vm.isPlaying, k.dp(44f)) { vm.togglePlay() }
        DeckButton(Lucide.FrameForward, "Forward one frame", k, side = 33f) { vm.stepFrames(1) }
        DeckButton(Lucide.NextCut, "Next cut", k, side = 33f) { vm.jumpClip(1) }
    }
}

/** Undo and redo together, in one raised group, as in the editor. */
@Composable
internal fun UndoRedo(vm: EditorViewModel, k: DeckUnit, side: Float = 30f) {
    Row(Modifier.raised(RoundedCornerShape(k.dp(12f))).padding(k.dp(1.5f)), verticalAlignment = Alignment.CenterVertically) {
        DeckButton(Lucide.Undo, "Undo", k, enabled = vm.canUndo, filled = false, side = side) { vm.undo() }
        DeckButton(Lucide.Redo, "Redo", k, enabled = vm.canRedo, filled = false, side = side) { vm.redo() }
    }
}

// ---- a page's top bar ------------------------------------------------------------------------------------------------

/** A raised button of a page's top bar. */
@Composable
internal fun BarKey(icon: ImageVector, label: String, side: Dp = 36.dp, enabled: Boolean = true, lit: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.size(side).graphicsLayer { alpha = if (enabled) 1f else 0.5f }.raised(RoundedCornerShape(side * 0.32f)).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = if (lit) Palette.Accent else Color(0xFFE4E5EA), modifier = Modifier.size(side * 0.5f)) }
}

/** Several buttons in one raised group. */
@Composable
internal fun BarGroup(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.raised(RoundedCornerShape(12.dp)).padding(2.dp), verticalAlignment = Alignment.CenterVertically, content = content)
}

/** A button inside a [BarGroup]: flat, its place lit while it is on. */
@Composable
internal fun GroupKey(icon: ImageVector, label: String, side: Dp = 32.dp, enabled: Boolean = true, lit: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.size(side).clip(RoundedCornerShape(10.dp)).background(if (lit) Palette.Accent.copy(alpha = 0.2f) else Color.Transparent).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = if (!enabled) Color(0xFFC9CBD3).copy(alpha = 0.28f) else if (lit) Palette.Accent else Color(0xFFE4E5EA), modifier = Modifier.size(side * 0.54f)) }
}

/** Done: keeps the page's work and closes it. */
@Composable
internal fun DoneKey(narrow: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.height(36.dp).raised(RoundedCornerShape(12.dp), on = true, elevation = 5.dp).clickable(onClick = onClick).padding(horizontal = if (narrow) 12.dp else 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text("Done", color = Kit.Ink, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false) }
}
