#include "markdownhighlighter.h"

#include <QAbstractTextDocumentLayout>
#include <QColor>
#include <QFont>
#include <QFontMetricsF>
#include <QTextBlock>
#include <QTextDocument>

#include <algorithm>
#include <utility>
#include <vector>

namespace {

bool hasInlineDelimiters(const QString &text) {
    return text.contains(QLatin1Char('*')) || text.contains(QLatin1Char('_'))
        || text.contains(QLatin1Char('[')) || text.contains(QLatin1Char('~'))
        || text.contains(QLatin1String("://")) || text.contains(QLatin1String("www."));
}

} // namespace

MarkdownHighlighter::MarkdownHighlighter(QTextDocument *document)
    : QSyntaxHighlighter(document) {
    rebuildFormats();
}

// One setter for the whole theme, so a theme change rehighlights once.
void MarkdownHighlighter::setTheme(bool darkMode, const QString &background,
                                   const QString &foreground, const QString &accent,
                                   const QString &codeBackground, const QString &highlight,
                                   const QStringList &headingColors) {
    if (m_darkMode == darkMode && m_customBackground == background
            && m_customForeground == foreground && m_customAccent == accent
            && m_customCodeBackground == codeBackground && m_customHighlight == highlight
            && m_customHeadingColors == headingColors)
        return;
    m_customHighlight = highlight;
    m_customHeadingColors = headingColors;

    m_darkMode = darkMode;
    m_customBackground = background;
    m_customForeground = foreground;
    m_customAccent = accent;
    m_customCodeBackground = codeBackground;
    rebuildFormats();
    rehighlightAll();
}

// Heading sizes are measured from the document's default font, so they have
// to be remeasured whenever the editor switches typeface or size.
void MarkdownHighlighter::refreshFont() {
    rebuildFormats();
    rehighlightAll();
}

void MarkdownHighlighter::setSearch(const QString &query, int currentMatchStart) {
    // An edit can carry the painted match away from an offset another match
    // now holds, so the offset matching is not enough to leave things be.
    const bool matchStayed = m_currentMatch.isNull() ? currentMatchStart < 0
                                                     : m_currentMatch.position() == currentMatchStart;
    if (m_searchQuery == query && m_currentMatchStart == currentMatchStart && matchStayed)
        return;
    const bool sameQuery = m_searchQuery == query;
    const QTextBlock left = m_currentMatch.isNull() ? QTextBlock() : m_currentMatch.block();
    m_searchQuery = query;
    if (!sameQuery)
        m_searchPattern = buildSearchPattern(query);
    m_currentMatchStart = currentMatchStart;
    m_currentMatch = QTextCursor();
    if (currentMatchStart >= 0 && document()) {
        m_currentMatch = QTextCursor(document());
        m_currentMatch.setPosition(qBound(0, currentMatchStart, document()->characterCount() - 1));
    }
    if (!sameQuery) {
        rehighlightAll();
        return;
    }

    // Only the current match moved, so restyle just the blocks it left and
    // entered rather than the whole document.
    const QTextBlock entered = m_currentMatch.isNull() ? QTextBlock() : m_currentMatch.block();
    if (left.isValid())
        rehighlightBlock(left);
    if (entered.isValid() && entered != left)
        rehighlightBlock(entered);
}

void MarkdownHighlighter::clearCurrentMatch() {
    m_currentMatchStart = -1;
    m_currentMatch = QTextCursor();
}

// QSyntaxHighlighter::rehighlight() marks the blocks dirty one at a time, and
// a laid-out document redoes layout work for the rest of itself after each
// one, so a full restyle grows with the square of its length: 40 s for a 2 MB
// file. A null page size makes the layout skip that work, so restyle under one
// and lay the document out once when the real size comes back.
//
// That layout has to finish here. Restoring the size only starts a lazy one,
// and Qt Quick's render thread would lay out whatever it reaches first,
// starting the layout's timers from the wrong thread.
void MarkdownHighlighter::rehighlightAll() {
    QTextDocument *doc = document();
    if (!doc) {
        rehighlight();
        return;
    }
    const QSizeF pageSize = doc->pageSize();
    doc->setPageSize(QSizeF(0, 0));
    rehighlight();
    doc->setPageSize(pageSize);
    if (QAbstractTextDocumentLayout *layout = doc->documentLayout())
        layout->documentSize();
}

qreal MarkdownHighlighter::headingScale(int level) {
    static const qreal scales[] = {1.5, 1.3, 1.15, 1.0, 1.0, 1.0};
    return scales[qBound(1, level, 6) - 1];
}

