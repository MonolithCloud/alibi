import QtQuick
import QtQuick.Controls
import QtQuick.Controls.Material
import QtQuick.Layouts

// The vault's notes and folders, on the left of the window. The tree comes
// from the Vault model as flat rows, so the keyboard walks it like a list:
// Up and Down move, Right and Left open and close folders, Enter opens a note.
FocusScope {
    id: root
    objectName: "vaultSidebar"

    property var vault
    // The note in the editor, which the tree keeps selected.
    property string currentPath: ""
    property real textScale: 1
    property color pageColor: "#101010"
    property color panelColor: "#181818"
    property color textColor: "#eeeeee"
    property color mutedColor: "#909191"
    property color accentColor: "#5584aa"
    property color accentTextColor: "white"
    property color selectionFill: "#186a9a"
    property color selectionTextColor: "#eeeeee"
    // The lines between the panels, from the theme.
    property color borderColor: "#333333"
    // A conflict copy stands out in the theme's warning colour.
    property color warningColor: "#d79921"
    // Moving to the trash is the one red button.
    property color dangerColor: "#e06c75"
    // The font around the page: Omarchy's own, which `omarchy font set` picks.
    property string uiFont: "monospace"
    // As tall as the tab strip beside it, so the two read as one band.
    property int headerHeight: scaled(36)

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
        return Math.max(1, Math.round(pixels * root.textScale));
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
        color: root.pageColor
    }

    ColumnLayout {
        anchors.fill: parent
        spacing: 0

        RowLayout {
            Layout.fillWidth: true
            Layout.preferredHeight: root.headerHeight
            Layout.leftMargin: root.scaled(14)
            Layout.rightMargin: root.scaled(10)
            spacing: root.scaled(10)

            Label {
                objectName: "vaultName"
                Layout.fillWidth: true
                text: root.vault ? root.vault.path.split("/").pop() : ""
                color: root.accentColor
                font.family: root.uiFont
                font.pixelSize: root.scaled(13)
                font.bold: true
                elide: Text.ElideRight
            }

            VaultIconButton {
                objectName: "newNoteButton"
                iconName: "note"
                size: root.scaled(16)
                iconColor: root.mutedColor
                hoverColor: root.accentColor
                uiFont: root.uiFont
                tooltip: qsTr("New note")
                tooltipColor: root.pageColor
                tooltipTextColor: root.textColor
                tooltipBorderColor: root.accentColor
                enabled: root.vault && root.vault.problem === ""
                onClicked: root.newNote()
            }

            VaultIconButton {
                objectName: "newFolderButton"
                iconName: "folder"
                size: root.scaled(16)
                iconColor: root.mutedColor
                hoverColor: root.accentColor
                uiFont: root.uiFont
                tooltip: qsTr("New folder")
                tooltipColor: root.pageColor
                tooltipTextColor: root.textColor
                tooltipBorderColor: root.accentColor
                enabled: root.vault && root.vault.problem === ""
                onClicked: root.newFolder()
            }

            VaultIconButton {
                objectName: "settingsButton"
                iconName: "settings"
                size: root.scaled(16)
                iconColor: root.mutedColor
                hoverColor: root.accentColor
                uiFont: root.uiFont
                tooltip: qsTr("Settings")
                tooltipColor: root.pageColor
                tooltipTextColor: root.textColor
                tooltipBorderColor: root.accentColor
                onClicked: root.settingsRequested()
            }
        }

        // The line under the header, level with the one under the tabs.
        Rectangle {
            Layout.fillWidth: true
            Layout.preferredHeight: 1
            color: root.borderColor
        }

        Item {
            Layout.fillWidth: true
            Layout.fillHeight: true

            ListView {
                id: tree
                objectName: "vaultTree"
                anchors.fill: parent
                anchors.topMargin: root.scaled(6)
                anchors.bottomMargin: root.scaled(36)
                clip: true
                model: root.vault
                currentIndex: -1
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

                delegate: Rectangle {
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
                    readonly property bool selected: ListView.isCurrentItem && tree.activeFocus
                    readonly property bool conflict: conflictOf !== ""

                    width: ListView.view.width
                    height: root.scaled(28)
                    // No grey: the keyboard's row takes the theme's selection,
                    // and the pointer a touch of the accent.
                    color: selected ? root.selectionFill
                         : rowHover.hovered ? Qt.rgba(root.accentColor.r, root.accentColor.g, root.accentColor.b, 0.1)
                         : "transparent"

                    HoverHandler { id: rowHover }

                    // The note in the editor, marked along the left edge.
                    Rectangle {
                        anchors.left: parent.left
                        anchors.top: parent.top
                        anchors.bottom: parent.bottom
                        width: root.scaled(2)
                        visible: row.open
                        color: root.accentColor
                    }

                    RowLayout {
                        anchors.fill: parent
                        anchors.leftMargin: root.scaled(14) + row.depth * root.scaled(16)
                        anchors.rightMargin: root.scaled(10)
                        spacing: root.scaled(8)

                        // A folder shows whether it is open by its icon.
                        Label {
                            Layout.preferredWidth: root.scaled(16)
                            horizontalAlignment: Text.AlignHCenter
                            text: row.folder ? (row.expanded ? "\u{F0770}" : "\u{F024B}")
                                : row.conflict ? "\u{F002A}" : "\u{F09EE}"
                            color: row.selected ? root.selectionTextColor
                                 : row.conflict ? root.warningColor
                                 : row.folder || row.open ? root.accentColor
                                 : root.mutedColor
                            font.family: root.uiFont
                            font.pixelSize: root.scaled(15)
                        }

                        Label {
                            Layout.fillWidth: true
                            text: row.conflict
                                ? qsTr("Other version, %1").arg(row.modified.toLocaleString(Qt.locale(), Locale.ShortFormat))
                                : root.displayName(row.name, row.folder)
                            color: row.selected ? root.selectionTextColor
                                 : row.conflict ? root.warningColor
                                 : row.open ? root.accentColor
                                 : root.textColor
                            font.family: root.uiFont
                            font.pixelSize: root.scaled(13)
                            font.bold: row.open || row.folder
                            elide: Text.ElideRight
                        }

                        // A note with conflict copies says so even while the
                        // copies are scrolled out of view.
                        Label {
                            visible: row.conflicts > 0
                            text: "\u{F002A} " + row.conflicts
                            color: root.warningColor
                            font.family: root.uiFont
                            font.pixelSize: root.scaled(12)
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
                Label {
                    anchors.centerIn: parent
                    width: parent.width - root.scaled(32)
                    visible: tree.count === 0
                    horizontalAlignment: Text.AlignHCenter
                    wrapMode: Text.Wrap
                    color: root.mutedColor
                    font.family: root.uiFont
                    font.pixelSize: root.scaled(13)
                    text: !root.vault ? ""
                        : root.vault.problem === "missing" ? qsTr("The vault folder %1 doesn't exist.").arg(root.vault.path)
                        : root.vault.problem === "notFolder" ? qsTr("%1 is a file, not a folder.").arg(root.vault.path)
                        : root.vault.problem === "notWritable" ? qsTr("Alibi can't write to %1.").arg(root.vault.path)
                        : qsTr("No notes yet. Press Ctrl+N to start one.")
                }

                Button {
                    objectName: "createVaultButton"
                    anchors.horizontalCenter: parent.horizontalCenter
                    anchors.top: parent.verticalCenter
                    anchors.topMargin: root.scaled(48)
                    visible: root.vault && root.vault.problem === "missing"
                    text: qsTr("Create it")
                    Material.roundedScale: Material.ExtraSmallScale
                    onClicked: root.vault.createFolderIfMissing()
                }
            }
        }
    }

    // The right edge, between the tree and the page.
    Rectangle {
        anchors.right: parent.right
        anchors.top: parent.top
        anchors.bottom: parent.bottom
        width: 1
        color: root.borderColor
    }

    Menu {
        id: contextMenu
        font.family: root.uiFont
        font.pixelSize: root.scaled(13)
        background: Rectangle {
            implicitWidth: root.scaled(200)
            color: root.pageColor
            border.color: root.accentColor
            border.width: root.scaled(2)
        }
        MenuItem {
            text: qsTr("Open in new tab")
            enabled: !root.selected.folder
            onTriggered: root.activate(tree.currentIndex, true)
        }
        MenuSeparator {}
        MenuItem { text: qsTr("New note"); onTriggered: root.newNote() }
        MenuItem { text: qsTr("New folder"); onTriggered: root.newFolder() }
        MenuSeparator {}
        MenuItem { text: qsTr("Rename"); onTriggered: root.renameSelected() }
        MenuItem { text: qsTr("Move to trash"); onTriggered: root.trashSelected() }
    }

    component VaultDialog: Dialog {
        anchors.centerIn: Overlay.overlay
        modal: true
        padding: root.scaled(20)
        topPadding: root.scaled(8)
        Material.roundedScale: Material.ExtraSmallScale
        // Omarchy's menus and notifications: the page with an accent edge.
        background: Rectangle {
            color: root.pageColor
            border.color: root.accentColor
            border.width: root.scaled(2)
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
            spacing: root.scaled(12)

            TextField {
                id: nameField
                objectName: "renameField"
                implicitWidth: root.scaled(340)
                onAccepted: renameDialog.accept()
            }

            RowLayout {
                Layout.alignment: Qt.AlignRight
                Button {
                    text: qsTr("Cancel")
                    flat: true
                    onClicked: renameDialog.reject()
                }
                Button {
                    id: renameButton
                    text: qsTr("Rename")
                    highlighted: true
                    Material.accent: root.accentColor
                    contentItem: Label {
                        text: renameButton.text
                        font: renameButton.font
                        color: root.accentTextColor
                        horizontalAlignment: Text.AlignHCenter
                        verticalAlignment: Text.AlignVCenter
                    }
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
            spacing: root.scaled(12)

            Label {
                Layout.preferredWidth: root.scaled(380)
                wrapMode: Text.Wrap
                text: trashDialog.folder
                    ? qsTr("Move the folder %1 and everything in it to the vault's trash? It stays in .alibi/trash until you delete it there.").arg(trashDialog.name)
                    : qsTr("Move %1 to the vault's trash? It stays in .alibi/trash until you delete it there.").arg(root.displayName(trashDialog.name, false))
            }

            RowLayout {
                Layout.alignment: Qt.AlignRight
                Button {
                    text: qsTr("Cancel")
                    flat: true
                    onClicked: trashDialog.reject()
                }
                Button {
                    id: trashButton
                    text: qsTr("Move to trash")
                    highlighted: true
                    Material.accent: root.dangerColor
                    contentItem: Label {
                        text: trashButton.text
                        font: trashButton.font
                        color: root.pageColor
                        horizontalAlignment: Text.AlignHCenter
                        verticalAlignment: Text.AlignVCenter
                    }
                    Keys.onReturnPressed: trashDialog.accept()
                    onClicked: trashDialog.accept()
                }
            }
        }
    }
}
