package com.graden.editor.ui

import androidx.compose.foundation.verticalScroll
import android.view.LayoutInflater
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.animation.splineBasedDecay
import androidx.compose.animation.core.animateDecay
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.graden.editor.EditorViewModel
import com.graden.editor.MIN_CLIP_US
import com.graden.editor.R
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val PanelBg = Color(0xFF1E1F25)
private val ChipBg = Color(0xFF2C2D34)

/** Squircle-ish corners: soft, not pill-round, as on the editor's own buttons. */
internal fun sq(r: Int) = RoundedCornerShape(r.dp)

/**
 * The page's button finish, the same make as the editor's raised buttons: a soft shadow, a rim lit from above and a
 * faint sheen on the top half; [on] fills it with [tint] in a lit gradient (orange for Cut, blue for Speed).
 */
internal fun Modifier.gloss(shape: androidx.compose.ui.graphics.Shape, on: Boolean = false, tint: Color = Palette.Accent, elevation: androidx.compose.ui.unit.Dp = 3.dp): Modifier =
    this.shadow(elevation, shape, ambientColor = Color.Black, spotColor = if (on) tint.copy(alpha = 0.7f) else Color.Black)
        .clip(shape)
        .background(
            if (on) Brush.verticalGradient(listOf(androidx.compose.ui.graphics.lerp(tint, Color.White, 0.28f), tint, androidx.compose.ui.graphics.lerp(tint, Color.Black, 0.14f)))
            else Kit.RaisedFill
        )
        .border(1.dp, if (on) Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.5f), Color.White.copy(alpha = 0.06f))) else Kit.Rim, shape)
        .drawWithContent {
            drawContent()
            drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = if (on) 0.18f else 0.06f), Color.Transparent), 0f, size.height * 0.55f), size = Size(size.width, size.height * 0.55f))
        }

/** A well the controls sit in: darker than the panel, shaded at the top as if pressed in. */
internal fun Modifier.well(shape: androidx.compose.ui.graphics.Shape): Modifier =
    this.clip(shape).background(Color(0xFF111217)).border(1.dp, Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.White.copy(alpha = 0.06f))), shape)
        .drawWithContent {
            drawContent()
            drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.35f), Color.Transparent), 0f, 6.dp.toPx()), size = Size(size.width, 6.dp.toPx()))
        }
private val Presets = listOf(100_000L, 300_000L, 1_000_000L, 2_500_000L)

/**
 * Trim and Speed, on a page of their own. The picture; a deck with the exact time, play and the frame steps; the project's
 * own timeline with this clip on it ([TrimTimeline]); and under it what each side offers. Cut: start here, split, end
 * here, both edges frame by frame, set lengths. Speed: a dial, set speeds and lengths; or a curve over time.
 */