void MarkdownHighlighter::rebuildFormats() {
    const QColor background = !m_customBackground.isEmpty() ? QColor(m_customBackground)
        : (m_darkMode ? QColor(QStringLiteral("#101010")) : QColor(QStringLiteral("#ffffff")));
    const QColor text = !m_customForeground.isEmpty() ? QColor(m_customForeground)
        : (m_darkMode ? QColor(QStringLiteral("#eeeeee")) : QColor(QStringLiteral("#222324")));
    const QColor link = !m_customAccent.isEmpty() ? QColor(m_customAccent)
        : (m_darkMode ? QColor(QStringLiteral("#5584aa")) : QColor(QStringLiteral("#2077b2")));
    // Alibi: every colour comes from the Omarchy theme. Markers recede into
    // the page by a mix of its own two colours, as Folio's secondary text
    // does, rather than a fixed grey that suits only some themes; the marks
    // that give a line its shape (a heading's #, a quote's >) take the accent.
    const auto mix = [](const QColor &from, const QColor &to, qreal amount) {
        return QColor::fromRgbF(from.redF() + (to.redF() - from.redF()) * amount,
                                from.greenF() + (to.greenF() - from.greenF()) * amount,
                                from.blueF() + (to.blueF() - from.blueF()) * amount);
    };
    const QColor marker = mix(background, text, 0.38);
    const QColor quote = mix(background, text, 0.68);
    const QColor shapeMarker = mix(background, link, 0.8);
    const QColor highlight = !m_customHighlight.isEmpty() && QColor(m_customHighlight).isValid()
        ? QColor(m_customHighlight) : QColor(QStringLiteral("#e0af68"));

    m_markerFormat = QTextCharFormat();
    m_markerFormat.setForeground(marker);

    m_headingFormat = QTextCharFormat();
    m_headingFormat.setForeground(text);
    m_headingFormat.setFontWeight(QFont::Bold);

    // Alibi: headings step down in size by level, from the editor's own size
    // so they follow its zoom.
    const QFont base = document() ? document()->defaultFont() : QFont();
    for (int level = 1; level <= 6; ++level) {
        const qreal scale = headingScale(level);
        QTextCharFormat sized;
        if (scale != 1.0) {
            if (base.pixelSize() > 0)
                sized.setProperty(QTextFormat::FontPixelSize, qRound(base.pixelSize() * scale));
            else if (base.pointSizeF() > 0)
                sized.setFontPointSize(base.pointSizeF() * scale);
        }
        m_headingFormats[level - 1] = m_headingFormat;
        m_headingFormats[level - 1].merge(sized);
        m_headingMarkerFormats[level - 1] = sized;
        m_headingMarkerFormats[level - 1].setForeground(shapeMarker);
        // In the palette's colour for its level, when the theme has one; its
        // # then takes the same colour, quieter, instead of the accent.
        const QColor colour(m_customHeadingColors.value(level - 1));
        if (colour.isValid()) {
            m_headingFormats[level - 1].setForeground(colour);
            m_headingMarkerFormats[level - 1].setForeground(mix(background, colour, 0.6));
        }
    }

    m_boldFormat = QTextCharFormat();
    m_boldFormat.setFontWeight(QFont::Bold);

    m_italicFormat = QTextCharFormat();
    m_italicFormat.setFontItalic(true);

    m_codeFormat = QTextCharFormat();
    m_codeFormat.setForeground(text);
    if (!m_customCodeBackground.isEmpty())
        m_codeFormat.setBackground(QColor(m_customCodeBackground));

    // A fence recedes the way a heading's `#` does, over the panel it opens.
    m_fenceFormat = m_codeFormat;
    m_fenceFormat.setForeground(marker);

    m_openBoxFormat = QTextCharFormat();
    m_openBoxFormat.setForeground(link);
    m_doneBoxFormat = QTextCharFormat();
    m_doneBoxFormat.setForeground(marker);
    m_doneTaskFormat = QTextCharFormat();
    m_doneTaskFormat.setForeground(mix(background, text, 0.5));
    m_doneTaskFormat.setFontStrikeOut(true);

    m_quoteMarkerFormat = QTextCharFormat();
    m_quoteMarkerFormat.setForeground(shapeMarker);

    m_quoteFormat = QTextCharFormat();
    m_quoteFormat.setForeground(quote);
    m_quoteFormat.setFontItalic(true);

    m_linkFormat = QTextCharFormat();
    m_linkFormat.setForeground(link);
    m_linkFormat.setFontUnderline(true);

    m_missingLinkFormat = m_linkFormat;
    m_missingLinkFormat.setForeground(mix(background, link, 0.5));

    // Alibi: hidden syntax takes no room: the smallest font, its letters
    // pulled back by their own width, in the page's colour.
    m_hiddenMarkerFormat = QTextCharFormat();
    m_hiddenMarkerFormat.setForeground(background);
    m_hiddenMarkerFormat.setFontPointSize(1.0);
    QFont hiddenFont = base;
    hiddenFont.setPointSizeF(1.0);
    m_hiddenMarkerFormat.setFontLetterSpacingType(QFont::AbsoluteSpacing);
    m_hiddenMarkerFormat.setFontLetterSpacing(-QFontMetricsF(hiddenFont).horizontalAdvance(QLatin1Char('[')));

    m_clearFormat = QTextCharFormat();
    m_clearFormat.setForeground(QColor(Qt::transparent));

    m_searchFormat = QTextCharFormat();
    // Alibi: matches in the theme's yellow, mixed into the page so the text
    // over them still reads; the current one stronger.
    m_searchFormat.setBackground(mix(background, highlight, 0.3));
    m_currentSearchFormat = QTextCharFormat();
    m_currentSearchFormat.setBackground(mix(background, highlight, 0.6));
}

