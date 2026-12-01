package com.graden.editor.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.graden.editor.EditorViewModel
import com.graden.editor.ProjectMeta
import com.graden.editor.ProjectSummary
import com.graden.editor.timecode

/** A canvas shape on offer, with the places it is made for. */
private class CanvasPreset(val name: String, val use: String, val w: Int, val h: Int)

private val Presets = listOf(
    CanvasPreset("YouTube", "Widescreen", 16, 9),
    CanvasPreset("TikTok", "Reels · Shorts", 9, 16),
    CanvasPreset("Instagram", "Square post", 1, 1),
    CanvasPreset("Instagram", "Portrait post", 4, 5),
    CanvasPreset("Facebook", "Landscape post", 5, 4),
    CanvasPreset("Phone", "Full-screen", 20, 9),
    CanvasPreset("Phone", "Full-screen tall", 9, 20),
    CanvasPreset("Cinema", "Scope", 21, 9),
    CanvasPreset("Classic", "TV", 4, 3),
    CanvasPreset("Classic", "Portrait", 3, 4),
    CanvasPreset("Univisium", "Streaming", 2, 1),
    CanvasPreset("X / Twitter", "Header", 3, 1),
)
/** The last tile: any width and height, typed in. */
private val CustomPreset = CanvasPreset("Custom", "Any size", 0, 0)
private val Resolutions = listOf(720 to "720p", 1080 to "1080p", 1440 to "1440p", 2160 to "4K")
private val Rates = listOf(23.976f, 24f, 25f, 29.97f, 30f, 50f, 59.94f, 60f)
/** Colour spaces, grouped as in a colour-managed desktop project. The note under each says when it is the right one. */
private class Space(val name: String, val note: String)

/** What a project can be delivered as: every one of them can be written and correctly tagged in a video file. */
private val SpaceGroups: List<Pair<String, List<Space>>> = listOf(
    "SDR" to com.graden.editor.ColorSpaces.outputs.filter { !it.hdr }.map { Space(it.name, it.note) },
    "HDR" to com.graden.editor.ColorSpaces.outputs.filter { it.hdr }.map { Space(it.name, it.note) },
)
private val AllSpaces = SpaceGroups.flatMap { it.second }
private val WorkingSpaces = com.graden.editor.ColorSpaces.working.map { it.name }
private val MasterNits = listOf(400, 600, 1000, 2000, 4000)

/** Inter at any weight, from the app's own fonts: the dashboard's and the project pages' typeface. */
private val Inter: FontFamily by lazy {
    runCatching {
        FontFamily(listOf(400, 500, 600, 700, 800).map { w -> androidx.compose.ui.text.font.Font(
            "fonts/Inter.ttf", com.graden.editor.TextFonts.assets!!, FontWeight(w),
            variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(w)),
        ) })
    }.getOrDefault(FontFamily.Default)
}
/** Figures all of one width, so numbers line up without looking typed. */
private const val Figures = "tnum"

/** Sets [content] in the dashboard's typeface. */
@Composable
internal fun InInter(content: @Composable () -> Unit) =
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalTextStyle provides TextStyle(fontFamily = Inter, letterSpacing = (-0.1).sp), content = content)

/**
 * The first screen: start a project, go on with the last one, and all of them below. Tap a project to open it; its dots
 * (or a hold) give what can be done with it. The layout follows the window: one column on a phone held upright; the large
 * card beside the two actions on an open foldable or upright tablet; a fixed side with the actions, the projects beside
 * it, on anything wide (a phone on its side, a tablet in landscape).
 */
