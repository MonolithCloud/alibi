package io.github.monolithcloud.alibi.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import kotlin.math.abs
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.monolithcloud.alibi.editing.Format
import io.github.monolithcloud.alibi.editing.MarkdownStyle
import io.github.monolithcloud.alibi.editing.Outline
import io.github.monolithcloud.alibi.vault.NoteFile
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

/**
 * A note open, as the desktop's window is laid out with its panels folded
 * away: the band along the top with the notes' panel on its left, the open
 * notes (the desktop's tabs) in its middle and the outline on its right; the
 * panels slide in over the page as drawers.
 */
@Composable
internal fun EditorScreen(state: AlibiState) {
    val editor = state.editor
    val files = rememberDrawerState(DrawerValue.Closed)
    val outline = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    // A note picked in a panel shows with the panels folded away.
    LaunchedEffect(editor) { files.close(); outline.close() }
    BackHandler(enabled = files.isOpen || outline.isOpen || state.canGoBack) {
        when {
            files.isOpen -> scope.launch { files.close() }
            outline.isOpen -> scope.launch { outline.close() }
            else -> { editor?.commitTitle(); state.back() }
        }
    }
    fun openPanel(drawer: DrawerState) {
        focusManager.clearFocus()
        scope.launch { drawer.open() }
    }

    ModalNavigationDrawer(
        drawerState = files,
        // Opened from the band; a swipe only closes it, so it never fights selecting text.
        gesturesEnabled = files.isOpen,
        drawerContent = { Panel(files, edge = Alignment.CenterEnd) { VaultScreen(state) } },
    ) {
        // Material's drawer comes from the start: the outline's comes from the end of a right-to-left row.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            ModalNavigationDrawer(
                drawerState = outline,
                gesturesEnabled = outline.isOpen,
                drawerContent = {
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Panel(outline, edge = Alignment.CenterStart) {
                            OutlinePanel(editor) { scope.launch { outline.close() } }
                        }
                    }
                },
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Column(
                        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)
                            .edgeSwipes(onLeft = { openPanel(files) }, onRight = { openPanel(outline) }),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton("panel-left", "Notes") { openPanel(files) }
                            Box(Modifier.weight(1f)) { OpenNotes(state, editor) }
                            IconButton("panel-right", "Outline") { openPanel(outline) }
                        }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(lineColor()))
                        key(editor) {
                            if (editor != null) Page(state, editor)
                            else NoNote()
                        }
                    }
                }
            }
        }
    }
}

/**
 * A drag that starts at the screen's left or right edge and goes inwards
 * opens that side's panel. It only watches, so taps, scrolls and selections
 * elsewhere on the page go where they went; one from the edge it takes.
 */
private fun Modifier.edgeSwipes(onLeft: () -> Unit, onRight: () -> Unit) = pointerInput(Unit) {
    val edge = 24.dp.toPx()
    val enough = 32.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val side = when {
            down.position.x < edge -> -1
            down.position.x > size.width - edge -> 1
            else -> return@awaitEachGesture
        }
        while (true) {
            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) break
            val moved = change.position - down.position
            // Mostly up or down: a scroll, left to the page.
            if (abs(moved.y) > viewConfiguration.touchSlop && abs(moved.y) > abs(moved.x)) break
            if (-side * moved.x > enough) {
                change.consume()
                if (side < 0) onLeft() else onRight()
                // The rest of this drag is the panel's.
                do {
                    val rest = awaitPointerEvent(PointerEventPass.Initial)
                    rest.changes.forEach { it.consume() }
                } while (rest.changes.any { it.pressed })
                break
            }
            if (abs(moved.x) > viewConfiguration.touchSlop) change.consume()
        }
    }
}

/** With every tab closed: the page says how to get a note back. (A better start to come.) */
@Composable
private fun NoNote() {
    Box(Modifier.fillMaxSize().padding(32.dp).testTag("no-note"), contentAlignment = Alignment.Center) {
        Text(
            "No note open. Pick one from the notes on the left, or start a new one.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = LocalType.current.body,
        )
    }
}

/**
 * A panel's sheet: the page colour, square as the desktop's panels, with a
 * faint line on the side facing the page. Its contents are there only while
 * it shows, so a closed panel's rows aren't found under the page.
 */
