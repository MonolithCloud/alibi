import QtQuick
import QtQuick.Controls
import QtQuick.Controls.Material
import QtQuick.Layouts

// The vault's notes and folders, on the left of the window, drawn as Folio
// draws its folders: line glyphs, the open note in a wash of the accent, the
// keyboard's row ringed. The tree comes from the Vault model as flat rows, so
// the keyboard walks it like a list: Up and Down move, Right and Left open and
// close folders, Enter opens a note.
FocusScope {
    id: root
    objectName: "vaultSidebar"

    // The sync tool behind the vault, or null when there is none.
    property var sync: null
    property var vault
    // The note in the editor, which the tree keeps selected.
    property string currentPath: ""

    // newTab: Ctrl+click, a middle click or Ctrl+Enter, as in a browser.
    signal openRequested(string path, bool newTab)
    signal createdNote(string path)
    signal renamed(string oldPath, string newPath)
    signal trashed(string path)
    signal doneWithKeyboard()
    signal settingsRequested()
    signal openFileRequested()
    signal copyIntoVaultRequested(string path)

    // Files open in tabs that live outside the vault: edited and saved where
    // they are, but not synced. They are listed above the tree, each with a
    // way to copy it in.
    property var outsidePaths: []

    // Asked before a rename or a removal, so the open note's unsaved words
    // are written to the file that is about to move. False stops the change.
    property var prepareChange: function() { return true; }

    // The selected row's roles (name, path, folder, expanded...), or an empty object.
    readonly property var selected: vault && vault.revision >= 0 ? vault.entryAt(tree.currentIndex) : ({})
    readonly property string selectedPath: selected.path || ""
    readonly property bool editing: renameDialog.opened || trashDialog.opened

    function scaled(pixels) {
        return Math.max(1, Math.round(pixels * theme.textScale));
    }

    function displayName(name, folder) {
        return folder ? name : name.replace(/\.md$/i, "");
    }

    function focusTree() {
        // Alibi: on the open note's row, as the outline starts on the
        // heading being written; the first row when the note isn't listed.
        var open = vault.rowOf(root.currentPath);
        if (open >= 0)
            tree.currentIndex = open;
        else if (tree.currentIndex < 0 && tree.count > 0)
            tree.currentIndex = 0;
        // Alibi: in view, however the list was scrolled with the mouse.
        if (tree.currentIndex >= 0)
            tree.positionViewAtIndex(tree.currentIndex, ListView.Contain);
        tree.forceActiveFocus();
    }

    function selectPath(path) {
        var row = vault ? vault.rowOf(path) : -1;
        if (row >= 0)
            tree.currentIndex = row;
    }

    function newNote() {
        // Alibi: a draft, written once something is in it.
        var path = vault.newNotePath(vault.folderFor(root.selectedPath || root.currentPath));
        if (path !== "")
            root.createdNote(path);
    }

    function newFolder() {
        var path = vault.createFolder(vault.folderFor(root.selectedPath || root.currentPath));
        if (path !== "") {
            selectPath(path);
            renameDialog.ask(path, true);
        }
    }

    function renameSelected() {
        if (root.selectedPath !== "" && root.prepareChange())
            renameDialog.ask(root.selectedPath, root.selected.folder);
    }

    function trashSelected() {
        if (root.selectedPath !== "" && root.prepareChange())
            trashDialog.ask(root.selectedPath, root.selected.name, root.selected.folder);
    }

    // Moves a dragged note or folder into a folder ("" for the vault's top).
    function moveEntry(path, folder) {
        if (!root.prepareChange())
            return;
        var moved = vault.move(path, folder);
        if (moved !== "" && moved !== path) {
            root.selectPath(moved);
            root.renamed(path, moved);
        }
    }

    // The folder a drop on this row moves into: the folder itself, or the
    // folder a note sits in ("" for the vault's top level).
    function dropFolderFor(entryPath, folder) {
        if (folder)
            return entryPath;
        var parent = entryPath.substring(0, entryPath.lastIndexOf("/"));
        return parent === vault.path ? "" : parent;
    }

    function folderName(folder) {
        return folder === "" ? vault.path.split("/").pop() : folder.split("/").pop();
    }

    function activate(row, newTab) {
        var entry = vault.entryAt(row);
        if (entry.folder)
            vault.setExpanded(entry.path, !entry.expanded);
        else if (entry.path)
            root.openRequested(entry.path, newTab === true);
    }

    onCurrentPathChanged: {
        if (vault)
            vault.reveal(currentPath);
        selectPath(currentPath);
    }

    // A rescan that changes the tree rebuilds the rows; keep the selection
    // on the same note or folder rather than on the same row number.
    Connections {
        target: root.vault
        property string keep: ""
        function onModelAboutToBeReset() { keep = root.selectedPath || root.currentPath; }
        function onModelReset() { root.selectPath(keep); }
    }

    Rectangle {
        anchors.fill: parent
        color: theme.background
    }

    ColumnLayout {
        anchors.fill: parent
        spacing: 0

        ColumnLayout {
            id: outsideSection
            objectName: "outsideSection"
            Layout.fillWidth: true
            Layout.topMargin: 14
            visible: root.outsidePaths.length > 0
            spacing: 1

            UiText {
                Layout.leftMargin: 26
                Layout.bottomMargin: 6
                text: qsTr("Outside the vault")
                color: theme.secondaryForeground
                size: 11
                font.letterSpacing: 1.3
                font.capitalization: Font.AllUppercase
            }

            Repeater {
                model: root.outsidePaths

                delegate: Item {
                    id: outsideRow
                    required property string modelData
                    readonly property bool open: modelData === root.currentPath
                    objectName: "outsideRow"
                    Layout.fillWidth: true
                    Layout.preferredHeight: root.scaled(32)

                    Rectangle {
                        anchors.fill: parent
                        anchors.leftMargin: 12
                        anchors.rightMargin: 12
                        radius: Math.min(4, theme.radius)
                        color: outsideRow.open ? Qt.alpha(theme.accent, 0.18)
                             : outsideHover.hovered ? Qt.alpha(theme.foreground, 0.06)
                             : "transparent"

                        HoverHandler { id: outsideHover }
                        TapHandler {
                            onTapped: root.openRequested(outsideRow.modelData, false)
                        }
                        UiToolTip {
                            visible: outsideHover.hovered && !copyButton.hovered
                            text: outsideRow.modelData
                        }

                        RowLayout {
                            anchors.fill: parent
                            anchors.leftMargin: 14 + root.scaled(12) + 6
                            anchors.rightMargin: 2
                            spacing: 6

                            UiText {
                                Layout.fillWidth: true
                                text: root.displayName(outsideRow.modelData.split("/").pop(), false)
                                color: outsideRow.open ? theme.accent : theme.foreground
                                elide: Text.ElideRight
                            }

                            BareButton {
                                id: copyButton
                                objectName: "copyIntoVaultButton"
                                glyph: "vault-in"
                                glyphSize: 15
                                implicitWidth: root.scaled(28)
                                implicitHeight: root.scaled(28)
                                text: qsTr("Copy into vault")
                                onClicked: root.copyIntoVaultRequested(outsideRow.modelData)
                            }
                        }
                    }
                }
            }

            // The line between these and the vault's own notes.
            Rectangle {
                Layout.fillWidth: true
                Layout.leftMargin: 12
                Layout.rightMargin: 12
                Layout.topMargin: 8
                Layout.preferredHeight: 1
                color: Qt.alpha(theme.foreground, 0.12)
            }
        }

        Item {
            Layout.fillWidth: true
            Layout.fillHeight: true

            // A drop on the empty space under the notes moves to the top level.
            DropArea {
                id: topDrop
                anchors.fill: parent
                keys: ["alibi/vault-entry"]
                onEntered: dragProxy.target = ""
            }

            ListView {
                id: tree
                objectName: "vaultTree"
                anchors.fill: parent
                anchors.topMargin: 12
                anchors.bottomMargin: panelFooter.height + 24
                clip: true
                model: root.vault
                currentIndex: -1
                spacing: 1
                boundsBehavior: Flickable.StopAtBounds
                highlightMoveDuration: 0
                ScrollBar.vertical: UiScrollBar { objectName: "treeScrollBar" }

                Keys.onPressed: function(event) {
                    var item = root.selected;
                    if (event.key === Qt.Key_Return || event.key === Qt.Key_Enter || event.key === Qt.Key_Space) {
                        root.activate(currentIndex, (event.modifiers & Qt.ControlModifier) !== 0);
                    } else if (event.key === Qt.Key_Right && item.folder && !item.expanded) {
                        root.vault.setExpanded(item.path, true);
                    } else if (event.key === Qt.Key_Left && item.folder && item.expanded) {
                        root.vault.setExpanded(item.path, false);
                    } else if (event.key === Qt.Key_F2) {
                        root.renameSelected();
                    } else if (event.key === Qt.Key_Delete) {
                        root.trashSelected();
                    } else if (event.key === Qt.Key_Escape) {
                        root.doneWithKeyboard();
                    } else {
                        return;
                    }
                    event.accepted = true;
                }

                // A full-width item, so the row can sit inset from the edges
                // as Folio's rows do.
                delegate: Item {
                    id: row
                    required property int index
                    required property string name
                    required property string path
                    required property bool folder
                    required property int depth
                    required property bool expanded
                    required property string conflictOf
                    required property int conflicts
                    required property var modified

                    readonly property bool open: path === root.currentPath
                    readonly property bool keyed: ListView.isCurrentItem && tree.activeFocus
                    readonly property bool conflict: conflictOf !== ""
                    readonly property string dropFolder: root.dropFolderFor(path, folder)
                    // Lit while something dragged would land in this folder.
                    readonly property bool dropLit: dragProxy.active && folder && dragProxy.target === path

                    width: ListView.view.width
                    height: root.scaled(32)

                    Rectangle {
                        anchors.fill: parent
                        anchors.leftMargin: 12
                        anchors.rightMargin: 12
                        radius: Math.min(4, theme.radius)
                        color: row.open || row.dropLit ? Qt.alpha(theme.accent, 0.18)
                             : rowHover.hovered && !dragProxy.active ? Qt.alpha(theme.foreground, 0.06)
                             : "transparent"
                        border.width: row.dropLit ? 2 : row.keyed ? 1 : 0
                        border.color: theme.accent
                        opacity: dragProxy.active && dragProxy.path === row.path ? 0.4 : 1

                        HoverHandler { id: rowHover }

                        RowLayout {
                            anchors.fill: parent
                            anchors.leftMargin: 14 + row.depth * root.scaled(16)
                            anchors.rightMargin: 10
                            spacing: 6

                            // A folder opens and closes on its arrow; notes
                            // keep the space, so names line up.
                            Item {
                                Layout.preferredWidth: root.scaled(12)
                                Layout.preferredHeight: root.scaled(12)
                                Glyph {
                                    anchors.centerIn: parent
                                    visible: row.folder
                                    name: row.expanded ? "down" : "forward"
                                    size: 12
                                    color: theme.secondaryForeground
                                }
                            }

                            // Only a conflict copy carries a sign; the arrow
                            // already tells a folder from a note.
                            Glyph {
                                visible: row.conflict
                                name: "warning"
                                size: 14
                                color: theme.yellow
                            }

                            UiText {
                                Layout.fillWidth: true
                                text: row.conflict
                                    ? qsTr("Other version, %1").arg(row.modified.toLocaleString(Qt.locale(), Locale.ShortFormat))
                                    : root.displayName(row.name, row.folder)
                                color: row.conflict ? theme.yellow
                                     : row.open ? theme.accent
                                     : theme.foreground
                                elide: Text.ElideRight
                            }

                            // A note with conflict copies says so even while
                            // the copies are scrolled out of view.
                            Glyph {
                                visible: row.conflicts > 0
                                name: "warning"
                                size: 13
                                color: theme.yellow
                            }
                            UiText {
                                visible: row.conflicts > 0
                                text: row.conflicts
                                color: theme.yellow
                                size: 12
                            }
                        }
                    }

                    DropArea {
                        anchors.fill: parent
                        keys: ["alibi/vault-entry"]
                        onEntered: {
                            dragProxy.target = row.dropFolder;
                            // A closed folder held under the pointer opens,
                            // so a note can go deeper, as Folio springs open.
                            if (row.folder && !row.expanded)
                                springOpen.restart();
                        }
                        onExited: springOpen.stop()
                        Timer {
                            id: springOpen
                            interval: 700
                            onTriggered: root.vault.setExpanded(row.path, true)
                        }
                    }

                    MouseArea {
                        id: rowMouse
                        property bool dragged: false
                        anchors.fill: parent
                        acceptedButtons: Qt.LeftButton | Qt.RightButton | Qt.MiddleButton
                        // A row dragged past a few pixels moves to another folder.
                        drag.target: row.conflict ? null : dragProxy
                        drag.threshold: 6
                        preventStealing: true
                        onPressed: function(mouse) {
                            dragged = false;
                            if (mouse.button !== Qt.LeftButton)
                                return;
                            var at = row.mapToItem(root, 0, 0);
                            dragProxy.x = at.x + 12;
                            dragProxy.y = at.y;
                            dragProxy.Drag.hotSpot.x = mouse.x - 12;
                            dragProxy.Drag.hotSpot.y = mouse.y;
                            dragProxy.path = row.path;
                            dragProxy.label = root.displayName(row.name, row.folder);
                            dragProxy.folder = row.folder;
                            dragProxy.target = row.dropFolder;
                        }
                        drag.onActiveChanged: {
                            if (drag.active) {
                                dragged = true;
                                dragProxy.dragging = true;
                            }
                        }
                        onReleased: function(mouse) {
                            if (!dragged)
                                return;
                            var path = dragProxy.path;
                            var target = dragProxy.target;
                            // Let go outside the tree, nothing moves.
                            var at = rowMouse.mapToItem(tree, mouse.x, mouse.y);
                            var inside = at.x >= 0 && at.x < tree.width && at.y >= 0 && at.y < tree.height;
                            dragProxy.dragging = false;
                            dragProxy.path = "";
                            if (inside)
                                root.moveEntry(path, target);
                        }
                        onCanceled: {
                            dragProxy.dragging = false;
                            dragProxy.path = "";
                        }
                        onClicked: function(mouse) {
                            if (dragged)
                                return;
                            tree.currentIndex = row.index;
                            if (mouse.button === Qt.RightButton) {
                                contextMenu.popup();
                                return;
                            }
                            root.activate(row.index, mouse.button === Qt.MiddleButton
                                                     || (mouse.modifiers & Qt.ControlModifier) !== 0);
                        }
                    }
                }

                // An empty vault says what to do, never a blank pane.
                UiText {
                    anchors.centerIn: parent
                    width: parent.width - 48
                    visible: tree.count === 0
                    horizontalAlignment: Text.AlignHCenter
                    wrapMode: Text.Wrap
                    color: theme.secondaryForeground
                    text: !root.vault ? ""
                        : root.vault.problem === "missing" ? qsTr("The vault folder %1 doesn't exist.").arg(root.vault.path)
                        : root.vault.problem === "notFolder" ? qsTr("%1 is a file, not a folder.").arg(root.vault.path)
                        : root.vault.problem === "notWritable" ? qsTr("Alibi can't write to %1.").arg(root.vault.path)
                        : qsTr("No notes yet. Press Ctrl+N to start one.")
                }

                PlainButton {
                    objectName: "createVaultButton"
                    anchors.horizontalCenter: parent.horizontalCenter
                    anchors.top: parent.verticalCenter
                    anchors.topMargin: root.scaled(48)
                    visible: root.vault && root.vault.problem === "missing"
                    primary: true
                    text: qsTr("Create it")
                    onClicked: root.vault.createFolderIfMissing()
                }
            }
        }
    }

    // What follows the pointer while a row is dragged: its name, and where
    // it would go.
    Rectangle {
        id: dragProxy
        property string path: ""
        property string label: ""
        property bool folder: false
        // The folder it would land in ("" for the vault's top level).
        property string target: ""
        readonly property bool active: dragging
        width: Math.min(root.width - 24, dragContent.implicitWidth + 28)
        height: root.scaled(32)
        visible: Drag.active
        z: 100
        radius: Math.min(4, theme.radius)
        color: theme.background
        border.width: 1
        border.color: theme.accent
        // Set by the row being dragged, for as long as its drag lasts.
        property bool dragging: false
        Drag.active: dragging
        Drag.keys: ["alibi/vault-entry"]
        Drag.supportedActions: Qt.MoveAction

        Row {
            id: dragContent
            anchors.verticalCenter: parent.verticalCenter
            x: 14
            spacing: 8
            UiText {
                anchors.verticalCenter: parent.verticalCenter
                text: qsTr("Move %1 to %2").arg(dragProxy.label).arg(root.vault ? root.folderName(dragProxy.target) : "")
                color: theme.foreground
            }
        }
    }

    // A drag held near the top or bottom of the tree scrolls it.
    Timer {
        interval: 30
        repeat: true
        running: dragProxy.dragging
        onTriggered: {
            var y = dragProxy.mapToItem(tree, 0, dragProxy.Drag.hotSpot.y).y;
            var edge = root.scaled(32);
            var step = 0;
            if (y < edge)
                step = -Math.max(2, (edge - y) / 3);
            else if (y > tree.height - edge)
                step = Math.max(2, (y - tree.height + edge) / 3);
            if (step !== 0)
                tree.contentY = Math.max(0, Math.min(tree.contentHeight - tree.height, tree.contentY + step));
        }
    }

    // Rows scrolling off the bottom fade out above the footer, as Folio's do.
    Rectangle {
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.bottom: panelFooter.top
        height: root.scaled(24)
        gradient: Gradient {
            GradientStop { position: 0; color: Qt.alpha(theme.background, 0) }
            GradientStop { position: 1; color: theme.background }
        }
    }

    // The panel's own buttons, small and quiet along its foot, where Folio
    // keeps its view buttons.
    Row {
        id: panelFooter
        anchors.horizontalCenter: parent.horizontalCenter
        anchors.bottom: parent.bottom
        anchors.bottomMargin: 12
        spacing: 4

        BareButton {
            objectName: "openFileButton"
            glyph: "note-open"
            text: qsTr("Open a file") + " (Ctrl+O)"
            onClicked: root.openFileRequested()
        }

        BareButton {
            objectName: "newFolderButton"
            glyph: "folder-new"
            text: qsTr("New folder")
            enabled: root.vault && root.vault.problem === ""
            onClicked: root.newFolder()
        }

        BareButton {
            objectName: "settingsButton"
            glyph: "settings"
            text: qsTr("Settings") + " (Ctrl+,)"
            onClicked: root.settingsRequested()
        }

        // Whether the vault is in step with the other devices: quiet while
        // it is, in the accent while syncing, yellow when something is
        // wrong. The details are in its tooltip, and a click opens Settings.
        BareButton {
            id: syncButton
            objectName: "syncStatus"
            readonly property string syncState: root.sync ? root.sync.state : "off"
            readonly property bool trouble: syncState === "error" || syncState === "unavailable"
            visible: syncState !== "off"
            glyph: syncState === "offline" || trouble ? "sync-off" : "sync"
            tint: syncState === "syncing" ? theme.accent : trouble ? theme.yellow : "transparent"
            onClicked: root.settingsRequested()
            text: {
                var lines = [];
                switch (syncState) {
                case "idle": lines.push(qsTr("Synced")); break;
                case "syncing": lines.push(qsTr("Syncing…")); break;
                case "offline":
                    lines.push(root.sync.devices.length === 1 ? qsTr("%1 offline").arg(root.sync.devices[0])
                                                              : qsTr("No device online"));
                    break;
                case "unavailable": lines.push(qsTr("Syncthing isn't running")); break;
                case "error": lines.push(qsTr("Sync problem")); break;
                }
                if (!root.sync)
                    return lines.join("\n");
                for (var i = 0; i < root.sync.devices.length; ++i) {
                    var name = root.sync.devices[i];
                    lines.push(root.sync.devicesOnline.indexOf(name) >= 0
                               ? qsTr("%1: connected").arg(name)
                               : qsTr("%1: not connected").arg(name));
                }
                if (!isNaN(root.sync.lastSynced))
                    lines.push(qsTr("Last in sync: %1").arg(root.sync.lastSynced.toLocaleString(Qt.locale(), Locale.ShortFormat)));
                if (root.sync.problem !== "")
                    lines.push(root.sync.problem);
                return lines.join("\n");
            }
        }
    }

    // The right edge, between the tree and the page, as Folio has.
    Rectangle {
        anchors.right: parent.right
        anchors.top: parent.top
        anchors.bottom: parent.bottom
        width: 1
        color: Qt.alpha(theme.foreground, 0.12)
    }

    Menu {
        id: contextMenu
        topPadding: 4
        bottomPadding: 4
        background: Rectangle {
            implicitWidth: 240
            color: theme.background
            border.width: 1
            border.color: Qt.alpha(theme.foreground, 0.16)
            radius: Math.min(6, theme.radius)
        }
        delegate: MenuItem {
            id: menuEntry
            leftPadding: 14
            rightPadding: 14
            implicitHeight: root.scaled(32)
            background: Rectangle {
                x: 4
                width: parent.width - 8
                radius: Math.min(4, theme.radius)
                color: menuEntry.highlighted && menuEntry.enabled ? Qt.alpha(theme.accent, 0.18) : "transparent"
            }
            contentItem: UiText {
                text: menuEntry.text
                color: !menuEntry.enabled ? Qt.alpha(theme.foreground, 0.35) : theme.foreground
                verticalAlignment: Text.AlignVCenter
            }
        }
        Action {
            text: qsTr("Open in new tab")
            enabled: !root.selected.folder
            onTriggered: root.activate(tree.currentIndex, true)
        }
        MenuSeparator {
            contentItem: Rectangle {
                implicitHeight: 1
                color: Qt.alpha(theme.foreground, 0.12)
            }
        }
        Action { text: qsTr("New note"); onTriggered: root.newNote() }
        Action { text: qsTr("New folder"); onTriggered: root.newFolder() }
        MenuSeparator {
            contentItem: Rectangle {
                implicitHeight: 1
                color: Qt.alpha(theme.foreground, 0.12)
            }
        }
        Action { text: qsTr("Rename"); onTriggered: root.renameSelected() }
        Action { text: qsTr("Move to trash"); onTriggered: root.trashSelected() }
    }

    // A dialog as Folio draws one: a card on a dimmed window, edged in the
    // accent (red when it erases something), its title above.
    component VaultDialog: Dialog {
        id: dialog
        property bool destructive: false
        anchors.centerIn: Overlay.overlay
        modal: true
        padding: 28
        topPadding: 24
        Overlay.modal: Rectangle { color: Qt.rgba(0, 0, 0, 0.55) }
        background: Rectangle {
            color: theme.background
            border.width: 1
            border.color: dialog.destructive ? theme.red : theme.accent
            radius: Math.min(6, theme.radius)
        }
        header: UiText {
            text: dialog.title
            color: theme.brightForeground
            size: 16
            leftPadding: 28
            rightPadding: 28
            topPadding: 24
        }
        onClosed: root.focusTree()
    }

    VaultDialog {
        id: renameDialog
        objectName: "renameDialog"
        property string path: ""
        property bool folder: false
        title: folder ? qsTr("Rename folder") : qsTr("Rename note")

        function ask(path, folder) {
            renameDialog.path = path;
            renameDialog.folder = folder;
            nameField.text = root.displayName(path.split("/").pop(), folder);
            open();
        }

        onOpened: {
            nameField.forceActiveFocus();
            nameField.selectAll();
        }
        onAccepted: {
            var renamedPath = root.vault.rename(path, nameField.text);
            if (renamedPath !== "" && renamedPath !== path) {
                root.selectPath(renamedPath);
                root.renamed(path, renamedPath);
            }
        }

        ColumnLayout {
            LayoutMirroring.enabled: Qt.application.layoutDirection === Qt.RightToLeft
            LayoutMirroring.childrenInherit: true
            spacing: 16

            TextField {
                id: nameField
                objectName: "renameField"
                implicitWidth: root.scaled(360)
                font.family: theme.fontFamily
                font.pixelSize: Math.round(13 * theme.textScale)
                color: theme.foreground
                Material.accent: theme.accent
                onAccepted: renameDialog.accept()
            }

            RowLayout {
                Layout.alignment: Qt.AlignRight
                spacing: 10
                PlainButton {
                    text: qsTr("Cancel")
                    onClicked: renameDialog.reject()
                }
                PlainButton {
                    text: qsTr("Rename")
                    primary: true
                    onClicked: renameDialog.accept()
                }
            }
        }
    }

    VaultDialog {
        id: trashDialog
        objectName: "trashDialog"
        property string path: ""
        property string name: ""
        property bool folder: false
        destructive: true
        title: qsTr("Move to trash")

        function ask(path, name, folder) {
            trashDialog.path = path;
            trashDialog.name = name;
            trashDialog.folder = folder;
            open();
        }

        onOpened: trashButton.forceActiveFocus()
        onAccepted: {
            if (root.vault.moveToTrash(path))
                root.trashed(path);
        }

        ColumnLayout {
            LayoutMirroring.enabled: Qt.application.layoutDirection === Qt.RightToLeft
            LayoutMirroring.childrenInherit: true
            spacing: 16

            UiText {
                Layout.preferredWidth: root.scaled(400)
                wrapMode: Text.Wrap
                color: theme.foreground
                text: trashDialog.folder
                    ? qsTr("Move the folder %1 and everything in it to the vault's trash? It stays in .alibi/trash until you delete it there.").arg(trashDialog.name)
                    : qsTr("Move %1 to the vault's trash? It stays in .alibi/trash until you delete it there.").arg(root.displayName(trashDialog.name, false))
            }

            RowLayout {
                Layout.alignment: Qt.AlignRight
                spacing: 10
                PlainButton {
                    text: qsTr("Cancel")
                    onClicked: trashDialog.reject()
                }
                PlainButton {
                    id: trashButton
                    text: qsTr("Move to trash")
                    destructive: true
                    onClicked: trashDialog.accept()
                }
            }
        }
    }
}
