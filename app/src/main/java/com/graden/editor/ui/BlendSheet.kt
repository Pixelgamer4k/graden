package com.graden.editor.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.graden.editor.Blend
import com.graden.editor.Clip
import com.graden.editor.EditorViewModel
import kotlin.math.roundToInt

private val Warm = Brush.verticalGradient(listOf(Color(0xFF3A2918), Color(0xFF261A10)))

/**
 * Blend: how the selected picture mixes with the lanes under it. The mode in use and what it is for at the top, its
 * opacity (a keyframe's, when the clip has keyframes), then every mode in its family, each tile showing this clip's
 * own frame mixed that way over what is really under it. A tap shows it on the preview at once; ✕ takes it all back,
 * ✓ (or pulling the panel away) keeps it as one undo step. It sits in the editor's dock, the timeline in view beside it.
 */
@Composable
internal fun ColumnScope.BlendDock(vm: EditorViewModel) {
    val clip = vm.blendClip()
    LaunchedEffect(vm.blendClipId, clip == null) { if (vm.blendClipId != null && clip == null) vm.closeBlend(keep = true) }
    var last by remember { mutableStateOf(clip) }
    if (clip != null) last = clip
    val c = last ?: return
    DockHeader(Blend.name(c.blend), Blend.HINTS.getOrElse(c.blend) { "" }, onCancel = { vm.closeBlend(keep = false) }, onDone = { vm.closeBlend(keep = true) }) {
        if (c.blend != Blend.NORMAL) Text(
            "Reset", color = Palette.Accent, fontSize = 12.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.clip(CircleShape).background(Kit.RaisedFill).border(1.dp, Kit.Rim, CircleShape)
                .clickable { vm.setBlend(Blend.NORMAL) }.padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
    Opacity(vm, c)
    Modes(vm, c, Modifier.weight(1f))
}

/** Opacity, 0–100 %: the clip's own, or its keyframe's at the playhead when it has keyframes. */
@Composable
private fun Opacity(vm: EditorViewModel, c: Clip) {
    val v = vm.shownOpacity(c)
    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp).height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Opacity", color = Palette.Text, fontSize = 13.sp, modifier = Modifier.width(64.dp))
        Slider(
            value = v, onValueChange = { vm.setOpacity(it, live = true) },
            colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent, inactiveTrackColor = Palette.Line),
            modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
        )
        Text("${(v * 100).roundToInt()}%", color = Palette.Text, fontSize = 12.sp, fontFamily = FontFamily.Monospace, textAlign = TextAlign.End, modifier = Modifier.width(40.dp))
    }
    if (c.keys.isNotEmpty()) Text(
        "◆ Sets the keyframe at the playhead", color = Palette.TextDim, fontSize = 10.5.sp,
        modifier = Modifier.padding(start = 88.dp, bottom = 2.dp),
    )
}

/** Every mode in its family; each tile is this clip mixed that way over what is under it. */
@Composable
private fun Modes(vm: EditorViewModel, c: Clip, modifier: Modifier) {
    vm.thumbs.version // new frames arriving redraw the tiles
    val below = vm.blendBelow()
    val top = vm.assets[c.assetId]?.let { a -> vm.thumbs.get(a, vm.srcShown(c), vm.proxies[a.id]) }
    val under = below?.let { b -> vm.assets[b.assetId]?.let { a -> vm.thumbs.get(a, vm.srcShown(b), vm.proxies[a.id]) } }
    val opacity = vm.shownOpacity(c)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // Tiles about 84 dp wide: 4 across a phone, more on a tablet or the side panel; never cramped.
        val cols = (maxWidth / 84.dp).toInt().coerceIn(3, 7)
        LazyVerticalGrid(
            columns = GridCells.Fixed(cols),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (below == null) item(span = { GridItemSpan(maxLineSpan) }) { NothingUnder() }
            for ((family, modes) in Blend.FAMILIES) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(family.uppercase(), color = Palette.TextDim, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
                        modifier = Modifier.padding(start = 2.dp, top = 8.dp, bottom = 2.dp))
                }
                items(modes) { m -> Tile(m, m == c.blend, top, under, opacity) { vm.setBlend(m) } }
            }
        }
    }
}

@Composable
private fun NothingUnder() {
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(10.dp)).background(Palette.Accent.copy(alpha = 0.10f))
            .border(1.dp, Palette.Accent.copy(alpha = 0.3f), RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Lucide.Blend, null, tint = Palette.Accent, modifier = Modifier.size(16.dp))
        Text(
            "Nothing is under this clip here, only the black canvas. Put it on a lane above another clip to mix the two.",
            color = Palette.Text, fontSize = 11.5.sp, lineHeight = 15.sp, modifier = Modifier.padding(start = 10.dp),
        )
    }
}

@Composable
private fun Tile(m: Int, on: Boolean, top: ImageBitmap?, under: ImageBitmap?, opacity: Float, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    val lift by animateFloatAsState(if (on) 1f else 0f, spring(0.7f, 600f), label = "tile")
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1.4f).graphicsLayer { scaleX = 1f + 0.03f * lift; scaleY = 1f + 0.03f * lift }
                .clip(shape).background(if (on) Warm else Kit.RaisedFill)
                .border(if (on) 2.dp else 1.dp, if (on) Brush.verticalGradient(listOf(Palette.Accent, Palette.Accent.copy(alpha = 0.6f))) else Kit.Rim, shape)
                .clickable(onClick = onClick).padding(if (on) 2.dp else 1.dp).clip(RoundedCornerShape(8.dp)),
        ) {
            // Drawn in a buffer of its own, so the mode mixes the two frames and nothing else.
            Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
                drawRect(Color.Black)
                if (under != null) cover(under, androidx.compose.ui.graphics.BlendMode.SrcOver, 1f)
                else drawRect(Brush.linearGradient(listOf(Color(0xFF1C2433), Color(0xFF3B2A1A)), Offset.Zero, Offset(size.width, size.height)))
                if (top != null) cover(top, Blend.compose(m), opacity)
            }
            if (on) Box(
                Modifier.align(Alignment.TopEnd).padding(4.dp).size(16.dp).clip(CircleShape).background(Palette.Accent),
                contentAlignment = Alignment.Center,
            ) { Icon(Lucide.Check, null, tint = Color(0xFF15161C), modifier = Modifier.size(11.dp)) }
        }
        Text(Blend.name(m), color = if (on) Palette.Text else Palette.TextDim, fontSize = 11.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 4.dp))
    }
}

/** [img] filling the tile, cropped to its shape, drawn with [mode]. */
private fun DrawScope.cover(img: ImageBitmap, mode: androidx.compose.ui.graphics.BlendMode, alpha: Float) {
    val tw = size.width; val th = size.height
    val s = maxOf(tw / img.width, th / img.height)
    val sw = (tw / s).roundToInt().coerceIn(1, img.width)
    val sh = (th / s).roundToInt().coerceIn(1, img.height)
    drawImage(
        img, srcOffset = IntOffset((img.width - sw) / 2, (img.height - sh) / 2), srcSize = IntSize(sw, sh),
        dstSize = IntSize(tw.roundToInt(), th.roundToInt()), alpha = alpha.coerceIn(0f, 1f), blendMode = mode,
    )
}