@Composable
private fun Panel(drawer: DrawerState, edge: Alignment, content: @Composable () -> Unit) {
    ModalDrawerSheet(
        drawerShape = RectangleShape,
        drawerContainerColor = MaterialTheme.colorScheme.surface,
        drawerTonalElevation = 0.dp,
        windowInsets = WindowInsets(0),
    ) {
        Box(Modifier.fillMaxSize()) {
            if (drawer.isOpen || drawer.isAnimationRunning || drawer.targetValue == DrawerValue.Open) content()
            Box(Modifier.align(edge).width(1.dp).fillMaxHeight().background(lineColor()))
        }
    }
}

/**
 * The open notes, as the desktop's tabs (src/NoteTabs.qml): a strip along
 * the band, the note in front over the accent line, a + beside it for a
 * new one. Tap a tab to bring it to the front; the strip scrolls sideways
 * when they don't all fit, and keeps the front one in view. Tapped, the
 * front tab opens them all as a list: tap one to bring it to the front,
 * its cross to close it (a dot while its words aren't written yet), or hold
 * and drag it to another place; then a new note, and the last closed back
 * again (Ctrl+Shift+T).
 */
@Composable
private fun OpenNotes(state: AlibiState, editor: AlibiState.Editor?) {
    val colors = MaterialTheme.colorScheme
    val type = LocalType.current
    val density = LocalDensity.current
    var open by remember { mutableStateOf(false) }
    val strip = rememberLazyListState()
    val frontPath = editor?.note?.file?.path
    val frontIndex = state.tabs.indexOf(frontPath)
    // The front tab in view, however the strip was scrolled.
    LaunchedEffect(frontIndex, state.tabs.size) {
        if (frontIndex < 0) return@LaunchedEffect
        val seen = strip.layoutInfo.visibleItemsInfo.firstOrNull { it.index == frontIndex }
        val end = strip.layoutInfo.viewportEndOffset
        if (seen == null || seen.offset < 0 || seen.offset + seen.size > end) {
            if (seen != null && seen.offset > 0) strip.animateScrollBy((seen.offset + seen.size - end).toFloat())
            else strip.animateScrollToItem(frontIndex)
        }
    }
    Box(Modifier.fillMaxWidth().testTag("tabs")) {
        if (state.tabs.isEmpty()) {
            Text(
                "No note open", Modifier.align(Alignment.Center).clickable { open = true }.testTag("front-tab")
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                color = colors.onSurfaceVariant, fontSize = type.row,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).height(56.dp)) {
            LazyRow(Modifier.fillMaxSize(), state = strip, verticalAlignment = Alignment.CenterVertically) {
                items(state.tabs, key = { it }) { path ->
                    val front = path == frontPath
                    val name = if (front) editor!!.title.ifBlank { "Untitled" } else File(path).nameWithoutExtension
                    Box(
                        Modifier.fillMaxHeight()
                            .clickable { if (front) open = true else state.showTab(path) }
                            .semantics { contentDescription = if (front) "Open notes" else name }
                            .testTag(if (front) "front-tab" else "strip-tab"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                // As wide as the name, up to a point: a long one is cut short.
                                name, Modifier.widthIn(max = 140.dp),
                                color = if (front) colors.onSurface else colors.onSurfaceVariant,
                                fontSize = type.row, fontWeight = if (front) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            if (front && editor!!.modified) Box(Modifier.size(6.dp).clip(RoundedCornerShape(3.dp)).background(colors.onSurfaceVariant))
                        }
                        // As wide as the tab it sits under (the strip measures its tabs unbounded).
                        if (front) Box(Modifier.matchParentSize(), contentAlignment = Alignment.BottomCenter) {
                            Box(Modifier.fillMaxWidth().height(2.dp).background(colors.primary))
                        }
                    }
                }
            }
            // More tabs past either end: the strip fades out there under a chevron,
            // and a tap on it turns the strip by most of its width.
            val scope = rememberCoroutineScope()
            for (after in listOf(false, true)) {
                val more = if (after) strip.canScrollForward else strip.canScrollBackward
                if (!more) continue
                val fade = listOf(colors.surface, colors.surface, colors.surface.copy(alpha = 0f))
                Box(
                    Modifier.align(if (after) Alignment.CenterEnd else Alignment.CenterStart)
                        .width(36.dp).fillMaxHeight()
                        .background(Brush.horizontalGradient(if (after) fade.reversed() else fade))
                        // The strip turning is the answer to the tap: no ripple on the fade.
                        .clickable(remember { MutableInteractionSource() }, indication = null) {
                            val page = strip.layoutInfo.viewportSize.width * 0.8f
                            scope.launch { strip.animateScrollBy(if (after) page else -page) }
                        }
                        .semantics { contentDescription = if (after) "More tabs after" else "More tabs before" },
                    contentAlignment = if (after) Alignment.CenterEnd else Alignment.CenterStart,
                ) { Glyph(if (after) "forward" else "back", colors.onSurfaceVariant, size = 16.dp) }
            }
            }
            // A new note in a tab of its own, as the desktop's + after its tabs;
            // outside the strip, so it is never scrolled away.
            if (state.tabs.isNotEmpty()) Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(LocalChrome.current.rowRadius.dp))
                    .clickable { state.newNote() }
                    .semantics { contentDescription = "New note in a tab" },
                contentAlignment = Alignment.Center,
            ) { Glyph("plus", colors.onSurfaceVariant, size = 18.dp) }
        }
        FolioMenu(expanded = open, onDismiss = { open = false }) {
            Column(Modifier.widthIn(min = 260.dp, max = 320.dp)) {
                val rowHeight = 52.dp
                val rowPx = with(density) { rowHeight.toPx() }
                var dragged by remember { mutableStateOf<String?>(null) }
                var offset by remember { mutableStateOf(0f) }
                state.tabs.forEach { path ->
                    key(path) {
                        val front = path == editor?.note?.file?.path
                        val file = File(path)
                        val lifted = dragged == path
                        Row(
                            Modifier.fillMaxWidth().height(rowHeight)
                                .zIndex(if (lifted) 1f else 0f)
                                .graphicsLayer { translationY = if (lifted) offset else 0f }
                                .background(if (lifted) colors.primary.copy(alpha = 0.18f) else Color.Transparent)
                                .pointerInput(path) {
                                    // Held, the tab lifts; dragged past half a neighbour, it takes that place.
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = { dragged = path; offset = 0f },
                                        onDragEnd = { dragged = null; offset = 0f },
                                        onDragCancel = { dragged = null; offset = 0f },
                                    ) { change, amount ->
                                        change.consume()
                                        offset += amount.y
                                        val index = state.tabs.indexOf(path)
                                        if (offset > rowPx / 2 && index < state.tabs.lastIndex) {
                                            state.moveTab(index, index + 1); offset -= rowPx
                                        } else if (offset < -rowPx / 2 && index > 0) {
                                            state.moveTab(index, index - 1); offset += rowPx
                                        }
                                    }
                                }
                                .clickable { open = false; state.showTab(path) }
                                .testTag("tab"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // The note in front over the accent line, as on the desktop; the rest quieter.
                            Box(Modifier.width(3.dp).fillMaxHeight().padding(vertical = 10.dp)
                                .background(if (front) colors.primary else Color.Transparent))
                            Column(Modifier.weight(1f).padding(start = 13.dp)) {
                                Text(
                                    if (front) editor!!.title.ifBlank { "Untitled" } else file.nameWithoutExtension,
                                    color = if (front) colors.onSurface else colors.onSurfaceVariant,
                                    fontSize = type.row, fontWeight = if (front) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                val folder = file.parentFile?.let { state.vault.relativePath(it) }.orEmpty()
                                if (folder.isNotEmpty()) Text(folder, color = colors.onSurfaceVariant, fontSize = type.small, maxLines = 1)
                            }
                            val unsaved = front && editor!!.modified
                            Box(
                                Modifier.size(48.dp).clickable { state.closeTab(path) }
                                    .semantics { contentDescription = "Close ${file.nameWithoutExtension}" },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (unsaved) Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(colors.onSurfaceVariant))
                                else Glyph("close", colors.onSurfaceVariant, size = 16.dp)
                            }
                        }
                    }
                }
                if (state.tabs.isNotEmpty()) Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(lineColor()))
                DropdownMenuItem(
                    text = { Text("New note", fontSize = type.button, color = colors.onSurface) },
                    leadingIcon = { Glyph("note-new", colors.onSurfaceVariant, size = 18.dp) },
                    onClick = { open = false; state.newNote() },
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            "Reopen closed note", fontSize = type.button,
                            color = if (state.canReopen) colors.onSurface else colors.onSurface.copy(alpha = 0.35f),
                        )
                    },
                    leadingIcon = { Glyph("back", colors.onSurfaceVariant, size = 18.dp) },
                    enabled = state.canReopen,
                    onClick = { open = false; state.reopenClosed() },
                )
            }
        }
    }
}

