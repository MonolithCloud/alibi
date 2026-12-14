import QtQuick
import QtQuick.Controls

// The note's headings on the right of the page, laid out as Folio lays out
// its sidebar: a small capitalised label, then rows inset from the edges,
// the one the caret is under in a wash of the accent. A click goes to it.
Rectangle {
    id: root
    objectName: "outlinePanel"

    // From Outline.headings(): level, title, position, textStart.
    property var headings: []
    property int cursorPosition: 0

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
        return Math.max(1, Math.round(pixels * theme.textScale));
    }

    color: theme.background

    // The left edge, between the page and the outline.
    Rectangle {
        anchors.left: parent.left
        anchors.top: parent.top
        anchors.bottom: parent.bottom
        width: 1
        color: Qt.alpha(theme.foreground, 0.12)
    }

    UiText {
        id: heading
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.top: parent.top
        anchors.leftMargin: 26
        anchors.rightMargin: 12
        anchors.topMargin: 20
        text: qsTr("Outline")
        color: theme.secondaryForeground
        size: 11
        font.letterSpacing: 1.3
        font.capitalization: Font.AllUppercase
    }

    ListView {
        id: list
        objectName: "outlineList"
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.top: heading.bottom
        anchors.bottom: parent.bottom
        anchors.topMargin: 6
        anchors.bottomMargin: root.scaled(36)
        clip: true
        spacing: 1
        boundsBehavior: Flickable.StopAtBounds
        model: root.headings
        ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }

        delegate: Item {
            id: entry
            required property int index
            required property var modelData
            readonly property bool here: index === root.currentHeading
            readonly property int depth: root.depths[index] || 0

            width: ListView.view.width
            height: root.scaled(28)

            Rectangle {
                anchors.fill: parent
                anchors.leftMargin: 12
                anchors.rightMargin: 12
                radius: Math.min(4, theme.radius)
                color: entry.here ? Qt.alpha(theme.accent, 0.16)
                     : hover.containsMouse ? Qt.alpha(theme.foreground, 0.06)
                     : "transparent"

                UiText {
                    anchors.fill: parent
                    anchors.leftMargin: 14 + entry.depth * root.scaled(14)
                    anchors.rightMargin: 10
                    verticalAlignment: Text.AlignVCenter
                    text: entry.modelData.title
                    elide: Text.ElideRight
                    // Top-level headings carry the outline; the ones under them step back.
                    color: entry.here ? theme.accent
                         : entry.depth === 0 ? theme.foreground
                         : theme.secondaryForeground
                }
            }

            MouseArea {
                id: hover
                anchors.fill: parent
                hoverEnabled: true
                cursorShape: Qt.PointingHandCursor
                onClicked: root.headingChosen(entry.modelData.position, entry.modelData.textStart)
            }
        }

        UiText {
            anchors.centerIn: parent
            width: parent.width - 48
            visible: root.headings.length === 0
            horizontalAlignment: Text.AlignHCenter
            wrapMode: Text.Wrap
            color: theme.secondaryForeground
            size: 12
            text: qsTr("Headings (# Title) show up here.")
        }
    }
}