@Composable
fun Dashboard(vm: EditorViewModel) = InInter {
    var creating by remember { mutableStateOf(false) }
    var acting by remember { mutableStateOf<ProjectSummary?>(null) }
    androidx.compose.runtime.LaunchedEffect(vm.askNewProject) { if (vm.askNewProject) { creating = true; vm.askNewProject = false } }
    val importer = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { u ->
        u?.let { vm.importProjectBundle(it) }
    }
    val onNew = { creating = true }
    val onImport = { importer.launch(arrayOf("*/*")) }
    Box(Modifier.fillMaxSize().background(Palette.Bg)) {
        // A soft warm light from the top left, as on a lit desk.
        Box(Modifier.fillMaxWidth().height(420.dp).background(Brush.radialGradient(listOf(Color(0x30F0872B), Color(0x0FF0872B), Color.Transparent), androidx.compose.ui.geometry.Offset(160f, -80f), 1100f)))
        // Clear of the bars, the cut-out and the rounded corners; held upright, the page scrolls on under the status bar.
        val bars = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
        val dir = androidx.compose.ui.platform.LocalLayoutDirection.current
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().padding(start = bars.calculateStartPadding(dir), end = bars.calculateEndPadding(dir))) {
            val w = maxWidth
            val h = maxHeight - bars.calculateTopPadding() - bars.calculateBottomPadding()
            val side = w >= 840.dp || (w > h && w >= 520.dp && h < 480.dp)
            val list = vm.projectList
            val last = list.firstOrNull()
            // The large card, where there is height for it.
            val hero = last != null && h >= 480.dp && w >= 280.dp
            val rest = if (hero) list.drop(1) else list
            if (side) {
                val railW = (w * 0.3f).coerceIn(230.dp, 340.dp)
                val short = h < 480.dp
                val edge = if (short) 8.dp else 16.dp
                Row(Modifier.fillMaxSize().padding(top = bars.calculateTopPadding()).padding(horizontal = if (short) 12.dp else 20.dp), horizontalArrangement = Arrangement.spacedBy(if (short) 12.dp else 18.dp)) {
                    Column(
                        Modifier.padding(top = edge, bottom = edge + bars.calculateBottomPadding()).width(railW).fillMaxHeight().panel(RoundedCornerShape(24.dp)).verticalScroll(rememberScrollState()).padding(if (short) 12.dp else 18.dp),
                        verticalArrangement = Arrangement.spacedBy(if (short) 10.dp else 14.dp),
                    ) {
                        Brand(list.size, Modifier.padding(bottom = if (short) 0.dp else 6.dp))
                        NewProjectCard(Modifier.fillMaxWidth().height(if (short) 84.dp else 132.dp), stacked = !short, onNew)
                        ImportProjectCard(Modifier.fillMaxWidth().height(if (short) 58.dp else 68.dp), stacked = false, onImport)
                        if (list.isNotEmpty()) Totals(list)
                    }
                    ProjectGrid(
                        vm, rest, if (short) 150.dp else 210.dp, Modifier.weight(1f).fillMaxHeight(), PaddingValues(top = edge, bottom = edge + 12.dp + bars.calculateBottomPadding()),
                        onHold = { acting = it }, empty = last == null,
                        top = if (!hero) null else { { HeroCard(vm, last!!, Modifier.fillMaxWidth().height((h * 0.44f).coerceIn(230.dp, 420.dp)), { vm.openProject(last.id) }, { acting = last }) } },
                        title = if (rest.isEmpty()) null else if (hero) "All projects" else "Projects",
                    )
                }
            } else {
                val mid = w >= 600.dp
                ProjectGrid(
                    vm, rest, if (mid) 200.dp else if (w < 360.dp) 132.dp else 158.dp, Modifier.align(Alignment.TopCenter).widthIn(max = 980.dp).fillMaxSize(),
                    PaddingValues(start = if (mid) 22.dp else 16.dp, end = if (mid) 22.dp else 16.dp, top = 12.dp + bars.calculateTopPadding(), bottom = 28.dp + bars.calculateBottomPadding()),
                    onHold = { acting = it }, empty = last == null,
                    top = {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Brand(list.size, Modifier.padding(start = 2.dp, top = 2.dp, bottom = 4.dp))
                            if (mid && hero) Row(Modifier.height(270.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                HeroCard(vm, last!!, Modifier.weight(1.75f).fillMaxHeight(), { vm.openProject(last.id) }, { acting = last })
                                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                    NewProjectCard(Modifier.fillMaxWidth().weight(1.35f), stacked = true, onNew)
                                    ImportProjectCard(Modifier.fillMaxWidth().weight(1f), stacked = true, onImport)
                                }
                            } else {
                                Row(Modifier.height(if (w < 300.dp) 64.dp else 78.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    NewProjectCard(Modifier.weight(1f).fillMaxHeight(), stacked = false, onNew)
                                    if (w >= 280.dp) ImportProjectCard(Modifier.width(if (w < 340.dp) 84.dp else 100.dp).fillMaxHeight(), stacked = true, onImport)
                                }
                                if (hero) HeroCard(vm, last!!, Modifier.fillMaxWidth().aspectRatio(1.62f), { vm.openProject(last.id) }, { acting = last })
                            }
                        }
                    },
                    title = if (rest.isEmpty()) null else if (hero) "All projects" else "Projects",
                )
            }
        }
        // What scrolls up under the status bar fades into the dark, so the clock stays readable.
        Box(Modifier.fillMaxWidth().height(bars.calculateTopPadding() + 6.dp).background(Brush.verticalGradient(0f to Palette.Bg.copy(alpha = 0.92f), 0.7f to Palette.Bg.copy(alpha = 0.6f), 1f to Color.Transparent)))
        ProjectSheet(creating, null, onClose = { creating = false }, onDone = {
            creating = false
            vm.createProject(it)
        }, modifier = Modifier.align(Alignment.BottomCenter))
        ProjectActions(vm, acting, Modifier.align(Alignment.BottomCenter)) { acting = null }
        BundleStatus(vm, Modifier.align(Alignment.BottomCenter))
    }
}

