import QtQuick
import QtQuick.Controls

// A small icon button in the sidebar's header, drawn with a glyph from the
// Omarchy font (a Nerd Font), as the shell's bar draws its icons.
Item {
    id: control

    // note, folder or settings.
    property string iconName
    property color iconColor: "#666666"
    property color hoverColor: "#5584aa"
    property string uiFont: "monospace"
    property string tooltip
    property color tooltipColor: "#22221f"
    property color tooltipTextColor: "#d0d0d0"
    property color tooltipBorderColor: "#5584aa"
    property real size: 16

    signal clicked()

    readonly property var glyphs: ({
        "note": "\u{EA7F}",
        "folder": "\u{EA80}",
        "settings": "\u{F08BB}"
    })

    implicitWidth: size + 4
    implicitHeight: size + 4
    opacity: enabled ? 1 : 0.4

    Label {
        anchors.centerIn: parent
        text: control.glyphs[control.iconName] || ""
        color: hitArea.containsMouse && control.enabled ? control.hoverColor : control.iconColor
        font.family: control.uiFont
        font.pixelSize: Math.round(control.size)
    }

    ToolTip {
        id: tip
        visible: hitArea.containsMouse && control.tooltip.length > 0
        delay: 400
        text: control.tooltip
        background: Rectangle {
            color: control.tooltipColor
            border.color: control.tooltipBorderColor
            border.width: 1
        }
        contentItem: Text {
            text: tip.text
            font.family: control.uiFont
            font.pixelSize: tip.font.pixelSize
            color: control.tooltipTextColor
        }
    }

    MouseArea {
        id: hitArea
        anchors.fill: parent
        anchors.margins: -4
        hoverEnabled: true
        cursorShape: Qt.PointingHandCursor
        onClicked: if (control.enabled) control.clicked()
    }
}
