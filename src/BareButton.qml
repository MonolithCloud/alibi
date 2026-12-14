import QtQuick
import QtQuick.Controls

// A glyph alone, a little dimmed, brightening under the pointer: every icon
// Alibi puts in its chrome, so they all sit back the same amount.
AbstractButton {
    id: button
    property string glyph
    property real glyphSize: 17
    // Set to say something (a sync problem); otherwise the quiet default.
    property color tint: "transparent"
    implicitWidth: Math.round(32 * theme.textScale)
    implicitHeight: Math.round(32 * theme.textScale)
    focusPolicy: Qt.NoFocus
    hoverEnabled: true
    Accessible.name: text
    background: null
    contentItem: Item {
        Glyph {
            anchors.centerIn: parent
            name: button.glyph
            size: Math.round(button.glyphSize * theme.textScale)
            color: button.tint.a > 0 ? button.tint
                 : button.hovered ? theme.foreground
                 : Qt.alpha(theme.secondaryForeground, 0.8)
        }
    }
    UiToolTip {
        visible: button.hovered && button.text.length > 0
        text: button.text
    }
}
