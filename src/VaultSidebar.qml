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

    property var vault
    // The note in the editor, which the tree keeps selected.
    property string currentPath: ""
    // As tall as the tab strip beside it, so the two read as one band.
    property int headerHeight: Math.round(48 * theme.textScale)

    // newTab: Ctrl+click, a middle click or Ctrl+Enter, as in a browser.
    signal openRequested(string path, bool newTab)
    signal createdNote(string path)
    signal renamed(string oldPath, string newPath)
    signal trashed(string path)
    signal doneWithKeyboard()
    signal settingsRequested()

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
        if (tree.currentIndex < 0 && tree.count > 0)
            tree.currentIndex = Math.max(0, vault.rowOf(root.currentPath));
        tree.forceActiveFocus();
    }

    function selectPath(path) {
        var row = vault ? vault.rowOf(path) : -1;
        if (row >= 0)
            tree.currentIndex = row;
    }

    function newNote() {
        var path = vault.createNote(vault.folderFor(root.selectedPath || root.currentPath));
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

        // The vault's name where Folio shows the folder it is in, and the
        // buttons that act on it.
        RowLayout {
            Layout.fillWidth: true
            Layout.preferredHeight: root.headerHeight
            Layout.leftMargin: 26
            Layout.rightMargin: 12
            spacing: 2

            UiText {
                objectName: "vaultName"
                Layout.fillWidth: true
                text: root.vault ? root.vault.path.split("/").pop() : ""
                color: theme.brightForeground
                size: 14
                font.weight: Font.DemiBold
                elide: Text.ElideRight
            }

            IconButton {
                objectName: "newNoteButton"
                glyph: "note-new"
                glyphSize: 17
                quiet: true
                text: qsTr("New note")
                enabled: root.vault && root.vault.problem === ""
                onClicked: root.newNote()
            }

            IconButton {
                objectName: "newFolderButton"
                glyph: "folder-new"
                glyphSize: 17
                quiet: true
                text: qsTr("New folder")
                enabled: root.vault && root.vault.problem === ""
                onClicked: root.newFolder()
            }

            IconButton {
                objectName: "settingsButton"
                glyph: "settings"
                glyphSize: 17
                quiet: true
                text: qsTr("Settings")
                onClicked: root.settingsRequested()
            }
        }

        // The line under the header, level with the one under the tabs.
        Rectangle {
            Layout.fillWidth: true
            Layout.preferredHeight: 1
            color: Qt.alpha(theme.foreground, 0.12)
        }

        Item {
            Layout.fillWidth: true
            Layout.fillHeight: true

            ListView {
                id: tree
                objectName: "vaultTree"
                anchors.fill: parent
                anchors.topMargin: 12
                anchors.bottomMargin: root.scaled(36)
                clip: true
                model: root.vault
                currentIndex: -1
                spacing: 1
                boundsBehavior: Flickable.StopAtBounds
                highlightMoveDuration: 0
                ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }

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

                    width: ListView.view.width
                    height: root.scaled(32)

                    Rectangle {
                        anchors.fill: parent
                        anchors.leftMargin: 12
                        anchors.rightMargin: 12
                        radius: Math.min(4, theme.radius)
                        color: row.open ? Qt.alpha(theme.accent, 0.18)
                             : rowHover.hovered ? Qt.alpha(theme.foreground, 0.06)
                             : "transparent"
                        border.width: row.keyed ? 1 : 0
                        border.color: theme.accent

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

                            Glyph {
                                name: row.folder ? "folder" : row.conflict ? "warning" : "documents"
                                size: 16
                                color: row.conflict ? theme.yellow
                                     : row.folder ? theme.accent
                                     : theme.secondaryForeground
                            }

                            UiText {
                                Layout.fillWidth: true
                                Layout.leftMargin: 6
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

                    MouseArea {
                        anchors.fill: parent
                        acceptedButtons: Qt.LeftButton | Qt.RightButton | Qt.MiddleButton
                        onClicked: function(mouse) {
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
