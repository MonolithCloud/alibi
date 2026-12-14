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
    property color pageColor: "#101010"
    property color textColor: "#eeeeee"
    property color mutedColor: "#909191"
    property color accentColor: "#5584aa"
    property color borderColor: "#333333"
    property string uiFont: "monospace"

    signal headingChosen(int position, int textStart)

    // The last heading at or before the caret: the section being written.
    readonly property int currentHeading: {
        var found = -1;
        for (var i = 0; i < headings.length && headings[i].position <= cursorPosition; ++i)
            found = i;
        return found;
    }
    // How deep each heading sits under the ones before it, so a note that
    // jumps from # to #### indents one step rather than three.
    readonly property var depths: {
        var result = [];
        var stack = [];
        for (var i = 0; i < headings.length; ++i) {
            while (stack.length > 0 && stack[stack.length - 1] >= headings[i].level)
                stack.pop();
            result.push(stack.length);
            stack.push(headings[i].level);
        }
        return result;
    }

    function scaled(pixels) {
        return Math.max(1, Math.round(pixels * root.textScale));
    }

    color: pageColor

    // The left edge, between the page and the outline.
    Rectangle {
        anchors.left: parent.left
        anchors.top: parent.top
        anchors.bottom: parent.bottom
        width: 1
        color: root.borderColor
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
        color: root.accentColor
        font.family: root.uiFont
        font.pixelSize: root.scaled(13)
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
            readonly property bool topLevel: (root.depths[index] || 0) === 0
            color: hover.containsMouse ? Qt.rgba(root.accentColor.r, root.accentColor.g, root.accentColor.b, 0.1)
                                       : "transparent"

            // The section the caret is in, marked along its left edge.
            Rectangle {
                anchors.left: parent.left
                anchors.top: parent.top
                anchors.bottom: parent.bottom
                anchors.topMargin: root.scaled(5)
                anchors.bottomMargin: root.scaled(5)
                width: root.scaled(2)
                visible: entry.here
                color: root.accentColor
            }

            Label {
                anchors.fill: parent
                anchors.leftMargin: root.scaled(16) + (root.depths[entry.index] || 0) * root.scaled(14)
                anchors.rightMargin: root.scaled(12)
                verticalAlignment: Text.AlignVCenter
                text: entry.modelData.title
                textFormat: Text.PlainText
                elide: Text.ElideRight
                // Top-level headings carry the outline; the ones under them step back.
                color: entry.here ? root.accentColor : entry.topLevel ? root.textColor : root.mutedColor
                font.family: root.uiFont
                font.pixelSize: root.scaled(entry.topLevel ? 13 : 12)
                font.bold: entry.here || entry.topLevel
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
            font.family: root.uiFont
            font.pixelSize: root.scaled(12)
            text: qsTr("Headings (# Title) show up here.")
        }
    }
}
