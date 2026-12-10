import QtQuick
import QtQuick.Controls
import QtQuick.Window

// A line icon in the style of the footer's, for the vault sidebar.
Item {
    id: control

    // "note" or "folder", each with a plus.
    property string iconName
    property color iconColor: "#666666"
    property string tooltip
    property color tooltipColor: "#22221f"
    property color tooltipTextColor: "#d0d0d0"
    property real size: 16

    signal clicked()

    width: size
    height: size

    ToolTip {
        id: tip
        visible: hitArea.containsMouse && control.tooltip.length > 0
        text: control.tooltip
        background: Rectangle {
            radius: 4
            color: control.tooltipColor
        }
        contentItem: Text {
            text: tip.text
            font: tip.font
            color: control.tooltipTextColor
        }
    }

    Canvas {
        id: iconCanvas

        readonly property real dpr: Screen.devicePixelRatio
        width: control.width * dpr
        height: control.height * dpr
        transformOrigin: Item.TopLeft
        scale: 1 / dpr
        onDprChanged: requestPaint()

        onPaint: {
            var context = getContext("2d");
            context.setTransform(1, 0, 0, 1, 0, 0);
            context.clearRect(0, 0, width, height);
            var unit = dpr * control.size / 16;
            context.setTransform(unit, 0, 0, unit, 0, 0);
            context.strokeStyle = control.iconColor;
            context.lineWidth = 1.4;
            context.lineCap = "round";
            context.lineJoin = "round";
            context.beginPath();
            if (control.iconName === "note") {
                context.moveTo(9.5, 2.5);
                context.lineTo(3.5, 2.5);
                context.lineTo(3.5, 13.5);
                context.lineTo(12.5, 13.5);
                context.lineTo(12.5, 7.5);
            } else {
                context.moveTo(9, 13);
                context.lineTo(1.5, 13);
                context.lineTo(1.5, 3.5);
                context.lineTo(5.5, 3.5);
                context.lineTo(7.5, 5.5);
                context.lineTo(9, 5.5);
            }
            // The plus, top right.
            context.moveTo(13, 1.5);
            context.lineTo(13, 6.5);
            context.moveTo(10.5, 4);
            context.lineTo(15.5, 4);
            context.stroke();
        }

        Connections {
            target: control
            function onIconColorChanged() { iconCanvas.requestPaint(); }
            function onIconNameChanged() { iconCanvas.requestPaint(); }
            function onSizeChanged() { iconCanvas.requestPaint(); }
        }
    }

    MouseArea {
        id: hitArea
        anchors.centerIn: parent
        width: control.size * 1.75
        height: control.size * 1.75
        hoverEnabled: true
        cursorShape: Qt.PointingHandCursor
        onClicked: control.clicked()
    }
}
