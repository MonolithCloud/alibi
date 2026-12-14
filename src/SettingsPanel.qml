import QtQuick
import QtQuick.Controls
import QtQuick.Controls.Material
import QtQuick.Layouts

// Alibi's settings, behind the gear in the sidebar's header and Ctrl+,: the
// options that used to sit in the footer, kept out of the writing area.
Popup {
    id: root
    objectName: "settingsPanel"

    property real textScale: 1
    property color pageColor: "#101010"
    property color textColor: "#eeeeee"
    property color mutedColor: "#909191"
    property color accentColor: "#5584aa"
    property color accentTextColor: "white"
    property color borderColor: "#333333"
    property color warningColor: "#d79921"
    property string uiFont: "monospace"

    property string vaultPath: ""
    property string editorFont: ""
    property bool sidebarOpen: true
    property bool outlineOpen: true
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
    signal shortcutsRequested()

    function scaled(pixels) {
        return Math.max(1, Math.round(pixels * root.textScale));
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
    width: Math.min(scaled(460), parent ? parent.width - scaled(48) : scaled(460))
    modal: true
    focus: true
    padding: scaled(22)
    closePolicy: Popup.CloseOnEscape | Popup.CloseOnPressOutside

    Overlay.modal: Rectangle {
        color: Qt.rgba(root.pageColor.r, root.pageColor.g, root.pageColor.b, 0.6)
    }

    // The page with an accent edge, as Omarchy's menus are.
    background: Rectangle {
        color: root.pageColor
        border.color: root.accentColor
        border.width: root.scaled(2)
    }

    // A section's name, in the accent, with a line under it.
    component SectionTitle: ColumnLayout {
        property alias text: title.text
        Layout.fillWidth: true
        Layout.topMargin: root.scaled(6)
        spacing: root.scaled(6)
        Label {
            id: title
            color: root.accentColor
            font.family: root.uiFont
            font.pixelSize: root.scaled(13)
            font.bold: true
        }
        Rectangle {
            Layout.fillWidth: true
            Layout.preferredHeight: 1
            color: root.borderColor
        }
    }

    component SettingLabel: Label {
        Layout.fillWidth: true
        color: root.textColor
        font.family: root.uiFont
        font.pixelSize: root.scaled(13)
        elide: Text.ElideRight
    }

    component SettingButton: Button {
        id: button
        flat: true
        Material.roundedScale: Material.NotRounded
        Material.foreground: root.accentColor
        font.family: root.uiFont
        font.pixelSize: root.scaled(13)
        font.capitalization: Font.MixedCase
        topInset: 0
        bottomInset: 0
        implicitHeight: root.scaled(32)
        leftPadding: root.scaled(10)
        rightPadding: root.scaled(10)
    }

    component SettingSwitch: Switch {
        Material.accent: root.accentColor
        Layout.alignment: Qt.AlignRight
    }

    contentItem: ColumnLayout {
        LayoutMirroring.enabled: Qt.application.layoutDirection === Qt.RightToLeft
        LayoutMirroring.childrenInherit: true
        spacing: root.scaled(8)

        RowLayout {
            Layout.fillWidth: true
            Label {
                Layout.fillWidth: true
                text: "\u{F08BB}  " + qsTr("Settings")
                color: root.textColor
                font.family: root.uiFont
                font.pixelSize: root.scaled(16)
                font.bold: true
            }
            Label {
                text: "\u{F0156}"
                color: closeArea.containsMouse ? root.accentColor : root.mutedColor
                font.family: root.uiFont
                font.pixelSize: root.scaled(16)
                MouseArea {
                    id: closeArea
                    anchors.fill: parent
                    anchors.margins: -root.scaled(6)
                    hoverEnabled: true
                    cursorShape: Qt.PointingHandCursor
                    onClicked: root.close()
                }
            }
        }

        SectionTitle { text: qsTr("Vault") }
        Label {
            objectName: "settingsVaultPath"
            Layout.fillWidth: true
            text: root.vaultPath
            color: root.mutedColor
            font.family: root.uiFont
            font.pixelSize: root.scaled(12)
            elide: Text.ElideMiddle
        }

        SectionTitle { text: qsTr("Editor") }
        RowLayout {
            Layout.fillWidth: true
            SettingLabel { text: qsTr("Font") }
            SettingButton {
                objectName: "settingsFontButton"
                text: root.editorFont
                onClicked: root.fontRequested()
            }
        }
        RowLayout {
            Layout.fillWidth: true
            SettingLabel { text: qsTr("Text size") }
            SettingButton { text: "−"; onClicked: root.smallerText() }
            Label {
                Layout.preferredWidth: root.scaled(52)
                horizontalAlignment: Text.AlignHCenter
                text: Math.round(root.textScale * 100) + "%"
                color: root.textColor
                font.family: root.uiFont
                font.pixelSize: root.scaled(13)
            }
            SettingButton { text: "+"; onClicked: root.biggerText() }
            SettingButton { text: qsTr("Reset"); onClicked: root.resetText() }
        }

        SectionTitle { text: qsTr("Panels") }
        RowLayout {
            Layout.fillWidth: true
            visible: root.sidebarAvailable
            SettingLabel { text: qsTr("Notes on the left") + "  (Ctrl+\\)" }
            SettingSwitch {
                objectName: "settingsSidebarSwitch"
                checked: root.sidebarOpen
                onToggled: root.sidebarToggled(checked)
            }
        }
        RowLayout {
            Layout.fillWidth: true
            visible: root.outlineAvailable
            SettingLabel { text: qsTr("Outline on the right") + "  (Ctrl+Shift+O)" }
            SettingSwitch {
                objectName: "settingsOutlineSwitch"
                checked: root.outlineOpen
                onToggled: root.outlineToggled(checked)
            }
        }

        SectionTitle { text: qsTr("Sync") }
        RowLayout {
            Layout.fillWidth: true
            SettingLabel { text: qsTr("Syncthing") }
            Label {
                objectName: "settingsSyncState"
                text: root.syncText
                color: root.sync && (root.sync.state === "error" || root.sync.state === "unavailable")
                       ? root.warningColor : root.mutedColor
                font.family: root.uiFont
                font.pixelSize: root.scaled(13)
            }
        }
        Repeater {
            model: root.sync ? root.sync.devices : []
            delegate: RowLayout {
                required property string modelData
                Layout.fillWidth: true
                SettingLabel {
                    text: "  " + modelData
                    color: root.mutedColor
                }
                Label {
                    readonly property bool online: root.sync.devicesOnline.indexOf(modelData) >= 0
                    text: online ? qsTr("connected") : qsTr("not connected")
                    color: online ? root.accentColor : root.mutedColor
                    font.family: root.uiFont
                    font.pixelSize: root.scaled(12)
                }
            }
        }

        RowLayout {
            Layout.fillWidth: true
            Layout.topMargin: root.scaled(10)
            Item { Layout.fillWidth: true }
            SettingButton {
                text: qsTr("Keyboard shortcuts") + "  (F1)"
                onClicked: {
                    root.close();
                    root.shortcutsRequested();
                }
            }
        }
    }
}