/** The app's mark and name, and how many projects there are. */
@Composable
private fun Brand(n: Int, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Logo(42.dp, glow = true)
        Spacer(Modifier.width(13.dp))
        Column {
            Text("Graden", color = Kit.Text, fontSize = 25.sp, lineHeight = 28.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.9).sp, maxLines = 1)
            Text(if (n == 0) "Ready when you are" else if (n == 1) "1 project" else "$n projects", color = Kit.Dim, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

/** How much there is, on the wide layout's side. */
@Composable
private fun Totals(list: List<ProjectSummary>) {
    Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for ((v, l) in listOf(clipLength(list.sumOf { it.durationUs }) to "Edited", "${list.sumOf { it.clips }}" to "Clips")) Column(
            Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Color(0x0FFFFFFF)).border(1.dp, Kit.Hair, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 11.dp),
        ) {
            Text(v, color = Kit.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp, maxLines = 1, style = androidx.compose.material3.LocalTextStyle.current.copy(fontFeatureSettings = Figures))
            Text(l, color = Kit.Dim, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

/** The page's scrolling part: what is on top, a title, and the projects as cards. */
@Composable
private fun ProjectGrid(
    vm: EditorViewModel, list: List<ProjectSummary>, card: androidx.compose.ui.unit.Dp, modifier: Modifier, padding: PaddingValues,
    onHold: (ProjectSummary) -> Unit, empty: Boolean, top: (@Composable () -> Unit)?, title: String?,
) {
    LazyVerticalGrid(
        GridCells.Adaptive(card), modifier, contentPadding = padding,
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (top != null) item(span = { GridItemSpan(maxLineSpan) }, key = "top") { top() }
        if (empty) item(span = { GridItemSpan(maxLineSpan) }, key = "empty") {
            Column(Modifier.fillMaxWidth().padding(top = 14.dp).panel(RoundedCornerShape(24.dp)).padding(horizontal = 20.dp, vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Logo(70.dp, glow = true)
                Text("No projects yet", color = Kit.Text, fontSize = 17.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp, modifier = Modifier.padding(top = 16.dp))
                Text("Start one and it will appear here", color = Kit.Dim, fontSize = 13.5.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }
        if (title != null) item(span = { GridItemSpan(maxLineSpan) }, key = "title") {
            Row(Modifier.padding(start = 4.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = Kit.Text, fontSize = 17.5.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)
                Text("${list.size}", color = Kit.Dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 9.dp).clip(CircleShape).background(Color(0x14FFFFFF)).padding(horizontal = 8.dp, vertical = 2.dp))
            }
        }
        items(list, key = { it.id }) { p -> ProjectCard(vm, p, onOpen = { vm.openProject(p.id) }, onHold = { onHold(p) }) }
    }
}

/** A card that gives a little under the finger; held, it gives a tick and [onHold]. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.press(shape: RoundedCornerShape, onHold: (() -> Unit)? = null, onClick: () -> Unit): Modifier {
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val k by androidx.compose.animation.core.animateFloatAsState(if (down) 0.97f else 1f, androidx.compose.animation.core.spring(0.6f, 700f), label = "press")
    val view = androidx.compose.ui.platform.LocalView.current
    return this.graphicsLayer { scaleX = k; scaleY = k }.clip(shape)
        .combinedClickable(source, androidx.compose.foundation.LocalIndication.current, onLongClick = onHold?.let { f -> { view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); f() } }, onClick = onClick)
}

/** Start a project: the page's one orange key. [stacked]: the icon over the words, where the card is tall. */
@Composable
private fun NewProjectCard(modifier: Modifier, stacked: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Box(
        modifier.shadow(16.dp, shape, ambientColor = Kit.Accent, spotColor = Kit.Accent).press(shape, onClick = onClick)
            .background(Kit.Primary).border(1.dp, Kit.PrimaryRim, shape)
            .drawWithContent {
                drawContent()
                drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.22f), Color.Transparent), 0f, size.height * 0.55f), size = size.copy(height = size.height * 0.55f))
            },
    ) {
        val plus: @Composable () -> Unit = {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(Color(0x2615161C)).border(1.dp, Color(0x2BFFFFFF), RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                Icon(Lucide.Plus, null, tint = Kit.Ink, modifier = Modifier.size(23.dp))
            }
        }
        val words: @Composable () -> Unit = {
            Column {
                Text("New project", color = Kit.Ink, fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Any shape or size", color = Kit.Ink.copy(alpha = 0.72f), fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (stacked) Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) { plus(); words() }
        else Row(Modifier.fillMaxSize().padding(horizontal = 15.dp), verticalAlignment = Alignment.CenterVertically) { plus(); Spacer(Modifier.width(13.dp)); words() }
    }
}

/** Open a .graden file someone exported. */
@Composable
private fun ImportProjectCard(modifier: Modifier, stacked: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Box(modifier.shadow(6.dp, shape, ambientColor = Color.Black, spotColor = Color.Black).press(shape, onClick = onClick).background(Kit.RaisedFill).border(1.dp, Kit.Rim, shape)) {
        if (stacked) Column(Modifier.fillMaxSize().padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(Lucide.Download, null, tint = Kit.Accent, modifier = Modifier.size(22.dp))
            Text("Import", color = Kit.Text, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.padding(top = 6.dp))
        } else Row(Modifier.fillMaxSize().padding(horizontal = 15.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Lucide.Download, null, tint = Kit.Accent, modifier = Modifier.padding(horizontal = 10.dp).size(22.dp))
            Spacer(Modifier.width(14.dp))
            Column {
                Text("Import project", color = Kit.Text, fontSize = 14.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("From a .graden file", color = Kit.Dim, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** The project worked on last, large: its picture, its name, and a key to go on with it. */
@Composable
private fun HeroCard(vm: EditorViewModel, p: ProjectSummary, modifier: Modifier, onOpen: () -> Unit, onMore: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.shadow(12.dp, shape, ambientColor = Color.Black, spotColor = Color.Black).press(shape, onHold = onMore, onClick = onOpen).background(Color(0xFF0B0C10))) {
        Cover(vm, p, Modifier.fillMaxSize(), 1080)
        // Dark towards the foot, so the words read on any picture.
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0x4D000000), 0.28f to Color.Transparent, 0.5f to Color(0x33000000), 1f to Color(0xE6000000))))
        Box(Modifier.fillMaxSize().border(1.dp, Brush.verticalGradient(listOf(Color(0x40FFFFFF), Color(0x0FFFFFFF))), shape))
        Text(
            "Last edited ${ago(p.modified)}", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
            modifier = Modifier.align(Alignment.TopStart).padding(13.dp).glass(CircleShape).padding(horizontal = 11.dp, vertical = 5.dp),
        )
        More(Modifier.align(Alignment.TopEnd).padding(10.dp), onMore)
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 17.dp, end = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(p.meta.name, color = Color.White, fontSize = 19.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(facts(p, full = true, wide = this@BoxWithConstraints.maxWidth >= 330.dp), color = Color(0xCCFFFFFF), fontSize = 12.5.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = androidx.compose.material3.LocalTextStyle.current.copy(fontFeatureSettings = Figures), modifier = Modifier.padding(top = 2.dp))
            }
            Row(Modifier.height(42.dp).raised(RoundedCornerShape(14.dp), on = true, elevation = 8.dp).clickable(onClick = onOpen).padding(start = 13.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Lucide.Play, null, tint = Kit.Ink, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(7.dp))
                Text("Continue", color = Kit.Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp, maxLines = 1, softWrap = false)
            }
        }
    }
}

/** A dark pane of glass over a picture. */
private fun Modifier.glass(shape: androidx.compose.ui.graphics.Shape): Modifier = this.clip(shape).background(Color(0x99101116)).border(1.dp, Color(0x26FFFFFF), shape)

/** What can be done with a project. */
@Composable
private fun More(modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.size(34.dp).glass(RoundedCornerShape(11.dp)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(Lucide.MoreVertical, "More", tint = Color.White, modifier = Modifier.size(17.dp))
    }
}

private fun facts(p: ProjectSummary, full: Boolean, wide: Boolean = true): String {
    val clips = "${p.clips} clip${if (p.clips == 1) "" else "s"}"
    return if (full) "${clipLength(p.durationUs)}  ·  ${p.meta.width}×${p.meta.height}${if (wide) "  ·  ${p.meta.fpsLabel} fps" else ""}" else "${ago(p.modified)}  ·  $clips"
}

@Composable
private fun ProjectCard(vm: EditorViewModel, p: ProjectSummary, onOpen: () -> Unit, onHold: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.shadow(7.dp, shape, ambientColor = Color.Black, spotColor = Color.Black).press(shape, onHold = onHold, onClick = onOpen)
        .background(Brush.verticalGradient(listOf(Color(0xFF1E1F26), Color(0xFF16171C)))).border(1.dp, Kit.Rim, shape)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.6f).padding(5.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF07080A))) {
            Cover(vm, p, Modifier.fillMaxSize(), 480)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0x26000000), 0.4f to Color.Transparent, 1f to Color(0x59000000))))
            val small = androidx.compose.material3.LocalTextStyle.current.copy(fontFeatureSettings = Figures)
            Text(p.meta.ratioLabel, color = Color.White, fontSize = 10.5.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold, style = small, maxLines = 1,
                modifier = Modifier.align(Alignment.TopStart).padding(7.dp).glass(RoundedCornerShape(7.dp)).padding(horizontal = 7.dp, vertical = 2.dp))
            Text(clipLength(p.durationUs), color = Color.White, fontSize = 10.5.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold, style = small, maxLines = 1,
                modifier = Modifier.align(Alignment.BottomEnd).padding(7.dp).glass(RoundedCornerShape(7.dp)).padding(horizontal = 7.dp, vertical = 2.dp))
        }
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 3.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(p.meta.name, color = Kit.Text, fontSize = 13.5.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(facts(p, full = false), color = Kit.Dim, fontSize = 11.5.sp, lineHeight = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.size(32.dp).clip(CircleShape).clickable(onClick = onHold), contentAlignment = Alignment.Center) { Icon(Lucide.MoreVertical, "More", tint = Kit.Dim, modifier = Modifier.size(16.dp)) }
        }
    }
}

