// From Folio (github.com/omacom/folio, MIT, v0.8.4), so Alibi draws its chrome
// with the same pieces as Omarchy's file manager. Keep it in step with Folio,
// except: Alibi's is wider (6px, 8px under the pointer) and easier to grab,
// and shows as soon as the pointer is anywhere over what it scrolls.
import QtQuick
import QtQuick.Controls

// A thin scroll bar that shows while scrolling or hovered (or when its
// policy keeps it on), and simply appears and disappears: no fading.
ScrollBar {
    id: bar
    // What it scrolls, for the pointer over it: the Flickable it is attached
    // to, unless the bar has been placed outside it.
    property Item area: parent
    HoverHandler {
        id: areaHover
        parent: bar.area
    }
    padding: 3
    contentItem: Rectangle {
        implicitWidth: bar.hovered || bar.pressed ? 8 : 6
        implicitHeight: bar.hovered || bar.pressed ? 8 : 6
        radius: Math.min(3, theme.radius)
        color: Qt.alpha(theme.foreground, bar.pressed ? 0.5 : 0.28)
        visible: bar.size < 1 && (bar.policy === ScrollBar.AlwaysOn || bar.active || bar.hovered || areaHover.hovered)
    }
    background: null
    // Material fades the bar in and out of its active state; drop that.
    transitions: []
}
