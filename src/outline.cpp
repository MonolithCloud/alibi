#include "outline.h"

#include <QRegularExpression>
#include <QVariantMap>

QVariantList Outline::headings(const QString &text) {
    static const QRegularExpression atx(QStringLiteral("^ {0,3}(#{1,6})[ \\t]+(.*?)(?:[ \\t]+#+)?[ \\t]*$"));
    static const QRegularExpression fence(QStringLiteral("^ {0,3}(`{3,}|~{3,})"));
    // Emphasis and code markers say how a title looks, not what it says.
    static const QRegularExpression markup(QStringLiteral("(\\*\\*|__|~~|`|(?<![\\w*])\\*|\\*(?![\\w*])|(?<!\\w)_|_(?!\\w))"));

    QVariantList found;
    QString openFence;
    qsizetype position = 0;
    // A line separator (U+2028) breaks a line on screen but not a paragraph,
    // and a heading is a paragraph, so only newlines count here.
    for (const QString &line : text.split(QLatin1Char('\n'))) {
        const qsizetype lineStart = position;
        position += line.size() + 1;

        const QRegularExpressionMatch fenceMatch = fence.match(line);
        if (!openFence.isEmpty()) {
            // A fence closes with the same character, at least as many times.
            if (fenceMatch.hasMatch() && fenceMatch.captured(1).at(0) == openFence.at(0)
                && fenceMatch.captured(1).size() >= openFence.size()
                && line.mid(fenceMatch.capturedEnd()).trimmed().isEmpty())
                openFence.clear();
            continue;
        }
        if (fenceMatch.hasMatch()) {
            openFence = fenceMatch.captured(1);
            continue;
        }

        const QRegularExpressionMatch heading = atx.match(line);
        if (!heading.hasMatch())
            continue;
        QString title = heading.captured(2);
        title.remove(markup);
        title = title.trimmed();
        if (title.isEmpty())
            continue;
        found.append(QVariantMap{{QStringLiteral("level"), int(heading.captured(1).size())},
                                 {QStringLiteral("title"), title},
                                 {QStringLiteral("position"), int(lineStart)},
                                 {QStringLiteral("textStart"), int(lineStart + heading.capturedStart(2))}});
    }
    return found;
}