void MarkdownHighlighter::highlightBlock(const QString &text) {
    // A fenced run of code is literal from its opening fence through its
    // closing one, so no markup runs inside it. The state rides from block to
    // block, and Qt rehighlights the rest of the document when it changes.
    const int previous = previousBlockState();
    if (previous >= InsideFence) {
        const int fence = previous - InsideFence;
        const bool closing = closesFence(text, fence / 2 + 3,
                                         fence % 2 ? QLatin1Char('~') : QLatin1Char('`'));
        setCurrentBlockState(closing ? Prose : previous);
        setFormat(0, text.length(), closing ? m_fenceFormat : m_codeFormat);
        highlightSearch(text);
        return;
    }

    const int opening = openingFenceLength(text);
    if (opening > 0) {
        const bool tildes = text.trimmed().startsWith(QLatin1Char('~'));
        setCurrentBlockState(InsideFence + (opening - 3) * 2 + (tildes ? 1 : 0));
        setFormat(0, text.length(), m_fenceFormat);
        highlightSearch(text);
        return;
    }
    setCurrentBlockState(Prose);

    if (!text.isEmpty()) {
        highlightMarkers(text);
        if (text.contains(QLatin1Char('`')) || hasInlineDelimiters(text))
            highlightInline(text);
    }
    highlightSearch(text);
}

// Three or more backticks or tildes, indented at most three spaces. An info
// string may follow, but a backtick fence's may not hold a backtick:
// "```code```" is inline code.
int MarkdownHighlighter::openingFenceLength(const QString &text) {
    static const QRegularExpression openingRe(
        QStringLiteral("^ {0,3}(?:(`{3,})[^`]*|(~{3,}).*)$"));
    const QRegularExpressionMatch match = openingRe.match(text);
    return match.hasMatch() ? int(qMax(match.capturedLength(1), match.capturedLength(2))) : 0;
}

// At least as many of the same fence character as opened it, and nothing after.
bool MarkdownHighlighter::closesFence(const QString &text, int openingLength, QChar marker) {
    static const QRegularExpression closingRe(QStringLiteral("^ {0,3}(`{3,}|~{3,})\\s*$"));
    const QRegularExpressionMatch match = closingRe.match(text);
    return match.hasMatch() && match.capturedLength(1) >= openingLength
        && match.captured(1).at(0) == marker;
}

namespace {

// Each UTF-16 unit case-folded and, for Latin and Greek letters, stripped of
// its canonical diacritics: 'Ț' becomes 't'. Other scripts keep their marks,
// since there they tell letters apart (и and й, か and が), and Hangul
// syllables would fold to their first jamo. Surrogates map to themselves here
// and are folded in pairs by searchFolded.
const char16_t *searchFoldTable() {
    static const std::vector<char16_t> table = [] {
        std::vector<char16_t> folded(0x10000);
        for (int unit = 0; unit < 0x10000; ++unit) {
            const QChar original{char16_t(unit)};
            if (original.isSurrogate()) {
                folded[unit] = char16_t(unit);
                continue;
            }
            const QChar caseFolded = original.toCaseFolded();
            QChar base = caseFolded;
            while (base.decompositionTag() == QChar::Canonical) {
                const QChar next = base.decomposition().at(0);
                if (next.isSurrogate())
                    break;
                base = next.toCaseFolded();
            }
            const bool strips = base.script() == QChar::Script_Latin
                || base.script() == QChar::Script_Greek;
            folded[unit] = strips ? base.unicode() : caseFolded.unicode();
        }
        // A stroke or a missing dot is part of the letter, not a mark on it,
        // so these have no decomposition to strip.
        const std::pair<char16_t, char16_t> plain[] = {
            {u'\u0142', u'l'}, {u'\u0111', u'd'}, {u'\u00f8', u'o'},
            {u'\u0127', u'h'}, {u'\u0131', u'i'}};
        for (char16_t &unit : folded) {
            for (const auto &[from, to] : plain) {
                if (unit == from)
                    unit = to;
            }
        }
        return folded;
    }();
    return table.data();
}

// Romanian is written with ș and ț but much text has the older ş and ţ.
QChar commaBelow(QChar c) {
    if (c == QChar(0x015F))
        return QChar(0x0219);
    if (c == QChar(0x0163))
        return QChar(0x021B);
    return c;
}

// The text folded unit by unit through the table, folding surrogate pairs as
// the single letter each pair encodes, which stays a pair: 𐐀 becomes 𐐨.
QString searchFolded(const QString &text) {
    const char16_t *fold = searchFoldTable();
    const qsizetype size = text.size();
    QString folded(size, Qt::Uninitialized);
    const QChar *source = text.constData();
    QChar *target = folded.data();
    for (qsizetype i = 0; i < size; ++i) {
        const char16_t unit = source[i].unicode();
        if (QChar::isHighSurrogate(unit) && i + 1 < size && source[i + 1].isLowSurrogate()) {
            const char32_t caseFolded = QChar::toCaseFolded(
                QChar::surrogateToUcs4(unit, source[i + 1].unicode()));
            if (QChar::requiresSurrogates(caseFolded)) {
                target[i] = QChar(QChar::highSurrogate(caseFolded));
                target[i + 1] = QChar(QChar::lowSurrogate(caseFolded));
                ++i;
                continue;
            }
        }
        target[i] = QChar(fold[unit]);
    }
    return folded;
}

} // namespace