/**
 * The project's picture filling a card: whole, in its own shape, over a soft copy of itself when the card's shape is
 * different (a tall project on a wide card).
 */
@Composable
private fun Cover(vm: EditorViewModel, p: ProjectSummary, modifier: Modifier, side: Int) {
    val img = rememberCover(vm, p.cover, side)
    androidx.compose.foundation.layout.BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        if (img == null) {
            Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF2A2016), Color(0xFF15161C)))), contentAlignment = Alignment.Center) {
                Logo((this@BoxWithConstraints.maxHeight * 0.34f).coerceIn(26.dp, 70.dp), Modifier.graphicsLayer { alpha = 0.85f })
            }
            return@BoxWithConstraints
        }
        val card = maxWidth / maxHeight
        val own = p.meta.aspect.coerceIn(0.3f, 3.5f)
        if (own > card * 0.62f) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else {
            Image(img, null, Modifier.fillMaxSize().blur(22.dp).graphicsLayer { alpha = 0.55f }, contentScale = ContentScale.Crop)
            Image(img, null, Modifier.fillMaxHeight().aspectRatio(own, matchHeightConstraintsFirst = true).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop)
        }
    }
}

/** Asks where to save project [id] as a .graden file, then writes it there. */
@Composable
fun rememberBundleSaver(vm: EditorViewModel): (String?, String) -> Unit {
    var pending by remember { mutableStateOf<String?>(null) }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/octet-stream")) { u ->
        if (u != null) vm.exportProjectBundle(pending, u)
    }
    return { id, name -> pending = id; launcher.launch(name.replace(Regex("[^A-Za-z0-9 _.-]"), "_") + ".graden") }
}

