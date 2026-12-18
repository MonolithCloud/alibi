import QtQuick
import QtQuick.Controls
import QtQuick.Controls.Material
import QtQuick.Layouts
import QtQuick.Window
import QtCore
import "EditorMutations.js" as EditorMutations
import "AlibiEditing.js" as AlibiEditing

ApplicationWindow {
    id: win
    width: 1280
    height: 820
    minimumWidth: 720
    minimumHeight: 520
    visible: true
    title: (backend.modified ? "* " : "") + backend.fileName + " - " + "Alibi"

    readonly property bool darkMode: backend.darkMode
    readonly property color pageColor: backend.themeBackground
    readonly property color textColor: backend.themeForeground
    // Alibi: quieter text takes the shade Folio, Omarchy's file manager,
    // uses for its own, and the chrome around the page draws from Folio's
    // Theme (the `theme` context object) with Folio's fonts and sizes.
    readonly property color mutedColor: theme.secondaryForeground
    readonly property color selectionFill: backend.themeSelection
    readonly property color selectionTextColor: backend.themeSelectionForeground
    // The theme's shade for panels, which the search bar, font picker and
    // tooltips sit on.
    readonly property color panelColor: backend.themePanelBackground
    // Alibi: the colour links are drawn in (the highlighter's accent).
    readonly property color linkColor: backend.themeAccent !== "" ? backend.themeAccent : theme.accent
    // The desktop's text size knob (GNOME's text-scaling-factor, which
    // `omarchy display text size` drives) anchored so its 12px default leaves
    // the app at the sizes it was designed around, times the user's own
    // text size set with Ctrl+= / Ctrl+- / Ctrl+wheel.
    readonly property real textScale: backend.textScale
    readonly property int editorFontPixelSize: scaledSize(20)
    readonly property int footerHeight: scaledSize(32)
    // Never wider than the Flickable's viewport, whatever the floor asks for:
    // a tiling compositor can resize the window below its minimum width.
    readonly property int editorWidth: Math.min(
        Math.round(writerFontMetrics.averageCharacterWidth * 65),
        Math.max(360, pageWidth - Math.round(writerFontMetrics.averageCharacterWidth * 20)),
        Math.max(0, pageWidth - 48))
    // Alibi: the vault, when there is one (the window also runs without, as
    // in the tests), and the sidebar that shows it on the left.
    readonly property var vaultRef: typeof vault !== "undefined" ? vault : null
    property bool sidebarOpen: true
    // Alibi: whether a ticked todo moves to the end of its list (and an
    // unticked one back up). Off unless chosen in Settings.
    property bool settleTodos: false
    // The chrome follows the desktop's text size, as Folio does; the page's
    // own zoom (Ctrl+= and Ctrl+-) leaves it be.
    function chromeSize(pixels) {
        return Math.max(1, Math.round(pixels * theme.textScale));
    }
    // How wide the two panels are, as the writer dragged their edges; a
    // double click on an edge puts it back.
    readonly property int sidebarDefault: chromeSize(320)
    readonly property int outlineDefault: chromeSize(250)
    property int sidebarChosen: 0
    property int outlineChosen: 0
    readonly property int sidebarSize: Math.max(chromeSize(200), Math.min(chromeSize(600), sidebarChosen || sidebarDefault))
    readonly property int outlineSize: Math.max(chromeSize(180), Math.min(chromeSize(500), outlineChosen || outlineDefault))
    readonly property int sidebarWidth: vaultRef && sidebarOpen ? sidebarSize : 0
    // The outline of the note in front, on the right.
    readonly property var outlineRef: typeof outline !== "undefined" ? outline : null
    property bool outlineOpen: true
    // It steps aside while the window is too narrow for it and a comfortable
    // page, and comes back when there is room.
    readonly property bool outlineFits: width - sidebarWidth - outlineSize >= scaledSize(560)
    readonly property bool outlineAvailable: outlineRef !== null && !noNoteOpen
    readonly property int outlineWidth: outlineAvailable && outlineOpen && outlineFits ? outlineSize : 0
    // Where it doesn't fit, it slides over the page instead when asked for
    // (its button, Ctrl+Shift+O), and goes again once a heading is picked,
    // on Escape, or on a click on the page.
    property bool outlineDrawerOpen: false
    readonly property bool outlineDrawer: outlineAvailable && !outlineFits && outlineDrawerOpen
    readonly property bool outlineShown: outlineWidth > 0 || outlineDrawer
    onOutlineFitsChanged: outlineDrawerOpen = false

    readonly property bool mirrored: Qt.application.layoutDirection === Qt.RightToLeft

    // A panel's edge, to drag: a line in the accent while the pointer is on
    // it, and a double click to go back to the panel's own width.
    component PanelEdge: MouseArea {
        id: edge
        signal moved(real delta)
        signal reset()
        property real lastX: 0
        // Where in the edge the panel's border is: the edge reaches over
        // whichever side has no scroll bar along it.
        property real border: width / 2
        anchors.top: parent.top
        anchors.bottom: parent.bottom
        width: 8
        z: 25
        hoverEnabled: true
        cursorShape: Qt.SplitHCursor
        preventStealing: true
        // In window coordinates, which stay put while the edge moves.
        onPressed: function(mouse) { lastX = mapToItem(null, mouse.x, 0).x; }
        onPositionChanged: function(mouse) {
            if (!pressed)
                return;
            var x = mapToItem(null, mouse.x, 0).x;
            edge.moved(x - lastX);
            lastX = x;
        }
        onReleased: win.rememberWidths()
        onDoubleClicked: {
            edge.reset();
            win.rememberWidths();
        }
        Rectangle {
            x: edge.border - 1
            anchors.top: parent.top
            anchors.bottom: parent.bottom
            width: 2
            color: theme.accent
            visible: edge.containsMouse || edge.pressed
        }
    }

    function toggleOutline() {
        outlineVisiting = false;
        if (outlineFits)
            outlineOpen = !outlineOpen;
        else
            outlineDrawerOpen = !outlineDrawerOpen;
    }

    function toggleSidebar() {
        sidebarVisiting = false;
        sidebarOpen = !sidebarOpen;
        if (!sidebarOpen)
            editor.forceActiveFocus();
    }
    property var outlineHeadings: []
    readonly property int pageWidth: width - sidebarWidth - outlineWidth
    // The open notes as tabs, again only with a vault.
    readonly property var tabsRef: typeof tabs !== "undefined" ? tabs : null
    readonly property bool tabbed: vaultRef !== null && tabsRef !== null
    // The band along the top, as tall as Folio's path bar.
    readonly property int bandHeight: chromeSize(48)
    readonly property int tabBarHeight: tabbed ? bandHeight : 0
    readonly property bool noNoteOpen: tabbed && tabsRef.count === 0
    // Where the caret goes and how far the page is scrolled when a note is
    // opened (a reload in place, or a tab coming back to the front), or -1
    // to start at the top as a newly opened note does.
    property int keepCursorOnOpen: -1
    property real keepScrollOnOpen: -1
    // What to do once the open note is settled, after the unsaved-changes
    // prompt when there was one (pendingAction "then").
    property var pendingThen: null
    property bool closeConfirmed: false
    property bool searchOpen: false
    property bool searchUpdating: false
    property bool searchReplacing: false
    property var searchMatches: []
    property int searchMatchIndex: -1
    property url pendingOpenUrl
    property string pendingAction: ""
    property bool replaceOpen: false
    property bool awaitingPendingSave: false
    property int lastWindowVisibility: Window.Windowed

    onVisibilityChanged: {
        if (visibility !== Window.Hidden && visibility !== Window.Minimized)
            lastWindowVisibility = visibility;
    }

    Material.theme: darkMode ? Material.Dark : Material.Light
    Material.accent: backend.themeAccent
    color: pageColor

    onClosing: function(close) {
        if (closeConfirmed || !backend.modified)
            return;

        close.accepted = false;
        pendingAction = "close";
        if (!unsavedChangesDialog.opened)
            unsavedChangesDialog.open();
    }

    function requestOpen(url) {
        if (!backend.modified) {
            backend.open(url);
            return;
        }
        pendingOpenUrl = url;
        pendingAction = "open";
        unsavedChangesDialog.open();
    }

    // Alibi: tabs. One editor shows the note in front, and switching tabs
    // loads another note into it, so each tab only keeps its caret and scroll.

    // Runs step once the note in front can be left: at once when it is saved
    // (or auto-save would save it now anyway), after the unsaved-changes
    // prompt otherwise.
    function afterLeavingNote(step) {
        if (tabsRef && tabsRef.current >= 0 && vaultRef.pathFor(backend.fileUrl) === tabsRef.currentPath)
            tabsRef.remember(tabsRef.current, editor.cursorPosition, editorFlick.contentY);
        // Alibi: a new note left as it was made goes, tab and all: nothing
        // was written for it, so there is nothing to keep.
        var leftDraft = tabsRef && backend.draft ? vaultRef.pathFor(backend.fileUrl) : "";
        var inner = step;
        step = function() {
            inner();
            if (leftDraft !== "" && !vaultRef.exists(leftDraft) && tabsRef.currentPath !== leftDraft)
                tabsRef.removedPath(leftDraft);
        };
        if (!backend.modified || backend.flushAutoSave()) {
            step();
            return;
        }
        pendingThen = step;
        pendingAction = "then";
        unsavedChangesDialog.open();
    }

    // Puts the note of the tab in front into the editor.
    function loadCurrentTab() {
        if (!tabsRef)
            return;
        var path = tabsRef.currentPath;
        if (path === "") {
            backend.closeDocument();
            return;
        }
        if (vaultRef.pathFor(backend.fileUrl) !== path) {
            keepCursorOnOpen = tabsRef.cursorAt(tabsRef.current);
            keepScrollOnOpen = tabsRef.scrollAt(tabsRef.current);
            // Alibi: a new note not written yet opens as a draft.
            if (path === win.draftPath && !vaultRef.exists(path))
                backend.startDraft(vaultRef.urlFor(path));
            else
                backend.open(vaultRef.urlFor(path));
            if (vaultRef.pathFor(backend.fileUrl) !== path) {
                // It couldn't be read; say so on an empty page rather than
                // leave the previous note under this tab's name.
                var problem = backend.status;
                backend.closeDocument();
                backend.setProblemStatus(problem);
            }
        }
        editor.forceActiveFocus();
    }

    function showTab(index) {
        if (!tabsRef || index < 0 || index >= tabsRef.count || index === tabsRef.current)
            return;
        afterLeavingNote(function() {
            tabsRef.current = index;
            loadCurrentTab();
        });
    }

    function cycleTab(step) {
        if (tabsRef && tabsRef.count > 1)
            showTab((tabsRef.current + step + tabsRef.count) % tabsRef.count);
    }

    function closeTab(index) {
        if (!tabsRef || index < 0 || index >= tabsRef.count)
            return;
        if (index !== tabsRef.current) {
            tabsRef.remove(index);
            return;
        }
        afterLeavingNote(function() {
            tabsRef.remove(index);
            loadCurrentTab();
        });
    }

    function reopenClosedTab() {
        var path = tabsRef ? tabsRef.takeClosed() : "";
        if (path !== "")
            openNote(path, true);
    }

    // A note from the sidebar (or a picker): its own tab when it has one,
    // otherwise in place of the note in front, or in a tab of its own.
    function openNote(path, newTab) {
        if (!tabbed) {
            if (path === win.draftPath && !vaultRef.exists(path) && !backend.modified)
                backend.startDraft(vaultRef.urlFor(path));
            else
                win.requestOpen(vaultRef.urlFor(path));
            editor.forceActiveFocus();
            return;
        }
        var existing = tabsRef.indexOf(path);
        if (existing >= 0) {
            if (existing !== tabsRef.current)
                showTab(existing);
            else
                editor.forceActiveFocus();
            return;
        }
        afterLeavingNote(function() {
            if (newTab || tabsRef.current < 0)
                tabsRef.current = tabsRef.add(path, tabsRef.current);
            else
                tabsRef.replace(tabsRef.current, path);
            loadCurrentTab();
        });
    }

    // Before the sidebar renames or removes something: the open note's words
    // go to its file first, so nothing is written to a path that moved.
    function settleOpenNote() {
        if (!backend.modified || backend.flushAutoSave())
            return true;
        backend.setStatus(qsTr("Save the open note first (Ctrl+S)."));
        return false;
    }

    function within(path, folderOrFile) {
        return path === folderOrFile || path.indexOf(folderOrFile + "/") === 0;
    }

    // Alibi: rewrites each line the caret or selection touches, as one undo
    // step. A lone line keeps the caret where it was in the text; several
    // stay selected. Blank lines in a selection are left alone.
    function rewriteLines(rewrite) {
        rewriteBlock(function(lines) {
            var single = lines.length === 1;
            return lines.map(function(line) {
                return !single && line.trim() === "" ? line : rewrite(line);
            });
        });
    }

    // The same with all the lines at once (transform takes the lines and
    // gives them back changed), for changes that look at all of them.
    function rewriteBlock(transform) {
        var text = backend.documentText();
        var start = editor.selectionStart > 0 ? text.lastIndexOf("\n", editor.selectionStart - 1) + 1 : 0;
        var end = text.indexOf("\n", Math.max(start, editor.selectionEnd - 1));
        if (end < 0)
            end = text.length;
        var lines = text.slice(start, end).split("\n");
        var single = lines.length === 1;
        var replacement = transform(lines).join("\n");
        if (replacement === text.slice(start, end))
            return;
        var caret = editor.cursorPosition;
        editor.forceActiveFocus();
        editor.replaceText(start, end, replacement);
        if (single)
            editor.cursorPosition = Math.max(start, Math.min(start + replacement.length,
                                                             caret + replacement.length - lines[0].length));
        else
            editor.select(start, start + replacement.length);
    }

    // Ctrl+Enter: ticks or unticks the todos on the selected lines (or the
    // caret's), gives other lines a box, and then settles the lists.
    function toggleTodo() {
        var text = backend.documentText();
        var lines = text.split("\n");
        var firstLine = lineIndexAt(text, editor.selectionStart);
        var lastLine = lineIndexAt(text, Math.max(editor.selectionStart, editor.selectionEnd - 1));
        var single = firstLine === lastLine;
        var changed = lines.slice();
        for (var i = firstLine; i <= lastLine; ++i) {
            if (!single && lines[i].trim() === "")
                continue;
            changed[i] = AlibiEditing.toggleTodo(lines[i]);
        }
        editor.forceActiveFocus();
        settleTodoLines(lines, changed, single ? -1 : firstLine, single ? -1 : lastLine);
    }

    // Alibi: which line of text a position is on, counted from 0.
    function lineIndexAt(text, position) {
        var count = 0;
        for (var at = text.indexOf("\n"); at >= 0 && at < position; at = text.indexOf("\n", at + 1))
            ++count;
        return count;
    }

    function lineStartIn(lines, index) {
        var position = 0;
        for (var i = 0; i < index; ++i)
            position += lines[i].length + 1;
        return position;
    }

    // Alibi: writes newLines over the note's lines, changing only the stretch
    // that differs, as one step to undo.
    function replaceLines(oldLines, newLines) {
        var first = 0;
        while (first < oldLines.length && first < newLines.length && oldLines[first] === newLines[first])
            ++first;
        if (first === oldLines.length && first === newLines.length)
            return false;
        var same = 0;
        while (same < oldLines.length - first && same < newLines.length - first
               && oldLines[oldLines.length - 1 - same] === newLines[newLines.length - 1 - same])
            ++same;
        var start = lineStartIn(oldLines, first);
        var oldStretch = oldLines.slice(first, oldLines.length - same).join("\n");
        editor.replaceText(start, start + oldStretch.length,
                           newLines.slice(first, newLines.length - same).join("\n"));
        return true;
    }

    // Alibi: after lines are rewritten (changed, from lines), a todo that was
    // ticked goes to the bottom of its list and one unticked up to the end of
    // the open ones, as one step to undo. The caret stays on its line, so the
    // next todo comes to it, ready to tick in turn; rewritten lines that
    // didn't move stay selected (selectFirst to selectLast, -1 for none).
    function settleTodoLines(lines, changed, selectFirst, selectLast) {
        var text = lines.join("\n");
        var caretLine = lineIndexAt(text, editor.cursorPosition);
        var column = editor.cursorPosition - lineStartIn(lines, caretLine);
        var settle = [];
        for (var i = 0; win.settleTodos && i < lines.length; ++i) {
            var before = AlibiEditing.todoState(lines[i]);
            if (changed[i] !== lines[i] && before !== "" && AlibiEditing.todoState(changed[i]) !== before)
                settle.push(i);
        }
        var settled = AlibiEditing.settleTodos(changed, settle);
        var moved = settle.some(function(line) { return settled.newIndex[line] !== line; });
        if (!replaceLines(lines, settled.lines))
            return;
        var after = settled.lines;
        if (selectFirst >= 0 && !moved) {
            var start = lineStartIn(after, selectFirst);
            editor.select(start, lineStartIn(after, selectLast) + after[selectLast].length);
            return;
        }
        var shift = moved ? 0 : after[caretLine].length - lines[caretLine].length;
        editor.cursorPosition = lineStartIn(after, caretLine)
            + Math.max(0, Math.min(after[caretLine].length, column + shift));
    }

    function setHeading(level) {
        rewriteLines(function(line) { return AlibiEditing.setHeading(line, level); });
    }

    // Alibi: where the keyboard is: "notes", "outline" or "page".
    function keyboardArea() {
        var sidebar = sidebarLoader.item;
        for (var item = win.activeFocusItem; item; item = item.parent) {
            if (sidebar && item === sidebar)
                return "notes";
            if (item === outlineDock)
                return "outline";
        }
        return "page";
    }

    // Panels opened only for a visit from the keyboard, closed again when
    // the page has it back.
    property bool sidebarVisiting: false
    property bool outlineVisiting: false

    function stepArea(direction) {
        var area = keyboardArea();
        if (area === (direction < 0 ? "outline" : "notes")) {
            backToPage();
        } else if (area === "page" && direction < 0 && vaultRef) {
            if (!sidebarOpen) {
                sidebarVisiting = true;
                sidebarOpen = true;
            }
            (sidebarLoader.item as VaultSidebar).focusTree();
        } else if (area === "page" && direction > 0 && outlineAvailable) {
            if (outlineFits && !outlineOpen) {
                outlineVisiting = true;
                outlineOpen = true;
            } else if (!outlineFits) {
                outlineDrawerOpen = true;
            }
            outlineDock.focusList();
        }
    }

    // The keyboard back on the page, and the caret in view, however the
    // page was scrolled with the mouse in the meantime. Once the panels have
    // settled, as one closing for the visit moves the text.
    function backToPage() {
        editor.forceActiveFocus();
        Qt.callLater(editorFlick.ensureCursorVisible);
    }

    function endVisits() {
        if (sidebarVisiting)
            sidebarOpen = false;
        if (outlineVisiting)
            outlineOpen = false;
        if (outlineDrawer)
            outlineDrawerOpen = false;
        sidebarVisiting = false;
        outlineVisiting = false;
    }

    // Alibi: the page's menu, "Turn line into": the lines become a list,
    // todos, a quote or plain paragraphs (AlibiEditing.turnLines).
    function turnLines(kind) {
        rewriteBlock(function(lines) { return AlibiEditing.turnLines(lines, kind); });
    }

    // Alibi: the selected lines (or the caret's) go into a fenced code
    // block, or out of the one they are in. The caret stays on its text.
    function toggleCodeBlock() {
        var text = backend.documentText();
        var lines = text.split("\n");
        var first = lineIndexAt(text, editor.selectionStart);
        var last = lineIndexAt(text, Math.max(editor.selectionStart, editor.selectionEnd - 1));
        var caretLine = lineIndexAt(text, editor.cursorPosition);
        var column = editor.cursorPosition - lineStartIn(lines, caretLine);
        var selected = editor.selectionStart !== editor.selectionEnd;
        var result = AlibiEditing.toggleCodeBlock(lines, first, last);
        editor.forceActiveFocus();
        if (!replaceLines(lines, result.lines))
            return;
        var after = result.lines;
        if (selected) {
            editor.select(lineStartIn(after, result.first),
                          lineStartIn(after, result.last) + after[result.last].length);
            return;
        }
        var line = caretLine + (after.length > lines.length ? 1 : -1);
        line = Math.max(result.first, Math.min(result.last, line));
        editor.cursorPosition = lineStartIn(after, line) + Math.min(column, after[line].length);
    }

    // Alibi: the `code` span at the caret, in document positions as
    // Backend::emphasisSpanAt gives the others; {} for none.
    function codeSpanAtCaret() {
        var position = editor.cursorPosition;
        if (backend.insideFence(position))
            return {};
        var text = backend.documentText();
        var lineStart = text.lastIndexOf("\n", position - 1) + 1;
        var lineEnd = text.indexOf("\n", position);
        var span = AlibiEditing.codeSpanAt(text.slice(lineStart, lineEnd < 0 ? text.length : lineEnd),
                                           position - lineStart);
        if (!span)
            return {};
        return { start: lineStart + span.start, end: lineStart + span.end,
                 contentStart: lineStart + span.contentStart, contentEnd: lineStart + span.contentEnd,
                 textEnd: lineStart + span.textEnd };
    }

    // Alibi: "Link to a note…" in the page's menu: [[ ]] around the
    // selection (or empty) with the caret before the closing brackets, so
    // the picker opens on what was selected.
    function insertWikiLink() {
        editor.forceActiveFocus();
        var selected = editor.rawText().slice(editor.selectionStart, editor.selectionEnd);
        EditorMutations.replaceRange(editor, editor.selectionStart, editor.selectionEnd,
                                     "[[" + selected + "]]", 2 + selected.length, 2 + selected.length);
    }

    // Alibi: opens the page's menu at a point in the window, or under the
    // caret (from the keyboard).
    function openPageMenu(scenePoint) {
        if (win.noNoteOpen)
            return;
        if (!scenePoint) {
            var rect = editor.cursorRectangle;
            scenePoint = editor.mapToItem(null, rect.x, rect.y + rect.height);
        }
        pageMenu.openAt(null, scenePoint);
    }

    // Alt+Up/Down: the caret's line, or every line the selection touches,
    // trades places with its neighbour; the caret or selection goes along.
    function moveLines(direction) {
        var caret = editor.cursorPosition;
        var anchor = caret === editor.selectionStart ? editor.selectionEnd : editor.selectionStart;
        var move = AlibiEditing.moveLines(backend.documentText(), anchor, caret, direction);
        if (!move)
            return;
        editor.replaceText(move.start, move.end, move.text);
        // The caret stays at the same end, so Shift+arrows carry on as before.
        editor.cursorPosition = move.anchor;
        if (move.caret !== move.anchor)
            editor.moveCursorSelection(move.caret, TextEdit.SelectCharacters);
    }

    // Puts the caret at a heading's title and the heading near the top.
    function goToHeading(position, textStart) {
        editor.cursorPosition = Math.min(textStart, editor.length);
        var top = editor.y + editor.positionToRectangle(position).y - win.editorFontPixelSize;
        editorFlick.scrollTo(editorFlick.clampContentY(top));
        editor.forceActiveFocus();
    }

    function noteRenamed(oldPath, newPath) {
        if (tabsRef)
            tabsRef.renamed(oldPath, newPath);
        var open = vaultRef.pathFor(backend.fileUrl);
        if (open !== "" && within(open, oldPath)) {
            // The same words under the new name, where the writer left them.
            keepCursorOnOpen = editor.cursorPosition;
            keepScrollOnOpen = editorFlick.contentY;
            backend.open(vaultRef.urlFor(newPath + open.slice(oldPath.length)));
        }
    }

    // Alibi: the path of the newest note made, which opens as a draft until
    // something in it, or its title, changes and its file is written.
    property string draftPath: ""

    function openDraft(path) {
        draftPath = path;
        openNote(path, true);
        // Its name is the first thing to write, as in Obsidian.
        if (backend.draft && vaultRef.pathFor(backend.fileUrl) === path)
            noteTitle.startNaming();
    }

    // Alibi: what is wrong with the name typed in the title line, shown under
    // it until the name is fixed or put back; and the note that already has
    // that name, which the message offers to open.
    property string titleProblem: ""
    property string titleConflict: ""

    function clearTitleProblem() {
        titleProblem = "";
        titleConflict = "";
    }

    // Alibi: the title line renames the note in front: a draft takes its new
    // name and is written then, a note already written is renamed on disk.
    // A name that can't be had leaves the note as it was and says why under
    // the title, keeping what was typed so it can be put right.
    function renameOpenNote(newName) {
        var path = vaultRef.pathFor(backend.fileUrl);
        var name = newName.trim();
        clearTitleProblem();
        if (path === "" || name === noteTitle.current)
            return true;
        var target = vaultRef.renameTarget(path, name);
        if (target === "") {
            titleProblem = name === "" ? qsTr("A note needs a name.")
                                       : qsTr("A name can't start with a dot or contain a slash.");
            return false;
        }
        var targetName = target.split("/").pop();
        // A name that differs only in case is the same file on some
        // filesystems, and the phone may be one of them.
        if (vaultRef.exists(target) && targetName.toLowerCase() !== path.split("/").pop().toLowerCase()) {
            // Named as the title shows notes: without .md.
            titleProblem = qsTr("%1 already exists.").arg(targetName.replace(/\.md$/i, ""));
            titleConflict = target;
            return false;
        }
        if (!backend.draft) {
            if (!settleOpenNote())
                return false;
            var renamed = vaultRef.rename(path, name);
            if (renamed === "") {
                titleProblem = qsTr("Could not rename the note.");
                return false;
            }
            noteRenamed(path, renamed);
            return true;
        }
        draftPath = target;
        if (tabsRef)
            tabsRef.renamed(path, target);
        backend.startDraft(vaultRef.urlFor(target));
        backend.save();
        return !backend.draft;
    }

    // Alibi: Back and Forward between the places links were followed from
    // and to, as in a browser: following a link remembers where it was
    // followed from, Back (Alt+Left, the mouse's back button) returns there,
    // note, caret and scroll, and Forward goes again.
    property var backPlaces: []
    property var forwardPlaces: []
    property var pendingPlace: null

    function currentPlace() {
        var path = vaultRef ? vaultRef.pathFor(backend.fileUrl) : "";
        return path === "" ? null : { path: path, caret: editor.cursorPosition, scroll: editorFlick.contentY };
    }

    function rememberPlace() {
        var place = currentPlace();
        if (!place)
            return;
        backPlaces = backPlaces.concat([place]).slice(-100);
        forwardPlaces = [];
    }

    function goBack() { stepPlaces(-1); }
    function goForward() { stepPlaces(1); }

    function stepPlaces(direction) {
        var from = direction < 0 ? backPlaces.slice() : forwardPlaces.slice();
        var to = direction < 0 ? forwardPlaces.slice() : backPlaces.slice();
        // A note deleted since is passed over.
        while (from.length > 0 && !vaultRef.exists(from[from.length - 1].path))
            from.pop();
        if (from.length === 0) {
            if (direction < 0) backPlaces = from; else forwardPlaces = from;
            return;
        }
        var place = from.pop();
        var here = currentPlace();
        if (here)
            to.push(here);
        backPlaces = direction < 0 ? from : to;
        forwardPlaces = direction < 0 ? to : from;
        pendingPlace = place;
        pendingHeading = "";
        openNote(place.path, true);
        applyPendingPlace();
    }

    function applyPendingPlace() {
        var place = pendingPlace;
        if (!place || vaultRef.pathFor(backend.fileUrl) !== place.path)
            return;
        pendingPlace = null;
        editor.cursorPosition = Math.min(place.caret, editor.length);
        editorFlick.scrollTo(editorFlick.clampContentY(place.scroll));
        editor.forceActiveFocus();
    }

    // Alibi: a heading to go to once the note a [[Note#Heading]] link opens
    // has loaded.
    property string pendingHeading: ""

    function goToHeadingNamed(name) {
        if (!outlineRef || name === "")
            return false;
        var wanted = name.trim().toLowerCase();
        var found = outlineRef.headings(backend.documentText()).find(function(heading) {
            // A Markdown link may name it as a slug: #my-heading.
            var title = heading.title.toLowerCase();
            return title === wanted || title.replace(/\s+/g, "-") === wanted;
        });
        if (found)
            goToHeading(found.position, found.textStart);
        return !!found;
    }

    function applyPendingHeading() {
        var heading = pendingHeading;
        pendingHeading = "";
        goToHeadingNamed(heading);
        applyPendingPlace();
    }

    // Alibi: Ctrl+click on a [[wiki link]] opens the note it names in a tab
    // of its own, at its heading when it names one. A note that isn't there
    // yet is made, as Obsidian does, so linking ahead is a way to write.
    function followWikiLink(target) {
        if (!vaultRef || vaultRef.path === "" || vaultRef.problem !== "") {
            backend.setStatus(qsTr("Links between notes need a vault."));
            return;
        }
        var hash = target.indexOf("#");
        var name = (hash < 0 ? target : target.slice(0, hash)).trim();
        var heading = hash < 0 ? "" : target.slice(hash + 1).replace(/^#+/, "").trim();
        var from = vaultRef.pathFor(backend.fileUrl);
        pendingHeading = "";
        if (name === "" || (from !== "" && vaultRef.resolveLink(name, from) === from)) {
            if (heading !== "")
                rememberPlace();
            if (heading !== "" && !goToHeadingNamed(heading))
                backend.setStatus(qsTr("There's no heading %1 here.").arg(heading));
            return;
        }
        var path = vaultRef.resolveLink(name, from);
        rememberPlace();
        if (path === "") {
            path = vaultRef.createLinkedNote(name);
            if (path === "")
                return;
            backend.setStatus(qsTr("Made the note %1.").arg(name));
        }
        pendingHeading = heading;
        openNote(path, true);
        // A tab that was open already shows without loading again.
        if (vaultRef.pathFor(backend.fileUrl) === path)
            applyPendingHeading();
    }

    // Alibi: Ctrl+click on a link or a bare address. A web address opens in
    // the browser; a link to a file beside the note, or in the vault, opens
    // it here when it is a note.
    function followLink(url) {
        if (/^www\./i.test(url))
            url = "https://" + url;
        if (/^[a-z][a-z0-9+.-]*:/i.test(url) && !/^file:/i.test(url)) {
            Qt.openUrlExternally(url);
            return;
        }
        if (!vaultRef) {
            Qt.openUrlExternally(url);
            return;
        }
        var from = vaultRef.pathFor(backend.fileUrl);
        var isFile = /^file:/i.test(url);
        var written = isFile ? "" : decodeURIComponent(url);
        var local = isFile ? vaultRef.pathFor(url) : written.split("#")[0];
        // A link to a heading of this note.
        if (!isFile && local === "") {
            followWikiLink(written);
            return;
        }
        if (!isFile && !local.startsWith("/") && from !== "")
            local = from.slice(0, from.lastIndexOf("/") + 1) + local;
        if (vaultRef.exists(local) && vaultRef.isTextFile(local)) {
            var hash = written.indexOf("#");
            pendingHeading = hash < 0 ? "" : written.slice(hash + 1);
            rememberPlace();
            openNote(local, true);
            if (vaultRef.pathFor(backend.fileUrl) === local)
                applyPendingHeading();
        } else if (written !== "" && vaultRef.path !== ""
                   && vaultRef.resolveLink(written.split("#")[0], from) !== "") {
            followWikiLink(written);
        } else if (vaultRef.exists(local)) {
            Qt.openUrlExternally(vaultRef.urlFor(local));
        } else {
            backend.setStatus(qsTr("%1 isn't there.").arg(url));
        }
    }

    // Alibi: goes to the note whose name was typed for another, putting the
    // one in front back as it was.
    function openConflictingNote() {
        var target = titleConflict;
        noteTitle.text = noteTitle.current;
        clearTitleProblem();
        if (target !== "")
            openNote(target, false);
    }

    // Alibi: copies a file open in a tab, from outside the vault, into the
    // vault's top folder; its tab carries on with the copy. The original
    // stays where it was, untouched from here on.
    function copyIntoVault(path) {
        if (!vaultRef || path === "" || vaultRef.contains(path))
            return;
        // The note in front takes its unsaved words along.
        var inFront = vaultRef.pathFor(backend.fileUrl) === path;
        if (inFront && !settleOpenNote())
            return;
        var copy = vaultRef.importFile(path, "");
        if (copy === "")
            return;
        if (inFront)
            noteRenamed(path, copy);
        else if (tabsRef)
            tabsRef.renamed(path, copy);
        vaultRef.reveal(copy);
        backend.setStatus(qsTr("Copied into the vault as %1.").arg(copy.split("/").pop()));
    }

    // Alibi: dropped files open in tabs of their own, the last in front;
    // what isn't a text file (a picture, a folder) is left out, and the
    // footer says so.
    function openDroppedFiles(urls) {
        // Without a vault, Omawrite's single page: the first file only.
        if (!vaultRef) {
            if (urls.length > 0)
                requestOpen(urls[0]);
            return;
        }
        var skipped = [];
        for (var i = 0; i < urls.length; ++i) {
            var path = vaultRef.pathFor(urls[i]);
            if (path === "" || !vaultRef.isTextFile(path)) {
                skipped.push(path === "" ? String(urls[i]) : path.split("/").pop());
                continue;
            }
            openNote(path, true);
        }
        if (skipped.length > 0)
            backend.setProblemStatus(skipped.length === 1
                ? qsTr("%1 wasn't opened: Alibi opens text files.").arg(skipped[0])
                : qsTr("%1 weren't opened: Alibi opens text files.").arg(skipped.join(", ")));
    }

    function noteTrashed(path) {
        var open = vaultRef.pathFor(backend.fileUrl);
        if (tabsRef)
            tabsRef.removedPath(path);
        if (open !== "" && within(open, path)) {
            if (tabsRef)
                loadCurrentTab();
            else
                backend.closeDocument();
        }
    }

    function newNote() {
        if (vaultRef && vaultRef.problem === "" && sidebarLoader.item) {
            win.sidebarOpen = true;
            (sidebarLoader.item as VaultSidebar).newNote();
        } else {
            backend.newWindow();
        }
    }

    function completePendingAction() {
        var action = pendingAction;
        pendingAction = "";
        if (action === "close") {
            closeConfirmed = true;
            close();
        } else if (action === "open") {
            backend.open(pendingOpenUrl);
        } else if (action === "then") {
            var step = pendingThen;
            pendingThen = null;
            if (step)
                step();
        }
    }

    FontMetrics {
        id: writerFontMetrics
        font.family: backend.editorFont
        font.pixelSize: win.editorFontPixelSize
    }

    // Alibi: whether a scroll comes from fingers on a touchpad, which move
    // the page by their pixels, rather than a wheel notch, which moves it a
    // few lines. Fingers scroll in phases; a notch has none, even where the
    // compositor gives it a pixel distance as well.
    function fingerScroll(wheel) {
        return wheel.pixelDelta.y !== 0 && wheel.phase !== Qt.NoScrollPhase;
    }

    // Every hardcoded size in the interface is expressed at text scale 1.
    function scaledSize(pixels) {
        return Math.max(1, Math.round(pixels * win.textScale));
    }

    function toggleFullScreen() {
        win.visibility = win.visibility === Window.FullScreen
            ? Window.Windowed
            : Window.FullScreen;
    }

    // Only the search field and the next and previous controls select a
    // match. When the document changes underneath, the matches follow along
    // without taking the writer's caret.
    function updateSearch(selectMatch) {
        searchDelay.stop();
        var previous = searchMatchIndex >= 0 ? searchMatches[searchMatchIndex] : 0;
        searchMatches = backend.searchMatches(searchField.text);
        searchMatchIndex = selectMatch ? (searchMatches.length > 0 ? 0 : -1)
                                       : matchAtOrAfter(previous);
        showSearchMatch(selectMatch);
    }

    function matchAtOrAfter(position) {
        for (var i = 0; i < searchMatches.length; ++i) {
            if (searchMatches[i] >= position)
                return i;
        }
        return searchMatches.length > 0 ? 0 : -1;
    }

    function showSearchMatch(selectMatch) {
        var start = searchMatchIndex >= 0 ? searchMatches[searchMatchIndex] : -1;
        searchUpdating = true;
        backend.setSearchHighlight(searchField.text, start);
        if (selectMatch && start >= 0) {
            editor.select(start, start + searchField.text.length);
            editorFlick.ensureCursorVisible();
        }
        searchUpdating = false;
    }

    // Typing in the search field waits for a pause before searching, so
    // anything that acts on the matches catches up with the field first.
    function flushSearch() {
        if (searchDelay.running)
            updateSearch(true);
    }

    function moveSearch(direction) {
        // A pending search lands on its first match, which is where the
        // writer meant to go, rather than one past it.
        if (searchDelay.running) {
            updateSearch(true);
            return;
        }
        if (searchMatches.length === 0)
            return;
        searchMatchIndex = (searchMatchIndex + direction + searchMatches.length)
                           % searchMatches.length;
        showSearchMatch(true);
    }

    // The matches stop following the field and the text while the bar is
    // closed, and a search still waiting for a pause is dropped on closing,
    // so opening the bar searches again for what the field holds.
    function openSearch(withReplace) {
        searchOpen = true;
        if (withReplace)
            replaceOpen = true;
        searchField.forceActiveFocus();
        searchField.selectAll();
        // A search still waiting in an open bar lands on its first match.
        updateSearch(searchDelay.running);
    }

    function closeSearch() {
        searchDelay.stop();
        // Hand focus to the editor before hiding the bar. Hiding the field
        // that holds focus leaves the input method with nothing focused for
        // a moment, and fcitx5 can then miss the next Ctrl+F.
        Qt.inputMethod.reset();
        editor.forceActiveFocus();
        searchOpen = false;
        searchUpdating = true;
        backend.setSearchHighlight("", -1);
        editor.deselect();
        searchUpdating = false;
        replaceOpen = false;
    }

    // Restyling a large document for each letter typed makes typing a word
    // stall, so the search waits until the typing pauses.
    Timer {
        id: searchDelay
        interval: 150
        onTriggered: win.updateSearch(true)
    }

    Shortcut {
        sequence: "Ctrl+S"
        onActivated: backend.save()
    }

    Shortcut {
        sequence: "Ctrl+H"
        onActivated: win.openSearch(true)
    }

    Shortcut {
        sequence: "Ctrl+B"
        context: Qt.WindowShortcut
        onActivated: editor.wrapSelection("**")
    }

    Shortcut {
        sequence: "Ctrl+I"
        context: Qt.WindowShortcut
        onActivated: editor.wrapSelection("*")
    }

    Shortcut {
        sequence: "Ctrl+Shift+X"
        context: Qt.WindowShortcut
        onActivated: editor.wrapSelection("~~")
    }

    Shortcut {
        sequence: "Ctrl+K"
        context: Qt.WindowShortcut
        onActivated: editor.insertLink()
    }

    Shortcut {
        sequences: ["Ctrl+?", "Ctrl+/", "F1"]
        onActivated: shortcutsDialog.open()
    }

    Shortcut {
        // Ctrl++ is a different shortcut to Qt, not a shifted Ctrl+=, and it is
        // the only one a layout that puts + on its own key can reach.
        sequences: ["Ctrl+=", "Ctrl++"]
        onActivated: backend.increaseTextSize()
    }

    Shortcut {
        sequence: "Ctrl+-"
        onActivated: backend.decreaseTextSize()
    }

    Shortcut {
        sequence: "Ctrl+0"
        onActivated: backend.resetTextSize()
    }

    Shortcut {
        sequence: "Ctrl+O"
        onActivated: backend.openDialog()
    }

    Shortcut {
        sequence: "Ctrl+N"
        onActivated: win.newNote()
    }

    Shortcut {
        sequence: "Ctrl+\\"
        enabled: win.vaultRef !== null
        onActivated: win.toggleSidebar()
    }

    Shortcut {
        sequences: ["Ctrl+Return", "Ctrl+Enter"]
        context: Qt.WindowShortcut
        enabled: editor.activeFocus
        onActivated: win.toggleTodo()
    }

    // Ctrl+Alt+1 to 6 make a heading of that level, 0 a plain paragraph.
    Shortcut { sequence: "Ctrl+Alt+0"; enabled: editor.activeFocus; onActivated: win.setHeading(0) }
    Shortcut { sequence: "Ctrl+Alt+1"; enabled: editor.activeFocus; onActivated: win.setHeading(1) }
    Shortcut { sequence: "Ctrl+Alt+2"; enabled: editor.activeFocus; onActivated: win.setHeading(2) }
    Shortcut { sequence: "Ctrl+Alt+3"; enabled: editor.activeFocus; onActivated: win.setHeading(3) }
    Shortcut { sequence: "Ctrl+Alt+4"; enabled: editor.activeFocus; onActivated: win.setHeading(4) }
    Shortcut { sequence: "Ctrl+Alt+5"; enabled: editor.activeFocus; onActivated: win.setHeading(5) }
    Shortcut { sequence: "Ctrl+Alt+6"; enabled: editor.activeFocus; onActivated: win.setHeading(6) }

    // Alibi: the page's menu from the keyboard, under the caret.
    Shortcut {
        sequences: ["Menu", "Shift+F10"]
        enabled: editor.activeFocus
        onActivated: win.openPageMenu(null)
    }

    // Alibi: back and forward between notes followed by their links.
    Shortcut { sequence: "Ctrl+Alt+Left"; enabled: win.backPlaces.length > 0; onActivated: win.goBack() }
    Shortcut { sequence: "Ctrl+Alt+Right"; enabled: win.forwardPlaces.length > 0; onActivated: win.goForward() }

    // Alibi: Alt+← and Alt+→ step between the notes, the page and the
    // outline. A panel that was closed opens for the visit and closes
    // again once the page has the keyboard back.
    Shortcut { sequence: "Alt+Left"; enabled: !win.noNoteOpen || win.keyboardArea() === "outline"; onActivated: win.stepArea(-1) }
    Shortcut { sequence: "Alt+Right"; enabled: !win.noNoteOpen || win.keyboardArea() === "notes"; onActivated: win.stepArea(1) }
    TapHandler {
        acceptedButtons: Qt.BackButton | Qt.ForwardButton
        onTapped: function(point, button) {
            if (button === Qt.BackButton)
                win.goBack();
            else
                win.goForward();
        }
    }

    // Alt+Up and Alt+Down move the line, or the selected lines, up or down.
    Shortcut { sequence: "Alt+Up"; enabled: editor.activeFocus; autoRepeat: true; onActivated: win.moveLines(-1) }
    Shortcut { sequence: "Alt+Down"; enabled: editor.activeFocus; autoRepeat: true; onActivated: win.moveLines(1) }

    // Alibi: the settings, also behind the gear in the sidebar.
    Shortcut {
        sequence: "Ctrl+,"
        onActivated: settingsPanel.opened ? settingsPanel.close() : settingsPanel.open()
    }

    Shortcut {
        sequence: "Ctrl+Shift+O"
        enabled: win.outlineAvailable
        onActivated: win.toggleOutline()
    }

    Shortcut {
        sequence: "Escape"
        enabled: win.outlineDrawer
        onActivated: {
            win.outlineDrawerOpen = false;
            editor.forceActiveFocus();
        }
    }

    Shortcut {
        sequence: "Ctrl+W"
        enabled: win.tabbed && win.tabsRef.current >= 0
        onActivated: win.closeTab(win.tabsRef.current)
    }

    Shortcut {
        sequence: "Ctrl+Shift+T"
        enabled: win.tabbed && win.tabsRef.canReopen
        onActivated: win.reopenClosedTab()
    }

    Shortcut {
        sequences: ["Ctrl+Tab", "Ctrl+PgDown"]
        enabled: win.tabbed
        onActivated: win.cycleTab(1)
    }

    Shortcut {
        sequences: ["Ctrl+Shift+Tab", "Ctrl+Backtab", "Ctrl+PgUp"]
        enabled: win.tabbed
        onActivated: win.cycleTab(-1)
    }

    // Alibi: the tab in front moves along the row, as in a browser.
    function moveTab(step) {
        if (tabsRef && tabsRef.current >= 0)
            tabsRef.move(tabsRef.current, tabsRef.current + step);
    }

    Shortcut {
        sequence: "Ctrl+Shift+PgDown"
        enabled: win.tabbed
        onActivated: win.moveTab(1)
    }

    Shortcut {
        sequence: "Ctrl+Shift+PgUp"
        enabled: win.tabbed
        onActivated: win.moveTab(-1)
    }

    // Ctrl+1 to Ctrl+8 go to that tab, Ctrl+9 to the last, as in a browser.
    Shortcut { sequence: "Ctrl+1"; enabled: win.tabbed; onActivated: win.showTab(0) }
    Shortcut { sequence: "Ctrl+2"; enabled: win.tabbed; onActivated: win.showTab(1) }
    Shortcut { sequence: "Ctrl+3"; enabled: win.tabbed; onActivated: win.showTab(2) }
    Shortcut { sequence: "Ctrl+4"; enabled: win.tabbed; onActivated: win.showTab(3) }
    Shortcut { sequence: "Ctrl+5"; enabled: win.tabbed; onActivated: win.showTab(4) }
    Shortcut { sequence: "Ctrl+6"; enabled: win.tabbed; onActivated: win.showTab(5) }
    Shortcut { sequence: "Ctrl+7"; enabled: win.tabbed; onActivated: win.showTab(6) }
    Shortcut { sequence: "Ctrl+8"; enabled: win.tabbed; onActivated: win.showTab(7) }
    Shortcut { sequence: "Ctrl+9"; enabled: win.tabbed; onActivated: win.showTab(win.tabsRef.count - 1) }

    Shortcut {
        sequence: "Ctrl+Shift+E"
        enabled: win.vaultRef !== null
        onActivated: {
            win.sidebarOpen = true;
            (sidebarLoader.item as VaultSidebar).focusTree();
        }
    }

    Shortcut {
        sequence: "Ctrl+Shift+S"
        onActivated: backend.saveAsDialog()
    }

    Shortcut {
        sequence: "Ctrl+Shift+F"
        onActivated: fontPicker.opened ? fontPicker.close() : fontPicker.open()
    }

    Shortcut {
        sequence: "Ctrl+P"
        onActivated: backend.printDocument()
    }

    Shortcut {
        sequence: "Ctrl+Shift+C"
        onActivated: backend.copyAsHtml()
    }

    Shortcut {
        sequences: ["Meta+F", "F11"]
        onActivated: toggleFullScreen()
    }

    Shortcut {
        sequence: "Ctrl+Z"
        context: Qt.WindowShortcut
        onActivated: editor.undo()
    }

    Shortcut {
        sequences: ["Ctrl+Shift+Z", "Ctrl+Y"]
        context: Qt.WindowShortcut
        onActivated: editor.redo()
    }

    Shortcut {
        sequence: "Ctrl+F"
        onActivated: win.openSearch(false)
    }

    Shortcut {
        sequence: "Ctrl+G"
        enabled: win.searchOpen
        onActivated: win.moveSearch(1)
    }

    Connections {
        target: backend

        function onOpenDialogRequested() {
            if (typeof filePicker !== "undefined" && filePicker)
                filePicker.openFile(backend.suggestedOpenDirectory());
        }

        function onSaveDialogRequested(suggestedUrl) {
            if (typeof filePicker !== "undefined" && filePicker)
                filePicker.saveFile(suggestedUrl);
        }

        function onSaveSucceeded() {
            // Only a save the writer chose in the prompt carries out the
            // pending close or open, never an auto-save that lands meanwhile.
            const confirmed = win.awaitingPendingSave;
            win.awaitingPendingSave = false;
            if (confirmed && win.pendingAction !== "")
                win.completePendingAction();
        }

        // Inserting the file leaves the caret at its end; start at the top.
        function onFileOpened() {
            if (win.keepCursorOnOpen >= 0) {
                // A note reloaded in place, or a tab coming back, keeps the
                // writer's place in it.
                const contentY = win.keepScrollOnOpen >= 0 ? win.keepScrollOnOpen : editorFlick.contentY;
                editor.cursorPosition = Math.min(win.keepCursorOnOpen, editor.length);
                editorFlick.scrollTo(editorFlick.clampContentY(contentY));
                win.keepCursorOnOpen = -1;
                win.keepScrollOnOpen = -1;
                win.applyPendingHeading();
                return;
            }
            win.keepScrollOnOpen = -1;
            editor.cursorPosition = 0;
            editorFlick.scrollTo(0);
            if (win.searchOpen) {
                win.searchMatchIndex = -1;
                win.updateSearch(false);
            }
            win.applyPendingHeading();
        }

        function onSaveFailed() {
            // A failed save leaves the document as it was, so the close or
            // open it was for is off; a later save must not carry it out.
            win.awaitingPendingSave = false;
            win.pendingAction = "";
        }

        function onExternalChangeDetected(deleted, locallyModified) {
            // Alibi: a vault note that changed elsewhere (usually a sync from
            // another device) while there was nothing unsaved here is simply
            // reloaded; the version it replaces was saved, so nothing is lost.
            if (!deleted && !locallyModified && win.vaultRef
                    && win.vaultRef.contains(win.vaultRef.pathFor(backend.fileUrl))) {
                win.keepCursorOnOpen = editor.cursorPosition;
                win.keepScrollOnOpen = editorFlick.contentY;
                backend.reloadFromDisk();
                backend.setStatus(qsTr("Updated from another device"));
                return;
            }
            // A note gone from disk with nothing unsaved in it (moved or
            // removed elsewhere, or by a sync) just closes its tab.
            if (deleted && !locallyModified && win.tabbed
                    && win.tabsRef.currentPath === win.vaultRef.pathFor(backend.fileUrl)) {
                win.tabsRef.remove(win.tabsRef.current);
                win.loadCurrentTab();
                backend.setStatus(qsTr("The note was removed outside Alibi"));
                return;
            }
            externalChangeDialog.deleted = deleted;
            externalChangeDialog.locallyModified = locallyModified;
            externalChangeDialog.open();
        }
    }

    // The outline follows the text once typing pauses, as the search does.
    Timer {
        id: outlineDelay
        interval: 250
        onTriggered: win.outlineHeadings = win.outlineRef ? win.outlineRef.headings(backend.documentText()) : []
    }

    Connections {
        target: editor
        enabled: win.outlineRef !== null
        function onTextChanged() { outlineDelay.restart(); }
    }

    // Which panels are open is remembered, with a vault (not in the tests,
    // which would write to the real settings).
    Loader {
        id: layoutSettings
        active: win.vaultRef !== null
        sourceComponent: Settings {
            category: "layout"
            // An ini file hands booleans back as text.
            function flag(key) {
                var stored = value(key, true);
                return stored !== false && stored !== "false";
            }
            Component.onCompleted: {
                win.sidebarOpen = flag("sidebarOpen");
                win.outlineOpen = flag("outlineOpen");
                win.sidebarChosen = Number(value("sidebarWidth", 0)) || 0;
                win.outlineChosen = Number(value("outlineWidth", 0)) || 0;
            }
        }
    }
    // Alibi: how writing behaves, remembered the same way.
    Loader {
        id: editingSettings
        active: win.vaultRef !== null
        sourceComponent: Settings {
            category: "editing"
            Component.onCompleted: {
                var stored = value("settleTodos", false);
                win.settleTodos = stored === true || stored === "true";
            }
        }
    }
    onSettleTodosChanged: if (editingSettings.item) (editingSettings.item as Settings).setValue("settleTodos", settleTodos)
    onSidebarOpenChanged: if (layoutSettings.item && !sidebarVisiting) (layoutSettings.item as Settings).setValue("sidebarOpen", sidebarOpen)
    onOutlineOpenChanged: if (layoutSettings.item && !outlineVisiting) (layoutSettings.item as Settings).setValue("outlineOpen", outlineOpen)
    // Kept once the drag is over, not on every step of it.
    function rememberWidths() {
        if (!layoutSettings.item)
            return;
        (layoutSettings.item as Settings).setValue("sidebarWidth", sidebarChosen);
        (layoutSettings.item as Settings).setValue("outlineWidth", outlineChosen);
    }

    // Alibi: the sync tool behind the vault, when there is one.
    readonly property var syncRef: typeof sync !== "undefined" ? sync : null

    // Whatever ends up in the editor by another way (a file on the command
    // line, a recovered draft, Save As) gets a tab too.
    Connections {
        target: backend
        enabled: win.tabbed

        function onFileUrlChanged() {
            var path = win.vaultRef.pathFor(backend.fileUrl);
            if (path === "" || path === win.tabsRef.currentPath)
                return;
            var existing = win.tabsRef.indexOf(path);
            win.tabsRef.current = existing >= 0 ? existing : win.tabsRef.add(path, win.tabsRef.current);
        }
    }

    Connections {
        target: typeof filePicker !== "undefined" ? filePicker : null

        function onOpenSelected(url) {
            if (win.tabbed)
                win.openNote(win.vaultRef.pathFor(url), true);
            else
                win.requestOpen(url);
        }

        function onSaveSelected(url) {
            backend.saveAs(url);
        }

        function onCancelled(forSave) {
            if (forSave) {
                win.awaitingPendingSave = false;
                win.pendingAction = "";
            }
        }

        function onFailed(message, forSave) {
            if (forSave) {
                win.awaitingPendingSave = false;
                win.pendingAction = "";
            }
            backend.setProblemStatus(message);
        }
    }

    UnsavedChangesDialog {
        id: unsavedChangesDialog
        objectName: "unsavedChangesDialog"
        fileName: backend.fileName
        darkMode: win.darkMode
        pageColor: win.pageColor
        textScale: win.textScale
        textColor: win.textColor
        strongTextColor: win.textColor
        activeButtonColor: backend.themeAccent
        activeButtonLabelColor: backend.themeAccentForeground
        containerWidth: win.width
        containerHeight: win.height

        // Discard must still mean discard, so nothing is auto-saved while
        // the writer decides.
        onAboutToShow: backend.holdAutoSave(true)
        onClosed: backend.holdAutoSave(false)

        onDiscardRequested: {
            backend.discardRecovery();
            win.completePendingAction();
        }

        onSaveRequested: {
            win.awaitingPendingSave = true;
            backend.save();
        }
        onCancelRequested: win.pendingAction = ""
    }

    ExternalChangeDialog {
        id: externalChangeDialog
        darkMode: win.darkMode
        pageColor: win.pageColor
        textScale: win.textScale
        textColor: win.textColor
        strongTextColor: win.textColor
        activeButtonColor: backend.themeAccent
        activeButtonLabelColor: backend.themeAccentForeground
        containerWidth: win.width
        containerHeight: win.height

        onKeepRequested: backend.keepExternalVersion()
        onReloadRequested: backend.reloadFromDisk()
    }

    SettingsPanel {
        id: settingsPanel
        pageScale: backend.textScale
        vaultPath: win.vaultRef ? win.vaultRef.path : ""
        editorFont: backend.editorFont
        sidebarOpen: win.sidebarOpen
        outlineOpen: win.outlineOpen
        settleTodos: win.settleTodos
        sidebarAvailable: win.vaultRef !== null
        outlineAvailable: win.outlineRef !== null
        sync: win.syncRef
        onFontRequested: {
            close();
            fontPicker.open();
        }
        onBiggerText: backend.increaseTextSize()
        onSmallerText: backend.decreaseTextSize()
        onResetText: backend.resetTextSize()
        onSidebarToggled: function(open) { win.sidebarOpen = open; }
        onOutlineToggled: function(open) { win.outlineOpen = open; }
        onSettleTodosToggled: function(on) { win.settleTodos = on; }
        onShortcutsRequested: shortcutsDialog.open()
        onClosed: editor.forceActiveFocus()
    }

    ShortcutsDialog {
        id: shortcutsDialog
        darkMode: win.darkMode
        pageColor: win.pageColor
        textScale: win.textScale
        textColor: win.textColor
        activeButtonColor: backend.themeAccent
        activeButtonLabelColor: backend.themeAccentForeground
        containerWidth: win.width
        containerHeight: win.height
    }

    // Right-to-left languages mirror the window; the Translator sets the
    // application's layout direction.
    Item {
        anchors.fill: parent
        LayoutMirroring.enabled: Qt.application.layoutDirection === Qt.RightToLeft
        LayoutMirroring.childrenInherit: true

        Loader {
            id: sidebarLoader
            anchors.left: parent.left
            anchors.top: parent.top
            anchors.bottom: parent.bottom
            // Under the band, which runs the whole width of the window.
            anchors.topMargin: win.tabBarHeight
            width: win.sidebarWidth
            visible: win.sidebarOpen
            active: win.vaultRef !== null
            sourceComponent: VaultSidebar {
                vault: win.vaultRef
                currentPath: win.vaultRef.pathFor(backend.fileUrl)
                sync: win.syncRef
                prepareChange: win.settleOpenNote
                onSettingsRequested: settingsPanel.open()
                onOpenFileRequested: backend.openDialog()
                onCopyIntoVaultRequested: function(path) { win.copyIntoVault(path); }
                outsidePaths: win.tabsRef && win.vaultRef
                    ? win.tabsRef.paths.filter(function(path) { return !win.vaultRef.contains(path); })
                    : []
                onOpenRequested: function(path, newTab) { win.openNote(path, newTab); }
                onCreatedNote: function(path) { win.openDraft(path); }
                onRenamed: function(oldPath, newPath) { win.noteRenamed(oldPath, newPath); }
                onTrashed: function(path) { win.noteTrashed(path); }
                onDoneWithKeyboard: win.backToPage()
            }
        }

        // Alibi: files dropped on the window, from Folio or anywhere else,
        // open in tabs of their own. The sidebar's own drags (notes between
        // folders) carry no files and pass by.
        DropArea {
            id: fileDrop
            objectName: "fileDrop"
            anchors.fill: parent
            z: 200
            keys: ["text/uri-list"]
            onEntered: function(drag) {
                drag.accepted = drag.hasUrls;
            }
            onDropped: function(drop) {
                if (!drop.hasUrls)
                    return;
                win.openDroppedFiles(drop.urls);
                drop.acceptProposedAction();
            }

            // While a file is held over the window: a frame in the accent
            // around a dimmed window, and what letting go will do.
            Rectangle {
                anchors.fill: parent
                visible: fileDrop.containsDrag
                color: Qt.alpha(theme.background, 0.6)
                border.width: 2
                border.color: theme.accent
                UiText {
                    anchors.centerIn: parent
                    text: qsTr("Drop to open")
                    size: 16
                    color: theme.brightForeground
                }
            }
        }

        NoteTabs {
            anchors.left: parent.left
            anchors.right: parent.right
            anchors.top: parent.top
            height: win.tabBarHeight
            visible: win.tabbed
            tabs: win.tabsRef
            modified: backend.modified
            sidebarAvailable: win.vaultRef !== null
            sidebarShown: win.sidebarOpen
            outlineAvailable: win.outlineAvailable
            outlineShown: win.outlineShown
            onSidebarToggleRequested: win.toggleSidebar()
            onOutlineToggleRequested: win.toggleOutline()
            onNewNoteRequested: win.newNote()
            onSelected: function(index) { win.showTab(index); }
            onCloseRequested: function(index) { win.closeTab(index); }
        }

        // The edges between the panels and the page, to drag wider or
        // narrower. Mirrored windows have the panels the other way round.
        PanelEdge {
            objectName: "sidebarEdge"
            // Over the page's margin, clear of the tree's scroll bar.
            border: win.mirrored ? 6 : 2
            x: (win.mirrored ? win.width - win.sidebarWidth : win.sidebarWidth) - border
            anchors.topMargin: win.tabBarHeight
            visible: win.sidebarWidth > 0
            onMoved: function(delta) {
                win.sidebarChosen = Math.max(win.chromeSize(200), Math.min(win.chromeSize(600),
                                             win.sidebarSize + (win.mirrored ? -delta : delta)));
            }
            onReset: win.sidebarChosen = 0
        }

        PanelEdge {
            objectName: "outlineEdge"
            // Over the outline's padding, clear of the page's scroll bar.
            border: win.mirrored ? 6 : 2
            x: (win.mirrored ? win.outlineWidth : win.width - win.outlineWidth) - border
            anchors.topMargin: win.tabBarHeight
            visible: win.outlineWidth > 0
            onMoved: function(delta) {
                win.outlineChosen = Math.max(win.chromeSize(180), Math.min(win.chromeSize(500),
                                             win.outlineSize + (win.mirrored ? delta : -delta)));
            }
            onReset: win.outlineChosen = 0
        }

        // Over the page while the outline is a drawer: a click on it closes
        // the drawer, and the page dims a little so the drawer reads on top.
        Rectangle {
            anchors.fill: parent
            anchors.topMargin: win.tabBarHeight
            anchors.leftMargin: win.sidebarWidth
            z: 29
            visible: win.outlineDrawer
            color: Qt.rgba(0, 0, 0, 0.25)
            MouseArea {
                anchors.fill: parent
                onClicked: {
                    win.outlineDrawerOpen = false;
                    editor.forceActiveFocus();
                }
            }
        }

        OutlinePanel {
            id: outlineDock
            objectName: "outlineDock"
            anchors.right: parent.right
            anchors.top: parent.top
            anchors.bottom: parent.bottom
            anchors.topMargin: win.tabBarHeight
            width: win.outlineSize
            z: win.outlineDrawer ? 30 : 0
            visible: win.outlineShown
            headings: win.outlineHeadings
            cursorPosition: editor.cursorPosition
            wordCount: backend.wordCount
            onHeadingChosen: function(position, textStart) {
                win.outlineDrawerOpen = false;
                win.goToHeading(position, textStart);
            }
            onDoneWithKeyboard: win.backToPage()
        }

        // With every tab closed, the page says how to get a note back.
        Label {
            objectName: "noNoteOpen"
            x: win.sidebarWidth + Math.round((win.pageWidth - width) / 2)
            anchors.verticalCenter: parent.verticalCenter
            visible: win.noNoteOpen
            horizontalAlignment: Text.AlignHCenter
            color: win.mutedColor
            font.pixelSize: win.scaledSize(15)
            lineHeight: 1.4
            text: qsTr("No note open.") + "\n" + qsTr("Pick one on the left, or press Ctrl+N for a new one.")
        }

        Flickable {
            id: editorFlick
            objectName: "editorScroll"
            visible: !win.noNoteOpen
            anchors.fill: parent
            anchors.leftMargin: 24 + win.sidebarWidth
            anchors.rightMargin: 24 + win.outlineWidth
            // Inset the scrolling area by the footer strip at both ends, so
            // scrolled text never runs under the footer buttons, status, or
            // word count, and stops just as far short of the top edge.
            anchors.topMargin: win.footerHeight + win.tabBarHeight
            anchors.bottomMargin: win.footerHeight
            clip: true
            contentWidth: width
            contentHeight: Math.max(height, editor.y + editor.implicitHeight + 220)
            boundsBehavior: Flickable.StopAtBounds
            // Alibi: Folio's thin bar, on the page's own edge rather than
            // inside its margin.
            ScrollBar.vertical: UiScrollBar {
                objectName: "editorScrollBar"
                parent: editorFlick.parent
                // Shows with the pointer anywhere on the page, its margins
                // and the bar itself included, and runs the page's full
                // height as the panels' bars do.
                area: pageArea
                anchors.top: parent.top
                anchors.topMargin: win.tabBarHeight
                anchors.bottom: parent.bottom
                anchors.right: parent.right
                anchors.rightMargin: win.outlineWidth
                policy: ScrollBar.AsNeeded
                // Wheel scrolling moves contentY directly rather than
                // flicking the Flickable, so the bar has to be told about
                // that activity; linger briefly after the last event.
                active: hovered || pressed || wheelScroll.running || scrollLinger.running
            }

            // Also lingers after paging through the document from the
            // keyboard, so the bar shows where the jump landed. Writing past
            // the bottom edge scrolls too, but leaves the bar hidden.
            Timer {
                id: scrollLinger
                objectName: "scrollLinger"
                interval: 600
            }

            // Flickable turns a wheel notch into a flick sized by the small
            // application font, which crawls next to a browser. Reproduce
            // Chromium's wheel physics instead (cc::ScrollOffsetAnimationCurve):
            // each notch moves 3 lines of 40px towards a running target, the
            // animation gets shorter as the outstanding distance grows, and a
            // notch landing mid-animation carries the current velocity into
            // the new curve, so sustained spinning keeps picking up speed.
            readonly property real wheelStep: win.scaledSize(120)

            FrameAnimation {
                id: wheelScroll
                running: false

                property real startY: 0
                property real targetY: 0
                property real duration: 0.2
                // Cubic bezier easing; ease-in-out (0.42, 0, 0.58, 1) for a
                // fresh scroll, with y1 tilted on retarget so the curve's
                // initial slope matches the velocity it inherits.
                property real cx1: 0.42
                property real cy1: 0
                readonly property real cx2: 0.58
                readonly property real cy2: 1

                onTriggered: {
                    var x = elapsedTime / duration;
                    if (x >= 1) {
                        editorFlick.contentY = editorFlick.snapToPixel(targetY);
                        stop();
                        return;
                    }
                    editorFlick.contentY = editorFlick.snapToPixel(
                        startY + (targetY - startY) * curveY(solveCurve(x)));
                }

                function begin(from, to, dur, slope) {
                    startY = from;
                    targetY = to;
                    duration = dur;
                    cx1 = 0.42;
                    cy1 = 0.42 * Math.max(-1000, Math.min(1000, slope));
                    restart();
                }

                function retarget(newTarget) {
                    var s = solveCurve(Math.min(1, elapsedTime / duration));
                    var pos = startY + (targetY - startY) * curveY(s);
                    var delta = newTarget - pos;
                    if (Math.abs(delta) < 0.5) {
                        editorFlick.contentY = newTarget;
                        stop();
                        return;
                    }

                    var velocity = curveDY(s) / Math.max(1e-6, curveDX(s))
                        * (targetY - startY) / duration;
                    var dur = editorFlick.wheelDuration(delta);
                    // When already moving faster than the eased curve would,
                    // bound the duration by the time to target at the current
                    // velocity; the 2.5x covers the ease-out tail.
                    if (velocity !== 0 && delta / velocity > 0)
                        dur = Math.min(dur, delta / velocity * 2.5);
                    begin(pos, newTarget, dur, velocity * dur / delta);
                }

                // Cubic bezier through (0,0), (cx1,cy1), (cx2,cy2), (1,1),
                // evaluated by Newton-solving the curve parameter from x.
                function curveX(s) { return 3 * s * (1 - s) * ((1 - s) * cx1 + s * cx2) + s * s * s; }
                function curveY(s) { return 3 * s * (1 - s) * ((1 - s) * cy1 + s * cy2) + s * s * s; }
                function curveDX(s) { return 3 * (1 - s) * (1 - s) * cx1 + 6 * (1 - s) * s * (cx2 - cx1) + 3 * s * s * (1 - cx2); }
                function curveDY(s) { return 3 * (1 - s) * (1 - s) * cy1 + 6 * (1 - s) * s * (cy2 - cy1) + 3 * s * s * (1 - cy2); }

                function solveCurve(x) {
                    var s = x;
                    for (var i = 0; i < 8; ++i) {
                        var error = curveX(s) - x;
                        if (Math.abs(error) < 0.001)
                            break;
                        var d = curveDX(s);
                        if (Math.abs(d) < 1e-6)
                            break;
                        s = Math.max(0, Math.min(1, s - error / d));
                    }
                    return s;
                }
            }

            onMovementStarted: wheelScroll.stop()
            onContentYChanged: editor.hoveredLinkUrl = ""

            // Ctrl+wheel changes the text size, as it does in a browser. A
            // wheel notch is a whole step, but a touchpad trickles in pixels,
            // so bank the fractions and step once a whole one is scrolled.
            property real zoomNotches: 0

            function zoomByWheel(wheel) {
                // Finger scrolling synthesizes an angleDelta too, so pixelDelta
                // is the one to test first, as in onWheel.
                var notches = win.fingerScroll(wheel)
                    ? wheel.pixelDelta.y / 50
                    : wheel.angleDelta.y / 120;
                if (zoomNotches * notches < 0)
                    zoomNotches = 0;

                zoomNotches += notches;
                while (zoomNotches >= 1) {
                    backend.increaseTextSize();
                    zoomNotches -= 1;
                }
                while (zoomNotches <= -1) {
                    backend.decreaseTextSize();
                    zoomNotches += 1;
                }
            }

            function scrollByWheel(wheel) {
                // High-resolution wheels report fractional notches; feed
                // those through the same animated path, like Chromium does
                // for every wheel-source event.
                var notches = wheel.angleDelta.y / 120;
                if (notches === 0)
                    return;

                if (wheelScroll.running) {
                    wheelScroll.retarget(clampContentY(wheelScroll.targetY - notches * wheelStep));
                    return;
                }

                var target = clampContentY(contentY - notches * wheelStep);
                if (target !== contentY)
                    wheelScroll.begin(contentY, target, wheelDuration(target - contentY), 0);
            }

            // Chromium's inverse-delta duration: 200ms for a single notch,
            // ramping down to 100ms once 480px are outstanding.
            function wheelDuration(delta) {
                var pixels = Math.abs(delta) / win.textScale;
                return Math.max(6, Math.min(12, 14 - pixels / 60)) / 60;
            }

            function clampContentY(y) {
                return Math.max(0, Math.min(Math.max(0, contentHeight - height), y));
            }

            // Whole device pixels keep natively hinted glyphs from
            // re-rasterizing mid-animation, which reads as shimmer.
            function snapToPixel(y) {
                return Math.round(y * Screen.devicePixelRatio) / Screen.devicePixelRatio;
            }

            // Jump to a position, abandoning any wheel animation still running.
            function scrollTo(y) {
                wheelScroll.stop();
                contentY = snapToPixel(y);
            }

            // Keep the editing caret within the viewport so writing past the
            // bottom edge scrolls the page along with the text.
            function ensureCursorVisible() {
                var margin = win.editorFontPixelSize * 2;
                var cursorTop = editor.y + editor.cursorRectangle.y;
                var cursorBottom = cursorTop + editor.cursorRectangle.height;
                var maxContentY = Math.max(0, contentHeight - height);

                if (cursorBottom + margin > contentY + height)
                    scrollTo(Math.min(maxContentY, cursorBottom + margin - height));
                else if (cursorTop - margin < contentY)
                    scrollTo(Math.max(0, cursorTop - margin));
            }

            // Alibi: the note's name above its text, as Obsidian shows it.
            // Editing it renames the note; Enter or Down goes on to the text,
            // Escape puts the name back. Only notes in the vault have one.
            TextInput {
                id: noteTitle
                objectName: "noteTitle"
                readonly property string current: {
                    var path = win.vaultRef ? win.vaultRef.pathFor(backend.fileUrl) : "";
                    return path === "" ? "" : path.split("/").pop().replace(/\.md$/i, "");
                }
                readonly property bool shown: win.tabbed && current !== "" && !win.noNoteOpen
                // The resting position counts from the window's top edge, so
                // take back the top inset the Flickable already adds.
                readonly property int restY: Math.max(0, Math.max(42, Math.round(win.height * 0.05)) - win.footerHeight)

                function startNaming() {
                    forceActiveFocus();
                    selectAll();
                }
                // Whether the note now has the name typed (or kept its own);
                // when not, what was typed stays, with the reason under it.
                function commit() {
                    if (text.trim() === current) {
                        text = current;
                        win.clearTitleProblem();
                        return true;
                    }
                    return win.renameOpenNote(text);
                }

                visible: shown
                x: editor.x
                y: restY
                width: editor.width
                text: current
                onCurrentChanged: {
                    text = current;
                    win.clearTitleProblem();
                }
                clip: true
                selectByMouse: true
                color: win.titleProblem !== "" ? theme.red : win.textColor
                selectedTextColor: win.selectionTextColor
                selectionColor: win.selectionFill
                font.family: backend.editorFont
                font.pixelSize: Math.round(win.editorFontPixelSize * 1.5)
                font.weight: Font.Bold
                onEditingFinished: commit()
                Keys.onPressed: function(event) {
                    if (event.key === Qt.Key_Return || event.key === Qt.Key_Enter
                            || event.key === Qt.Key_Down || event.key === Qt.Key_Tab) {
                        // A name that can't be had keeps the caret here.
                        // Down lands below where the caret was, as it does
                        // between lines of the text.
                        var column = cursorRectangle.x;
                        if (commit()) {
                            editor.cursorPosition = event.key === Qt.Key_Down
                                ? editor.positionAt(column, editor.positionToRectangle(0).y + 1) : 0;
                            editor.forceActiveFocus();
                        }
                        event.accepted = true;
                    } else if (event.key === Qt.Key_Escape) {
                        text = current;
                        win.clearTitleProblem();
                        editor.forceActiveFocus();
                        event.accepted = true;
                    }
                }
            }

            // Alibi: a line in the gap under the title, in red: why the name
            // typed can't be had, and a way to the note that has it.
            Row {
                id: titleNotice
                objectName: "titleNotice"
                visible: noteTitle.shown && win.titleProblem !== ""
                x: editor.x
                width: editor.width
                y: noteTitle.y + noteTitle.height + Math.round((Math.round(win.editorFontPixelSize * 1.2) - height) / 2)
                spacing: win.scaledSize(10)

                UiText {
                    objectName: "titleNoticeText"
                    size: 13
                    color: theme.red
                    elide: Text.ElideRight
                    width: Math.min(implicitWidth, titleNotice.width - (noticeAction.visible ? noticeAction.width + titleNotice.spacing : 0))
                    text: win.titleProblem
                }

                UiText {
                    id: noticeAction
                    objectName: "titleNoticeAction"
                    visible: win.titleConflict !== ""
                    size: 13
                    color: actionHover.hovered ? theme.foreground : theme.accent
                    font.underline: actionHover.hovered
                    text: qsTr("Open it")
                    HoverHandler {
                        id: actionHover
                        cursorShape: Qt.PointingHandCursor
                    }
                    TapHandler {
                        onTapped: win.openConflictingNote()
                    }
                }
            }

            TextEdit {
                id: editor
                objectName: "sourceEditor"
                x: Math.round((editorFlick.width - width) / 2)
                // Alibi: under the note's name, when it has one.
                y: noteTitle.restY + (noteTitle.shown ? noteTitle.height + Math.round(win.editorFontPixelSize * 1.2) : 0)
                width: win.editorWidth
                height: Math.max(editorFlick.height - y - 96, implicitHeight + 20)
                text: ""
                textFormat: TextEdit.PlainText
                wrapMode: TextEdit.Wrap
                selectByMouse: true
                persistentSelection: true
                activeFocusOnPress: true
                color: win.textColor
                selectedTextColor: win.selectionTextColor
                selectionColor: win.selectionFill
                font.family: backend.editorFont
                font.pixelSize: win.editorFontPixelSize
                font.weight: Font.Normal
                // Native rendering hints glyphs to the pixel grid, which is
                // crispest at whole scale factors but misplaces and unevenly
                // rasterizes glyphs at fractional ones (and goes stale when
                // the compositor delivers the fractional scale after the
                // first frame). Fall back to Qt's scalable renderer there.
                renderType: Screen.devicePixelRatio % 1 === 0 ? TextEdit.NativeRendering : TextEdit.QtRendering
                // From Omawrite #188 (fixes #183): Qt hides a custom
                // cursorDelegate when ItemObservesViewport sees a transform
                // change while unfocused or scrolled away, and never restores
                // it on focus-in or cursor moves; bind visibility directly to
                // focus and viewport overlap instead.
                cursorDelegate: Rectangle {
                    objectName: "editorCursor"
                    width: 1
                    color: win.textColor
                    visible: editor.cursorVisible
                             && editor.y + editor.cursorRectangle.y + editor.cursorRectangle.height > editorFlick.contentY
                             && editor.y + editor.cursorRectangle.y < editorFlick.contentY + editorFlick.height
                }
                onCursorRectangleChanged: editorFlick.ensureCursorVisible()
                onFontChanged: backend.documentFontChanged()

                // The document's own characters, where `text` turns non-breaking
                // spaces into spaces; read this for text that is written back.
                function rawText() {
                    return backend.documentText();
                }

                // One edit command, so a single undo takes the change back.
                function replaceText(start, end, replacement) {
                    backend.replaceRange(start, end, replacement);
                }

                function replaceSelectionWith(replacement) {
                    EditorMutations.replaceRange(editor, selectionStart, selectionEnd, replacement);
                }

                function wrapSelection(marker) {
                    forceActiveFocus();
                    EditorMutations.toggleWrap(editor, marker, marker === "`" ? win.codeSpanAtCaret()
                                               : backend.emphasisSpanAt(cursorPosition, marker));
                }

                function insertLink() {
                    forceActiveFocus();
                    var start = selectionStart;
                    var end = selectionEnd;
                    var selected = rawText().slice(start, end);
                    var url = backend.clipboardUrl();
                    var label = selected.length > 0 ? selected : qsTr("link text");
                    var markdown = markdownLink(label, url.length > 0 ? url : "https://");
                    var labelLength = escapeMarkdownLinkText(label).length;
                    if (selected.length === 0) {
                        EditorMutations.replaceRange(editor, start, end, markdown,
                                                     1, 1 + labelLength);
                    } else if (url.length === 0) {
                        EditorMutations.replaceRange(editor, start, end, markdown,
                                                     labelLength + 3,
                                                     markdown.length - 1);
                    } else {
                        EditorMutations.replaceRange(editor, start, end, markdown);
                    }
                }

                function smartReturn(softBreak) {
                    if (softBreak) {
                        replaceSelectionWith("\n");
                        return;
                    }
                    var start = selectionStart;
                    var end = selectionEnd;
                    var docText = text;
                    var lineStart = start > 0 ? docText.lastIndexOf("\n", start - 1) + 1 : 0;
                    if (backend.insideFence(start)) {
                        replaceSelectionWith("\n");
                        return;
                    }
                    // Raw, as its indentation is copied onto the next line.
                    var line = rawText().slice(lineStart, start);
                    // Alibi: a todo goes on with an open box, and an empty
                    // one ends the list, as an empty item does below.
                    var todoNext = AlibiEditing.todoContinuation(line);
                    if (todoNext !== null) {
                        if (todoNext === "")
                            EditorMutations.replaceRange(editor, lineStart, end, "");
                        else
                            replaceSelectionWith("\n" + todoNext);
                        return;
                    }
                    var listNext = AlibiEditing.listContinuation(line);
                    if (listNext !== null) {
                        // Alibi: an empty item ends the list where it stands,
                        // the caret staying on its line.
                        if (listNext === "")
                            EditorMutations.replaceRange(editor, lineStart, end, "");
                        else
                            replaceSelectionWith("\n" + listNext);
                        return;
                    }
                    // Alibi: one break, as other editors write it; a blank
                    // line between paragraphs is the writer's own Return.
                    replaceSelectionWith("\n");
                }

                // Tab nests the list items the caret or selection touches four
                // spaces deeper, and Shift+Tab lifts them back out by the same
                // step. Lines that are neither items, their indented
                // continuations, nor blank, and code fences, leave Tab alone.
                function indentListItems(outdent) {
                    // "* * *" and "- - -" are rules, not items.
                    var listItem = function(line) {
                        return /^[ \t]*(?:[-+*]|\d+[.)])[ \t]/.test(line)
                            && !/^ {0,3}([-*])([ \t]*\1){2,}[ \t]*$/.test(line);
                    };
                    // A tab runs to the next four-column stop.
                    var columns = function(line) {
                        return line.match(/^[ \t]*/)[0].split("").reduce(function(column, c) {
                            return c === "\t" ? column + 4 - column % 4 : column + 1;
                        }, 0);
                    };

                    // A selection that ends at the start of a line leaves it be.
                    // lastIndexOf would read -1 as 0, a newline right there.
                    var docText = text;
                    var start = selectionStart > 0 ? docText.lastIndexOf("\n", selectionStart - 1) + 1 : 0;
                    var end = docText.indexOf("\n", Math.max(start, selectionEnd - 1));
                    if (end < 0)
                        end = docText.length;
                    // A line separator breaks a line on screen as a newline does,
                    // and each line keeps the one it had.
                    var parts = rawText().slice(start, end).split(/(\n|\u2028)/);
                    var lines = parts.filter(function(part, i) { return i % 2 === 0; });
                    // The selection starts at an item and holds only lines that
                    // belong to one: other items, blanks, and indented lines.
                    // A fence indented under an item moves along with it whole;
                    // a selection that starts or ends inside code would split it.
                    var filled = lines.filter(function(line) { return /\S/.test(line); });
                    if (!listItem(filled[0] || "")
                        || filled.some(function(line) { return /^\S/.test(line) && !listItem(line); })
                        || backend.insideFence(start)
                        || backend.insideFence(end))
                        return false;

                    // Every line moves by the same step, so the nesting within
                    // the selection is kept. Four spaces nest under any marker
                    // up to "99.", and Shift+Tab lifts no further than the
                    // shallowest line can go.
                    var step = outdent ? -Math.min.apply(null, [4].concat(filled.map(columns))) : 4;
                    if (step === 0)
                        return true;
                    var moved = lines.map(function(line) {
                        var lead = line.match(/^[ \t]*/)[0];
                        return /\S/.test(line)
                            ? " ".repeat(columns(line) + step) + line.slice(lead.length)
                            : line;
                    });
                    var nested = moved.map(function(line, i) {
                        return i > 0 ? parts[2 * i - 1] + line : line;
                    }).join("");
                    var from = Math.max(start, selectionStart + moved[0].length - lines[0].length);
                    // Neither end of the selection leaves its line, even when
                    // the indent it sat in is gone.
                    var lastStart = start + nested.length - moved[moved.length - 1].length;
                    var to = Math.max(from, lastStart, selectionEnd + nested.length - (end - start));
                    var forward = cursorPosition === selectionEnd;
                    replaceText(start, end, nested);
                    select(forward ? from : to, forward ? to : from);
                    return true;
                }

                function escapeMarkdownLinkText(linkText) {
                    return linkText.replace(/\\/g, "\\\\")
                                   .replace(/\[/g, "\\[")
                                   .replace(/\]/g, "\\]");
                }

                function escapeMarkdownLinkDestination(linkUrl) {
                    return linkUrl.replace(/\\/g, "\\\\")
                                  .replace(/\(/g, "\\(")
                                  .replace(/\)/g, "\\)");
                }

                function markdownLink(label, url) {
                    return "[" + escapeMarkdownLinkText(label) + "]("
                        + escapeMarkdownLinkDestination(url) + ")";
                }

                function pasteClipboardUrlAsMarkdownLink() {
                    var start = selectionStart;
                    var end = selectionEnd;
                    if (start === end)
                        return false;

                    var url = backend.clipboardUrl();
                    if (url === "")
                        return false;

                    var selected = rawText().slice(start, end);
                    var leading = selected.match(/^\s*/)[0];
                    var trailing = selected.match(/\s*$/)[0];
                    var linkText = selected.slice(leading.length,
                                                  selected.length - trailing.length);
                    if (linkText === "")
                        return false;

                    replaceSelectionWith(leading + markdownLink(linkText, url) + trailing);
                    return true;
                }

                function pasteClipboardAsPlainText() {
                    var pastedText = backend.clipboardText();
                    if (pastedText.length > 0)
                        replaceSelectionWith(pastedText);
                }

                function moveCursorVisibly(direction) {
                    if (selectionStart !== selectionEnd) {
                        cursorPosition = direction > 0 ? selectionEnd : selectionStart;
                        return;
                    }

                    var pos = backend.cursorPositionStep(cursorPosition, direction);
                    cursorPosition = Math.max(0, Math.min(length, pos));
                }

                function movePage(direction, extendSelection) {
                    var pageStep = Math.max(win.editorFontPixelSize,
                                            editorFlick.height - win.editorFontPixelSize * 2);
                    var rect = cursorRectangle;
                    var targetY = rect.y + rect.height / 2 + direction * pageStep;
                    var target = positionAt(rect.x, Math.max(0, targetY));
                    if (extendSelection)
                        moveCursorSelection(target, TextEdit.SelectCharacters);
                    else
                        cursorPosition = target;
                }

                Keys.priority: Keys.BeforeItem
                Keys.onPressed: function(event) {
                    var pasteKey = (event.key === Qt.Key_V)
                        && (event.modifiers & Qt.ControlModifier)
                        && !(event.modifiers & (Qt.AltModifier | Qt.MetaModifier | Qt.ShiftModifier));
                    var shiftInsert = (event.key === Qt.Key_Insert)
                        && (event.modifiers & Qt.ShiftModifier)
                        && !(event.modifiers & (Qt.ControlModifier | Qt.AltModifier | Qt.MetaModifier));
                    if (pasteKey || shiftInsert) {
                        if (!pasteClipboardUrlAsMarkdownLink())
                            pasteClipboardAsPlainText();
                        event.accepted = true;
                        return;
                    }

                    // Alibi: the link picker takes the keys that move in it.
                    if (linkPicker.visible && handleLinkPickerKey(event)) {
                        event.accepted = true;
                        return;
                    }
                    // Alibi: brackets and backticks come in pairs, and
                    // Backspace in an empty pair takes both.
                    if (event.text.length === 1
                            && !(event.modifiers & (Qt.ControlModifier | Qt.MetaModifier))
                            && typePaired(event.text)) {
                        event.accepted = true;
                        return;
                    }
                    if (event.key === Qt.Key_Backspace && event.modifiers === Qt.NoModifier
                            && selectionStart === selectionEnd && cursorPosition > 0) {
                        var pair = getText(cursorPosition - 1, cursorPosition + 1);
                        if (pair.length === 2 && AlibiEditing.isEmptyPair(pair.charAt(0), pair.charAt(1))) {
                            EditorMutations.replaceRange(editor, cursorPosition - 1, cursorPosition + 1, "");
                            event.accepted = true;
                            return;
                        }
                    }

                    var pageKey = event.key === Qt.Key_PageDown || event.key === Qt.Key_PageUp;
                    var documentEdgeKey = (event.key === Qt.Key_Home || event.key === Qt.Key_End)
                        && (event.modifiers & Qt.ControlModifier);
                    if (pageKey || documentEdgeKey)
                        scrollLinger.restart();

                    var returnKey = event.key === Qt.Key_Return || event.key === Qt.Key_Enter;
                    var commandModifier = event.modifiers & (Qt.ControlModifier | Qt.AltModifier | Qt.MetaModifier);
                    if (returnKey && !commandModifier) {
                        smartReturn(event.modifiers & Qt.ShiftModifier);
                        event.accepted = true;
                    } else if (event.matches(StandardKey.MoveToNextChar)) {
                        moveCursorVisibly(1);
                        event.accepted = true;
                    } else if (event.matches(StandardKey.MoveToPreviousChar)) {
                        moveCursorVisibly(-1);
                        event.accepted = true;
                    } else if (!commandModifier
                               && (event.key === Qt.Key_Tab || event.key === Qt.Key_Backtab)
                               && indentListItems(event.key === Qt.Key_Backtab
                                                  || (event.modifiers & Qt.ShiftModifier))) {
                        event.accepted = true;
                    } else if (event.key === Qt.Key_Up && event.modifiers === Qt.NoModifier
                               && noteTitle.shown
                               && cursorRectangle.y <= positionToRectangle(0).y) {
                        // Alibi: up from the first line goes on into the
                        // note's name, below where the caret was.
                        var column = cursorRectangle.x;
                        deselect();
                        noteTitle.forceActiveFocus();
                        noteTitle.deselect();
                        noteTitle.cursorPosition = noteTitle.positionAt(column);
                        event.accepted = true;
                    } else if (!commandModifier
                               && (event.key === Qt.Key_PageDown || event.key === Qt.Key_PageUp)) {
                        movePage(event.key === Qt.Key_PageDown ? 1 : -1,
                                 event.modifiers & Qt.ShiftModifier);
                        event.accepted = true;
                    }
                }

                // Alibi: an opening bracket or backtick brings its partner,
                // with the caret (or the selection) between them; a closing
                // one typed where it already stands steps over it.
                function typePaired(character) {
                    // "- [" becomes "- [ ] ", a todo ready for its words.
                    if (selectionStart === selectionEnd) {
                        var lineStart = rawText().lastIndexOf("\n", cursorPosition - 1) + 1;
                        var lineEnd = rawText().indexOf("\n", cursorPosition);
                        var before = getText(lineStart, cursorPosition);
                        var after = getText(cursorPosition, lineEnd < 0 ? length : lineEnd);
                        var box = AlibiEditing.todoBoxFor(character, before);
                        if (box !== "") {
                            EditorMutations.replaceRange(editor, cursorPosition, cursorPosition, box);
                            return true;
                        }
                        if (AlibiEditing.repeatsTodoBox(character, before, after))
                            return true;
                    }
                    var closing = AlibiEditing.closingFor(character);
                    if (selectionStart !== selectionEnd) {
                        if (closing === "")
                            return false;
                        var selected = getText(selectionStart, selectionEnd);
                        EditorMutations.replaceRange(editor, selectionStart, selectionEnd,
                                                     character + selected + closing,
                                                     1, 1 + selected.length);
                        return true;
                    }
                    var at = cursorPosition;
                    var next = getText(at, at + 1);
                    if (AlibiEditing.isClosing(character) && next === character) {
                        cursorPosition = at + 1;
                        return true;
                    }
                    if (!AlibiEditing.shouldPair(character, at > 0 ? getText(at - 1, at) : "", next))
                        return false;
                    EditorMutations.replaceRange(editor, at, at, character + closing, 1, 1);
                    return true;
                }

                // Alibi: the [[wiki link]] being typed at the caret (from
                // AlibiEditing.wikiLinkTyped), and the one Escape put away.
                property var linkTyped: null
                property int linkDismissed: -1
                property var linkTargets: []
                // The headings of the note a "[[Note#" names (this note's
                // when none is), looked up when the name changes.
                property string linkHeadingsNote: ""
                property var linkHeadings: []

                function updateLinkTyped() {
                    var typed = activeFocus && selectionStart === selectionEnd && win.vaultRef
                        ? AlibiEditing.wikiLinkTyped(rawText(), cursorPosition) : null;
                    if (typed && !linkTyped)
                        linkTargets = win.vaultRef.linkTargets();
                    if (!typed)
                        linkDismissed = -1;
                    if (typed && typed.heading !== null) {
                        var name = typed.name.trim();
                        if (name === "") {
                            linkHeadings = win.outlineRef ? win.outlineRef.headings(rawText()) : [];
                        } else if (name !== linkHeadingsNote || !linkTyped || linkTyped.heading === null) {
                            var path = win.vaultRef.resolveLink(name, win.vaultRef.pathFor(backend.fileUrl));
                            linkHeadings = path === "" ? [] : win.vaultRef.headingsOf(path);
                        }
                        linkHeadingsNote = name;
                    }
                    linkTyped = typed;
                }
                onCursorPositionChanged: {
                    Qt.callLater(updateLinkTyped);
                    // Alibi: a link's syntax shows while the caret is at it;
                    // a press on a link waits to see if it is a click.
                    if (!linkPressed) {
                        backend.setCaretPosition(cursorPosition);
                        webLinkMarksTimer.restart();
                    }
                }
                // Alibi: a press on a link, until it turns out a click (which
                // follows the link and leaves the caret where it was) or a drag.
                property bool linkPressed: false
                property int caretBeforeLinkPress: -1
                onActiveFocusChanged: {
                    Qt.callLater(updateLinkTyped);
                    // Alibi: back on the page, a panel opened for a visit closes.
                    if (activeFocus)
                        win.endVisits();
                }

                // What the picker offers: notes by name, or after a "#" the
                // headings of the note named (this one when none is).
                readonly property var linkEntries: {
                    if (!linkTyped)
                        return [];
                    if (linkTyped.heading === null)
                        return AlibiEditing.rankByName(linkTargets, linkTyped.name, 50).map(function(target) {
                            return { name: target.name, detail: target.folder, insert: target.insert };
                        });
                    return AlibiEditing.rankByName(linkHeadings.map(function(heading) {
                        return { name: heading.title, detail: "#".repeat(heading.level), insert: heading.title };
                    }), linkTyped.heading, 50);
                }

                // Puts the chosen name (or heading) in the link, closes it,
                // and leaves the caret after it.
                function chooseLink(entry) {
                    var typed = linkTyped;
                    if (!typed)
                        return;
                    var from = typed.heading === null ? typed.start : typed.start + typed.name.length + 1;
                    var at = cursorPosition;
                    var closed = getText(at, at + 2) === "]]";
                    EditorMutations.replaceRange(editor, from, closed ? at + 2 : at, entry.insert + "]]");
                    forceActiveFocus();
                }

                function handleLinkPickerKey(event) {
                    if (event.modifiers & (Qt.ControlModifier | Qt.AltModifier | Qt.MetaModifier))
                        return false;
                    switch (event.key) {
                    case Qt.Key_Up: linkPicker.move(-1); return true;
                    case Qt.Key_Down: linkPicker.move(1); return true;
                    case Qt.Key_Return:
                    case Qt.Key_Enter:
                    case Qt.Key_Tab: linkPicker.choose(); return true;
                    case Qt.Key_Escape: linkDismissed = linkTyped.start; return true;
                    }
                    return false;
                }

                // Escape goes to the picker before any window shortcut.
                Keys.onShortcutOverride: function(event) {
                    if (linkPicker.visible && event.key === Qt.Key_Escape)
                        event.accepted = true;
                }

                LinkPicker {
                    id: linkPicker
                    objectName: "linkPicker"
                    visible: editor.linkTyped !== null && editor.activeFocus
                             && editor.linkDismissed !== editor.linkTyped.start
                             && editor.linkEntries.length > 0
                    entries: editor.linkEntries
                    // Under the link's "[[", so it holds still while the name is typed.
                    x: Math.max(0, (editor.linkTyped ? editor.positionToRectangle(Math.max(0, editor.linkTyped.start - 2)).x
                                                     : editor.cursorRectangle.x) - 10)
                    // Below the caret's line, or above it near the window's bottom.
                    y: {
                        var below = editor.cursorRectangle.y + editor.cursorRectangle.height + 4;
                        var bottom = editor.mapToItem(null, 0, below).y + height;
                        return bottom < win.height - 8 ? below : editor.cursorRectangle.y - height - 4;
                    }
                    onChosen: (entry) => editor.chooseLink(entry)
                }

                onTextChanged: {
                    hoveredLinkUrl = "";
                    Qt.callLater(updateLinkTyped);
                    webLinkMarksTimer.restart();
                    if (win.searchUpdating)
                        return;
                    var contentChanged = backend.editorTextChanged();
                    if (win.searchOpen && contentChanged && !win.searchReplacing)
                        win.updateSearch(false);
                }

                Text {
                    anchors.left: parent.left
                    anchors.top: parent.top
                    text: "# " + qsTr("Start writing")
                    visible: editor.length === 0 && !editor.activeFocus
                    color: win.mutedColor
                    font.family: editor.font.family
                    font.pixelSize: editor.font.pixelSize
                    font.weight: editor.font.weight
                }

                property string hoveredLinkUrl: ""
                // Alibi: the note a [[wiki link]] under the pointer names, and
                // whether the vault has it yet.
                property string hoveredWikiLink: ""
                property bool hoveredWikiLinkExists: false
                onHoveredWikiLinkChanged: {
                    var name = hoveredWikiLink.split("#")[0].trim();
                    hoveredWikiLinkExists = name === "" || (win.vaultRef !== null
                        && win.vaultRef.resolveLink(name, win.vaultRef.pathFor(backend.fileUrl)) !== "");
                }
                property real linkHoverX: 0
                property real linkHoverY: 0
                // Alibi: over a link a click follows (not with Ctrl held,
                // which clicks into it instead).
                property bool linkReady: false

                function wikiLinkUnder(x, y) {
                    var position = characterUnder(x, y);
                    return position < 0 ? "" : backend.wikiLinkAt(position);
                }

                function linkUrlUnder(x, y) {
                    var position = characterUnder(x, y);
                    return position < 0 ? "" : backend.linkUrlAt(position);
                }

                // positionAt() snaps to the nearest caret, even past the end of a
                // line, so only count a character the pointer is inside: the one
                // on either side of that caret, whichever way the text runs.
                function characterUnder(x, y) {
                    var caret = positionAt(x, y);
                    for (var position = Math.max(0, caret - 1);
                         position <= caret && position < length; ++position) {
                        var box = positionToRectangle(position);
                        var next = positionToRectangle(position + 1);
                        // Only a line's last
                        // character needs an estimate.
                        var edge = next.y === box.y
                            ? next.x : box.x + writerFontMetrics.averageCharacterWidth;
                        if (y >= box.y && y < box.y + box.height
                                && x >= Math.min(box.x, edge) && x < Math.max(box.x, edge))
                            return position;
                    }
                    return -1;
                }

                // Alibi: where the todo box under the pointer starts (its
                // "["), or -1. Only the three characters of the box count,
                // measured as linkUrlUnder measures a link.
                function todoBoxUnder(x, y) {
                    var caret = positionAt(x, y);
                    // A box sits at the start of its line, so a short look
                    // back finds the line's start or rules the box out.
                    var from = Math.max(0, caret - 200);
                    var before = getText(from, caret);
                    var newline = before.lastIndexOf("\n");
                    if (newline < 0 && from > 0)
                        return -1;
                    var lineStart = from + newline + 1;
                    var line = getText(lineStart, Math.min(length, lineStart + 200)).split("\n")[0];
                    var match = line.match(/^(\s*(?:[-+*]|\d+[.)])\s+)\[[ xX]\](?=\s|$)/);
                    if (!match)
                        return -1;
                    var box = lineStart + match[1].length;
                    var first = positionToRectangle(box);
                    var last = positionToRectangle(box + 3);
                    if (last.y !== first.y)
                        return -1;
                    return y >= first.y && y < first.y + first.height && x >= first.x && x < last.x ? box : -1;
                }

                property bool overTodoBox: false

                MouseArea {
                    anchors.fill: parent
                    acceptedButtons: Qt.NoButton
                    hoverEnabled: true
                    cursorShape: editor.overTodoBox || editor.linkReady ? Qt.PointingHandCursor : Qt.IBeamCursor
                    onPositionChanged: (mouse) => {
                        editor.linkHoverX = mouse.x;
                        editor.linkHoverY = mouse.y;
                        editor.hoveredLinkUrl = editor.linkUrlUnder(mouse.x, mouse.y);
                        editor.hoveredWikiLink = editor.wikiLinkUnder(mouse.x, mouse.y);
                        editor.linkReady = !(mouse.modifiers & Qt.ControlModifier)
                            && (editor.hoveredLinkUrl !== "" || editor.hoveredWikiLink !== "");
                        editor.overTodoBox = editor.todoBoxUnder(mouse.x, mouse.y) >= 0;
                    }
                    onExited: {
                        editor.hoveredLinkUrl = "";
                        editor.hoveredWikiLink = "";
                        editor.linkReady = false;
                        editor.overTodoBox = false;
                    }
                }

                // Alibi: a right click opens the page's menu, the caret moved
                // there first unless it lands in the selection.
                TapHandler {
                    objectName: "pageMenuOpener"
                    acceptedButtons: Qt.RightButton
                    onTapped: function(point) {
                        var x = point.position.x, y = point.position.y;
                        var at = editor.positionAt(x, y);
                        if (at < editor.selectionStart || at > editor.selectionEnd
                                || editor.selectionStart === editor.selectionEnd)
                            editor.cursorPosition = at;
                        editor.forceActiveFocus();
                        win.openPageMenu(editor.mapToItem(null, x, y));
                    }
                }

                // Alibi: a click on a todo's box ticks or unticks it, and a
                // click on a link follows it: a web address to the browser, a
                // [[wiki link]] to its note. A drag still selects, and
                // Ctrl+click only puts the caret, for writing in a link.
                TapHandler {
                    objectName: "linkFollower"
                    acceptedButtons: Qt.LeftButton
                    acceptedModifiers: Qt.NoModifier
                    // Pressed on a link: its syntax stays hidden, so the line
                    // doesn't shift under the pointer before the click lands.
                    onPressedChanged: {
                        if (pressed) {
                            var x = point.position.x, y = point.position.y;
                            if (editor.wikiLinkUnder(x, y) !== "" || editor.linkUrlUnder(x, y) !== "") {
                                editor.caretBeforeLinkPress = editor.cursorPosition;
                                editor.linkPressed = true;
                            }
                        } else if (editor.linkPressed) {
                            Qt.callLater(function() {
                                editor.linkPressed = false;
                                backend.setCaretPosition(editor.cursorPosition);
                                webLinkMarksTimer.restart();
                            });
                        }
                    }
                    onTapped: function(point) {
                        var x = point.position.x, y = point.position.y;
                        var box = editor.todoBoxUnder(x, y);
                        if (box >= 0) {
                            var text = backend.documentText();
                            var lines = text.split("\n");
                            var changed = lines.slice();
                            var line = win.lineIndexAt(text, box);
                            changed[line] = AlibiEditing.toggleTodo(lines[line]);
                            win.settleTodoLines(lines, changed, -1, -1);
                            return;
                        }
                        var wiki = editor.wikiLinkUnder(x, y);
                        var url = wiki === "" ? editor.linkUrlUnder(x, y) : "";
                        if (wiki === "" && url === "")
                            return;
                        // A click on a link only follows it: the caret stays
                        // where the writer left it.
                        if (editor.linkPressed && editor.caretBeforeLinkPress >= 0)
                            editor.cursorPosition = Math.min(editor.caretBeforeLinkPress, editor.length);
                        if (wiki !== "")
                            win.followWikiLink(wiki);
                        else
                            win.followLink(url);
                    }
                }

                // Alibi: on links whose syntax is hidden, a ↗ after one to the
                // web (so a link out of Alibi reads apart from one to a note)
                // and a › between a note and its heading, each on a character
                // the highlighter keeps clear for it.
                property var webLinkMarks: []
                property int layoutRevision: 0
                function updateWebLinkMarks() {
                    webLinkMarks = backend.linkMarks();
                    ++layoutRevision;
                }
                Timer {
                    id: webLinkMarksTimer
                    interval: 0
                    onTriggered: editor.updateWebLinkMarks()
                }
                onContentHeightChanged: webLinkMarksTimer.restart()
                onWidthChanged: webLinkMarksTimer.restart()
                Repeater {
                    model: editor.webLinkMarks
                    delegate: Text {
                        required property var modelData
                        readonly property rect box: {
                            editor.layoutRevision;
                            return editor.positionToRectangle(modelData.position);
                        }
                        objectName: "linkMark"
                        x: box.x
                        y: box.y
                        width: Math.max(1, editor.positionToRectangle(modelData.position + 1).x - box.x)
                        height: box.height
                        text: modelData.glyph
                        color: modelData.glyph === "\u2197" ? win.linkColor : Qt.alpha(win.linkColor, 0.7)
                        font.family: editor.font.family
                        font.pixelSize: Math.round(editor.font.pixelSize * 0.8)
                        horizontalAlignment: Text.AlignHCenter
                        verticalAlignment: Text.AlignVCenter
                    }
                }

                ToolTip {
                    visible: editor.hoveredLinkUrl.length > 0 || editor.hoveredWikiLink.length > 0
                    x: editor.linkHoverX + 12
                    y: editor.linkHoverY + 20
                    contentItem: Column {
                        spacing: 2
                        Label {
                            objectName: "linkTooltipText"
                            width: Math.min(implicitWidth, win.width - 56)
                            // A destination is document text; AutoText would render
                            // one that looks like HTML instead of showing it.
                            textFormat: Text.PlainText
                            text: editor.hoveredWikiLink !== ""
                                ? (editor.hoveredWikiLinkExists ? editor.hoveredWikiLink
                                                                : qsTr("%1 (a new note)").arg(editor.hoveredWikiLink))
                                : editor.hoveredLinkUrl
                            font.family: backend.editorFont
                            font.pixelSize: win.scaledSize(12)
                            elide: Text.ElideMiddle
                        }
                        Label {
                            objectName: "linkTooltipHint"
                            textFormat: Text.PlainText
                            text: qsTr("Click to open, Ctrl+click to edit")
                            color: win.mutedColor
                            font.pixelSize: win.scaledSize(11)
                        }
                    }
                    width: Math.min(implicitWidth, win.width - 32)
                }

                Component.onCompleted: {
                    backend.attachDocument(textDocument);
                    forceActiveFocus();
                }
            }
        }

        // Alibi: the page's whole column, margins and footer included, under
        // the tabs: the pointer anywhere on it shows the page's scroll bar,
        // and the wheel anywhere on it scrolls the note. Above the page, so
        // neither the text nor the bar keeps the pointer from it, but it
        // takes no clicks; the search pane and the panels' edges stay on top.
        Item {
            id: pageArea
            objectName: "pageArea"
            x: win.sidebarWidth
            y: win.tabBarHeight
            width: parent.width - win.sidebarWidth - win.outlineWidth
            height: parent.height - win.tabBarHeight
            visible: !win.noNoteOpen

            WheelHandler {
                // Wayland compositors route every pointer's scroll through
                // one seat device that Qt classifies as a touchpad, so the
                // device type cannot tell a mouse wheel from two-finger
                // scrolling. Alibi: nor can pixelDelta, which Hyprland sets
                // for a wheel notch too (15px, next to 120 of angleDelta),
                // so a notch crawled. Fingers scroll in phases (begin,
                // update, end); a wheel notch comes with none.
                target: null
                enabled: !win.noNoteOpen
                acceptedDevices: PointerDevice.Mouse | PointerDevice.TouchPad
                onWheel: function(wheel) {
                    if (wheel.modifiers & Qt.ControlModifier) {
                        editorFlick.zoomByWheel(wheel);
                        wheel.accepted = true;
                        return;
                    }

                    scrollLinger.restart();
                    if (win.fingerScroll(wheel))
                        editorFlick.scrollTo(editorFlick.clampContentY(editorFlick.contentY - wheel.pixelDelta.y));
                    else
                        editorFlick.scrollByWheel(wheel);
                    wheel.accepted = true;
                }
            }
        }

        Row {
            id: footerStatus
            anchors.left: parent.left
            anchors.bottom: parent.bottom
            anchors.leftMargin: 12 + win.sidebarWidth
            anchors.bottomMargin: 10
            spacing: win.scaledSize(12)

            // Alibi: no Save, Open or Font buttons. Saving is automatic,
            // notes open from the sidebar, and the font is on Ctrl+Shift+F.
            // News ("Saved", "Opened") fades after a few seconds; a problem
            // stays, in the warning colour, until something replaces it.
            Label {
                id: statusLabel
                objectName: "statusLabel"
                property bool fresh: false
                text: backend.status
                color: backend.statusProblem ? theme.yellow : win.mutedColor
                opacity: backend.statusProblem || fresh ? 1 : 0
                Behavior on opacity { NumberAnimation { duration: 400 } }
                font.family: theme.fontFamily
                font.pixelSize: win.chromeSize(12)
                visible: text !== ""
                elide: Text.ElideRight
                width: Math.min(360, win.width / 3)
                anchors.verticalCenter: parent.verticalCenter

                Timer {
                    id: statusFade
                    interval: 4000
                    onTriggered: statusLabel.fresh = false
                }
                Connections {
                    target: backend
                    function onStatusChanged() {
                        statusLabel.fresh = true;
                        statusFade.restart();
                    }
                }
            }
        }

        FontPicker {
            id: fontPicker
            objectName: "fontPicker"
            // Above the footer's start; a popup is not mirrored with its
            // parent, so it opens towards the window's middle.
            parent: footerStatus
            x: Qt.application.layoutDirection === Qt.RightToLeft ? footerStatus.width - width + 8 : -8
            y: -height - 10
            width: win.scaledSize(320)
            maximumHeight: Math.min(win.scaledSize(440), win.height - 80)
            fonts: backend.availableFonts
            currentFont: backend.editorFont
            defaultFont: "IBM Plex Mono"
            textScale: win.textScale
            panelColor: win.pageColor
            textColor: win.textColor
            mutedColor: win.mutedColor
            highlightColor: backend.themeAccent
            onFontChosen: function(family) { backend.editorFont = family; }
            onClosed: editor.forceActiveFocus()
        }

        // Alibi: the page's right-click menu, in Folio's look: the clipboard
        // as a row of buttons, then the inline styles, then what the line is. A ✓ marks what is
        // so at the caret already; choosing it takes it away again.
        UiMenu {
            id: pageMenu
            objectName: "pageMenu"
            ticks: true
            // What is so at the caret, read as the menu opens.
            property var kind: ({ heading: 0, list: "", quote: false })
            property bool inFence: false
            property bool selected: false
            property var styled: ({})

            onAboutToShow: {
                var text = backend.documentText();
                var position = editor.cursorPosition;
                var lineStart = text.lastIndexOf("\n", position - 1) + 1;
                var lineEnd = text.indexOf("\n", position);
                var line = text.slice(lineStart, lineEnd < 0 ? text.length : lineEnd);
                var lines = text.split("\n");
                inFence = AlibiEditing.fenceAround(lines, win.lineIndexAt(text, position)) !== null;
                kind = AlibiEditing.lineKind(line);
                selected = editor.selectionStart !== editor.selectionEnd;
                var has = function(span) { return span !== null && span !== undefined && span.start !== undefined; };
                styled = {
                    bold: has(backend.emphasisSpanAt(position, "**")),
                    italic: has(backend.emphasisSpanAt(position, "*")),
                    strike: has(backend.emphasisSpanAt(position, "~~")),
                    code: has(win.codeSpanAtCaret())
                };
            }
            onClosed: editor.forceActiveFocus()

            // The clipboard as a row of buttons, above the styles. Out of
            // the arrow keys' way: Ctrl+X, C and V do the same.
            Item {
                id: clipboardRow
                width: pageMenu.availableWidth
                implicitWidth: 3 * Math.round(36 * theme.textScale) + 16
                implicitHeight: Math.round(36 * theme.textScale) + 8

                Row {
                    anchors.fill: parent
                    anchors.leftMargin: 4
                    anchors.rightMargin: 4
                    anchors.topMargin: 2
                    anchors.bottomMargin: 6

                    component ClipButton: IconButton {
                        width: (clipboardRow.width - 8) / 3
                        height: parent.height
                    }
                    ClipButton {
                        objectName: "menuCut"
                        glyph: "cut"
                        text: qsTr("Cut") + "  (Ctrl+X)"
                        enabled: pageMenu.selected
                        onClicked: { editor.cut(); pageMenu.close(); }
                    }
                    ClipButton {
                        objectName: "menuCopy"
                        glyph: "copy"
                        text: qsTr("Copy") + "  (Ctrl+C)"
                        enabled: pageMenu.selected
                        onClicked: { editor.copy(); pageMenu.close(); }
                    }
                    ClipButton {
                        objectName: "menuPaste"
                        glyph: "paste"
                        text: qsTr("Paste") + "  (Ctrl+V)"
                        enabled: editor.canPaste
                        onClicked: {
                            pageMenu.close();
                            if (!editor.pasteClipboardUrlAsMarkdownLink())
                                editor.pasteClipboardAsPlainText();
                        }
                    }
                }
            }
            UiMenuLine {}
            UiMenuItem {
                text: qsTr("Bold")
                keys: "Ctrl+B"
                ticked: pageMenu.styled.bold === true
                enabled: !pageMenu.inFence
                onTriggered: editor.wrapSelection("**")
            }
            UiMenuItem {
                text: qsTr("Italic")
                keys: "Ctrl+I"
                ticked: pageMenu.styled.italic === true
                enabled: !pageMenu.inFence
                onTriggered: editor.wrapSelection("*")
            }
            UiMenuItem {
                text: qsTr("Strikethrough")
                keys: "Ctrl+Shift+X"
                ticked: pageMenu.styled.strike === true
                enabled: !pageMenu.inFence
                onTriggered: editor.wrapSelection("~~")
            }
            UiMenuItem {
                text: qsTr("Code")
                ticked: pageMenu.styled.code === true
                enabled: !pageMenu.inFence
                onTriggered: editor.wrapSelection("`")
            }
            UiMenuItem {
                text: qsTr("Link…")
                keys: "Ctrl+K"
                enabled: !pageMenu.inFence
                onTriggered: editor.insertLink()
            }
            UiMenuItem {
                text: qsTr("Link to a note…")
                keys: "[["
                shown: win.vaultRef !== null
                enabled: !pageMenu.inFence
                onTriggered: win.insertWikiLink()
            }
            UiMenuLine {}
            UiMenuItem {
                text: qsTr("Bullet list")
                enabled: !pageMenu.inFence
                ticked: pageMenu.kind.list === "bullet"
                onTriggered: win.turnLines("bullet")
            }
            UiMenuItem {
                text: qsTr("Numbered list")
                enabled: !pageMenu.inFence
                ticked: pageMenu.kind.list === "numbered"
                onTriggered: win.turnLines("numbered")
            }
            UiMenuItem {
                text: qsTr("Todo")
                enabled: !pageMenu.inFence
                ticked: pageMenu.kind.list === "todo"
                onTriggered: win.turnLines("todo")
            }
            UiMenuItem {
                text: qsTr("Quote")
                enabled: !pageMenu.inFence
                ticked: pageMenu.kind.quote
                onTriggered: win.turnLines("quote")
            }
            UiMenuItem {
                text: qsTr("Code block")
                ticked: pageMenu.inFence
                onTriggered: win.toggleCodeBlock()
            }
        }

        // Alibi: in the outline's foot while the outline is shown; here
        // only when it isn't.
        Label {
            id: wordCountLabel
            anchors.right: parent.right
            anchors.bottom: parent.bottom
            anchors.rightMargin: 12 + win.outlineWidth
            anchors.bottomMargin: 10
            text: qsTr("%n Words", "", backend.wordCount)
            visible: !win.noNoteOpen && !win.outlineShown
            color: win.mutedColor
            font.family: theme.fontFamily
            font.pixelSize: win.chromeSize(12)
        }

        Pane {
            anchors.top: parent.top
            anchors.left: parent.left
            anchors.right: parent.right
            anchors.topMargin: 12 + win.tabBarHeight
            anchors.leftMargin: 12 + win.sidebarWidth
            anchors.rightMargin: 12 + win.outlineWidth
            height: win.scaledSize(win.replaceOpen ? 104 : 56)
            visible: win.searchOpen
            z: 10
            leftPadding: 16
            rightPadding: 8
            topPadding: 0
            bottomPadding: 0
            Material.elevation: 8
            // Reaches here from either field or the buttons beside them.
            Keys.onEscapePressed: function(event) {
                win.closeSearch();
                event.accepted = true;
            }

            // Alibi: the page with an accent edge, as Omarchy's menus are.
            background: Rectangle {
                color: win.pageColor
                border.color: theme.accent
                border.width: 1
                radius: Math.min(6, theme.radius)
            }

            RowLayout {
                anchors.fill: parent
                spacing: 8

                Item {
                    Layout.fillWidth: true
                    Layout.fillHeight: true

                    TextInput {
                        id: searchField
                        objectName: "searchField"
                        anchors.left: parent.left
                        anchors.right: parent.right
                        anchors.top: parent.top
                        height: win.replaceOpen ? parent.height / 2 : parent.height
                        verticalAlignment: TextInput.AlignVCenter
                        selectByMouse: true
                        activeFocusOnTab: true
                        color: win.textColor
                        selectionColor: win.selectionFill
                        selectedTextColor: win.selectionTextColor
                        font.pixelSize: win.scaledSize(17)
                        clip: true
                        onTextChanged: searchDelay.restart()
                        Keys.onReturnPressed: function(event) {
                            win.moveSearch((event.modifiers & Qt.ShiftModifier) ? -1 : 1);
                            event.accepted = true;
                        }
                    }

                    TextInput {
                        id: replaceField
                        objectName: "replaceField"
                        anchors.left: parent.left
                        anchors.right: parent.right
                        anchors.bottom: parent.bottom
                        height: parent.height / 2
                        visible: win.replaceOpen
                        verticalAlignment: TextInput.AlignVCenter
                        selectByMouse: true
                        activeFocusOnTab: true
                        clip: true
                        color: win.textColor
                        selectionColor: win.selectionFill
                        selectedTextColor: win.selectionTextColor
                        font.pixelSize: win.scaledSize(17)
                        Keys.onReturnPressed: replaceCurrentButton.clicked()
                    }

                    Label {
                        anchors.verticalCenter: replaceField.verticalCenter
                        text: qsTr("Replace with")
                        visible: win.replaceOpen && replaceField.text.length === 0
                        color: win.mutedColor
                        font.pixelSize: win.scaledSize(17)
                    }

                    Label {
                        anchors.verticalCenter: searchField.verticalCenter
                        text: qsTr("Find")
                        visible: searchField.text.length === 0
                        color: win.mutedColor
                        font.pixelSize: win.scaledSize(17)
                    }
                }

                Label {
                    Layout.preferredWidth: win.scaledSize(58)
                    Layout.fillHeight: true
                    horizontalAlignment: Text.AlignHCenter
                    verticalAlignment: Text.AlignVCenter
                    text: win.searchMatches.length === 0
                        ? "0/0"
                        : (win.searchMatchIndex + 1) + "/" + win.searchMatches.length
                    color: win.darkMode ? win.textColor : "#62635f"
                    font.pixelSize: win.scaledSize(16)
                }

                Button {
                    id: replaceCurrentButton
                    objectName: "replaceButton"
                    visible: win.replaceOpen
                    text: qsTr("Replace")
                    onClicked: {
                        win.flushSearch();
                        if (win.searchMatchIndex < 0) return;
                        var start = win.searchMatches[win.searchMatchIndex];
                        var inserted;
                        win.searchReplacing = true;
                        try {
                            inserted = EditorMutations.replaceRange(editor, start,
                                                                    start + searchField.text.length,
                                                                    replaceField.text);
                        } finally {
                            win.searchReplacing = false;
                        }
                        // Carry on past what was just written, so a replacement
                        // the query also matches is not found again.
                        win.searchMatches = backend.searchMatches(searchField.text);
                        win.searchMatchIndex = win.matchAtOrAfter(start + inserted.length);
                        win.showSearchMatch(true);
                    }
                }

                Button {
                    objectName: "replaceAllButton"
                    visible: win.replaceOpen
                    text: qsTr("All")
                    onClicked: {
                        win.flushSearch();
                        var query = searchField.text;
                        if (query.length === 0 || win.searchMatches.length === 0) return;
                        backend.replaceAll(query, replaceField.text);
                    }
                }

                Rectangle {
                    Layout.preferredWidth: 1
                    Layout.preferredHeight: 34
                    color: win.darkMode ? "#6f6f62" : "#d5d56e"
                }

                SearchIconButton {
                    iconName: "up"
                    iconColor: win.darkMode ? win.textColor : "#62635f"
                    onClicked: win.moveSearch(-1)
                }

                SearchIconButton {
                    iconName: "down"
                    iconColor: win.darkMode ? win.textColor : "#62635f"
                    onClicked: win.moveSearch(1)
                }

                SearchIconButton {
                    iconName: "close"
                    iconColor: win.darkMode ? win.textColor : "#62635f"
                    onClicked: win.closeSearch()
                }
            }
        }
    }

    Component.onCompleted: {
        var geometry = backend.windowGeometry();
        if (geometry.x >= 0) x = geometry.x;
        if (geometry.y >= 0) y = geometry.y;
        width = geometry.width;
        height = geometry.height;
        if (geometry.maximized) showMaximized();
    }

    Component.onDestruction: {
        if (lastWindowVisibility !== Window.FullScreen)
            backend.saveWindowGeometry(x, y, width, height, lastWindowVisibility === Window.Maximized);
    }

}