MarkdownHighlighter::SearchPattern MarkdownHighlighter::buildSearchPattern(const QString &query) {
    SearchPattern pattern;
    pattern.length = query.size();
    if (pattern.length == 0)
        return pattern;

    pattern.foldedQuery = searchFolded(query);
    // The query's accented letters, case-folded, which the text must match
    // as written rather than folded.
    for (qsizetype i = 0; i < pattern.length; ++i) {
        const QChar unit = query.at(i);
        const QChar caseFolded = unit.toCaseFolded();
        if (!unit.isSurrogate() && pattern.foldedQuery.at(i) != caseFolded)
            pattern.exact.append({i, commaBelow(caseFolded)});
    }
    return pattern;
}

QList<int> MarkdownHighlighter::findMatches(const QString &text, const SearchPattern &pattern) {
    QList<int> matches;
    if (pattern.length == 0 || text.size() < pattern.length)
        return matches;

    const QString foldedText = searchFolded(text);

    qsizetype from = 0;
    while ((from = foldedText.indexOf(pattern.foldedQuery, from)) >= 0) {
        const bool accentsMatch = std::all_of(
            pattern.exact.cbegin(), pattern.exact.cend(), [&](const auto &letter) {
                return commaBelow(text.at(from + letter.first).toCaseFolded()) == letter.second;
            });
        if (accentsMatch) {
            matches.append(int(from));
            from += pattern.length;
        } else {
            ++from;
        }
    }
    return matches;
}

QList<int> MarkdownHighlighter::findMatches(const QString &text, const QString &query) {
    if (query.isEmpty() || text.size() < query.size())
        return {};
    return findMatches(text, buildSearchPattern(query));
}

void MarkdownHighlighter::highlightSearch(const QString &text) {
    if (m_searchPattern.length == 0 || text.size() < m_searchPattern.length)
        return;

    const int length = m_searchQuery.length();
    for (const int from : findMatches(text, m_searchPattern)) {
        const int documentStart = currentBlock().position() + from;
        const QBrush background = documentStart == m_currentMatchStart
            ? m_currentSearchFormat.background()
            : m_searchFormat.background();
        for (int i = from; i < from + length; ++i) {
            QTextCharFormat format = this->format(i);
            if (format == m_hiddenMarkerFormat)
                continue;
            format.setBackground(background);
            setFormat(i, 1, format);
        }
    }
}

void MarkdownHighlighter::highlightMarkers(const QString &text) {
    int first = 0;
    while (first < text.length() && text.at(first).isSpace())
        ++first;
    if (first >= text.length())
        return;

    const QChar firstChar = text.at(first);
    if (first == 0 && firstChar == QLatin1Char('#')) {
        static const QRegularExpression headingRe(QStringLiteral("^(#{1,6})(\\s+)(.*)$"));
        const QRegularExpressionMatch heading = headingRe.match(text);
        if (heading.hasMatch()) {
            const int level = int(heading.capturedLength(1));
            setFormat(0, heading.capturedLength(1) + heading.capturedLength(2),
                      m_headingMarkerFormats[level - 1]);
            setFormat(heading.capturedStart(3), heading.capturedLength(3),
                      m_headingFormats[level - 1]);
            return;
        }
    }

    if (firstChar == QLatin1Char('>')) {
        static const QRegularExpression quoteRe(QStringLiteral("^(\\s*>+\\s?)(.*)$"));
        const QRegularExpressionMatch quote = quoteRe.match(text);
        if (quote.hasMatch()) {
            setFormat(0, quote.capturedLength(1), m_quoteMarkerFormat);
            setFormat(quote.capturedStart(2), quote.capturedLength(2), m_quoteFormat);
        }
    }

    if (firstChar == QLatin1Char('-') || firstChar == QLatin1Char('+')
            || firstChar == QLatin1Char('*') || firstChar.isDigit()) {
        static const QRegularExpression listRe(
            QStringLiteral("^(\\s*(?:[-+*]|\\d+[.)])\\s+)(.*)$"));
        const QRegularExpressionMatch list = listRe.match(text);
        if (list.hasMatch()) {
            setFormat(0, list.capturedLength(1), m_markerFormat);
            // Alibi: a todo's box, and for a done one, what it says.
            static const QRegularExpression boxRe(QStringLiteral("^\\[([ xX])\\](?=\\s|$)"));
            const QRegularExpressionMatch box = boxRe.match(list.captured(2));
            if (box.hasMatch()) {
                const int at = int(list.capturedStart(2));
                const bool done = box.captured(1) != QLatin1String(" ");
                setFormat(at, 3, done ? m_doneBoxFormat : m_openBoxFormat);
                // The words are struck, not the space before them.
                int words = at + 3;
                while (words < text.length() && text.at(words).isSpace())
                    ++words;
                if (done)
                    setFormat(words, int(text.length()) - words, m_doneTaskFormat);
            }
        }
    }

    if (isThematicBreak(text))
        setFormat(0, text.length(), m_markerFormat);
}

// A line of three or more -, * or _ (spaces allowed between) is a rule, not
// emphasis: "***" and "___" draw a line.
bool MarkdownHighlighter::isThematicBreak(const QString &text) {
    static const QRegularExpression ruleRe(QStringLiteral("^\\s{0,3}([-*_])(?:\\s*\\1){2,}\\s*$"));
    return ruleRe.match(text).hasMatch();
}

