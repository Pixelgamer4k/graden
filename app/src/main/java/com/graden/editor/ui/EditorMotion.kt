package com.graden.editor.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.graden.editor.EditorViewModel
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/*
 * How the editor moves between its parts. Three things:
 *  - the picture is one view that is never taken down: layouts leave a slot for it and it glides from slot to slot;
 *  - a page (Color, Stabilize, Cinema, Sound) slides in over the editor from the side it lives on, and back out again;
 *  - a tool's settings (Blend, animation, transition, curve, text) open in a dock the layout makes room for, so the
 *    picture and the timeline stay in view; it is pulled away to close.
 */

// ---- pages -----------------------------------------------------------------------------------------------------------

internal enum class Page { EDIT, COLOR, STAB, CINEMA, SOUND }

internal val EditorViewModel.page: Page
    get() = when {
        colorOpen -> Page.COLOR
        stabOpen -> Page.STAB
        cinemaOpen -> Page.CINEMA
        soundClipId != null -> Page.SOUND
        else -> Page.EDIT
    }

/** The page a layout is drawn for: during a change the page on its way out is still on screen next to the new one. */
internal val LocalPage = staticCompositionLocalOf { Page.EDIT }
internal val LocalPageScope = staticCompositionLocalOf<AnimatedVisibilityScope?> { null }

/** Where a pane comes from and goes to as its page opens and closes. */
internal enum class Edge { BOTTOM, START, END, FADE, UNDER }

private val PageSpring = spring(0.92f, 420f, IntOffset.VisibilityThreshold)

@Composable
internal fun Modifier.pageMotion(edge: Edge): Modifier {
    val s = LocalPageScope.current ?: return this
    val enter: EnterTransition
    val exit: ExitTransition
    when (edge) {
        Edge.BOTTOM -> { enter = slideInVertically(PageSpring) { it }; exit = slideOutVertically(tween(230, easing = FastOutSlowInEasing)) { it } }
        Edge.START -> { enter = slideInHorizontally(PageSpring) { -it - it / 10 }; exit = slideOutHorizontally(tween(230, easing = FastOutSlowInEasing)) { -it - it / 10 } }
        Edge.END -> { enter = slideInHorizontally(PageSpring) { it + it / 10 }; exit = slideOutHorizontally(tween(230, easing = FastOutSlowInEasing)) { it + it / 10 } }
        Edge.FADE -> { enter = fadeIn(tween(190)); exit = fadeOut(tween(150)) }
        // What a page covers steps back a little as it goes under, and comes forward again after.
        Edge.UNDER -> {
            enter = fadeIn(tween(200), 0.35f) + scaleIn(tween(240, easing = FastOutSlowInEasing), 0.97f)
            exit = fadeOut(tween(220), 0.25f) + scaleOut(tween(240, easing = FastOutSlowInEasing), 0.97f)
        }
    }
    return with(s) { this@pageMotion.animateEnterExit(enter, exit) }
}

// ---- the picture -----------------------------------------------------------------------------------------------------

/**
 * Where the picture is. Layouts put a [PreviewSlot] where it belongs; the picture itself is drawn once, over them, so no
 * change of layout ever takes its video surfaces down (that was the black flash on opening a page, and it lost a photo
 * until the next scrub). While the slot moves the picture is only scaled on the GPU; it is laid out again, once, when
 * the slot has come to rest.
 */
@Stable
internal class PreviewStage {
    private val slots = mutableStateMapOf<Page, Rect>()
    var origin by mutableStateOf(Offset.Zero)
    private var page by mutableStateOf(Page.EDIT)
    private var last = Rect.Zero
    private var from by mutableStateOf(Rect.Zero)
    private var glide by mutableFloatStateOf(1f)
    var laid by mutableStateOf(Rect.Zero)

    val target: Rect get() = slots[page] ?: last

    /** Where it is drawn this very frame. */
    val shown: Rect get() = target.let { if (glide >= 1f || from.isEmpty) it else lerp(from, it, glide) }
    val resting: Boolean get() = glide >= 1f

    fun report(p: Page, r: Rect) { if (slots[p] != r) slots[p] = r; if (p == page) last = r }

    fun turnTo(p: Page): Boolean {
        if (p == page) return false
        from = androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation { shown }
        last = from
        // Where that page's slot was last time may be from another shape of the window: it says anew as it is laid out.
        page = p
        glide = 0f
        return true
    }

