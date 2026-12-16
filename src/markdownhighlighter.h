#pragma once

#include <QRegularExpression>
#include <QSyntaxHighlighter>
#include <QTextCharFormat>
#include <QTextCursor>

#include <functional>

class MarkdownHighlighter : public QSyntaxHighlighter {
    Q_OBJECT

public:
    explicit MarkdownHighlighter(QTextDocument *document);

    void setTheme(bool darkMode, const QString &background, const QString &foreground,
                  const QString &accent, const QString &codeBackground,
                  const QString &highlight = QString(),
                  const QStringList &headingColors = QStringList());
    // Alibi: how much larger a heading of each level (1 to 6) is than the
    // body text, so a chapter reads apart from its sections.
    static qreal headingScale(int level);
    // Alibi: where the caret is. A link's syntax ([[ ]], the target before
    // a "|", a Markdown link's brackets and address) hides while the caret is
    // away from that link, as Obsidian's Live Preview does, and shows while
    // it is in or against it, to be edited. Only the lines it leaves and
    // enters are drawn again. Other markers always show.
    void setCaret(int position);
    // Alibi: whether the note a [[wiki link]] names exists; one that doesn't
    // is drawn fainter. Unset, every link counts as there.
    void setLinkResolver(std::function<bool(const QString &)> exists);
    // Draws every link again, as after notes come or go.
    void refreshLinks();
    // Alibi: marks the window draws over characters a hidden link keeps
    // clear (their width, no colour): a ↗ on the "]" closing a Markdown link
    // to a web address, and a › on the "#" between a [[note#heading]]'s
    // note and heading. Document positions, in order.
    struct LinkMark {
        int position;
        QString glyph;
    };
    QList<LinkMark> linkMarks() const;
    // A destination that opens in the browser (or another app) rather than
    // in Alibi: one with a scheme other than file:, or starting www.
    static bool isWebAddress(const QString &destination);
    void setSearch(const QString &query, int currentMatchStart);
    void clearCurrentMatch();
    void refreshFont();

    struct Span {
        int start;
        int length;
    };

    enum class InlineKind { Bold, Italic, Strikethrough, Link, WikiLink };

    // Carried from block to block so a fenced run of code knows it is inside
    // one. Stored on the block, which is where Backend reads it.
    // Inside a fence the state is InsideFence plus twice the fence characters
    // past three that opened it, plus one for tildes, since only a fence of the
    // same character at least that long closes it.
    enum BlockState { Prose = 0, InsideFence = 1 };

    struct InlineMarkup {
        InlineKind kind;
        Span content;
        Span markers[2];
        Span destination{};
    };

    // Single source of truth for inline markdown spans: the highlighter uses it
    // to style content and hide markers, and Backend to find what the caret
    // sits in.
    static QList<InlineMarkup> inlineMarkup(const QString &text);
    static QString linkUrlAt(const QString &text, int position);
    // Alibi: the note a [[wiki link]] at position names, with any #heading.
    static QString wikiLinkAt(const QString &text, int position);
    static const QRegularExpression &markdownLinkRe();
    static const QRegularExpression &wikiLinkRe();

    // Inline code spans, backticks included.
    static QList<Span> codeSpans(const QString &text);
    static int openingFenceLength(const QString &text);
    static bool isThematicBreak(const QString &text);
    static bool closesFence(const QString &text, int openingLength,
                            QChar marker = QLatin1Char('`'));

    // Where query occurs in text, ignoring case and, for the query's plain
    // Latin and Greek letters, diacritics: "tara" finds "țară". An accented
    // letter in the query matches only itself, though ş and ș, ţ and ț count
    // as one. Folding keeps one UTF-16 unit per unit, so offsets and lengths
    // are the text's own.
    static QList<int> findMatches(const QString &text, const QString &query);

protected:
    void highlightBlock(const QString &text) override;

private:
    struct SearchPattern {
        QString foldedQuery;
        QList<std::pair<qsizetype, QChar>> exact;
        qsizetype length = 0;
    };

    static SearchPattern buildSearchPattern(const QString &query);
    static QList<int> findMatches(const QString &text, const SearchPattern &pattern);
    static QList<InlineMarkup> inlineMarkup(const QString &text, const QList<Span> &code);

    void rebuildFormats();
    void rehighlightAll();
    void highlightMarkers(const QString &text);
    void highlightInline(const QString &text);
    void highlightSearch(const QString &text);

    bool m_darkMode = true;
    QString m_customBackground;
    QString m_customForeground;
    QString m_customAccent;
    QString m_customCodeBackground;
    QString m_customHighlight;
    QStringList m_customHeadingColors;
    QTextCharFormat m_markerFormat;
    QTextCharFormat m_headingFormat;
    // Alibi: per level, 1 to 6 at 0 to 5, sized and in the theme's colours.
    QTextCharFormat m_headingFormats[6];
    QTextCharFormat m_headingMarkerFormats[6];
    QTextCharFormat m_boldFormat;
    QTextCharFormat m_italicFormat;
    QTextCharFormat m_codeFormat;
    QTextCharFormat m_fenceFormat;
    QTextCharFormat m_quoteFormat;
    QTextCharFormat m_quoteMarkerFormat;
    // Alibi: a todo's open box calls for attention; a done one, box and
    // text, steps back.
    QTextCharFormat m_openBoxFormat;
    QTextCharFormat m_doneBoxFormat;
    QTextCharFormat m_doneTaskFormat;
    QTextCharFormat m_linkFormat;
    // Alibi: a [[link]] to a note that isn't there yet; a link's syntax
    // while the caret is away (no width, no colour); and the "]" kept for a
    // web link's ↗ (its width, no colour).
    QTextCharFormat m_missingLinkFormat;
    QTextCharFormat m_hiddenMarkerFormat;
    QTextCharFormat m_clearFormat;
    QTextCursor m_caret;
    std::function<bool(const QString &)> m_linkExists;
    static bool isLink(const InlineMarkup &item);
    static bool showsSyntax(const InlineMarkup &item, int caretInBlock);
    // Where in a block's text the marks of its hidden links go.
    static QList<LinkMark> marksIn(const QString &text, int caretInBlock);
    QString m_searchQuery;
    SearchPattern m_searchPattern;
    int m_currentMatchStart = -1;
    // Moves with edits, so it still finds the block the current match was
    // painted in after text above it changes.
    QTextCursor m_currentMatch;
    QTextCharFormat m_searchFormat;
    QTextCharFormat m_currentSearchFormat;
};