void MarkdownHighlighter::highlightInline(const QString &text) {
    // Inline styles merge onto what the block already set, so a heading stays
    // bold and a quote keeps its colour under emphasis. setFormat replaces, so
    // merge one character at a time.
    const auto mergeFormat = [this](int position, const QTextCharFormat &extra) {
        QTextCharFormat merged = format(position);
        merged.merge(extra);
        setFormat(position, 1, merged);
    };

    // Code keeps its own styling even when emphasis or a link encloses it.
    const QList<Span> code = codeSpans(text);
    QList<bool> inCode(text.length(), false);
    for (const Span &span : code) {
        for (int i = span.start; i < span.start + span.length; ++i) {
            mergeFormat(i, m_codeFormat);
            inCode[i] = true;
        }
    }

    // Outer markup first, so what it encloses has the last word: a link inside
    // bold keeps its colour. Strikethrough draws over code too.
    static const QTextCharFormat struck = [] {
        QTextCharFormat format;
        format.setFontStrikeOut(true);
        return format;
    }();
    QList<InlineMarkup> markup = inlineMarkup(text, code);
    std::stable_sort(markup.begin(), markup.end(),
                     [](const InlineMarkup &a, const InlineMarkup &b) {
                         return a.content.length > b.content.length;
                     });
    // Alibi: what a [[wiki link]] shows is what follows its "|", when it has
    // one; the target before it is syntax.
    const auto aliasTarget = [](const InlineMarkup &item) -> Span {
        if (item.kind != InlineKind::WikiLink || item.destination.length >= item.content.length)
            return {item.content.start, 0};
        return {item.content.start, item.destination.length + 1};
    };
    for (const InlineMarkup &item : markup) {
        const bool missing = item.kind == InlineKind::WikiLink && m_linkExists
            && !m_linkExists(text.mid(item.destination.start, item.destination.length));
        const QTextCharFormat &contentFormat =
            item.kind == InlineKind::Bold ? m_boldFormat
            : item.kind == InlineKind::Italic ? m_italicFormat
            : item.kind == InlineKind::Strikethrough ? struck
            : missing ? m_missingLinkFormat
                      : m_linkFormat;
        const int from = item.content.start + aliasTarget(item).length;
        for (int i = from; i < item.content.start + item.content.length; ++i) {
            if (!inCode[i] || item.kind == InlineKind::Strikethrough)
                mergeFormat(i, contentFormat);
        }
    }

    // Alibi: the markers of bold, italic and strikethrough always show,
    // receding as a heading's # and a list's - do: what is on the page is
    // what is in the file. A link's syntax is long and says little, so it
    // shows only while the caret is at that link, as in Obsidian. Last, so
    // no enclosing style colours them.
    const int caret = !m_caret.isNull() && m_caret.block() == currentBlock()
        ? m_caret.positionInBlock() : -1;
    for (const InlineMarkup &item : markup) {
        const Span target = aliasTarget(item);
        if (!isLink(item) || showsSyntax(item, caret)) {
            for (const Span &marker : {item.markers[0], item.markers[1], target}) {
                for (int i = marker.start; i < marker.start + marker.length; ++i)
                    mergeFormat(i, m_markerFormat);
            }
            continue;
        }
        Span closing = item.markers[1];
        Span leadingHash{item.content.start, 0};
        for (const LinkMark &mark : marksIn(text, caret)) {
            // The character under a mark stays as wide as ever, drawn clear.
            if (mark.position == closing.start)
                closing = {closing.start + 1, closing.length - 1};
            if (mark.position >= item.markers[0].start && mark.position < closing.start + closing.length)
                mergeFormat(mark.position, m_clearFormat);
        }
        // [[#Heading]] names a heading of this note: just the heading shows.
        if (item.kind == InlineKind::WikiLink && target.length == 0
                && text.at(item.content.start) == QLatin1Char('#'))
            leadingHash.length = 1;
        for (const Span &marker : {item.markers[0], closing, target, leadingHash}) {
            if (marker.length > 0)
                setFormat(marker.start, marker.length, m_hiddenMarkerFormat);
        }
    }
}

QList<MarkdownHighlighter::LinkMark> MarkdownHighlighter::marksIn(const QString &text, int caretInBlock) {
    QList<LinkMark> marks;
    if (!text.contains(QLatin1Char('[')))
        return marks;
    for (const InlineMarkup &item : inlineMarkup(text)) {
        if (!isLink(item) || showsSyntax(item, caretInBlock))
            continue;
        const QString destination = text.mid(item.destination.start, item.destination.length);
        if (item.kind == InlineKind::Link && isWebAddress(destination)) {
            marks.append({item.markers[1].start, QStringLiteral("\u2197")});
        } else if (item.kind == InlineKind::WikiLink
                   && item.destination.length == item.content.length) {
            const int hash = int(destination.indexOf(QLatin1Char('#')));
            if (hash > 0 && hash < destination.length() - 1)
                marks.append({item.destination.start + hash, QStringLiteral("\u203a")});
        }
    }
    return marks;
}

bool MarkdownHighlighter::isLink(const InlineMarkup &item) {
    // A bare address has no syntax to hide.
    return item.kind == InlineKind::WikiLink
        || (item.kind == InlineKind::Link && item.markers[0].length > 0);
}

bool MarkdownHighlighter::showsSyntax(const InlineMarkup &item, int caretInBlock) {
    return caretInBlock >= item.markers[0].start
        && caretInBlock <= item.markers[1].start + item.markers[1].length;
}