/** A small card while a .graden file is written or read, and a word when it is done. */
@Composable
fun BundleStatus(vm: EditorViewModel, modifier: Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.LaunchedEffect(vm.bundleMessage) {
        vm.bundleMessage?.let { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show(); vm.bundleMessage = null }
    }
    val p = vm.bundleProgress ?: return
    val shape = RoundedCornerShape(18.dp)
    androidx.compose.ui.window.Popup(alignment = Alignment.BottomCenter) { Row(
        Modifier.navigationBarsPadding().padding(16.dp).fillMaxWidth().shadow(14.dp, shape).clip(shape).background(Kit.RaisedFill).border(1.dp, Kit.Rim, shape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.CircularProgressIndicator(progress = { p.coerceIn(0.02f, 1f) }, modifier = Modifier.size(22.dp), color = Kit.Accent, strokeWidth = 2.5.dp)
        Spacer(Modifier.width(12.dp))
        Text("Packing the project with its media…", color = Kit.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text("${(p * 100).toInt()}%", color = Kit.Dim, fontSize = 13.sp)
    } }
}

/** The project's canvas, its own shape, with its first picture in it. */
@Composable
private fun ProjectCover(vm: EditorViewModel, p: ProjectSummary, modifier: Modifier) {
    val a = p.meta.aspect
    Box(modifier.aspectRatio(a.coerceIn(0.3f, 3.5f), matchHeightConstraintsFirst = a < 1.6f).clip(RoundedCornerShape(4.dp)).background(Color.Black)) {
        p.cover?.let { cover ->
            vm.thumbs.version
            vm.thumbs.get(cover, 0L)?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
    }
}

/**
 * What can be done with a project, from holding it: open, rename, duplicate, show the exported videos, delete. Delete
 * asks once more in place, so nothing goes by a stray tap.
 */
@Composable
private fun ProjectActions(vm: EditorViewModel, p: ProjectSummary?, modifier: Modifier, onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var shown by remember { mutableStateOf<ProjectSummary?>(null) }
    if (p != null) shown = p
    if (p != null) Box(Modifier.fillMaxSize().background(Color(0xA6000000)).pointerInput(Unit) { detectTapGestures { onClose() } })
    AnimatedVisibility(p != null, modifier, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
        val pr = shown ?: return@AnimatedVisibility
        var renaming by remember(pr.id) { mutableStateOf(false) }
        var newName by remember(pr.id) { mutableStateOf(pr.meta.name) }
        var confirm by remember(pr.id) { mutableStateOf(false) }
        val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().clip(shape).background(Kit.Sheet).border(1.dp, Kit.Hair, shape)
                .pointerInput(Unit) { detectTapGestures { } }.navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(bottom = 12.dp)
        ) {
            KGrabber()
            // The project itself, so it is clear which one this is about.
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.width(96.dp).aspectRatio(16f / 10f).shadow(6.dp, RoundedCornerShape(12.dp)).clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF07080A)).border(1.dp, Kit.Rim, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) { ProjectCover(vm, pr, Modifier.fillMaxHeight(0.8f)) }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(pr.meta.name, color = Kit.Text, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${pr.meta.width} × ${pr.meta.height} · ${pr.meta.fpsLabel} fps", color = Kit.Dim, fontSize = 12.5.sp, maxLines = 1)
                    Text("${clipLength(pr.durationUs)} · edited ${ago(pr.modified)}", color = Kit.Faint, fontSize = 12.sp, maxLines = 1)
                }
                KIconButton(Lucide.X, "Close", onClose)
            }
            if (renaming) {
                KGroup {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        BasicTextField(
                            newName, { newName = it.take(ProjectMeta.MAX_NAME) }, singleLine = true,
                            textStyle = androidx.compose.material3.LocalTextStyle.current.copy(color = Kit.Text, fontSize = 17.sp, fontWeight = FontWeight.Medium), cursorBrush = SolidColor(Kit.Accent),
                            modifier = Modifier.weight(1f),
                        )
                        Text("${newName.length}/${ProjectMeta.MAX_NAME}", color = Kit.Faint, fontSize = 11.sp)
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    KSecondary("Cancel", Modifier.weight(1f)) { renaming = false; newName = pr.meta.name }
                    KPrimary("Rename", Modifier.weight(1f), enabled = newName.isNotBlank()) { vm.renameProjectById(pr.id, newName); onClose() }
                }
            } else {
                KGroup {
                    KRow("Open", icon = Lucide.Play, onClick = { onClose(); vm.openProject(pr.id) }, chevron = true)
                    KDivider(58.dp)
                    KRow("Rename", icon = Lucide.Pencil, onClick = { renaming = true })
                    KDivider(58.dp)
                    KRow("Duplicate", "A full copy: edit, grades and all", icon = Lucide.Copy, onClick = { vm.duplicateProject(pr.id); onClose() })
                    KDivider(58.dp)
                    val saver = rememberBundleSaver(vm)
                    KRow("Export project", "One .graden file with its media, to move or back up", icon = Lucide.Upload, onClick = { saver(pr.id, pr.meta.name); onClose() })
                }
                Spacer(Modifier.height(10.dp))
                KGroup {
                    KRow("Show exports in Files", "Movies / Graden", icon = Lucide.Folder, onClick = {
                        onClose()
                        openExportsFolder(context)
                    }, chevron = true)
                }
                Spacer(Modifier.height(10.dp))
                KGroup {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).background(if (confirm) Kit.Bad.copy(alpha = 0.16f) else Color.Transparent)
                            .clickable { if (confirm) { vm.deleteProject(pr.id); onClose() } else confirm = true }.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(Kit.Bad.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                            Icon(Lucide.Trash, null, tint = Kit.Bad, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(if (confirm) "Tap again to delete" else "Delete project", color = Kit.Bad, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(if (confirm) "This can't be undone" else "Your media files stay on the phone", color = Kit.Dim, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

/** Opens Movies/Graden, where exports are saved, in the phone's file manager (or its Downloads-style browser). */
private fun openExportsFolder(context: android.content.Context) {
    val doc = android.net.Uri.parse("content://com.android.externalstorage.documents/document/primary%3AMovies%2FGraden")
    val tries = listOf(
        android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(doc, android.provider.DocumentsContract.Document.MIME_TYPE_DIR),
        android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(doc, "resource/folder"),
        android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT_TREE).putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, doc),
    )
    for (i in tries) {
        if (runCatching { context.startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)) }.isSuccess) return
    }
    android.widget.Toast.makeText(context, "Exports are in Movies / Graden", android.widget.Toast.LENGTH_LONG).show()
}

private fun ago(t: Long): String {
    val m = (System.currentTimeMillis() - t) / 60_000L
    return when {
        m < 1 -> "just now"
        m < 60 -> "$m min ago"
        m < 60 * 24 -> "${m / 60} h ago"
        else -> "${m / 60 / 24} d ago"
    }
}

private val SampleRates = listOf(44_100 to "44.1 kHz", 48_000 to "48 kHz", 96_000 to "96 kHz")
private val Loudness = listOf<Pair<Float?, String>>(null to "Off", -14f to "−14 LUFS", -16f to "−16 LUFS", -23f to "−23 LUFS")
private val LoudnessNotes = listOf("The mix is left as it is", "YouTube, Spotify, TikTok, Instagram", "Apple Music, podcasts", "Broadcast TV (EBU R128)")

/**
 * Project settings, chosen before a project starts and changeable later from the editor (tap the project's name).
 * [initial] fills it from an existing project; null starts a new one. What everyone chooses (name, shape, size, frame
 * rate) comes first; colour and sound, which most people leave as they are (Rec.709, 48 kHz, −14 LUFS), are folded
 * under Advanced. Clips of another shape always fit the canvas whole; they can be placed and sized by hand on it.
 */
@Composable
fun ProjectSheet(open: Boolean, initial: ProjectMeta?, onClose: () -> Unit, onDone: (ProjectMeta) -> Unit, modifier: Modifier) = InInter {
    // Back closes the sheet, not the app.
    androidx.activity.compose.BackHandler(open) { onClose() }
    if (open) Box(Modifier.fillMaxSize().background(Color(0xA6000000)).pointerInput(Unit) { detectTapGestures { onClose() } })
    AnimatedVisibility(open, modifier, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
        val start = remember(open) { initial }
        val startPreset = remember(open) {
            if (start == null) Presets.first()
            else if (start.customW > 0) CustomPreset
            else Presets.firstOrNull { it.w == start.aspectW && it.h == start.aspectH } ?: CustomPreset
        }
        var name by remember(open) { mutableStateOf(start?.name ?: "") }
        var preset by remember(open) { mutableStateOf(startPreset) }
        var side by remember(open) { mutableStateOf(start?.shortSide ?: 1080) }
        var fps by remember(open) { mutableStateOf(start?.fps?.takeIf { it in Rates } ?: 30f) }
        // Older projects may carry names that are no longer offered; they map onto the nearest real space.
        var color by remember(open) { mutableStateOf(start?.colorSpace?.let { com.graden.editor.ColorSpaces.output(it).name } ?: AllSpaces.first().name) }
        var working by remember(open) { mutableStateOf(start?.workingSpace?.let { com.graden.editor.ColorSpaces.working(it).name } ?: WorkingSpaces.first()) }
        var nits by remember(open) { mutableStateOf(start?.masterNits ?: 1000) }
        var customW by remember(open) { mutableStateOf((start?.width ?: 1920).toString()) }
        var customH by remember(open) { mutableStateOf((start?.height ?: 1080).toString()) }
        var customFps by remember(open) { mutableStateOf(start?.fps?.takeIf { it !in Rates }?.toString() ?: "") }
        var bitDepth by remember(open) { mutableStateOf(start?.bitDepth ?: 8) }
        var sampleRate by remember(open) { mutableStateOf(start?.sampleRate ?: 48_000) }
        var loudness by remember(open) { mutableStateOf(if (start == null) -14f else start.loudness) }
        val placeholder = remember(open) { start?.name ?: ProjectMeta.defaultName() }
        val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        val isCustom = preset === CustomPreset
        // A typed size is kept within what phones can decode, and made even, as video encoders need.
        val cw = (customW.toIntOrNull() ?: 0).coerceIn(16, 8192) / 2 * 2
        val ch = (customH.toIntOrNull() ?: 0).coerceIn(16, 8192) / 2 * 2
        val typedFps = customFps.replace(',', '.').toFloatOrNull()?.takeIf { it in 1f..240f }
        val rate = typedFps ?: fps
        val base = ProjectMeta(
            name, start?.created ?: 0L, preset.name, preset.w.coerceAtLeast(1), preset.h.coerceAtLeast(1), side, rate, color,
            scaling = "Fit", bitDepth = bitDepth, sampleRate = sampleRate, loudness = loudness, startTcSec = 0, workingSpace = working, masterNits = nits,
        )
        val meta = if (isCustom) ProjectMeta.custom(base, cw, ch) else base
        val summary = "${meta.width} × ${meta.height}  ·  ${meta.ratioLabel}  ·  ${meta.fpsLabel} fps"
        Column(
            // No wider than a comfortable sheet on a tablet; full width on a phone.
            Modifier.widthIn(max = 720.dp).fillMaxWidth().fillMaxHeight(0.94f).clip(shape).background(Kit.Sheet).border(1.dp, Kit.Hair, shape)
                .pointerInput(Unit) { detectTapGestures { } }.navigationBarsPadding().imePadding()
        ) {
            KGrabber()
            KHeader(if (start == null) "New project" else "Project settings", summary, onClose)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
                // The name, large, as the project's title.
                KGroup {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            if (name.isEmpty()) Text(placeholder, color = Kit.Faint, fontSize = 18.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                            BasicTextField(
                                name, { name = it.take(ProjectMeta.MAX_NAME) }, singleLine = true,
                                textStyle = androidx.compose.material3.LocalTextStyle.current.copy(color = Kit.Text, fontSize = 18.sp, fontWeight = FontWeight.Medium), cursorBrush = SolidColor(Kit.Accent),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Text("${name.length}/${ProjectMeta.MAX_NAME}", color = Kit.Faint, fontSize = 11.sp)
                    }
                }

                // What is being made, drawn to its shape, updating as it is chosen.
                // (Left out on a short window, where the choices need the room.)
                if (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp >= 480) CanvasPreview(meta, bitDepth)

                KSection("Canvas")
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (p in Presets + CustomPreset) {
                        val on = p === preset
                        Column(
                            Modifier.padding(vertical = 4.dp).width(96.dp)
                                .shadow(if (on) 10.dp else 3.dp, RoundedCornerShape(16.dp), ambientColor = if (on) Kit.Accent else Color.Black, spotColor = if (on) Kit.Accent else Color.Black)
                                .clip(RoundedCornerShape(16.dp)).background(if (on) SolidColor(Color(0xFF2A2017)) else Kit.GroupFill)
                                .border(if (on) 1.5.dp else 1.dp, if (on) Kit.Accent else Kit.Hair, RoundedCornerShape(16.dp))
                                .clickable { preset = p }.padding(top = 12.dp, bottom = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            // The shape itself, drawn to scale.
                            Box(Modifier.size(54.dp), contentAlignment = Alignment.Center) {
                                val a = if (p === CustomPreset) (cw.toFloat() / ch).coerceIn(0.2f, 5f) else p.w.toFloat() / p.h
                                val bw = if (a >= 1f) 48f else 48f * a
                                val bh = if (a >= 1f) 48f / a else 48f
                                Box(
                                    Modifier.size(bw.dp, bh.dp).clip(RoundedCornerShape(5.dp))
                                        .background(if (on) Kit.Accent.copy(alpha = 0.22f) else Color(0x10FFFFFF))
                                        .border(1.5.dp, if (on) Kit.Accent else Kit.Dim, RoundedCornerShape(5.dp))
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(if (p === CustomPreset) "Custom" else "${p.w}:${p.h}", color = if (on) Kit.Accent else Kit.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text(if (p === CustomPreset) "Any size" else p.name, color = Kit.Dim, fontSize = 11.sp, maxLines = 1)
                            Text(p.use, color = Kit.Faint, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
                        }
                    }
                }

                KSection("Resolution")
                if (isCustom) KGroup {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Size", color = Kit.Text, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        NumberField(customW, "Width") { customW = it }
                        Text("×", color = Kit.Dim, fontSize = 16.sp, modifier = Modifier.padding(horizontal = 10.dp))
                        NumberField(customH, "Height") { customH = it }
                    }
                } else KChips(Resolutions.map { it.second }, Resolutions.indexOfFirst { it.first == side }) { side = Resolutions[it].first }

                KSection("Frame rate")
                KChips(
                    Rates.map { if (it % 1f == 0f) "${it.toInt()}" else "%.3f".format(it).trimEnd('0') },
                    if (typedFps != null) -1 else Rates.indexOf(fps),
                ) {
                    fps = Rates[it]
                    customFps = ""
                }
                Row(Modifier.padding(start = 20.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    NumberField(customFps, "Other", decimals = true) { customFps = it }
                    val bad = customFps.isNotEmpty() && typedFps == null
                    Text(if (bad) "1 to 240" else "fps", color = if (bad) Kit.Bad else Kit.Dim, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp))
                }

                // How smooth colour gradients can be: worth choosing up front, so it is not folded away.
                KSection("Quality")
                KGroup {
                    KRow(
                        "Bit depth",
                        when {
                            bitDepth == 8 && ProjectMeta.isHdr(color) -> "HDR at 8-bit will band; 10-bit is recommended"
                            bitDepth == 10 -> "Smoother skies and gradients, more room to grade"
                            else -> "Smallest files, plays everywhere"
                        },
                    ) {
                        KSegmented(listOf("8-bit", "10-bit"), if (bitDepth == 10) 1 else 0, Modifier.width(150.dp)) { bitDepth = if (it == 1) 10 else 8 }
                    }
                }

                KSection("Advanced")
                val loudIdx = Loudness.indexOfFirst { it.first == loudness }.coerceAtLeast(0)
                KFold(
                    "Colour and sound",
                    "${color.replace(" Gamma ", " γ")} · ${SampleRates.firstOrNull { it.first == sampleRate }?.second ?: ""} · ${Loudness[loudIdx].second}",
                ) {
                    FoldLabel("Output colour space")
                    for (sp in AllSpaces) KOption(sp.name, sp.note, sp.name == color, badge = {
                        val hdr = ProjectMeta.isHdr(sp.name)
                        KBadge(if (hdr) "HDR" else "SDR", if (hdr) Kit.Accent else Kit.Dim)
                    }) {
                        color = sp.name
                        // HDR needs more than 8 bits per channel, or smooth gradients band.
                        if (ProjectMeta.isHdr(color)) bitDepth = 10
                    }
                    if (ProjectMeta.isHdr(color)) {
                        FoldLabel("HDR mastering brightness")
                        KChips(MasterNits.map { "$it nits" }, MasterNits.indexOf(nits)) { nits = MasterNits[it] }
                        FoldNote("The brightest the picture is graded for. 1000 nits suits most HDR phones and streaming.")
                    }
                    FoldLabel("Timeline colour space")
                    for (w in WorkingSpaces) KOption(w, com.graden.editor.ColorSpaces.working(w).note, w == working) { working = w }
                    FoldNote(
                        "Where grading happens. A wider space keeps more colour from each camera; export converts to the output space." +
                            if (ProjectMeta.isHdr(color) && !com.graden.editor.ColorSpaces.working(working).log) " For HDR output, DaVinci Wide Gamut or ACEScct keeps the highlights." else "",
                    )
                    KDivider(0.dp)
                    KRow("Sample rate") {
                        KSegmented(SampleRates.map { it.second }, SampleRates.indexOfFirst { it.first == sampleRate }, Modifier.width(210.dp)) { sampleRate = SampleRates[it].first }
                    }
                    KDivider(0.dp)
                    FoldLabel("Loudness target")
                    for ((i, l) in Loudness.withIndex()) KOption(l.second, LoudnessNotes[i], l.first == loudness) { loudness = l.first }
                    FoldNote("Export brings the mix to this level, as the platforms measure it.")
                    Spacer(Modifier.height(12.dp))
                }
            }
            Box(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                KPrimary(if (start == null) "Create project" else "Apply", sub = summary) { onDone(meta.copy(name = name.ifBlank { placeholder })) }
            }
        }
    }
}

/** The canvas being made, to its shape, with its size, frame rate and depth under it. */
@Composable
private fun CanvasPreview(meta: ProjectMeta, bitDepth: Int) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).height(150.dp)
            .shadow(8.dp, shape, ambientColor = Color.Black, spotColor = Color.Black).clip(shape)
            .background(androidx.compose.ui.graphics.Brush.radialGradient(listOf(Color(0xFF262019), Color(0xFF121317)), radius = 700f))
            .border(1.dp, Kit.Rim, shape),
        contentAlignment = Alignment.Center,
    ) {
        val a = (meta.width.toFloat() / meta.height.coerceAtLeast(1)).coerceIn(0.2f, 5f)
        val bw = if (a >= 1.6f) 170f else 96f * a
        val bh = bw / a
        val anim by androidx.compose.animation.core.animateDpAsState(bw.dp, androidx.compose.animation.core.spring(0.8f, 500f), label = "w")
        val animH by androidx.compose.animation.core.animateDpAsState(bh.dp, androidx.compose.animation.core.spring(0.8f, 500f), label = "h")
        Box(
            Modifier.padding(bottom = 26.dp).size(anim, animH).shadow(12.dp, RoundedCornerShape(6.dp), ambientColor = Kit.Accent, spotColor = Kit.Accent)
                .clip(RoundedCornerShape(6.dp)).background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFF3A2A1A), Color(0xFF1C1712))))
                .border(1.5.dp, Kit.Accent, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) { Text(meta.ratioLabel, color = Kit.Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
        Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (t in listOf("${meta.width} × ${meta.height}", "${meta.fpsLabel} fps", "$bitDepth-bit")) Text(
                t, color = Kit.Text, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(CircleShape).background(Color(0x99000000)).border(1.dp, Kit.Hair, CircleShape).padding(horizontal = 9.dp, vertical = 3.dp),
            )
        }
    }
}

@Composable
private fun FoldLabel(text: String) {
    Text(text.uppercase(), color = Kit.Dim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp))
}

