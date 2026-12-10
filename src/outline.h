#pragma once

#include <QObject>
#include <QString>
#include <QVariantList>

// The headings of a Markdown note, for the outline beside the page.
class Outline : public QObject {
    Q_OBJECT

public:
    using QObject::QObject;

    // One map per ATX heading ("# Title" to "###### Title"), in order:
    // level, title (without its markers), position (where its line starts)
    // and textStart (where its title starts), in the editor's character
    // positions. Lines inside fenced code are code, not headings.
    Q_INVOKABLE static QVariantList headings(const QString &text);
};
