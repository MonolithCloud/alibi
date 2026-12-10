import QtQuick
import QtQuick.Controls
import QtQuick.Layouts

// The open notes as tabs along the top of the page. The tab in front takes
// the page's colour, so it reads as part of it; the rest sit on the panel.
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

    signal selected(int index)
    signal closeRequested(int index)

    function scaled(pixels) {
        return Math.max(1, Math.round(pixels * root.textScale));
    }

    color: panelColor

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
            color: front ? root.pageColor
                 : hovered ? Qt.rgba(root.textColor.r, root.textColor.g, root.textColor.b, 0.05)
                 : "transparent"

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
                    color: root.textColor
                    opacity: tab.front ? 1 : 0.6
                    font.pixelSize: root.scaled(13)
                    elide: Text.ElideRight
                }

                // The close cross, which in front shows a dot instead while
                // there are unsaved words, unless the pointer is on it.
                Label {
                    objectName: "closeTab"
                    Layout.preferredWidth: root.scaled(16)
                    horizontalAlignment: Text.AlignHCenter
                    text: tab.front && root.modified && !closeHover.hovered ? "●" : "×"
                    visible: tab.front || tab.hovered
                    color: closeHover.hovered ? root.textColor : root.mutedColor
                    font.pixelSize: root.scaled(tab.front && root.modified && !closeHover.hovered ? 9 : 16)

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
                color: Qt.rgba(root.textColor.r, root.textColor.g, root.textColor.b, 0.1)
            }
        }
    }
}