    suspend fun run() { if (glide < 1f) animate(glide, 1f, 0f, spring(0.95f, 400f)) { v, _ -> glide = v }; glide = 1f }
}

internal val LocalPreviewStage = staticCompositionLocalOf<PreviewStage> { error("no stage") }

/** The place of the picture in a layout. */
@Composable
internal fun PreviewSlot(modifier: Modifier) {
    val stage = LocalPreviewStage.current
    val page = LocalPage.current
    Box(modifier.background(Color(0xFF060709)).onGloballyPositioned { c ->
        val at = c.positionInRoot() - stage.origin
        if (c.size.width > 0 && c.size.height > 0) stage.report(page, Rect(at, Size(c.size.width.toFloat(), c.size.height.toFloat())))
    })
}

/** Draws the picture in its slot. [canvasAspect] is the project's shape, which the picture keeps while it glides. */
@Composable
internal fun PreviewOnStage(stage: PreviewStage, page: Page, canvasAspect: Float, content: @Composable (areaAspect: Float) -> Unit) {
    stage.turnTo(page)
    LaunchedEffect(page) { stage.run() }
    LaunchedEffect(stage) {
        snapshotFlow { stage.target to stage.resting }.collectLatest { (t, rest) ->
            if (t.isEmpty) return@collectLatest
            if (!stage.laid.isEmpty) { if (!rest) return@collectLatest; delay(90) }
            stage.laid = t
        }
    }
    val laid = stage.laid
    if (laid.isEmpty) return
    val d = LocalDensity.current
    Box(
        Modifier.offset { IntOffset(laid.left.roundToInt(), laid.top.roundToInt()) }
            .size(with(d) { laid.width.roundToInt().toDp() }, with(d) { laid.height.roundToInt().toDp() })
            .graphicsLayer {
                val s = stage.shown
                val now = stage.laid
                if (s != now && !s.isEmpty) {
                    fun fit(r: Rect) = min(r.width, r.height * canvasAspect)
                    val k = fit(s) / fit(now).coerceAtLeast(1f)
                    scaleX = k; scaleY = k
                    translationX = s.center.x - now.center.x
                    translationY = s.center.y - now.center.y
                }
            },
    ) { content(laid.width / laid.height.coerceAtLeast(1f)) }
}

// ---- the dock --------------------------------------------------------------------------------------------------------

internal enum class Dock { FX, CURVE, BLEND, TEXT, BEATS }

internal val EditorViewModel.dock: Dock?
    get() = when {
        fxTarget != null -> Dock.FX
        curveKeySrc != null -> Dock.CURVE
        blendClipId != null -> Dock.BLEND
        textPanelFor != null -> Dock.TEXT
        beatsClipId != null -> Dock.BEATS
        else -> null
    }

/** Shuts whatever is docked, keeping what was done (undo takes it back). */
internal fun EditorViewModel.closeDock() {
    if (fxTarget != null) closeFx()
    if (curveKeySrc != null) closeCurve(keep = true)
    if (blendClipId != null) closeBlend(keep = true)
    if (textPanelFor != null) textPanelFor = null
    if (beatsClipId != null) closeBeats()
}

/** How far the dock is open (0 shut, 1 open), and what is in it (kept while it closes). */
@Stable
internal class DockState(private val scope: CoroutineScope) {
    var frac by mutableFloatStateOf(0f)
    var kind by mutableStateOf<Dock?>(null)
    private var job: Job? = null

    fun settle(to: Float, velocity: Float = 0f) {
        job?.cancel()
        job = scope.launch {
            animate(frac, to, velocity, spring(if (to > 0f) 0.86f else Spring.DampingRatioNoBouncy, if (to > 0f) 420f else 560f)) { v, _ -> frac = v.coerceIn(0f, 1.02f) }
            frac = to
            if (to == 0f) kind = null
        }
    }

    /** A pull of [px] away (positive) or back, of [size] in all. */
    fun pull(px: Float, size: Float): Float {
        job?.cancel()
        val was = frac
        frac = (frac - px / size.coerceAtLeast(1f)).coerceIn(0f, 1f)
        return (was - frac) * size
    }
}

@Composable
internal fun rememberDock(vm: EditorViewModel): DockState {
    val scope = rememberCoroutineScope()
    val dock = remember { DockState(scope) }
    val kind = vm.dock
    LaunchedEffect(kind) {
        if (kind != null) { dock.kind = kind; dock.settle(1f) } else if (dock.kind != null) dock.settle(0f)
    }
    BackHandler(kind != null) { vm.closeDock() }
    return dock
}