/**
 * The note's headings, as the desktop's outline lists them: each a step in
 * under the ones before it, the one the caret is under in the accent's wash.
 */
@Composable
private fun OutlinePanel(editor: AlibiState.Editor?, onChosen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val chrome = LocalChrome.current
    val type = LocalType.current
    val words = editor?.text?.text.orEmpty()
    val headings = remember(words) { Outline.headings(words) }
    val caret = editor?.text?.selection?.start ?: 0
    val currentIndex = headings.indexOfLast { it.position <= caret }
    val depths = remember(headings) {
        val stack = ArrayDeque<Int>()
        headings.map { h ->
            while (stack.isNotEmpty() && stack.last() >= h.level) stack.removeLast()
            stack.size.also { stack.addLast(h.level) }
        }
    }
    Column(Modifier.fillMaxSize().testTag("outline")) {
        Band(title = { BandTitle("Outline", Modifier.weight(1f)) })
        if (headings.isEmpty()) {
            Text(
                "No headings yet. Lines that start with # show here.",
                Modifier.padding(24.dp), color = colors.onSurfaceVariant, fontSize = type.body,
            )
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp)) {
            itemsIndexed(headings) { i, heading ->
                val lit = i == currentIndex
                Box(Modifier.padding(horizontal = 12.dp)) {
                    Text(
                        heading.title,
                        Modifier.fillMaxWidth().height(48.dp)
                            .clip(RoundedCornerShape(chrome.rowRadius.dp))
                            .background(if (lit) colors.primary.copy(alpha = 0.18f) else Color.Transparent)
                            .clickable { editor?.placeCaret(heading.textStart); onChosen() }
                            .padding(start = (14 + depths[i] * 16).dp, end = 12.dp)
                            .wrapContentHeight(Alignment.CenterVertically),
                        color = if (lit) colors.primary else colors.onSurface,
                        fontSize = type.row,
                        fontWeight = if (heading.level <= 2) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** The page: the title at its head, as the desktop sets it, then the text; they scroll as one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Page(state: AlibiState, editor: AlibiState.Editor) {
    // Auto-save a moment after typing stops.
    LaunchedEffect(editor, editor.text.text) {
        delay(800)
        editor.save()
    }
    val bare = TextFieldDefaults.colors(
        focusedContainerColor = Color.Transparent,
        unfocusedContainerColor = Color.Transparent,
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
    )
    val colors = MaterialTheme.colorScheme
    val type = LocalType.current
    val style = remember(colors, type) {
        MarkdownStyle(colors.surface, colors.onSurface, colors.primary, colors.error, colors.tertiary, colors.surfaceVariant, type.headingLineHeight)
    }
    val caret = editor.text.selection.start
    val keys = state.linkKeys
    val transformation = remember(style, caret, keys) {
        VisualTransformation { page -> style.transform(page.text, caret, { state.vault.hasLinkTarget(it, keys) }) }
    }
    var focused by remember { mutableStateOf(false) }
    // Ticking a todo or following a link while reading leaves the keyboard down.
    val focusManager = LocalFocusManager.current
    LaunchedEffect(editor.dropKeyboard) { if (editor.dropKeyboard > 0) focusManager.clearFocus() }

    // The bar's link key asks for a note.
    var pickingNote by remember { mutableStateOf(false) }
    if (pickingNote) {
        // The keyboard stays down while choosing, and after: a tap on the page brings it back.
        val s = editor.text.selection
        NotePicker(state, start = editor.text.text.substring(s.min, s.max).trim(), onDismiss = { pickingNote = false }) { insert ->
            pickingNote = false
            editor.format { Format.wikiLink(it, insert) }
        }
    }

    // The tab's scroll, kept with it.
    val scroll = rememberScrollState(editor.scroll)
    LaunchedEffect(scroll) { snapshotFlow { scroll.value }.collect { editor.scroll = it } }
    var pageTop by remember { mutableIntStateOf(0) }
    var pageWidth by remember { mutableIntStateOf(0) }
    var viewport by remember { mutableIntStateOf(0) }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val pageStyle = type.page.copy(
        color = colors.onSurface,
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    )
    // The caret put somewhere without typing (an outline heading, a tab coming back): scrolled to,
    // measured as the page sets its text (inside the field's 16 dp on either side).
    LaunchedEffect(editor.reveal) {
        if (editor.reveal == 0) return@LaunchedEffect
        snapshotFlow { pageWidth }.first { it > 0 }
        val caretAt = editor.text.selection.start
        val shown = style.transform(editor.text.text, caretAt) { state.vault.hasLinkTarget(it, keys) }
        val inset = with(density) { 16.dp.roundToPx() }
        val laid = measurer.measure(shown.text, pageStyle, constraints = Constraints(maxWidth = (pageWidth - 2 * inset).coerceAtLeast(1)))
        val at = shown.offsetMapping.originalToTransformed(caretAt).coerceIn(0, shown.text.length)
        val top = pageTop + inset + laid.getLineTop(laid.getLineForOffset(at)).toInt()
        scroll.animateScrollTo((top - viewport / 4).coerceIn(0, scroll.maxValue))
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        editor.conflictOf?.let { original ->
            Notice(
                "A conflict copy of $original, from another device's edit at the same time.",
                listOfNotNull(editor.original()?.let { file -> "Open $original" to { state.open(file) } }),
            )
        }
        when (editor.problem) {
            is NoteFile.Disk.Changed -> Notice(
                "This note changed on another device. Reload discards your changes here (Alibi keeps a backup).",
                listOf("Keep mine" to editor::keepMine, "Reload" to editor::reload),
            )
            NoteFile.Disk.Removed -> Notice(
                "This note was removed on another device.",
                listOf("Close" to { state.closeTab(editor.note.file.path) }, "Save again" to editor::keepMine),
            )
            else -> {}
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).onSizeChanged { viewport = it.height }) {
            val room = maxHeight
            var titleHeight by remember { mutableIntStateOf(0) }
            Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                TextField(
                    editor.title, { editor.title = it.replace("\n", "") },
                    Modifier.fillMaxWidth().testTag("title")
                        .onSizeChanged { titleHeight = it.height }
                        .onFocusChanged { if (!it.isFocused) editor.commitTitle() },
                    textStyle = type.noteTitle.copy(color = colors.onSurface),
                    colors = bare,
                    placeholder = { Text("Untitled", style = type.noteTitle, color = colors.onSurfaceVariant) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, capitalization = KeyboardCapitalization.Sentences),
                    keyboardActions = KeyboardActions(onDone = { editor.commitTitle(); focusManager.clearFocus() }),
                )
                TextField(
                    editor.text, editor::edit,
                    // At least the rest of the screen, so a tap anywhere below the text writes there.
                    Modifier.fillMaxWidth().heightIn(min = room - with(density) { titleHeight.toDp() })
                        .testTag("page")
                        .onGloballyPositioned { pageTop = it.positionInParent().y.toInt(); pageWidth = it.size.width }
                        .onFocusChanged { focused = it.isFocused }
                        .pointerInput(editor) {
                            // Watches taps without taking them, so the field still places the caret.
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                val up = waitForUpOrCancellation(PointerEventPass.Initial) ?: return@awaitEachGesture
                                if (up.uptimeMillis - down.uptimeMillis < 400 &&
                                    (up.position - down.position).getDistance() < viewConfiguration.touchSlop
                                ) {
                                    editor.typingBeforeTap = focused
                                    editor.tappedAt = SystemClock.uptimeMillis()
                                }
                            }
                        },
                    textStyle = pageStyle,
                    colors = bare,
                    visualTransformation = transformation,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
            }
        }
        // The bar rides on the keyboard; while a [[link]] is typed the picker takes its place.
        if (focused && WindowInsets.isImeVisible && !LinkPicker(state, editor)) {
            KeyBar(editor, onLink = { focusManager.clearFocus(); pickingNote = true })
        }
    }
}
