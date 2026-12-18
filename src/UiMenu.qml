// From Folio (github.com/omacom/folio, MIT, v0.8.4), so Alibi draws its chrome
// with the same pieces as Omarchy's file manager. Keep it in step with Folio.
import QtQuick
import QtQuick.Controls

// A menu in Folio's look: the theme's colors, a hairline border, entries
// tinted in the accent when highlighted, and no opening or closing
// animation. Alibi: UiMenu, UiMenuItem and UiMenuLine (Folio's FolioMenu,
// FolioMenuItem and MenuLine), for the page's right-click menu.
Menu {
    id: menu
    enter: null
    exit: null
    topPadding: 4
    // Alibi: its entries leave room for a ✓ before their labels.
    property bool ticks: false
    bottomPadding: 4
    // Submenu entries (Open With, Share) are made from this.
    delegate: UiMenuItem { }

    // Pause item hover while stepping with the keyboard so scrolling a long
    // menu doesn't move another row under a stationary pointer and steal Return.
    property bool ignoreHover: false
    property point hoverAnchor: Qt.point(-1, -1)
    onAboutToShow: {
        ignoreHover = false
        hoverAnchor = Qt.point(-1, -1)
    }

    // Move highlight up or down, wrapping around at the top and bottom and
    // skipping hidden, disabled, and separator entries.
    function step(event, delta) {
        if (event.modifiers & (Qt.ControlModifier | Qt.AltModifier | Qt.MetaModifier)) {
            event.accepted = true
            return
        }
        const start = currentIndex >= 0 ? currentIndex : (delta > 0 ? count - 1 : 0)
        for (let i = 1; i <= count; ++i) {
            const idx = (start + delta * i + count) % count
            const entry = itemAt(idx)
            if (entry && entry.visible && entry.enabled && entry.activeFocusOnTab) {
                const prev = currentIndex >= 0 ? itemAt(currentIndex) : null
                if (prev && prev !== entry && prev.subMenu && prev.subMenu.visible)
                    prev.subMenu.close()
                if (menuHover.hovered) {
                    ignoreHover = true
                    hoverAnchor = menuHover.point.scenePosition
                }
                contentItem.positionViewAtIndex(idx, ListView.Contain)
                currentIndex = idx
                entry.forceActiveFocus(delta > 0 ? Qt.TabFocusReason : Qt.BacktabFocusReason)
                event.accepted = true
                return
            }
        }
        event.accepted = true
    }

    contentItem: ListView {
        focus: true
        implicitHeight: contentHeight
        model: menu.contentModel
        interactive: Window.window
                     ? contentHeight + menu.topPadding + menu.bottomPadding > menu.height
                     : false
        clip: true
        currentIndex: menu.currentIndex
        ScrollIndicator.vertical: ScrollIndicator { }
        HoverHandler {
            id: menuHover
            onPointChanged: {
                if (!menu.ignoreHover)
                    return
                const p = point.scenePosition
                if (Math.abs(p.x - menu.hoverAnchor.x) > 1 || Math.abs(p.y - menu.hoverAnchor.y) > 1)
                    menu.ignoreHover = false
            }
            onHoveredChanged: if (!hovered) menu.ignoreHover = false
        }
        Keys.onUpPressed: (event) => menu.step(event, -1)
        Keys.onDownPressed: (event) => menu.step(event, 1)
    }
    // As wide as its widest entry shown, so a long label (in any language)
    // never runs into its keys.
    width: {
        let widest = implicitBackgroundWidth
        for (let i = 0; i < count; ++i) {
            const entry = itemAt(i)
            if (entry && entry.visible)
                widest = Math.max(widest, entry.implicitWidth + leftPadding + rightPadding)
        }
        return widest
    }

    background: Rectangle {
        implicitWidth: 240
        color: theme.background
        border.width: 1
        border.color: Qt.alpha(theme.foreground, 0.16)
        radius: Math.min(6, theme.radius)
    }

    // Opens at the pointer (`at`, in the window), or (from the keyboard)
    // beside `near`. Maps into our own parent rather than calling
    // popup(near, ...), which would reparent the menu to a view or sidebar
    // delegate that disappears on reload. Mirrored, it opens leftward and
    // beside the item's right end; Menu mirrors neither by itself.
    function openAt(near, at) {
        if (!parent) {
            popup()
            return
        }
        // The menu's own `mirrored` is only set once it's open.
        const rtl = Qt.application.layoutDirection === Qt.RightToLeft || parent.LayoutMirroring.enabled
        if (near) {
            const x = Math.min(near.width / 2, 120)
            const p = parent.mapFromItem(near, rtl ? near.width - x : x, near.height / 2)
            popup(rtl ? p.x - width : p.x, p.y)
        } else if (at) {
            const p = parent.mapFromItem(null, at.x, at.y)
            popup(rtl ? p.x - width : p.x, p.y)
        } else {
            popup()
        }
    }
}
