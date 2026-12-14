import QtQuick
import QtQuick.Controls
import QtQuick.Layouts

// The open notes as tabs along the top of the page, on the page's own colour.
// The tab in front is underlined in the accent; the rest step back.
Rectangle {
    id: root
    objectName: "noteTabs"

    property var tabs
    // Whether the note in front has words not yet written to its file.
    property bool modified: false
    property real textScale: 1
    property color pageColor: "#101010"
    property color panelColor: "#181818"
    property color textColor: "#eeeeee"
    property color mutedColor: "#909191"
    property color accentColor: "#5584aa"
    property color borderColor: "#333333"
    property string uiFont: "monospace"

    signal selected(int index)
    signal closeRequested(int index)

    function scaled(pixels) {
        return Math.max(1, Math.round(pixels * root.textScale));
    }

    color: pageColor

    // The line under the whole strip, level with the sidebar's header line.
    Rectangle {
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.bottom: parent.bottom
        height: 1
        color: root.borderColor
    }

    ListView {
        id: strip
        objectName: "tabStrip"
        anchors.fill: parent
        orientation: ListView.Horizontal
        boundsBehavior: Flickable.StopAtBounds
        clip: true
        model: root.tabs
        currentIndex: root.tabs ? root.tabs.current : -1
        highlightMoveDuration: 0
        // The tab in front is always in view, however many are open.
        onCurrentIndexChanged: if (currentIndex >= 0) positionViewAtIndex(currentIndex, ListView.Contain)

        delegate: Rectangle {
            id: tab
            required property int index
            required property string title
            required property string path
            readonly property bool front: ListView.isCurrentItem
            readonly property bool hovered: hover.hovered

            width: Math.min(root.scaled(220), Math.max(root.scaled(110),
                            titleLabel.implicitWidth + root.scaled(48)))
            height: ListView.view.height
            color: "transparent"

            // The tab in front, underlined in the accent over the strip's line.
            Rectangle {
                anchors.left: parent.left
                anchors.right: parent.right
                anchors.bottom: parent.bottom
                height: root.scaled(2)
                visible: tab.front
                color: root.accentColor
            }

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
                anchors.leftMargin: root.scaled(14)
                anchors.rightMargin: root.scaled(8)
                spacing: root.scaled(6)

                Label {
                    id: titleLabel
                    Layout.fillWidth: true
                    text: tab.title
                    color: tab.front || tab.hovered ? root.textColor : root.mutedColor
                    font.family: root.uiFont
                    font.pixelSize: root.scaled(13)
                    font.bold: tab.front
                    elide: Text.ElideRight
                }

                // The close cross, which in front shows a dot instead while
                // there are unsaved words, unless the pointer is on it.
                Label {
                    objectName: "closeTab"
                    Layout.preferredWidth: root.scaled(16)
                    horizontalAlignment: Text.AlignHCenter
                    text: tab.front && root.modified && !closeHover.hovered ? "●" : "\u{F0156}"
                    visible: tab.front || tab.hovered
                    color: closeHover.hovered ? root.accentColor
                         : tab.front && root.modified ? root.accentColor
                         : root.mutedColor
                    font.family: root.uiFont
                    font.pixelSize: root.scaled(tab.front && root.modified && !closeHover.hovered ? 9 : 14)

                    MouseArea {
                        id: closeHover
                        readonly property bool hovered: containsMouse
                        anchors.fill: parent
                        anchors.margins: -root.scaled(4)
                        hoverEnabled: true
                        onClicked: root.closeRequested(tab.index)
                    }
                }
            }

            // A thin divider between neighbouring tabs that aren't in front.
            Rectangle {
                anchors.right: parent.right
                anchors.verticalCenter: parent.verticalCenter
                width: 1
                height: parent.height * 0.5
                visible: !tab.front && tab.index + 1 !== strip.currentIndex
                color: root.borderColor
            }
        }
    }
}