/** Takes [full] of height when the dock is open, none when shut, with the panel riding up from below. */
internal fun Modifier.dockHeight(dock: DockState, full: Dp): Modifier = layout { m, c ->
    val h = full.roundToPx()
    val p = m.measure(c.copy(minHeight = h, maxHeight = h))
    layout(p.width, (h * dock.frac.coerceIn(0f, 1f)).roundToInt()) { p.place(0, 0) }
}

/** [base] tall, growing to [open] as the dock opens. */
internal fun Modifier.dockRise(dock: DockState, base: Dp, open: Dp): Modifier = layout { m, c ->
    val h = (base.toPx() + (open.toPx() - base.toPx()) * dock.frac.coerceIn(0f, 1f)).roundToInt()
    val p = m.measure(c.copy(minHeight = h, maxHeight = h))
    layout(p.width, h) { p.place(0, 0) }
}

/** At least [base] wide, growing to [open] as the dock opens. */
internal fun Modifier.dockWidth(dock: DockState, base: Dp, open: Dp): Modifier = layout { m, c ->
    val w = (base.toPx() + (open.toPx() - base.toPx()).coerceAtLeast(0f) * dock.frac.coerceIn(0f, 1f)).roundToInt()
    val p = m.measure(c.copy(minWidth = w, maxWidth = w))
    layout(w, p.height) { p.place(0, 0) }
}

/**
 * The docked panel itself: its surface, the grip, and what is open in it. [from] is the edge it rests on: on an upright
 * screen it is pulled down to close; in a side column it is pushed back to that side by its header (or pulled down by it).
 */
@Composable
internal fun DockPanel(vm: EditorViewModel, dock: DockState, from: Edge, modifier: Modifier) {
    val kind = dock.kind ?: return
    val side = from != Edge.BOTTOM
    val sign = if (from == Edge.START) -1f else 1f
    var along by remember { mutableFloatStateOf(1f) }
    val settle = { v: Float -> if (dock.frac < 0.72f || v > 700f) vm.closeDock().also { if (vm.dock != null) dock.settle(1f) } else dock.settle(1f) }
    val scrolls = remember(side) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
                if (!side && dock.frac < 1f && available.y < 0 && source == NestedScrollSource.UserInput) Offset(0f, dock.pull(available.y, along)) else Offset.Zero
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                if (!side && available.y > 0 && source == NestedScrollSource.UserInput) Offset(0f, dock.pull(available.y, along)) else Offset.Zero
            override suspend fun onPreFling(available: Velocity): Velocity {
                if (side || dock.frac >= 0.999f) return Velocity.Zero
                settle(available.y)
                return available
            }
        }
    }
    var at by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val settleNow by rememberUpdatedState(settle)
    val shape = if (side) RoundedCornerShape(16.dp) else RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    Column(
        modifier.onSizeChanged { along = (if (side) it.width else it.height).toFloat() }
            .then(if (side) Modifier.graphicsLayer { translationX = (1f - dock.frac) * size.width * 1.06f * sign } else Modifier.nestedScroll(scrolls))
            .shadow(14.dp, shape, ambientColor = Color.Black, spotColor = Color.Black).clip(shape)
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFF1D1E25), Color(0xFF15161B)))).border(1.dp, Kit.Rim, shape)
            .onGloballyPositioned { at = it }
            .pointerInput(side, sign) {
                // Measured on the screen, not in the panel: the panel moves with the finger, so inside it the finger
                // hardly moves at all and a flick reads as no speed.
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val speed = VelocityTracker()
                    var last = 0f
                    fun screen(p: Offset): Float { val o = at?.takeIf { it.isAttached }?.localToRoot(p) ?: p; return (if (side) o.x else o.y) * sign }
                    val start = if (side) awaitHorizontalTouchSlopOrCancellation(down.id) { c, _ -> c.consume() }
                    else awaitVerticalTouchSlopOrCancellation(down.id) { c, _ -> c.consume() }
                    if (start == null) return@awaitEachGesture
                    last = screen(start.position)
                    speed.addPosition(start.uptimeMillis, Offset(last, 0f))
                    while (true) {
                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        val now = screen(c.position)
                        dock.pull(now - last, along)
                        last = now
                        speed.addPosition(c.uptimeMillis, Offset(now, 0f))
                        c.consume()
                    }
                    settleNow(speed.calculateVelocity().x)
                }
            }
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        // The grip: where the hand goes to pull it away. It stretches a little as the panel is pulled.
        Box(Modifier.fillMaxWidth().height(16.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier.graphicsLayer { scaleX = 1f + 0.35f * (1f - dock.frac).coerceIn(0f, 1f) }
                    .size(38.dp, 4.dp).clip(CircleShape).background(Color(0x4DFFFFFF)),
            )
        }
        when (kind) {
            Dock.FX -> FxDock(vm)
            Dock.CURVE -> CurveDock(vm)
            Dock.BLEND -> BlendDock(vm)
            Dock.TEXT -> TextDock(vm)
            Dock.BEATS -> BeatsDock(vm)
        }
    }
}

