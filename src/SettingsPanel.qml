import QtQuick
import QtQuick.Controls
import QtQuick.Layouts

// Alibi's settings, behind the gear in the sidebar's header and Ctrl+,: the
// options that used to sit in the footer, kept out of the writing area.
// Drawn as Folio draws a dialog: a card on a dimmed window, edged in the
// accent, with Folio's labels, checkboxes and buttons.
Popup {
    id: root
    objectName: "settingsPanel"

    property string vaultPath: ""
    property string editorFont: ""
    // The page's own size, which Ctrl+= and Ctrl+- change.
    property real pageScale: 1
    property bool sidebarOpen: true
    property bool outlineOpen: true
    property bool settleTodos: false
    property bool sidebarAvailable: true
    property bool outlineAvailable: true
    // The sync provider, or null when there is none.
    property var sync: null

    signal fontRequested()
    signal biggerText()
    signal smallerText()
    signal resetText()
    signal sidebarToggled(bool open)
    signal outlineToggled(bool open)
    signal settleTodosToggled(bool on)
    signal shortcutsRequested()

    function scaled(pixels) {
        return Math.max(1, Math.round(pixels * theme.textScale));
    }

    readonly property string syncText: {
        if (!sync)
            return qsTr("Off");
        switch (sync.state) {
        case "idle": return qsTr("Synced");
        case "syncing": return qsTr("Syncing…");
        case "offline": return qsTr("No device online");
        case "unavailable": return qsTr("Syncthing isn't running");
        case "error": return qsTr("Sync problem");
        }
        return qsTr("Off");
    }

    anchors.centerIn: Overlay.overlay
    width: Math.min(scaled(480), parent ? parent.width - 48 : scaled(480))
    modal: true
    focus: true
    padding: 28
    topPadding: 24
    closePolicy: Popup.CloseOnEscape | Popup.CloseOnPressOutside

    Overlay.modal: Rectangle { color: Qt.rgba(0, 0, 0, 0.55) }

    background: Rectangle {
        color: theme.background
        border.width: 1
        border.color: theme.accent
        radius: Math.min(6, theme.radius)
    }

    // A section's name, as Folio labels its sidebar's sections.
    component SectionLabel: UiText {
        Layout.topMargin: 14
        Layout.bottomMargin: 2
        color: theme.secondaryForeground
        size: 11
        font.letterSpacing: 1.3
        font.capitalization: Font.AllUppercase
    }

    component SettingLabel: UiText {
        Layout.fillWidth: true
        color: theme.foreground
        elide: Text.ElideRight
    }

    contentItem: ColumnLayout {
        LayoutMirroring.enabled: Qt.application.layoutDirection === Qt.RightToLeft
        LayoutMirroring.childrenInherit: true
        spacing: 10

        RowLayout {
            Layout.fillWidth: true
            UiText {
                Layout.fillWidth: true
                text: qsTr("Settings")
                color: theme.brightForeground
                size: 16
            }
            IconButton {
                glyph: "close"
                glyphSize: 14
                quiet: true
                implicitWidth: root.scaled(28)
                implicitHeight: root.scaled(28)
                text: qsTr("Close")
                onClicked: root.close()
            }
        }

        SectionLabel { text: qsTr("Vault") }
        UiText {
            objectName: "settingsVaultPath"
            Layout.fillWidth: true
            text: root.vaultPath
            color: theme.secondaryForeground
            elide: Text.ElideMiddle
        }

        SectionLabel { text: qsTr("Editor") }
        RowLayout {
            Layout.fillWidth: true
            SettingLabel { text: qsTr("Font") }
            PlainButton {
                objectName: "settingsFontButton"
                text: root.editorFont
                onClicked: root.fontRequested()
            }
        }
        RowLayout {
            Layout.fillWidth: true
            spacing: 6
            SettingLabel { text: qsTr("Text size") }
            PlainButton {
                implicitWidth: root.scaled(36)
                leftPadding: 0
                rightPadding: 0
                text: "−"
                onClicked: root.smallerText()
            }
            UiText {
                Layout.preferredWidth: root.scaled(52)
                horizontalAlignment: Text.AlignHCenter
                text: Math.round(root.pageScale * 100) + "%"
                color: theme.foreground
            }
            PlainButton {
                implicitWidth: root.scaled(36)
                leftPadding: 0
                rightPadding: 0
                text: "+"
                onClicked: root.biggerText()
            }
            PlainButton {
                text: qsTr("Reset")
                onClicked: root.resetText()
            }
        }

        UiCheckBox {
            objectName: "settingsSettleTodos"
            Layout.fillWidth: true
            text: qsTr("Move ticked todos to the end of their list")
            checked: root.settleTodos
            onToggled: root.settleTodosToggled(checked)
        }

        SectionLabel { text: qsTr("Panels") }
        UiCheckBox {
            objectName: "settingsSidebarSwitch"
            Layout.fillWidth: true
            visible: root.sidebarAvailable
            text: qsTr("Notes on the left") + "  (Ctrl+\\)"
            checked: root.sidebarOpen
            onToggled: root.sidebarToggled(checked)
        }
        UiCheckBox {
            objectName: "settingsOutlineSwitch"
            Layout.fillWidth: true
            visible: root.outlineAvailable
            text: qsTr("Outline on the right") + "  (Ctrl+Shift+O)"
            checked: root.outlineOpen
            onToggled: root.outlineToggled(checked)
        }

        SectionLabel { text: qsTr("Sync") }
        RowLayout {
            Layout.fillWidth: true
            SettingLabel { text: qsTr("Syncthing") }
            UiText {
                objectName: "settingsSyncState"
                text: root.syncText
                color: root.sync && (root.sync.state === "error" || root.sync.state === "unavailable")
                       ? theme.yellow : theme.secondaryForeground
            }
        }
        Repeater {
            model: root.sync ? root.sync.devices : []
            delegate: RowLayout {
                id: device
                required property string modelData
                readonly property bool online: root.sync.devicesOnline.indexOf(modelData) >= 0
                Layout.fillWidth: true
                SettingLabel {
                    Layout.leftMargin: 14
                    text: device.modelData
                    color: theme.secondaryForeground
                }
                UiText {
                    text: device.online ? qsTr("connected") : qsTr("not connected")
                    color: device.online ? theme.accent : theme.secondaryForeground
                    size: 12
                }
            }
        }

        RowLayout {
            Layout.fillWidth: true
            Layout.topMargin: 14
            Item { Layout.fillWidth: true }
            PlainButton {
                text: qsTr("Keyboard shortcuts") + "  (F1)"
                onClicked: {
                    root.close();
                    root.shortcutsRequested();
                }
            }
        }
    }
}