bool MarkdownHighlighter::isWebAddress(const QString &destination) {
    static const QRegularExpression scheme(QStringLiteral("^[a-z][a-z0-9+.-]*:"),
                                           QRegularExpression::CaseInsensitiveOption);
    const QString trimmed = destination.trimmed();
    return trimmed.startsWith(QLatin1String("www."), Qt::CaseInsensitive)
        || (scheme.match(trimmed).hasMatch() && !trimmed.startsWith(QLatin1String("file:"), Qt::CaseInsensitive));
}

void MarkdownHighlighter::setLinkResolver(std::function<bool(const QString &)> exists) {
    m_linkExists = std::move(exists);
    refreshLinks();
}

void MarkdownHighlighter::refreshLinks() {
    if (document())
        rehighlightAll();
}

void MarkdownHighlighter::setCaret(int position) {
    if (!document())
        return;
    const int clamped = qBound(0, position, document()->characterCount() - 1);
    if (!m_caret.isNull() && m_caret.position() == clamped)
        return;

    const bool hadCaret = !m_caret.isNull();
    const QTextBlock left = hadCaret ? m_caret.block() : QTextBlock();
    const int oldOffset = hadCaret ? m_caret.positionInBlock() : -1;
    if (!hadCaret) {
        m_caret = QTextCursor(document());
        // Loading a file inserts at the caret, which must not drag it along
        // to the end; the editor reports where it really went.
        m_caret.setKeepPositionOnInsert(true);
    }
    m_caret.setPosition(clamped);
    const QTextBlock entered = m_caret.block();
    const int newOffset = m_caret.positionInBlock();

    // Only a line whose links the caret came to or left is drawn again.
    const auto changes = [](const QTextBlock &block, int before, int after) {
        if (!block.isValid() || block.userState() >= InsideFence
                || block.previous().userState() >= InsideFence)
            return false;
        const QString text = block.text();
        if (!text.contains(QLatin1Char('[')))
            return false;
        const QList<InlineMarkup> markup = inlineMarkup(text);
        return std::any_of(markup.cbegin(), markup.cend(), [&](const InlineMarkup &item) {
            return isLink(item) && showsSyntax(item, before) != showsSyntax(item, after);
        });
    };
    if (left != entered) {
        if (changes(left, oldOffset, -1))
            rehighlightBlock(left);
        if (changes(entered, -1, newOffset))
            rehighlightBlock(entered);
    } else if (changes(entered, oldOffset, newOffset)) {
        rehighlightBlock(entered);
    }
}

QList<MarkdownHighlighter::LinkMark> MarkdownHighlighter::linkMarks() const {
    QList<LinkMark> marks;
    if (!document())
        return marks;
    for (QTextBlock block = document()->begin(); block.isValid(); block = block.next()) {
        if (block.userState() >= InsideFence || block.previous().userState() >= InsideFence)
            continue;
        const int caret = !m_caret.isNull() && m_caret.block() == block ? m_caret.positionInBlock() : -1;
        for (LinkMark mark : marksIn(block.text(), caret)) {
            mark.position += block.position();
            marks.append(mark);
        }
    }
    return marks;
}

QList<MarkdownHighlighter::Span> MarkdownHighlighter::codeSpans(const QString &text) {
    QList<Span> spans;
    int from = text.indexOf(QLatin1Char('`'));
    if (from < 0)
        return spans;

    while (from >= 0) {
        int backslashes = 0;
        for (int i = from - 1; i >= 0 && text.at(i) == QLatin1Char('\\'); --i)
            ++backslashes;
        if (backslashes % 2 != 0) {
            from = text.indexOf(QLatin1Char('`'), from + 1);
            continue;
        }

        // Backslashes escape opening backticks in prose, but are literal once
        // inside code, including immediately before the closing backtick.
        const int close = text.indexOf(QLatin1Char('`'), from + 1);
        if (close < 0)
            break;
        if (close == from + 1) {
            from = text.indexOf(QLatin1Char('`'), from + 1);
            continue;
        }
        spans.append({from, close - from + 1});
        from = text.indexOf(QLatin1Char('`'), close + 1);
    }
    return spans;
}

QList<MarkdownHighlighter::InlineMarkup> MarkdownHighlighter::inlineMarkup(const QString &text) {
    if (!hasInlineDelimiters(text))
        return {};
    return inlineMarkup(text, codeSpans(text));
}