/** The top of a docked panel: take it back (when it can be), what it is, and done. */
@Composable
internal fun DockHeader(title: String, note: String?, onCancel: (() -> Unit)?, onDone: () -> Unit, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onCancel != null) { DockButton(Lucide.X, "Cancel", onClick = onCancel); Spacer(Modifier.width(12.dp)) } else Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Kit.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (note != null) Text(note, color = Kit.Dim, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            trailing()
            DockButton(Lucide.Check, "Done", on = true, onClick = onDone)
        }
    }
}

@Composable
internal fun DockButton(icon: ImageVector, label: String, on: Boolean = false, onClick: () -> Unit) {
    Box(Modifier.size(36.dp).raised(CircleShape, on = on).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = if (on) Kit.Ink else Kit.Text, modifier = Modifier.size(18.dp))
    }
}

// ---- full-screen pages -----------------------------------------------------------------------------------------------

/** A full-screen page (Trim, Crop, Export): rises into place as it opens; when it shuts, the editor comes out of the dark. */
@Composable
internal fun FullPage(open: Boolean, content: @Composable () -> Unit) {
    var veil by remember { mutableFloatStateOf(0f) }
    var was by remember { mutableStateOf(open) }
    if (was && !open) veil = 1f
    was = open
    if (open) {
        var p by remember { mutableFloatStateOf(0f) }
        LaunchedEffect(Unit) { animate(0f, 1f, 0f, spring(0.95f, 480f)) { v, _ -> p = v } }
        Box(Modifier.fillMaxSize().graphicsLayer {
            alpha = (p * 1.6f).coerceIn(0f, 1f)
            translationY = (1f - p) * size.height * 0.12f
            val k = 0.97f + 0.03f * p
            scaleX = k; scaleY = k
        }) { content() }
    } else if (veil > 0f) {
        LaunchedEffect(Unit) { animate(1f, 0f, 0f, tween(220, easing = FastOutSlowInEasing)) { v, _ -> veil = v }; veil = 0f }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = veil }.background(Palette.Bg))
    }
}

// ---- popover ---------------------------------------------------------------------------------------------------------

/** A small card that grows out of the button it belongs to (top right corner), and shrinks back into it. */
@Composable
internal fun KPopover(open: Boolean, onDismiss: () -> Unit, width: Dp = 280.dp, content: @Composable ColumnScope.() -> Unit) {
    val state = remember { MutableTransitionState(false) }
    state.targetState = open
    if (!state.currentState && !state.targetState) return
    var above by remember { mutableStateOf(false) }
    var originX by remember { mutableFloatStateOf(0.94f) }
    val edge = with(LocalDensity.current) { 6.dp.roundToPx() }
    val place = remember(edge) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                val x = (anchorBounds.right - popupContentSize.width + edge).coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
                originX = ((anchorBounds.left + anchorBounds.width / 2f - x) / popupContentSize.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                val down = anchorBounds.bottom
                val up = anchorBounds.top - popupContentSize.height
                above = down + popupContentSize.height > windowSize.height && up >= 0
                val y = if (above) up else down
                return IntOffset(x, y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)))
            }
        }
    }
    Popup(popupPositionProvider = place, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        val origin = TransformOrigin(originX, if (above) 1f else 0f)
        AnimatedVisibility(
            state,
            enter = scaleIn(spring(0.74f, 560f), 0.6f, origin) + fadeIn(tween(110)),
            exit = scaleOut(tween(140, easing = FastOutSlowInEasing), 0.82f, origin) + fadeOut(tween(120)),
        ) {
            val shape = RoundedCornerShape(22.dp)
            Column(
                Modifier.padding(8.dp).width(width).shadow(22.dp, shape, ambientColor = Color.Black, spotColor = Color.Black).clip(shape)
                    .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFF2B2D36), Color(0xFF1B1C22)))).border(1.dp, Kit.Rim, shape),
                content = content,
            )
        }
    }
}
