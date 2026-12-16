import QtQuick
import QtQuick.Controls

// Alibi: the notes (or a note's headings) a [[wiki link]] being typed can
// name, under the caret. It never takes the keyboard: the editor keeps
// typing into the link and hands it Up, Down, Enter, Tab and Escape.
// Drawn as Folio draws its menus: the page with a faint edge, the row in
// hand washed in the accent.
Popup {
    id: picker

    // Maps with name, detail (a folder, or a heading's level) and insert.
    property var entries: []
    property int current: 0
    readonly property int visibleRows: 8

    signal chosen(var entry)

    function scaled(pixels) {
        return Math.max(1, Math.round(pixels * theme.textScale));
    }

    function move(step) {
        if (entries.length === 0)
            return;
        current = (current + step + entries.length) % entries.length;
        list.positionViewAtIndex(current, ListView.Contain);
    }

    function choose() {
        if (current >= 0 && current < entries.length)
            chosen(entries[current]);
    }

    onEntriesChanged: {
        current = 0;
        list.positionViewAtBeginning();
    }

    // In quickly, gone at once: it comes and goes with the typing.
    enter: Transition {
        NumberAnimation { property: "opacity"; from: 0; to: 1; duration: 90 }
    }
    exit: null

    focus: false
    modal: false
    closePolicy: Popup.NoAutoClose
    padding: 4
    margins: 8
    width: scaled(340)
    height: topPadding + bottomPadding + Math.min(entries.length, visibleRows) * scaled(30)

    background: Rectangle {
        color: theme.background
        border.width: 1
        border.color: Qt.alpha(theme.foreground, 0.16)
        radius: Math.min(6, theme.radius)
    }

    contentItem: ListView {
        id: list
        objectName: "linkPickerList"
        clip: true
        model: picker.entries
        boundsBehavior: Flickable.StopAtBounds
        currentIndex: picker.current

        delegate: Item {
            id: row
            required property var modelData
            required property int index
            width: ListView.view.width
            height: picker.scaled(30)

            Rectangle {
                anchors.fill: parent
                radius: Math.min(4, theme.radius)
                color: row.index === picker.current ? Qt.alpha(theme.accent, 0.18) : "transparent"
            }

            UiText {
                id: nameText
                anchors.left: parent.left
                anchors.leftMargin: 10
                anchors.verticalCenter: parent.verticalCenter
                width: Math.min(implicitWidth, parent.width - 20 - (detailText.text ? picker.scaled(60) : 0))
                text: row.modelData.name
                color: theme.foreground
                elide: Text.ElideRight
            }

            UiText {
                id: detailText
                anchors.left: nameText.right
                anchors.leftMargin: 10
                anchors.right: parent.right
                anchors.rightMargin: 10
                anchors.verticalCenter: parent.verticalCenter
                text: row.modelData.detail
                color: Qt.alpha(theme.foreground, 0.5)
                size: 12
                horizontalAlignment: Text.AlignRight
                elide: Text.ElideLeft
            }

            MouseArea {
                anchors.fill: parent
                hoverEnabled: true
                cursorShape: Qt.PointingHandCursor
                onEntered: picker.current = row.index
                onClicked: picker.chosen(row.modelData)
            }
        }
    }
}
