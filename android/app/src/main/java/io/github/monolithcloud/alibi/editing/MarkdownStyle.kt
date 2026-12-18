package io.github.monolithcloud.alibi.editing

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.em

/**
 * The page as the desktop's MarkdownHighlighter draws it: markers recede but
 * stay (what is on the page is what is in the file), headings step down in
 * size with H1 and H2 in their own colours, todos get an accent box and done
 * ones are struck, and a link's syntax hides while the caret is away from it,
 * with ↗ for a web link and › between a note and its heading.
 */
class MarkdownStyle(
    val background: Color,
    val text: Color,
    val accent: Color,
    h1: Color,
    h2: Color,
    val codeBackground: Color,
    /** A heading's line height, in its own letters' size (the desktop's 120 % of the font's line). */
    private val headingLineHeight: Float = 1.56f,
) {
    private fun mix(from: Color, to: Color, amount: Float) = lerp(from, to, amount)

    private val marker = SpanStyle(color = mix(background, text, 0.38f))
    private val quoteMarker = SpanStyle(color = mix(background, accent, 0.8f))
    private val quote = SpanStyle(color = mix(background, text, 0.68f), fontStyle = FontStyle.Italic)
    private val headingColours = listOf(h1, h2)
    private val scales = listOf(1.5f, 1.3f, 1.15f, 1f, 1f, 1f)
    private val openBox = SpanStyle(color = accent)
    private val doneBox = marker
    private val doneTask = SpanStyle(color = mix(background, text, 0.5f), textDecoration = TextDecoration.LineThrough)
    // The page's font is monospaced already: code differs by its panel, as on the desktop.
    private val code = SpanStyle(background = codeBackground)
    private val fence = SpanStyle(color = marker.color, background = codeBackground)
    private val link = SpanStyle(color = accent, textDecoration = TextDecoration.Underline)
    private val missingLink = SpanStyle(color = mix(background, accent, 0.5f), textDecoration = TextDecoration.Underline)
    private val mark = SpanStyle(color = accent, textDecoration = TextDecoration.None)
    private val bold = SpanStyle(fontWeight = FontWeight.Bold)
    private val italic = SpanStyle(fontStyle = FontStyle.Italic)
    private val struck = SpanStyle(textDecoration = TextDecoration.LineThrough)

    private fun heading(level: Int) = SpanStyle(
        color = headingColours.getOrNull(level - 1) ?: text,
        fontWeight = FontWeight.Bold,
        fontSize = scales[level - 1].em,
    )

    private fun headingMarker(level: Int) = SpanStyle(
        color = headingColours.getOrNull(level - 1)?.let { mix(background, it, 0.6f) } ?: quoteMarker.color,
        fontSize = scales[level - 1].em,
    )

    private val headingLine = Regex("""^(#{1,6})(\s+)(.*)$""")
    private val quoteLine = Regex("""^(\s*>+\s?)(.*)$""")
    private val listLine = Regex("""^(\s*(?:[-+*]|\d+[.)])\s+)(.*)$""")
    private val box = Regex("""^\[([ xX])\](?=\s|$)""")

    /**
     * The styled page for [source] with the caret at [caret]: hidden link
     * syntax is left out, so positions map between the file and the page.
     * [linkExists] says whether a [[link]] names a note.
     */
    fun transform(source: String, caret: Int, linkExists: (String) -> Boolean): TransformedText {
        val styles = mutableListOf<Triple<SpanStyle, Int, Int>>()
        // Hidden ranges, and characters drawn as a mark instead, in file positions.
        val hidden = mutableListOf<IntRange>()
        val replaced = mutableMapOf<Int, String>()
        // Heading lines, with their level: a tighter line, for larger letters.
        val headings = mutableListOf<Triple<Int, Int, Int>>()
        fun style(s: SpanStyle, from: Int, to: Int) { if (to > from) styles += Triple(s, from, to) }

        var fenceOpen = 0
        var fenceMarker = '`'
        var lineStart = 0
        for (line in source.split('\n')) {
            val at = lineStart
            lineStart += line.length + 1
            if (fenceOpen > 0) {
                if (Markup.closesFence(line, fenceOpen, fenceMarker)) { fenceOpen = 0; style(fence, at, at + line.length) }
                else style(code, at, at + line.length)
                continue
            }
            Markup.openingFenceLength(line).takeIf { it > 0 }?.let {
                fenceOpen = it
                fenceMarker = line.trim()[0]
                style(fence, at, at + line.length)
                continue
            }
            if (line.isEmpty()) continue
            headingLine.find(line)?.let { headings += Triple(at, at + line.length, it.groupValues[1].length) }
            blockStyles(line) { s, from, to -> style(s, at + from, at + to) }
            val caretInLine = if (caret in at..at + line.length) caret - at else -1
            inlineStyles(line, caretInLine, linkExists,
                { s, from, to -> style(s, at + from, at + to) },
                { from, to -> if (to > from) hidden += (at + from) until (at + to) },
                { position, glyph -> replaced[at + position] = glyph })
        }

        val styled = buildAnnotatedString {
            append(source)
            for ((s, from, to) in styles) addStyle(s, from, to)
        }
        val page = if (hidden.isEmpty() && replaced.isEmpty()) TransformedText(styled, OffsetMapping.Identity)
            else cut(styled, hidden.sortedBy { it.first }, replaced)
        if (headings.isEmpty()) return page
        // A paragraph style breaks the line where it starts and ends already, so the
        // newlines at a heading's edges would each add an empty line under it: on the
        // page they are zero-width spaces instead, which keeps every position.
        val shown = page.text.text.toCharArray()
        for ((from, to, _) in headings) {
            for (at in listOf(from - 1, to)) {
                if (at < 0 || at >= source.length) continue
                val onPage = page.offsetMapping.originalToTransformed(at)
                if (onPage < shown.size && shown[onPage] == '\n') shown[onPage] = '\u200B'
            }
        }
        // Paragraph styles go on the page as shown, so a hidden link never splits one.
        val lined = buildAnnotatedString {
            append(AnnotatedString(String(shown), page.text.spanStyles))
            for ((from, to, level) in headings) {
                addStyle(
                    ParagraphStyle(
                        lineHeight = (scales[level - 1] * headingLineHeight).em,
                        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
                    ),
                    page.offsetMapping.originalToTransformed(from),
                    // With the space after it, or that space would start a paragraph of its own.
                    page.offsetMapping.originalToTransformed(minOf(to + 1, source.length)),
                )
            }
        }
        return TransformedText(lined, page.offsetMapping)
    }

    private fun blockStyles(line: String, style: (SpanStyle, Int, Int) -> Unit) {
        val first = line.indexOfFirst { !it.isWhitespace() }
        if (first < 0) return
        val c = line[first]
        if (first == 0 && c == '#') {
            headingLine.find(line)?.let { m ->
                val level = m.groupValues[1].length
                val markerEnd = m.groupValues[1].length + m.groupValues[2].length
                style(headingMarker(level), 0, markerEnd)
                style(heading(level), markerEnd, line.length)
                return
            }
        }
        if (c == '>') quoteLine.find(line)?.let { m ->
            style(quoteMarker, 0, m.groupValues[1].length)
            style(quote, m.groupValues[1].length, line.length)
        }
        if (c == '-' || c == '+' || c == '*' || c.isDigit()) listLine.find(line)?.let { m ->
            val itemStart = m.groupValues[1].length
            style(marker, 0, itemStart)
            box.find(m.groupValues[2])?.let { b ->
                val done = b.groupValues[1] != " "
                style(if (done) doneBox else openBox, itemStart, itemStart + 3)
                var words = itemStart + 3
                while (words < line.length && line[words].isWhitespace()) ++words
                if (done) style(doneTask, words, line.length)
            }
        }
        if (Markup.isThematicBreak(line)) style(marker, 0, line.length)
    }

    private fun inlineStyles(
        line: String,
        caret: Int,
        linkExists: (String) -> Boolean,
        style: (SpanStyle, Int, Int) -> Unit,
        hide: (Int, Int) -> Unit,
        replace: (Int, String) -> Unit,
    ) {
        val codeSpans = Markup.codeSpans(line)
        codeSpans.forEach { style(code, it.start, it.end) }
        val inCode = BooleanArray(line.length).also { arr -> codeSpans.forEach { for (i in it.start until it.end) arr[i] = true } }
        val markup = Markup.inlineMarkup(line, codeSpans)
        fun aliasTarget(item: Markup.Item) =
            if (item.kind != Markup.Kind.WikiLink || item.destination.length >= item.content.length) Markup.Span(item.content.start, 0)
            else Markup.Span(item.content.start, item.destination.length + 1)

        // Outer markup first, so what it encloses has the last word.
        for (item in markup.sortedByDescending { it.content.length }) {
            val missing = item.kind == Markup.Kind.WikiLink &&
                !linkExists(line.substring(item.destination.start, item.destination.end))
            val s = when (item.kind) {
                Markup.Kind.Bold -> bold
                Markup.Kind.Italic -> italic
                Markup.Kind.Strikethrough -> struck
                else -> if (missing) missingLink else link
            }
            val from = item.content.start + aliasTarget(item).length
            var runStart = -1
            for (i in from..item.content.end) {
                val styled = i < item.content.end && (!inCode[i] || item.kind == Markup.Kind.Strikethrough)
                if (styled && runStart < 0) runStart = i
                if (!styled && runStart >= 0) { style(s, runStart, i); runStart = -1 }
            }
        }
        val marks = Markup.marks(line, caret, markup).associate { it.position to it.glyph }
        for (item in markup) {
            val target = aliasTarget(item)
            if (!item.isLink || item.showsSyntax(caret)) {
                for (m in listOf(item.opening, item.closing, target)) style(marker, m.start, m.end)
                continue
            }
            var closing = item.closing
            var leadingHash = Markup.Span(item.content.start, 0)
            // A mark takes the place of the character it stands on.
            for ((position, glyph) in marks) {
                if (position < item.opening.start || position >= closing.end) continue
                replace(position, glyph)
                style(mark, position, position + 1)
                if (position == closing.start) closing = Markup.Span(closing.start + 1, closing.length - 1)
            }
            // [[#Heading]] names a heading of this note: just the heading shows.
            if (item.kind == Markup.Kind.WikiLink && target.length == 0 && line[item.content.start] == '#')
                leadingHash = Markup.Span(item.content.start, 1)
            for (m in listOf(item.opening, closing, target, leadingHash)) hide(m.start, m.end)
        }
    }

    /** The page without the hidden ranges, marks in place, and positions mapped both ways. */
    private fun cut(styled: AnnotatedString, hidden: List<IntRange>, replaced: Map<Int, String>): TransformedText {
        val gone = BooleanArray(styled.length + 1)
        hidden.forEach { r -> for (i in r) if (i in styled.indices) gone[i] = true }
        // toPage[i]: where file position i lands on the page; toFile[j]: the reverse.
        val toPage = IntArray(styled.length + 1)
        val toFile = mutableListOf<Int>()
        val page = buildAnnotatedString {
            var j = 0
            var runStart = -1
            fun flush(end: Int) {
                if (runStart >= 0) { append(styled.subSequence(runStart, end)); runStart = -1 }
            }
            for (i in 0 until styled.length) {
                toPage[i] = j
                if (gone[i]) { flush(i); continue }
                val glyph = replaced[i]
                if (glyph != null) {
                    flush(i)
                    val piece = styled.subSequence(i, i + 1)
                    append(AnnotatedString(glyph, piece.spanStyles.map { it.copy(start = 0, end = glyph.length) }))
                } else if (runStart < 0) runStart = i
                toFile += i
                j += 1
            }
            flush(styled.length)
            toPage[styled.length] = j
            toFile += styled.length
        }
        val mapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = toPage[offset.coerceIn(0, styled.length)]
            override fun transformedToOriginal(offset: Int) = toFile[offset.coerceIn(0, toFile.size - 1)]
        }
        return TransformedText(page, mapping)
    }
}
