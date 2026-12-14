import QtQuick
import QtQuick.Controls
import QtQuick.Layouts

// The open notes as tabs along the top of the window, in the band Folio keeps
// for its path: the note in front in bright text over an accent line, the
// rest quieter until the pointer is on them. A + after the last tab starts a
// note, as a browser's starts a tab, and the band's ends open and close the
// panels on either side.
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

    // A glyph alone, a little dimmed, brightening under the pointer: the
    // band's buttons stay out of the way of the tabs.
    component BandButton: AbstractButton {
        id: button
        property string glyph
        property real glyphSize: 17
        implicitWidth: root.scaled(32)
        implicitHeight: root.scaled(32)
        focusPolicy: Qt.NoFocus
        hoverEnabled: true
        Accessible.name: text
        background: null
        contentItem: Item {
            Glyph {
                anchors.centerIn: parent
                name: button.glyph
                size: button.glyphSize
                color: button.hovered ? theme.foreground : Qt.alpha(theme.secondaryForeground, 0.8)
            }
        }
        UiToolTip {
            visible: button.hovered && button.text.length > 0
            text: button.text
        }
    }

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

    BandButton {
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

    BandButton {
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
            BandButton {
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
        onCurrentIndexChanged: if (currentIndex >= 0) positionViewAtIndex(currentIndex, ListView.Contain)

        delegate: Item {
            id: tab
            required property int index
            required property string title
            required property string path
            readonly property bool front: ListView.isCurrentItem
            readonly property bool hovered: hover.hovered

            width: Math.min(root.scaled(240), Math.max(root.scaled(120),
                            titleLabel.implicitWidth + root.scaled(56)))
            height: ListView.view.height

            HoverHandler { id: hover }

            // A middle click closes, as in a browser. The close cross has a
            // mouse area of its own on top, so a click there never selects.
            MouseArea {
                anchors.fill: parent
                acceptedButtons: Qt.LeftButton | Qt.MiddleButton
                onClicked: function(mouse) {
                    if (mouse.button === Qt.MiddleButton)
                        root.closeRequested(tab.index);
                    else
                        root.selected(tab.index);
                }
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