@OptIn(UnstableApi::class)
@Composable
fun TrimPage(vm: EditorViewModel) {
    val t = vm.trimSession ?: return
    val a = t.asset
    var lastEdge by remember { mutableStateOf(Edge2.OUT) }
    BackHandler { vm.closeTrim() }
    LaunchedEffect(vm.trimPlaying) {
        while (vm.trimPlaying) withFrameNanos { vm.trimTick() }
    }
    LaunchedEffect(t, sidewaysPhone()) { for (wait in longArrayOf(350L, 700L, 1500L)) { kotlinx.coroutines.delay(wait); vm.trimWake() } }
    val speedMode = vm.trimBySpeed
    val curve = speedMode && vm.trimCurveMode
    // Which value is being typed in, if any.
    var editing by remember { mutableStateOf<Edit?>(null) }
    val accent = if (speedMode) SpeedBlue else Palette.Accent
    val side = sidewaysPhone()

    // ---- the pieces, laid out below for each shape of screen ----

    val picture: @Composable (Modifier) -> Unit = { m ->
        Box(m.background(Color.Black), contentAlignment = Alignment.Center) {
            if (a.isAudio) Icon(Lucide.Music, null, tint = Palette.AudioLabel, modifier = Modifier.size(56.dp))
            else AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    (LayoutInflater.from(ctx).inflate(R.layout.preview_player, null) as PlayerView).apply {
                        player = vm.trimPlayer
                        // A new view (turning the phone, changing mode) gets the frame drawn again rather than showing black.
                        post { if (!vm.trimPlaying) vm.trimSettle() }
                    }
                },
            )
            val nowSpeed = vm.trimSpeedAtSrc(vm.trimPos)
            if (nowSpeed != 1f || vm.trimRamp.isNotEmpty()) Box(Modifier.align(Alignment.BottomStart).padding(10.dp)) { Overlay(speedLabel(nowSpeed), SpeedBlue) }
        }
    }

    val deck: @Composable () -> Unit = {
        PageDeck(
            left = { k ->
                Column {
                    DeckTime(accent, 12.5f, k) { clock(vm.trimLocalOf(vm.trimPos).coerceIn(0L, vm.trimLengthUs)) }
                    Row(Modifier.clip(sq(6)).clickable { editing = Edit.LENGTH }.padding(vertical = k.dp(2f)), verticalAlignment = Alignment.CenterVertically) {
                        Text(clock(vm.trimLengthUs), color = Palette.TextDim, fontSize = k.sp(10f), lineHeight = k.sp(12f), fontFamily = FontFamily.Monospace, maxLines = 1, softWrap = false)
                        Spacer(Modifier.width(k.dp(4f)))
                        Icon(Lucide.Pencil, "Type a length", tint = Palette.TextDim, modifier = Modifier.size(k.dp(9f)))
                    }
                }
            },
            right = { k ->
                Row(Modifier.raised(RoundedCornerShape(k.dp(12f))).padding(k.dp(1.5f)), verticalAlignment = Alignment.CenterVertically) {
                    DeckButton(Lucide.Undo, "Undo trim step", k, enabled = vm.canTrimUndo, filled = false, side = 30f) { vm.trimUndo() }
                    DeckButton(Lucide.Redo, "Redo trim step", k, enabled = vm.canTrimRedo, filled = false, side = 30f) { vm.trimRedo() }
                }
            },
        ) { k ->
            // To the clip's start; from there, the clip before. Likewise to the right.
            DeckButton(Lucide.PrevCut, "Clip start, or the clip before", k, side = 33f) { if (vm.trimPos > vm.trimIn + vm.trimFrameUs()) vm.trimSeek(vm.trimIn) else vm.trimSwitch(toNext = false) }
            DeckButton(Lucide.FrameBack, "Back one frame", k, side = 33f) { vm.trimStep(-1) }
            PlayKey(vm.trimPlaying, k.dp(44f), if (vm.trimPlaying) "Pause" else "Play the kept part") { vm.trimTogglePlay() }
            DeckButton(Lucide.FrameForward, "Forward one frame", k, side = 33f) { vm.trimStep(1) }
            DeckButton(Lucide.NextCut, "Clip end, or the clip after", k, side = 33f) { if (vm.trimPos < vm.trimOut - 2 * vm.trimFrameUs()) vm.trimSeek(vm.trimOut - vm.trimFrameUs()) else vm.trimSwitch(toNext = true) }
        }
    }

    val timeline: @Composable (Modifier) -> Unit = { m -> TrimTimeline(vm, m.padding(horizontal = 10.dp)) { lastEdge = it } }

    // Normal or Curve, for Speed; and which clip of the lane this is.
    val modes: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (speedMode) ModeSwitch(listOf("Normal", "Curve"), if (vm.trimCurveMode) 1 else 0, SpeedBlue) { i ->
                val c = i == 1
                if (c == vm.trimCurveMode) return@ModeSwitch
                vm.trimCurveMode = c
                // Back to Normal: one speed, the curve's average, so the length stays. To Curve: a flat line at
                // the current speed, ready to shape (an existing curve is kept).
                if (!c && vm.trimRamp.isNotEmpty()) vm.changeTrimSpeed(vm.trimAvgSpeed)
                if (c && vm.trimRamp.isEmpty()) vm.shapeTrimRamp(com.graden.editor.Ramp.free(listOf(0f to vm.trimSpeed, 0.5f to vm.trimSpeed, 1f to vm.trimSpeed)))
                vm.trimMark()
            }
            Text(a.name, color = Palette.TextDim, fontSize = 11.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                textAlign = if (speedMode) androidx.compose.ui.text.style.TextAlign.End else androidx.compose.ui.text.style.TextAlign.Start, modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
            val (place, count) = vm.trimPlace()
            if (count > 1) BarGroup {
                GroupKey(Lucide.ChevronsLeft, "Previous clip", 28.dp) { vm.trimSwitch(toNext = false) }
                Text("$place/$count", color = Palette.Text, fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1, softWrap = false)
                GroupKey(Lucide.ChevronsRight, "Next clip", 28.dp) { vm.trimSwitch(toNext = true) }
            }
        }
    }

    // Cut: at the playhead, and each edge frame by frame.
    val cutKeys: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            val within = vm.trimPos > vm.trimIn && vm.trimPos < vm.trimOut
            ActionKey(Lucide.TrimStart, "Start here", Modifier.weight(1f), within) { vm.trimStartHere(); lastEdge = Edge2.IN }
            ActionKey(Lucide.Split, "Split", Modifier.weight(1f), vm.canTrimSplit) { vm.trimSplit() }
            ActionKey(Lucide.TrimEnd, "End here", Modifier.weight(1f), within) { vm.trimEndHere(); lastEdge = Edge2.OUT }
        }
    }
    val edges: @Composable () -> Unit = {
        fun nudge(edge: Edge2, n: Int) {
            lastEdge = edge
            val d = n * vm.trimFrameUs()
            if (edge == Edge2.IN) vm.setTrimIn(vm.trimIn + d) else vm.setTrimOut(vm.trimOut + d)
            vm.trimSettle(); vm.trimMark()
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            EdgeCard("IN", clock(vm.trimIn), lastEdge == Edge2.IN, accent, Modifier.weight(1f), { nudge(Edge2.IN, -1) }, { nudge(Edge2.IN, 1) }) { lastEdge = Edge2.IN; vm.trimSeek(vm.trimIn) }
            EdgeCard("OUT", clock(vm.trimOut), lastEdge == Edge2.OUT, accent, Modifier.weight(1f), { nudge(Edge2.OUT, -1) }, { nudge(Edge2.OUT, 1) }) { lastEdge = Edge2.OUT; vm.trimSeek(vm.trimOut - vm.trimFrameUs()) }
        }
    }
    val lengths: @Composable () -> Unit = {
        ChipRow("Length") {
            val full = min(a.durationUs, vm.trimRoomRight())
            Chip("Original", vm.trimOut - vm.trimIn == a.durationUs && vm.trimIn == 0L && vm.trimSpeed == 1f && vm.trimRamp.isEmpty(), Palette.Accent) { vm.resetTrim(); vm.trimMark() }
            for (p in Presets + listOf(5_000_000L, 10_000_000L)) Chip(secsShort(p), vm.trimLengthUs == p, Palette.Accent, enabled = p <= full && p >= MIN_CLIP_US) { vm.setTrimDuration(p); vm.trimMark() }
        }
    }
    val dial: @Composable () -> Unit = { SpeedDial(vm, onType = { editing = Edit.SPEED }) }
    val speeds: @Composable () -> Unit = {
        ChipRow("Speed") {
            for (v in listOf(0.1f, 0.25f, 0.5f, 0.75f, 1f, 1.5f, 2f, 3f, 4f, 8f)) Chip(speedLabel(v), abs(vm.trimSpeed - v) < 0.001f, SpeedBlue) { vm.changeTrimSpeed(v); vm.trimMark() }
        }
    }
    val fits: @Composable () -> Unit = {
        ChipRow("Fit to") {
            for (p in listOf(1_000_000L, 2_500_000L, 5_000_000L, 10_000_000L, 15_000_000L, 30_000_000L)) {
                Chip(secsShort(p), vm.trimLengthUs == p, SpeedBlue, enabled = p <= vm.trimRoomRight()) { vm.setTrimLengthBySpeed(p); vm.trimMark() }
            }
        }
    }
    /** What the mode offers, in order of use; the last ones are left out where there is no room. */
    val options: @Composable (Modifier) -> Unit = { m ->
        if (curve) Column(m) { modes(); Spacer(Modifier.height(6.dp)); SpeedCurveSection(vm, Modifier.fillMaxWidth().weight(1f)) }
        else Column(m.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (speedMode) { modes(); dial(); speeds(); fits() } else { cutKeys(); edges(); lengths(); modes() }
        }
    }

    Column(
        Modifier.fillMaxSize().background(Palette.Bg)
            .clickable(remember { MutableInteractionSource() }, null) {}
            .systemBarsPadding().padding(horizontal = 5.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(Modifier.fillMaxWidth().height(if (side) 48.dp else 54.dp).pane().padding(horizontal = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { BarKey(Lucide.X, "Cancel") { vm.closeTrim() } }
            Segmented(speedMode) { vm.trimBySpeed = it }
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { DoneKey { vm.applyTrim() } }
        }
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val h = maxHeight
            val w = maxWidth
            when {
                // A large screen on its side: the picture with the controls beside it, the timeline the full width below.
                side && h >= 520.dp -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        picture(Modifier.weight(1f).fillMaxHeight().pane())
                        Column(Modifier.width((w * 0.36f).coerceIn(340.dp, 480.dp)).fillMaxHeight().pane().padding(vertical = 12.dp)) { options(Modifier.fillMaxSize()) }
                    }
                    Column(Modifier.fillMaxWidth().height((h * 0.42f).coerceIn(230.dp, 400.dp)).pane().padding(bottom = 8.dp)) {
                        deck()
                        timeline(Modifier.fillMaxWidth().weight(1f))
                    }
                }
                // A phone on its side: picture, deck and timeline on the left, the controls down the right.
                side -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        picture(Modifier.fillMaxWidth().weight(1f).pane())
                        Column(Modifier.fillMaxWidth().pane().padding(bottom = 6.dp)) {
                            deck()
                            timeline(Modifier.fillMaxWidth().height((h * 0.38f).coerceIn(96.dp, 170.dp)))
                        }
                    }
                    Column(Modifier.width((w * 0.42f).coerceIn(290.dp, 440.dp)).fillMaxHeight().pane().padding(vertical = 8.dp)) { options(Modifier.fillMaxSize()) }
                }
                // Upright: the picture, then one panel with everything.
                else -> {
                    val need = when { curve -> 590.dp; speedMode -> 480.dp; else -> 460.dp }
                    ResizableSplit(false, need, Modifier.fillMaxSize()) {
                        picture(Modifier.fillMaxSize().padding(bottom = 5.dp).pane())
                        Column(Modifier.fillMaxSize().pane().padding(top = 14.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.widthIn(max = 900.dp).fillMaxSize()) {
                                // What does not fit is left out, least needed first, so nothing is ever cut off.
                                val left = maxHeight - pageDeckHeight(maxWidth) - 92.dp
                                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    deck()
                                    if (curve) {
                                        if (left > 290.dp) timeline(Modifier.fillMaxWidth().height((left * 0.32f).coerceIn(96.dp, 150.dp)))
                                        options(Modifier.fillMaxWidth().weight(1f))
                                    } else {
                                        timeline(Modifier.fillMaxWidth().weight(1f))
                                        if (speedMode) {
                                            modes()
                                            dial()
                                            if (left > 210.dp) speeds()
                                            if (left > 270.dp) fits()
                                        } else {
                                            cutKeys()
                                            if (left > 150.dp) edges()
                                            if (left > 220.dp) lengths()
                                            if (left > 285.dp) modes()
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    editing?.let { e -> NumberEntry(e, vm) { editing = null } }
}

/** A key of the Cut row: what it does at the playhead. */
@Composable
private fun ActionKey(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    Row(
        modifier.height(42.dp).alpha(if (enabled) 1f else 0.45f).raised(sq(13)).clickable(enabled = enabled, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = Palette.Accent, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(7.dp))
        Text(label, color = Palette.Text, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
    }
}

/** One edge of the clip: its source time, with a key either side that moves it by a frame. A tap on it goes there. */
@Composable
private fun EdgeCard(label: String, value: String, lit: Boolean, accent: Color, modifier: Modifier, back: () -> Unit, on: () -> Unit, go: () -> Unit) {
    Row(
        modifier.height(42.dp).well(sq(13)).then(if (lit) Modifier.border(1.dp, accent.copy(alpha = 0.5f), sq(13)) else Modifier).padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(34.dp).raised(sq(10)).clickable(onClick = back), contentAlignment = Alignment.Center) { Icon(Lucide.ChevronLeft, "$label back one frame", tint = Palette.Text, modifier = Modifier.size(17.dp)) }
        Column(Modifier.weight(1f).fillMaxHeight().clickable(onClick = go), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(label, color = if (lit) accent else Palette.TextDim, fontSize = 8.5.sp, lineHeight = 10.sp, letterSpacing = 0.8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(value, color = Palette.Text, fontSize = 12.sp, lineHeight = 15.sp, fontFamily = FontFamily.Monospace, maxLines = 1, softWrap = false)
        }
        Box(Modifier.size(34.dp).raised(sq(10)).clickable(onClick = on), contentAlignment = Alignment.Center) { Icon(Lucide.ChevronRight, "$label forward one frame", tint = Palette.Text, modifier = Modifier.size(17.dp)) }
    }
}

/**
 * The speed as a dial: the needle stays in the middle and the scale runs under it, 0.1× to 10×, even per doubling, so
 * small differences can be set. It clicks onto the round speeds; the keys either side step by 0.05.
 */
@Composable
private fun SpeedDial(vm: EditorViewModel, onType: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val ln2 = kotlin.math.ln(2f)
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(Modifier.height(44.dp).raised(sq(13)).clickable(onClick = onType).padding(horizontal = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("%.2f×".format(vm.trimSpeed), color = SpeedBlue, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, maxLines = 1, softWrap = false)
            Spacer(Modifier.width(5.dp))
            Icon(Lucide.Pencil, "Type a speed", tint = Palette.TextDim, modifier = Modifier.size(11.dp))
        }
        Canvas(
            Modifier.weight(1f).height(52.dp).well(sq(13)).pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val oct = 92.dp.toPx()
                    var pos = kotlin.math.ln(vm.trimSpeed) / ln2 * oct
                    var caught: Float? = null
                    var moved = false
                    var lastX = down.position.x
                    while (true) {
                        val ch = awaitPointerEvent().changes.firstOrNull { it.pressed } ?: break
                        ch.consume()
                        val dx = ch.position.x - lastX
                        lastX = ch.position.x
                        if (dx == 0f) continue
                        moved = true
                        pos = (pos - dx).coerceIn(kotlin.math.ln(0.1f) / ln2 * oct, kotlin.math.ln(10f) / ln2 * oct)
                        val near = DIAL_MARKS.firstOrNull { abs(kotlin.math.ln(it) / ln2 * oct - pos) < 4.dp.toPx() }
                        if (near != null && near != caught) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        caught = near
                        vm.changeTrimSpeed(near ?: ((Math.pow(2.0, (pos / oct).toDouble()) * 100).roundToInt() / 100f))
                    }
                    if (!moved) {
                        // A tap beside the needle: the speed there.
                        val at = Math.pow(2.0, ((pos + down.position.x - size.width / 2f) / oct).toDouble()).toFloat().coerceIn(0.1f, 10f)
                        vm.changeTrimSpeed(snapSpeed(at))
                    }
                    vm.trimMark()
                }
            },
        ) {
            val oct = 92.dp.toPx()
            val cx = size.width / 2
            val here = kotlin.math.ln(vm.trimSpeed.coerceIn(0.1f, 10f)) / ln2 * oct
            fun x(v: Float) = cx + kotlin.math.ln(v) / ln2 * oct - here
            val top = 10.dp.toPx()
            // From 1× to the speed, lit.
            val one = x(1f).coerceIn(0f, size.width)
            drawRect(Brush.verticalGradient(listOf(SpeedBlue.copy(alpha = 0.30f), SpeedBlue.copy(alpha = 0.04f))), Offset(min(one, cx), 0f), Size(abs(cx - one), size.height))
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 10.sp.toPx() / fontScale; textAlign = android.graphics.Paint.Align.CENTER; typeface = android.graphics.Typeface.MONOSPACE }
            fun fade(px: Float) = (1f - abs(px - cx) / (size.width / 2)).coerceIn(0f, 1f)
            for (v in DIAL_TICKS) { val px = x(v); if (px > 0 && px < size.width) drawLine(Color.White.copy(alpha = 0.28f * fade(px)), Offset(px, top), Offset(px, top + 8.dp.toPx()), 1.dp.toPx()) }
            for (v in DIAL_MARKS) {
                val px = x(v)
                if (px < -20.dp.toPx() || px > size.width + 20.dp.toPx()) continue
                drawLine(Color.White.copy(alpha = 0.75f * fade(px)), Offset(px, top), Offset(px, top + 13.dp.toPx()), 1.4f.dp.toPx())
                paint.color = (if (abs(v - vm.trimSpeed) < 0.004f) SpeedBlue else Palette.Text).copy(alpha = 0.25f + 0.6f * fade(px)).toArgb()
                drawIntoCanvas { it.nativeCanvas.drawText(speedLabel(v), px, top + 28.dp.toPx(), paint) }
            }
            drawLine(SpeedBlue.copy(alpha = 0.25f), Offset(cx, 2.dp.toPx()), Offset(cx, top + 16.dp.toPx()), 6.dp.toPx(), StrokeCap.Round)
            drawLine(SpeedBlue, Offset(cx, 3.dp.toPx()), Offset(cx, top + 15.dp.toPx()), 2.2f.dp.toPx(), StrokeCap.Round)
        }
        Row(Modifier.raised(sq(13)).height(44.dp), verticalAlignment = Alignment.CenterVertically) {
            fun step(d: Float) { vm.changeTrimSpeed((((vm.trimSpeed + d) * 20).roundToInt() / 20f).coerceIn(0.1f, 10f)); vm.trimMark() }
            Box(Modifier.width(32.dp).fillMaxHeight().clickable { step(-0.05f) }, contentAlignment = Alignment.Center) { Icon(Lucide.Minus, "Slower", tint = Palette.Text, modifier = Modifier.size(15.dp)) }
            Box(Modifier.width(1.dp).height(18.dp).background(Color.White.copy(alpha = 0.1f)))
            Box(Modifier.width(32.dp).fillMaxHeight().clickable { step(0.05f) }, contentAlignment = Alignment.Center) { Icon(Lucide.Plus, "Faster", tint = Palette.Text, modifier = Modifier.size(15.dp)) }
        }
    }
}

private val DIAL_MARKS = listOf(0.1f, 0.25f, 0.5f, 0.75f, 1f, 1.5f, 2f, 3f, 4f, 6f, 8f, 10f)
private val DIAL_TICKS = (2..20).map { it * 0.05f } + (11..20).map { it * 0.1f } + (11..20).map { it * 0.2f } + (9..20).map { it * 0.5f }

private enum class Edit { LENGTH, SPEED }

internal val SpeedBlue = Color(0xFF7FA8FF)

/**
 * Typing an exact value. Length takes seconds ("2.5", "1:05.2" for a minute and five); speed takes a
 * multiple ("0.8", "2x"). Out-of-range values are brought within what the clip allows.
 */
@Composable
private fun NumberEntry(edit: Edit, vm: EditorViewModel, onDone: () -> Unit) {
    val start = if (edit == Edit.LENGTH) "%.2f".format(vm.trimLengthUs / 1e6) else "%.2f".format(vm.trimSpeed).trimEnd('0').trimEnd('.')
    var text by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(start, androidx.compose.ui.text.TextRange(0, start.length))) }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun parsed(): Float? {
        val raw = text.text.trim().lowercase().removeSuffix("x").removeSuffix("×").removeSuffix("s").replace(',', '.')
        return if (":" in raw) {
            val (m, sec) = raw.split(":", limit = 2)
            val mm = m.toFloatOrNull() ?: return null
            val ss = sec.toFloatOrNull() ?: return null
            mm * 60f + ss
        } else raw.toFloatOrNull()
    }
    fun commit() {
        val v = parsed()
        if (v != null && v > 0f) {
            if (edit == Edit.SPEED) vm.changeTrimSpeed(v.coerceIn(0.1f, 10f))
            else if (vm.trimBySpeed) vm.setTrimLengthBySpeed((v * 1e6).toLong())
            else vm.setTrimDuration((v * 1e6).toLong())
            vm.trimMark()
        }
        onDone()
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDone,
        containerColor = Color(0xFF1E1F25),
        title = { Text(if (edit == Edit.LENGTH) "Length" else "Speed", color = Palette.Text) },
        text = {
            Column {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF26272E)).padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.foundation.text.BasicTextField(
                        text, { text = it }, singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(color = Palette.Text, fontSize = 22.sp, fontFamily = FontFamily.Monospace),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(if (edit == Edit.SPEED || vm.trimBySpeed) SpeedBlue else Palette.Accent),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal, imeAction = androidx.compose.ui.text.input.ImeAction.Done,
                        ),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { commit() }),
                        modifier = Modifier.weight(1f).focusRequester(focus),
                    )
                    Text(if (edit == Edit.LENGTH) "s" else "×", color = Palette.TextDim, fontSize = 18.sp)
                }
                Text(
                    if (edit == Edit.LENGTH) (if (vm.trimBySpeed) "The clip plays faster or slower to last this long." else "The end moves to make it this long.")
                    else "From 0.1× to 10×. Pitch is kept.",
                    color = Palette.TextDim, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp),
                )
                if (parsed() == null && text.text.isNotBlank()) Text("That isn't a number", color = Palette.Danger, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(::commit) { Text("Set", color = if (edit == Edit.SPEED || vm.trimBySpeed) SpeedBlue else Palette.Accent) } },
        dismissButton = { androidx.compose.material3.TextButton(onDone) { Text("Cancel", color = Palette.Text) } },
    )
}

