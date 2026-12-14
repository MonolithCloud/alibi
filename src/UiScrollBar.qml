// From Folio (github.com/omacom/folio, MIT, v0.8.4), so Alibi draws its chrome
// with the same pieces as Omarchy's file manager. Keep it in step with Folio,
// except: Alibi's is wider (6px, 8px under the pointer) and easier to grab.
import QtQuick
import QtQuick.Controls

// A thin scroll bar that shows while scrolling or hovered (or when its
// policy keeps it on), and simply appears and disappears: no fading.
ScrollBar {
    id: bar
    padding: 3
    contentItem: Rectangle {
        implicitWidth: bar.hovered || bar.pressed ? 8 : 6
        implicitHeight: bar.hovered || bar.pressed ? 8 : 6
        radius: Math.min(3, theme.radius)
        color: Qt.alpha(theme.foreground, bar.pressed ? 0.5 : 0.28)
        visible: bar.size < 1 && (bar.policy === ScrollBar.AlwaysOn || bar.active || bar.hovered)
    }
    background: null
    // Material fades the bar in and out of its active state; drop that.
    transitions: []
}
