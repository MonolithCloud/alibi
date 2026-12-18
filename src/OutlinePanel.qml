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
    // Alibi: the note's words, in the panel's foot.
    property int wordCount: 0

    signal headingChosen(int position, int textStart)
    // Alibi: Escape in the list, to hand the keyboard back to the page.
    signal doneWithKeyboard()

    // Alibi: the keyboard into the list (Alt+→), on the heading being written.
    function focusList() {
        list.currentIndex = Math.max(0, root.currentHeading);
        // In view, however the list was scrolled with the mouse.
        if (list.count > 0)
            list.positionViewAtIndex(list.currentIndex, ListView.Contain);
        list.forceActiveFocus();
    }
    readonly property bool hasKeyboard: list.activeFocus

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

    ListView {
        id: list
        objectName: "outlineList"
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.top: parent.top
        anchors.bottom: parent.bottom
        anchors.topMargin: 12
        anchors.bottomMargin: root.scaled(36)
        clip: true
        spacing: 1
        boundsBehavior: Flickable.StopAtBounds
        model: root.headings
        currentIndex: -1
        highlightMoveDuration: 0
        keyNavigationWraps: false

        // Up and Down move (the ListView's own), Enter goes to the heading.
        Keys.onPressed: function(event) {
            if ((event.key === Qt.Key_Return || event.key === Qt.Key_Enter || event.key === Qt.Key_Space)
                    && currentIndex >= 0 && currentIndex < root.headings.length) {
                root.headingChosen(root.headings[currentIndex].position, root.headings[currentIndex].textStart);
            } else if (event.key === Qt.Key_Escape) {
                root.doneWithKeyboard();
            } else if (event.key === Qt.Key_Home && count > 0) {
                currentIndex = 0;
            } else if (event.key === Qt.Key_End && count > 0) {
                currentIndex = count - 1;
            } else {
                return;
            }
            event.accepted = true;
        }
        ScrollBar.vertical: UiScrollBar {}

        delegate: Item {
            id: entry
            required property int index
            required property var modelData
            readonly property bool here: index === root.currentHeading
            // Alibi: the row the keyboard is on, ringed in the accent as
            // the notes list rings its own.
            readonly property bool keyed: list.activeFocus && index === list.currentIndex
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
                border.width: entry.keyed ? 1 : 0
                border.color: theme.accent

                UiText {
                    anchors.fill: parent
                    anchors.leftMargin: 14 + entry.depth * root.scaled(14)
                    anchors.rightMargin: 10
                    verticalAlignment: Text.AlignVCenter
                    text: entry.modelData.title
                    elide: Text.ElideRight
                    // Quieter than the page beside it: top-level headings a
                    // little dimmed, the ones under them more, and the one
                    // being written in the accent.
                    color: entry.here ? theme.accent
                         : entry.depth === 0 ? Qt.alpha(theme.foreground, 0.75)
                         : Qt.alpha(theme.secondaryForeground, 0.85)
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

    // The foot: the note's length, where the page's footer had it, level
    // with the footer's status on the left.
    UiText {
        objectName: "outlineWordCount"
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.bottom: parent.bottom
        anchors.leftMargin: 26
        anchors.rightMargin: 12
        anchors.bottomMargin: 10
        elide: Text.ElideRight
        color: theme.secondaryForeground
        size: 12
        text: qsTr("%n Words", "", root.wordCount)
    }
}