@Composable
private fun Overlay(text: String, color: Color = Palette.Text) {
    Text(
        text, color = color, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0xB314151A)).padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

/** Cut or Speed, with an indicator that slides between them. */
@Composable
private fun Segmented(speed: Boolean, onChange: (Boolean) -> Unit) {
    val segW = 80.dp
    val offset by androidx.compose.animation.core.animateDpAsState(if (speed) segW else 0.dp, spring(0.8f, 500f), label = "seg")
    val color by androidx.compose.animation.animateColorAsState(if (speed) SpeedBlue else Palette.Accent, label = "segColor")
    Box(Modifier.width(segW * 2 + 8.dp).height(38.dp).well(sq(13)).padding(4.dp)) {
        Box(Modifier.offset(x = offset).width(segW).fillMaxHeight().gloss(sq(10), on = true, tint = color, elevation = 3.dp))
        Row(Modifier.fillMaxSize()) {
            for ((label, v) in listOf("Cut" to false, "Speed" to true)) Row(
                Modifier.width(segW).fillMaxHeight().clip(sq(10)).clickable { onChange(v) },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
            ) {
                val ink = if (speed == v) Color(0xFF15161C) else Palette.Text
                Icon(if (v) Lucide.Gauge else Lucide.Scissors, null, tint = ink, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text(label, color = ink, fontSize = 13.sp, fontWeight = if (speed == v) FontWeight.Bold else FontWeight.Medium, maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
private fun ChipRow(label: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label.uppercase(), color = Palette.TextDim, fontSize = 8.5.sp, letterSpacing = 0.8.sp, modifier = Modifier.width(58.dp).padding(start = 14.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 2.dp, end = 16.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) { content() }
    }
}

@Composable
private fun Chip(label: String, on: Boolean, color: Color, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        label, color = if (on) Color(0xFF15161C) else Palette.Text, fontSize = 12.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier.padding(vertical = 3.dp).alpha(if (enabled) 1f else 0.35f).gloss(sq(10), on = on, tint = color, elevation = 2.dp)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

internal fun speedLabel(v: Float) = if (v >= 1f && v % 1f == 0f) "${v.toInt()}×" else if (v >= 1f) "%.1f×".format(v) else "%.2f×".format(v).replace("0.", ".")

/** Pulls a slider value onto the common speeds when close. */
private fun snapSpeed(v: Float): Float {
    for (s in listOf(0.25f, 0.5f, 0.75f, 1f, 1.5f, 2f, 3f, 4f, 8f)) if (kotlin.math.abs(v - s) / s < 0.04f) return s
    return (v * 100).roundToInt() / 100f
}

/** "0.1s", "2.5s", "1s" */
private fun secsShort(us: Long): String {
    val s = us / 1e6
    return if (s % 1.0 == 0.0) "${s.toInt()}s" else "${s}s"
}

/** "01:41.79": minutes, seconds and hundredths of the source. */
private fun clock(us: Long): String {
    val cs = us / 10_000L
    return "%02d:%02d.%02d".format(cs / 6000, (cs / 100) % 60, cs % 100)
}


/** A phone on its side (or any short, wide window): pages put their controls beside the picture instead of under it. */
@Composable
internal fun sidewaysPhone(): Boolean {
    // From the window itself (in Graden's own units), not the system's configuration: any clearly wide window, a
    // phone on its side or a tablet in landscape, gets the controls beside the picture.
    // (Only the window's shape is used, which no display setting changes.)
    val c = androidx.compose.ui.platform.LocalConfiguration.current
    return c.screenWidthDp > c.screenHeightDp * 1.15f
}

/**
 * The trim page's picture and controls with a grip between them: drag it to give the picture more room or less
 * (double-tap it to go back). Upright, the picture is on top; [side], beside the controls on the left. The controls
 * scroll inside whatever room they are given, so a big picture never pushes them off the screen.
 */
@Composable
private fun ResizableSplit(side: Boolean, panelNeed: androidx.compose.ui.unit.Dp, modifier: Modifier, content: @Composable () -> Unit) {
    // Null: the default, the controls exactly as tall as they need (upright) or 55% of the width (sideways); a drag
    // of the grip sets the picture's share by hand until the page is left.
    var frac by androidx.compose.runtime.saveable.rememberSaveable(side) { mutableStateOf<Float?>(null) }
    val haptics = LocalHapticFeedback.current
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        val d = LocalDensity.current
        val total = with(d) { (if (side) maxWidth else maxHeight).toPx() }
        val def = if (side) 0.45f else (1f - with(d) { panelNeed.toPx() } / total).coerceIn(0.2f, 0.62f)
        val lo = if (side) 0.28f else 0.18f
        val hi = 0.72f
        val f = frac ?: def
        androidx.compose.ui.layout.Layout(content, Modifier.fillMaxSize()) { ms, c ->
            if (!side) {
                val ph = (c.maxHeight * f).toInt()
                val a = ms[0].measure(androidx.compose.ui.unit.Constraints.fixed(c.maxWidth, ph))
                val b = ms[1].measure(androidx.compose.ui.unit.Constraints.fixed(c.maxWidth, c.maxHeight - ph))
                layout(c.maxWidth, c.maxHeight) { a.place(0, 0); b.place(0, ph) }
            } else {
                val pw = (c.maxWidth * f).toInt()
                val a = ms[0].measure(androidx.compose.ui.unit.Constraints.fixed(pw, c.maxHeight))
                val b = ms[1].measure(androidx.compose.ui.unit.Constraints.fixed(c.maxWidth - pw, c.maxHeight))
                layout(c.maxWidth, c.maxHeight) { a.place(0, 0); b.place(pw, 0) }
            }
        }
        // The grip, on the panel's top edge (or left edge on its side). Double-tap: back to the default.
        val grip = Modifier.pointerInput(side, total, def) {
            detectDragGestures { ch, dd ->
                ch.consume()
                val was = frac ?: def
                val now = (was + (if (side) dd.x else dd.y) / total).coerceIn(lo, hi)
                if ((was - def) * (now - def) < 0f) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                frac = now
            }
        }.pointerInput(side) { detectTapGestures(onDoubleTap = { frac = null }) }
        val pill = Brush.verticalGradient(listOf(Color(0xFF5A5C66), Color(0xFF3A3C44)))
        if (!side) Box(
            Modifier.align(Alignment.TopCenter).offset { IntOffset(0, (total * f).roundToInt()) }.width(120.dp).height(18.dp).then(grip),
            contentAlignment = Alignment.Center,
        ) { Box(Modifier.width(40.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(pill)) }
        else Box(
            Modifier.align(Alignment.CenterStart).offset { IntOffset((total * f).roundToInt(), 0) }.width(14.dp).height(120.dp).then(grip),
            contentAlignment = Alignment.Center,
        ) { Box(Modifier.width(4.dp).height(40.dp).clip(RoundedCornerShape(2.dp)).background(pill)) }
    }
}

/**
 * The picture and a page's controls: upright, the controls under the picture at their own height and the picture
 * taking the rest; [side], the controls in a panel down the right half, the picture beside them.
 */
@Composable
internal fun PictureAndControls(side: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(content, modifier) { ms, c ->
        if (!side) {
            val b = ms[1].measure(c.copy(minWidth = 0, minHeight = 0))
            val a = ms[0].measure(androidx.compose.ui.unit.Constraints.fixed(c.maxWidth, (c.maxHeight - b.height).coerceAtLeast(0)))
            layout(c.maxWidth, c.maxHeight) { a.place(0, 0); b.place((c.maxWidth - b.width) / 2, c.maxHeight - b.height) }
        } else {
            val bw = (c.maxWidth * 0.48f).toInt()
            val b = ms[1].measure(androidx.compose.ui.unit.Constraints(bw, bw, 0, c.maxHeight))
            val a = ms[0].measure(androidx.compose.ui.unit.Constraints.fixed(c.maxWidth - bw, c.maxHeight))
            layout(c.maxWidth, c.maxHeight) { a.place(0, 0); b.place(c.maxWidth - bw, 0) }
        }
    }
}
