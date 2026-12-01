package com.graden.editor.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.graden.editor.EditorViewModel
import com.graden.editor.Grade
import com.graden.editor.GradeParts

/** What to copy of a grade: all of it, or parts chosen in the picker. */
@Composable
internal fun CopyChoices(modifier: Modifier, onAll: () -> Unit, onParts: () -> Unit) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        CopyChoice(Lucide.Copy, "Copy all", "The whole grade", onAll)
        CopyChoice(Lucide.Settings, "Copy parts…", "Choose what to take", onParts)
    }
}

@Composable
private fun CopyChoice(icon: ImageVector, title: String, note: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(38.dp).raised(RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) { Icon(icon, null, tint = Kit.Accent, modifier = Modifier.size(18.dp)) }
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, color = Kit.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(note, color = Kit.Dim, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1)
        }
    }
}

/**
 * The part picker: the Color page's layers as cards, each opening to what is inside it. Starts with everything the grade
 * really uses ticked. Upright phone: a sheet pulled down to close; a phone on its side: a panel at the side; tablets and
 * open foldables: a card in the middle, its layers in two columns.
 */
@Composable
internal fun CopyPartsSheet(vm: EditorViewModel) {
    val from = vm.partsFrom
    var last by remember { mutableStateOf<Grade?>(null) }
    if (from != null) last = from
    BackHandler(from != null) { vm.closeCopyParts() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val low = maxHeight < 480.dp
        val card = !low && maxWidth >= 600.dp
        val full = maxHeight
        AnimatedVisibility(from != null, enter = fadeIn(tween(180)), exit = fadeOut(tween(200))) {
            Box(Modifier.fillMaxSize().background(Color(0xA6000000)).pointerInput(Unit) { detectTapGestures { vm.closeCopyParts() } })
        }
        val enter = if (card) scaleIn(spring(0.8f, 480f), 0.88f) + fadeIn(tween(130)) else if (low) slideInHorizontally(spring(0.92f, 420f)) { it } else slideInVertically(spring(0.92f, 420f)) { it }
        val exit = if (card) scaleOut(tween(150), 0.93f) + fadeOut(tween(140)) else if (low) slideOutHorizontally(tween(210)) { it } else slideOutVertically(tween(210)) { it }
        AnimatedVisibility(from != null, Modifier.align(if (card) Alignment.Center else if (low) Alignment.CenterEnd else Alignment.BottomCenter), enter = enter, exit = exit) {
            val g = last ?: return@AnimatedVisibility
            var pull by remember { mutableFloatStateOf(0f) }
            var held by remember { mutableStateOf(false) }
            val shown by animateFloatAsState(pull, if (held) tween(0) else spring(0.8f, 500f), label = "pull")
            val shape = if (card) RoundedCornerShape(26.dp) else if (low) RoundedCornerShape(topStart = 22.dp, bottomStart = 22.dp) else RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
            Column(
                (if (card) Modifier.width(620.dp.coerceAtMost(this@BoxWithConstraints.maxWidth - 48.dp)).heightIn(max = full * 0.86f)
                else if (low) Modifier.statusBarsPadding().fillMaxHeight().width(420.dp.coerceAtMost(this@BoxWithConstraints.maxWidth * 0.62f))
                else Modifier.fillMaxWidth().heightIn(max = full * 0.84f))
                    .offset { IntOffset(0, shown.toInt()) }
                    .shadow(24.dp, shape, ambientColor = Color.Black, spotColor = Color.Black).clip(shape)
                    .background(Brush.verticalGradient(listOf(Color(0xFF202127), Color(0xFF15161B)))).border(1.dp, Kit.Rim, shape)
                    .pointerInput(Unit) { detectTapGestures { } }
                    .then(if (low) Modifier.windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.End)) else Modifier),
            ) {
                val grip = if (card || low) Modifier else Modifier.pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = { held = true },
                        onDragEnd = { held = false; if (pull > 90.dp.toPx()) vm.closeCopyParts() else pull = 0f },
                        onDragCancel = { held = false; pull = 0f },
                    ) { c, d -> c.consume(); pull = (pull + d).coerceAtLeast(0f) }
                }
                Picked(vm, g, grip, grabber = !card && !low)
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun androidx.compose.foundation.layout.ColumnScope.Picked(vm: EditorViewModel, g: Grade, grip: Modifier, grabber: Boolean) {
    val parts = remember(g) { GradeParts.of(g, vm.partsRaw) }
    val used = remember(g) { parts.filter { it.used(g) }.map { it.id }.toSet() }
    var on by remember(g) { mutableStateOf(used) }
    // Layers that do something start open; the rest are a line each.
    var open by remember(g) { mutableStateOf(parts.filter { it.id in used }.map { it.stage }.toSet().let { if (it.size <= 3) it else emptySet() }) }
    // The header is what is pulled on.
    Column(grip.fillMaxWidth()) {
    if (grabber) KGrabber()
    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Copy parts", color = Kit.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(if (used.isEmpty()) "Nothing is graded on this clip yet" else "Only what is ticked is pasted; the rest of the other clip stays as it is",
                color = Kit.Dim, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(10.dp))
        DockButton(Lucide.X, "Close") { vm.closeCopyParts() }
    }
    Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val all = parts.map { it.id }.toSet()
        Quick("Edited", on == used && used.isNotEmpty(), used.isNotEmpty()) { on = used }
        Quick("All", on == all) { on = all }
        Quick("None", on.isEmpty()) { on = emptySet() }
    }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f, fill = false)) {
        LazyVerticalStaggeredGrid(
            StaggeredGridCells.Fixed(if (maxWidth >= 540.dp) 2 else 1), Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalItemSpacing = 8.dp,
        ) {
            items(GradeParts.STAGES.filter { it != GradeParts.RAW || vm.partsRaw }, key = { it }) { st ->
                val mine = parts.filter { it.stage == st }
                StageCard(st, mine, on, used, st in open, onOpen = { open = if (st in open) open - st else open + st },
                    onAll = { v -> val ids = mine.map { it.id }.toSet(); on = if (v) on + ids else on - ids },
                    onPart = { id -> on = if (id in on) on - id else on + id })
            }
        }
    }
    Box(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp).fillMaxWidth().height(50.dp).graphicsLayer { alpha = if (on.isEmpty()) 0.4f else 1f }
            .raised(RoundedCornerShape(17.dp), on = true, elevation = 6.dp).clickable(enabled = on.isNotEmpty()) { vm.copyGrade(on); vm.closeCopyParts() },
        contentAlignment = Alignment.Center,
    ) { Text(if (on.isEmpty()) "Nothing ticked" else "Copy ${on.size} part${if (on.size == 1) "" else "s"}", color = Kit.Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
}

@Composable
private fun Quick(label: String, on: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val fill by animateColorAsState(if (on) Kit.Accent else Color(0xFF2A2C35), tween(160), label = "quick")
    Text(
        label, color = if (on) Kit.Ink else if (enabled) Kit.Text else Kit.Faint, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(CircleShape).background(fill).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** One layer: its tick (all of it, some, none), how many are ticked, and inside it each of its parts. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StageCard(
    name: String, parts: List<GradeParts.Part>, on: Set<String>, used: Set<String>, open: Boolean, onOpen: () -> Unit, onAll: (Boolean) -> Unit, onPart: (String) -> Unit,
) {
    val n = parts.count { it.id in on }
    val edited = parts.any { it.id in used }
    val turn by animateFloatAsState(if (open) 180f else 0f, spring(0.8f, 500f), label = "turn")
    val shape = RoundedCornerShape(18.dp)
    // A clip without secondaries or LUTs: the layer is there, with nothing in it to take.
    val empty = parts.isEmpty()
    Column(Modifier.fillMaxWidth().graphicsLayer { alpha = if (empty) 0.45f else 1f }.clip(shape).background(Kit.GroupFill).border(1.dp, if (n > 0) Kit.Accent.copy(alpha = 0.35f) else Color(0x14FFFFFF), shape)) {
        Row(Modifier.fillMaxWidth().clickable(enabled = !empty, onClick = onOpen).padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(if (n > 0) Kit.AccentSoft else Color(0x12FFFFFF)), contentAlignment = Alignment.Center) {
                Icon(Layer.entries.first { it.title == name }.icon, null, tint = if (n > 0) Kit.Accent else Kit.Dim, modifier = Modifier.size(17.dp))
            }
            Column(Modifier.weight(1f).padding(start = 11.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, color = Kit.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    if (edited) Box(Modifier.padding(start = 7.dp).size(6.dp).clip(CircleShape).background(Kit.Accent))
                }
                Text(if (empty) "None on this clip" else if (n == 0) (if (edited) "Edited" else "As default") else if (n == parts.size) (if (n == 1) "Ticked" else "All $n") else "$n of ${parts.size}", color = Kit.Dim, fontSize = 11.sp, lineHeight = 13.sp)
            }
            if (!empty) Icon(Lucide.ChevronDown, if (open) "Fold" else "Unfold", tint = Kit.Faint, modifier = Modifier.size(20.dp).rotate(turn))
            if (empty) Spacer(Modifier.height(44.dp)) else Box(Modifier.size(44.dp).clip(CircleShape).clickable { onAll(n < parts.size) }, contentAlignment = Alignment.Center) { Tick(if (n == 0) 0f else if (n == parts.size) 1f else 0.5f) }
        }
        AnimatedVisibility(open && !empty, enter = expandVertically(spring(0.9f, 480f)) + fadeIn(), exit = shrinkVertically(spring(1f, 560f)) + fadeOut()) {
            FlowRow(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp, top = 2.dp), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                for (p in parts) PartChip(p.label, p.id in on, p.id in used) { onPart(p.id) }
            }
        }
    }
}

@Composable
private fun PartChip(label: String, on: Boolean, used: Boolean, onClick: () -> Unit) {
    val fill by animateColorAsState(if (on) Color(0xFF4A3116) else Color(0xFF26282F), tween(140), label = "chip")
    val rim by animateColorAsState(if (on) Kit.Accent else Color(0x1FFFFFFF), tween(140), label = "rim")
    Row(
        Modifier.clip(CircleShape).background(fill).border(1.dp, rim, CircleShape).clickable(onClick = onClick).padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (on) { Icon(Lucide.Check, null, tint = Kit.Accent, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(5.dp)) }
        Text(label, color = if (on) Kit.Text else if (used) Kit.Text.copy(alpha = 0.85f) else Kit.Dim, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
        // Edited on this clip, ticked or not.
        if (used) Box(Modifier.padding(start = 6.dp).size(5.dp).clip(CircleShape).background(Kit.Accent))
    }
}

/** 0: empty, between: a dash (some of it), 1: a check. */
@Composable
private fun Tick(v: Float) {
    val k by animateFloatAsState(if (v > 0f) 1f else 0f, spring(0.6f, 700f), label = "tick")
    Box(
        Modifier.size(22.dp).clip(RoundedCornerShape(7.dp)).background(Kit.Accent.copy(alpha = k.coerceIn(0f, 1f))).border(1.5.dp, if (v > 0f) Kit.Accent else Kit.Faint, RoundedCornerShape(7.dp)),
        contentAlignment = Alignment.Center,
    ) { if (v > 0f) Icon(if (v < 1f) Lucide.Minus else Lucide.Check, null, tint = Kit.Ink, modifier = Modifier.size(15.dp).graphicsLayer { scaleX = k; scaleY = k }) }
}