QList<MarkdownHighlighter::InlineMarkup> MarkdownHighlighter::inlineMarkup(
    const QString &text, const QList<Span> &code) {
    QList<InlineMarkup> markup;
    const bool hasStar = text.contains(QLatin1Char('*'));
    const bool hasUnderscore = text.contains(QLatin1Char('_'));
    const bool hasBracket = text.contains(QLatin1Char('['));
    const bool hasTilde = text.contains(QLatin1Char('~'));
    const bool hasUrl = text.contains(QLatin1String("://")) || text.contains(QLatin1String("www."));
    if (!hasStar && !hasUnderscore && !hasBracket && !hasTilde && !hasUrl)
        return markup;
    if (isThematicBreak(text))
        return markup;

    const auto span = [](const QRegularExpressionMatch &match, int group) {
        return Span{int(match.capturedStart(group)), int(match.capturedLength(group))};
    };

    // Inline code is literal, so a `*`, `_` or `[` inside backticks is not a
    // marker: `default_line_height` keeps its underscores. Markup whose
    // markers land in a code span is dropped; markup that merely wraps one
    // (**bold with `code` inside**) still applies.
    // A backslash escapes a marker, as it does a backtick: \\*literal\\*.
    const auto escaped = [&text](int position) {
        int backslashes = 0;
        for (int i = position - 1; i >= 0 && text.at(i) == QLatin1Char('\\'); --i)
            ++backslashes;
        return backslashes % 2 != 0;
    };
    const auto append = [&](const InlineMarkup &item) {
        for (const Span &marker : item.markers) {
            if (escaped(marker.start))
                return false;
            for (const Span &span : code) {
                if (marker.start < span.start + span.length
                        && span.start < marker.start + marker.length)
                    return false;
            }
        }
        markup.append(item);
        return true;
    };

    // Alibi: a bare web address is a link as it stands, with no markers.
    // One inside a link's brackets or destination belongs to that link, and
    // one in code is code. Its characters are then masked, so the
    // underscores and asterisks of an address are never emphasis.
    QString unclaimed;
    if (hasUrl) {
        QList<Span> taken = code;
        if (hasBracket) {
            for (const QRegularExpression *re : {&markdownLinkRe(), &wikiLinkRe()}) {
                QRegularExpressionMatchIterator it = re->globalMatch(text);
                while (it.hasNext())
                    taken.append(span(it.next(), 0));
            }
        }
        static const QRegularExpression urlRe(
            QStringLiteral("(?<![\\w@/.:-])(?:https?://|www\\.)[^\\s<>\\[\\]]+"),
            QRegularExpression::UseUnicodePropertiesOption);
        static const QString trailing = QStringLiteral(".,;:!?'\"*_~");
        QRegularExpressionMatchIterator urls = urlRe.globalMatch(text);
        while (urls.hasNext()) {
            const QRegularExpressionMatch match = urls.next();
            const int start = int(match.capturedStart(0));
            int length = int(match.capturedLength(0));
            // Sentence punctuation after an address is not part of it, nor a
            // closing parenthesis that opened before it.
            for (;;) {
                const QChar last = text.at(start + length - 1);
                const QStringView inside = QStringView(text).mid(start, length);
                if (trailing.contains(last)
                        || (last == QLatin1Char(')') && inside.count(QLatin1Char('(')) < inside.count(QLatin1Char(')'))))
                    --length;
                else
                    break;
            }
            const int prefix = text.at(start) == QLatin1Char('w') ? 4 : int(text.indexOf(QLatin1String("//"), start)) + 2 - start;
            if (length <= prefix)
                continue;
            bool overlaps = false;
            for (const Span &other : taken)
                overlaps = overlaps || (start < other.start + other.length && other.start < start + length);
            if (overlaps)
                continue;
            markup.append({InlineKind::Link, {start, length}, {{start, 0}, {start + length, 0}},
                           {start, length}});
            if (unclaimed.isEmpty())
                unclaimed = text;
            for (int i = start; i < start + length; ++i)
                unclaimed[i] = QChar::ObjectReplacementCharacter;
        }
    }

    // "***word***" is bold and italic at once, as Ctrl+B then Ctrl+I writes it:
    // the outer two asterisks of each run are bold, the inner one italic. Its
    // runs are then masked so the patterns below do not split them again.
    if (hasStar && text.contains(QLatin1String("***"))) {
        static const QRegularExpression boldItalicRe(
            QStringLiteral("(?<!\\*)\\*\\*\\*(?![\\s*])(.*?[^\\s*])\\*\\*\\*(?!\\*)"));
        QRegularExpressionMatchIterator boldItalicMatches =
            boldItalicRe.globalMatch(unclaimed.isEmpty() ? text : unclaimed);
        while (boldItalicMatches.hasNext()) {
            const QRegularExpressionMatch match = boldItalicMatches.next();
            const Span whole = span(match, 0);
            const int end = whole.start + whole.length;
            if (!append({InlineKind::Bold, {whole.start + 2, whole.length - 4},
                         {{whole.start, 2}, {end - 2, 2}}}))
                continue;
            markup.append({InlineKind::Italic, span(match, 1),
                           {{whole.start + 2, 1}, {end - 3, 1}}});
            if (unclaimed.isEmpty())
                unclaimed = text;
            for (int i : {whole.start, whole.start + 1, whole.start + 2, end - 3, end - 2, end - 1})
                unclaimed[i] = QChar::ObjectReplacementCharacter;
        }
    }
    const QString &remaining = unclaimed.isEmpty() ? text : unclaimed;

    // Underscores only delimit emphasis at a word boundary, so identifiers such
    // as snake_case_name read as themselves. Asterisks delimit anywhere.
    if ((hasStar && remaining.contains(QLatin1String("**")))
            || (hasUnderscore && remaining.contains(QLatin1String("__")))) {
        static const QRegularExpression boldRe(
            QStringLiteral("\\*\\*(.+?)\\*\\*|(?<!\\w)__(.+?)__(?!\\w)"),
            QRegularExpression::UseUnicodePropertiesOption);
        QRegularExpressionMatchIterator boldMatches = boldRe.globalMatch(remaining);
        while (boldMatches.hasNext()) {
            const QRegularExpressionMatch match = boldMatches.next();
            const Span whole = span(match, 0);
            const int contentIndex = match.capturedStart(1) >= 0 ? 1 : 2;
            append({InlineKind::Bold, span(match, contentIndex),
                    {{whole.start, 2}, {whole.start + whole.length - 2, 2}}});
        }
    }

    // An asterisk delimiter may not be followed (opening) or preceded
    // (closing) by whitespace, so `* first *important* point` keeps its bullet
    // and `2 * 3 * 4` stays literal instead of pairing stray asterisks.
    if (hasStar || hasUnderscore) {
        static const QRegularExpression italicRe(
            QStringLiteral("(?<!\\*)\\*(?![\\s*])([^*\\n]*[^\\s*])\\*(?!\\*)|(?<!\\w)_([^_\\n]+)_(?!\\w)"),
            QRegularExpression::UseUnicodePropertiesOption);
        QRegularExpressionMatchIterator italicMatches = italicRe.globalMatch(remaining);
        while (italicMatches.hasNext()) {
            const QRegularExpressionMatch match = italicMatches.next();
            const Span whole = span(match, 0);
            const int contentIndex = match.capturedStart(1) >= 0 ? 1 : 2;
            append({InlineKind::Italic, span(match, contentIndex),
                    {{whole.start, 1}, {whole.start + whole.length - 1, 1}}});
        }
    }

    // Exactly two tildes, opening before text and closing after it.
    if (hasTilde && remaining.contains(QLatin1String("~~"))) {
        static const QRegularExpression strikeRe(
            QStringLiteral("(?<!~)~~(?![\\s~])(.*?[^\\s~])~~(?!~)"));
        QRegularExpressionMatchIterator strikeMatches = strikeRe.globalMatch(remaining);
        while (strikeMatches.hasNext()) {
            const QRegularExpressionMatch match = strikeMatches.next();
            const Span whole = span(match, 0);
            append({InlineKind::Strikethrough, span(match, 1),
                    {{whole.start, 2}, {whole.start + whole.length - 2, 2}}});
        }
    }

    if (hasBracket && remaining.contains(QLatin1String("]("))) {
        QRegularExpressionMatchIterator linkMatches = markdownLinkRe().globalMatch(remaining);
        while (linkMatches.hasNext()) {
            const QRegularExpressionMatch match = linkMatches.next();
            const Span whole = span(match, 0);
            const Span content = span(match, 1);
            const int contentEnd = content.start + content.length;
            append({InlineKind::Link, content,
                    {{whole.start, 1},
                     {contentEnd, whole.start + whole.length - contentEnd}},
                    span(match, 2)});
        }
    }

    // Alibi: [[Note]], [[Note#Heading]] and [[Note|what it shows]] link to
    // another note in the vault, as Obsidian writes them. The destination is
    // what comes before the "|".
    if (hasBracket && remaining.contains(QLatin1String("[["))) {
        QRegularExpressionMatchIterator wikiMatches = wikiLinkRe().globalMatch(remaining);
        while (wikiMatches.hasNext()) {
            const QRegularExpressionMatch match = wikiMatches.next();
            const Span whole = span(match, 0);
            const Span inner = span(match, 1);
            const int bar = int(match.captured(1).indexOf(QLatin1Char('|')));
            const Span target{inner.start, bar < 0 ? inner.length : bar};
            if (match.captured(1).left(target.length).trimmed().isEmpty())
                continue;
            append({InlineKind::WikiLink, inner,
                    {{whole.start, 2}, {inner.start + inner.length, 2}}, target});
        }
    }

    return markup;
}

