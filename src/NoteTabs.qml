import QtQuick
import QtQuick.Controls
import QtQuick.Layouts

// The open notes as tabs along the top of the window, in the band Folio keeps
// for its path: the note in front in bright text over an accent line, the
// rest quieter until the pointer is on them. A + after the last tab starts a
// note, as a browser's starts a tab, and the band's ends open and close the
// panels on either side. A tab drags along the row to another place, its
// neighbours sliding aside as it passes their middle.
Rectangle {
    id: root
    objectName: "noteTabs"

    property var tabs
    // Whether the note in front has words not yet written to its file.
    property bool modified: false
    // The panels on either side, which the buttons at the band's ends open
    // and close.
    property bool sidebarAvailable: true
    property bool sidebarShown: true
    property bool outlineAvailable: true
    property bool outlineShown: true

    signal selected(int index)
    signal closeRequested(int index)
    signal sidebarToggleRequested()
    signal outlineToggleRequested()
    signal newNoteRequested()


    function scaled(pixels) {
        return Math.max(1, Math.round(pixels * theme.textScale));
    }

    color: theme.background

    // The line under the whole band, level with the sidebar's.
    Rectangle {
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.bottom: parent.bottom
        height: 1
        color: Qt.alpha(theme.foreground, 0.12)
    }

    BareButton {
        id: sidebarButton
        objectName: "sidebarToggle"
        anchors.left: parent.left
        anchors.leftMargin: 10
        anchors.verticalCenter: parent.verticalCenter
        visible: root.sidebarAvailable
        glyph: "panel-left"
        text: root.sidebarShown ? qsTr("Hide notes") + " (Ctrl+\\)" : qsTr("Show notes") + " (Ctrl+\\)"
        onClicked: root.sidebarToggleRequested()
    }

    BareButton {
        id: outlineButton
        objectName: "outlineToggle"
        anchors.right: parent.right
        anchors.rightMargin: 10
        anchors.verticalCenter: parent.verticalCenter
        visible: root.outlineAvailable
        glyph: "panel-right"
        text: root.outlineShown ? qsTr("Hide outline") + " (Ctrl+Shift+O)" : qsTr("Show outline") + " (Ctrl+Shift+O)"
        onClicked: root.outlineToggleRequested()
    }

    ListView {
        id: strip
        objectName: "tabStrip"
        anchors.top: parent.top
        anchors.bottom: parent.bottom
        // Centred in the band while the tabs fit, then filling it between
        // the buttons and scrolling, as a browser's tabs do.
        readonly property real room: root.width - 2 * (outlineButton.width + 18)
        width: Math.min(contentWidth, room)
        x: Math.round((root.width - width) / 2)
        orientation: ListView.Horizontal
        boundsBehavior: Flickable.StopAtBounds
        clip: true
        model: root.tabs
        currentIndex: root.tabs ? root.tabs.current : -1
        highlightMoveDuration: 0

        footer: Item {
            width: newButton.width + root.scaled(8)
            height: ListView.view ? ListView.view.height : 0
            BareButton {
                id: newButton
                objectName: "newNoteTab"
                anchors.left: parent.left
                anchors.leftMargin: root.scaled(4)
                anchors.verticalCenter: parent.verticalCenter
                glyph: "plus"
                glyphSize: 15
                text: qsTr("New note") + " (Ctrl+N)"
                onClicked: root.newNoteRequested()
            }
        }

        // The tab in front is always in view, however many are open.
        onCurrentIndexChanged: if (currentIndex >= 0 && !dragging) positionViewAtIndex(currentIndex, ListView.Contain)

        // Whether a tab is being dragged, which keeps the view still.
        property bool dragging: false

        // Where a tab's place in the row starts: tabs sit edge to edge. The
        // tabs' own x may be mid-slide, so this adds up widths instead.
        function slotX(index) {
            var x = 0;
            for (var i = 0; i < index; ++i) {
                var item = itemAtIndex(i);
                if (!item)
                    return NaN;
                x += item.width;
            }
            return x;
        }

        displaced: Transition {
            NumberAnimation { property: "x"; duration: 120; easing.type: Easing.OutCubic }
        }

        delegate: Item {
            id: tab
            required property int index
            required property string title
            required property string path
            readonly property bool front: ListView.isCurrentItem
            readonly property bool hovered: hover.hovered || drag.active
            z: drag.active || settle.running ? 2 : 0

            width: Math.min(root.scaled(240), Math.max(root.scaled(120),
                            titleLabel.implicitWidth + root.scaled(56)))
            height: ListView.view.height

            HoverHandler { id: hover }

            // A middle click closes, as in a browser. The close cross has a
            // mouse area of its own on top, so a click there never selects.
            // Held and moved, the tab drags to another place in the row.
            MouseArea {
                id: drag
                objectName: "tabDrag"
                anchors.fill: parent
                acceptedButtons: Qt.LeftButton | Qt.MiddleButton
                preventStealing: true
                property bool active: false
                // Whether this press has dragged at all, so letting go
                // after a drag doesn't also select the tab.
                property bool moved: false
                // Where the pointer took hold, from the tab's left edge, and
                // where it is now, in the row.
                property real grab: 0
                property real pointer: 0

                function rowX(mouse) {
                    return mapToItem(strip.contentItem, mouse.x, 0).x;
                }

                onPressed: function(mouse) {
                    moved = false;
                    grab = mouse.x;
                    pointer = rowX(mouse);
                }
                onPositionChanged: function(mouse) {
                    if (!(pressedButtons & Qt.LeftButton))
                        return;
                    var x = rowX(mouse);
                    if (!active && Math.abs(x - pointer) < Qt.styleHints.startDragDistance)
                        return;
                    active = true;
                    moved = true;
                    settle.stop();
                    strip.dragging = true;
                    pointer = x;
                    // Past the middle of a neighbour, the tab takes its place.
                    // Its own width then sits where the neighbour's was, so it
                    // can't flip straight back however wide either is.
                    for (;;) {
                        var start = strip.slotX(tab.index);
                        var next = strip.itemAtIndex(tab.index + 1);
                        var previous = strip.itemAtIndex(tab.index - 1);
                        if (next && x > start + tab.width + next.width / 2)
                            root.tabs.move(tab.index, tab.index + 1);
                        else if (previous && x < start - previous.width / 2)
                            root.tabs.move(tab.index, tab.index - 1);
                        else
                            break;
                    }
                    var start = strip.slotX(tab.index);
                    // Kept within the row, so it never leaves the band.
                    var left = Math.max(0, Math.min(strip.contentWidth - strip.footerItem.width - tab.width,
                                                    x - grab));
                    face.x = isNaN(start) ? 0 : left - start;
                }
                onReleased: finish()
                onCanceled: finish()
                function finish() {
                    if (!active)
                        return;
                    active = false;
                    strip.dragging = false;
                    settle.start();
                }
                onClicked: function(mouse) {
                    if (mouse.button === Qt.MiddleButton)
                        root.closeRequested(tab.index);
                    else if (!moved)
                        root.selected(tab.index);
                }
            }

            // What shows of the tab, which follows the pointer while it is
            // dragged and settles into its place when let go.
            Rectangle {
                id: face
                width: parent.width
                height: parent.height
                color: drag.active || settle.running ? theme.background : "transparent"
                NumberAnimation on x {
                    id: settle
                    running: false
                    to: 0
                    duration: 120
                    easing.type: Easing.OutCubic
                }

                RowLayout {
                    anchors.fill: parent
                    anchors.leftMargin: 18
                    anchors.rightMargin: 10
                    spacing: 8

                    UiText {
                        id: titleLabel
                        Layout.fillWidth: true
                        text: tab.title
                        size: 14
                        color: tab.front ? theme.brightForeground
                             : tab.hovered ? theme.foreground
                             : theme.secondaryForeground
                        elide: Text.ElideRight
                    }

                    // The close cross, which in front shows a dot instead while
                    // there are unsaved words, unless the pointer is on it.
                    Item {
                        objectName: "closeTab"
                        readonly property bool dot: tab.front && root.modified && !closeHover.containsMouse
                        Layout.preferredWidth: root.scaled(16)
                        Layout.preferredHeight: root.scaled(16)
                        visible: tab.front || tab.hovered || dot

                        Rectangle {
                            anchors.centerIn: parent
                            visible: parent.dot
                            width: root.scaled(7)
                            height: width
                            radius: width / 2
                            color: theme.accent
                        }
                        Glyph {
                            anchors.centerIn: parent
                            visible: !parent.dot
                            name: "close"
                            size: 12
                            color: closeHover.containsMouse ? theme.foreground : theme.secondaryForeground
                        }
                        MouseArea {
                            id: closeHover
                            anchors.fill: parent
                            anchors.margins: -root.scaled(5)
                            hoverEnabled: true
                            onClicked: root.closeRequested(tab.index)
                        }
                    }
                }

                // The tab in front, underlined in the accent over the band's line.
                Rectangle {
                    anchors.left: parent.left
                    anchors.right: parent.right
                    anchors.bottom: parent.bottom
                    anchors.leftMargin: 8
                    anchors.rightMargin: 8
                    height: 2
                    visible: tab.front
                    color: theme.accent
                }
            }
        }
    }
}
