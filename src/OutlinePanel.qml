import QtQuick
import QtQuick.Controls

// The note's headings on the right of the page, indented by level. The one
// the caret is under is marked, and a click goes to it.
Rectangle {
    id: root
    objectName: "outlinePanel"

    // From Outline.headings(): level, title, position, textStart.
    property var headings: []
    property int cursorPosition: 0
    property real textScale: 1
    property color panelColor: "#181818"
    property color textColor: "#eeeeee"
    property color mutedColor: "#909191"
    property color accentColor: "#5584aa"

    signal headingChosen(int position, int textStart)

    // The last heading at or before the caret: the section being written.
    readonly property int currentHeading: {
        var found = -1;
        for (var i = 0; i < headings.length && headings[i].position <= cursorPosition; ++i)
            found = i;
        return found;
    }
    // Indents count from the biggest heading there is, so a note that starts
    // at ## doesn't waste the first step.
    readonly property int topLevel: {
        var level = 6;
        for (var i = 0; i < headings.length; ++i)
            level = Math.min(level, headings[i].level);
        return level;
    }

    function scaled(pixels) {
        return Math.max(1, Math.round(pixels * root.textScale));
    }

    color: panelColor

    // The left edge, between the page and the outline.
    Rectangle {
        anchors.left: parent.left
        anchors.top: parent.top
        anchors.bottom: parent.bottom
        width: 1
        color: Qt.rgba(root.textColor.r, root.textColor.g, root.textColor.b, 0.08)
    }

    Label {
        id: heading
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.top: parent.top
        anchors.leftMargin: root.scaled(16)
        anchors.rightMargin: root.scaled(12)
        height: root.scaled(40)
        verticalAlignment: Text.AlignVCenter
        text: qsTr("Outline")
        color: root.mutedColor
        font.pixelSize: root.scaled(12)
        font.bold: true
    }

    ListView {
        id: list
        objectName: "outlineList"
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.top: heading.bottom
        anchors.bottom: parent.bottom
        anchors.bottomMargin: root.scaled(36)
        clip: true
        boundsBehavior: Flickable.StopAtBounds
        model: root.headings
        ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }

        delegate: Rectangle {
            id: entry
            required property int index
            required property var modelData
            readonly property bool here: index === root.currentHeading

            width: ListView.view.width
            height: root.scaled(28)
            color: hover.containsMouse ? Qt.rgba(root.textColor.r, root.textColor.g, root.textColor.b, 0.06)
                                       : "transparent"

            // The section the caret is in, marked along its left edge.
            Rectangle {
                anchors.left: parent.left
                anchors.top: parent.top
                anchors.bottom: parent.bottom
                anchors.topMargin: root.scaled(5)
                anchors.bottomMargin: root.scaled(5)
                width: 2
                visible: entry.here
                color: root.accentColor
            }

            Label {
                anchors.fill: parent
                anchors.leftMargin: root.scaled(16) + (entry.modelData.level - root.topLevel) * root.scaled(12)
                anchors.rightMargin: root.scaled(12)
                verticalAlignment: Text.AlignVCenter
                text: entry.modelData.title
                textFormat: Text.PlainText
                elide: Text.ElideRight
                color: entry.here ? root.textColor : root.mutedColor
                font.pixelSize: root.scaled(entry.modelData.level === root.topLevel ? 13 : 12)
                font.bold: entry.here
            }

            MouseArea {
                id: hover
                anchors.fill: parent
                hoverEnabled: true
                cursorShape: Qt.PointingHandCursor
                onClicked: root.headingChosen(entry.modelData.position, entry.modelData.textStart)
            }
        }

        Label {
            anchors.centerIn: parent
            width: parent.width - root.scaled(32)
            visible: root.headings.length === 0
            horizontalAlignment: Text.AlignHCenter
            wrapMode: Text.Wrap
            color: root.mutedColor
            font.pixelSize: root.scaled(12)
            text: qsTr("Headings (# Title) show up here.")
        }
    }
}