@Composable
private fun FoldNote(text: String) {
    Text(text, color = Kit.Faint, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 6.dp))
}

@Composable
private fun Note(text: String, mono: Boolean = false) {
    Text(
        text, color = if (text.startsWith("HDR at 8")) Palette.Accent else Palette.TextDim, fontSize = 11.sp,
        modifier = Modifier.padding(start = 22.dp, end = 20.dp, top = 6.dp),
    )
}

/** A small box for typing a number; [decimals] allows a decimal point (for frame rates like 47.952). */
@Composable
private fun NumberField(value: String, hint: String, decimals: Boolean = false, onChange: (String) -> Unit) {
    Box(
        Modifier.width(92.dp).clip(RoundedCornerShape(12.dp)).background(Kit.Raised)
            .border(1.dp, if (value.isNotEmpty()) Kit.Accent.copy(alpha = 0.6f) else Color.Transparent, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        if (value.isEmpty()) Text(hint, color = Palette.TextDim, fontSize = 14.sp)
        BasicTextField(
            value, { t -> onChange(t.filter { it.isDigit() || (decimals && (it == '.' || it == ',')) }.take(if (decimals) 7 else 4)) }, singleLine = true,
            textStyle = androidx.compose.material3.LocalTextStyle.current.copy(color = Palette.Text, fontSize = 14.sp), cursorBrush = SolidColor(Palette.Accent),
            keyboardOptions = KeyboardOptions(keyboardType = if (decimals) KeyboardType.Decimal else KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, color = Palette.TextDim, fontSize = 12.sp, letterSpacing = 0.6.sp, modifier = Modifier.padding(start = 22.dp, top = 18.dp, bottom = 8.dp))
}

@Composable
private fun Chips(labels: List<String>, selected: Int, onPick: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { i, label ->
            val on = i == selected
            Text(
                label, color = if (on) Color.Black else Palette.Text, fontSize = 13.sp,
                modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(if (on) Palette.Accent else Palette.Surface)
                    .border(1.dp, if (on) Palette.Accent else Palette.Line, RoundedCornerShape(16.dp))
                    .clickable { onPick(i) }.padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    }
}