const QRegularExpression &MarkdownHighlighter::markdownLinkRe() {
    static const QRegularExpression re(
        QStringLiteral("\\[([^\\]]+)\\]\\(((?:\\\\.|\\([^()]*\\)|[^()])+)\\)"));
    return re;
}

const QRegularExpression &MarkdownHighlighter::wikiLinkRe() {
    static const QRegularExpression re(QStringLiteral("\\[\\[([^\\[\\]\\n]+)\\]\\]"));
    return re;
}

QString MarkdownHighlighter::wikiLinkAt(const QString &text, int position) {
    if (position < 0 || position >= text.length())
        return {};
    for (const InlineMarkup &item : inlineMarkup(text)) {
        if (item.kind == InlineKind::WikiLink && position >= item.content.start
                && position < item.content.start + item.content.length)
            return text.mid(item.destination.start, item.destination.length).trimmed();
    }
    return {};
}

QString MarkdownHighlighter::linkUrlAt(const QString &text, int position) {
    if (position < 0 || position >= text.length())
        return {};

    const QList<InlineMarkup> markup = inlineMarkup(text);
    for (const InlineMarkup &item : markup) {
        if (item.kind != InlineKind::Link
                || position < item.content.start
                || position >= item.content.start + item.content.length) {
            continue;
        }
        // Markdown escapes punctuation in a destination, as the editor does
        // for parentheses; show the URL itself.
        static const QRegularExpression escapedPunctuation(
            QStringLiteral(R"(\\([!-/:-@\[-`{-~]))"));
        return text.mid(item.destination.start, item.destination.length)
            .replace(escapedPunctuation, QStringLiteral("\\1"));
    }
    return {};
}
