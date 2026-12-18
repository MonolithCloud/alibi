.pragma library

// Alibi's writing helpers: line rewrites for todos and headings, kept apart
// from Omawrite's EditorMutations so upstream changes merge cleanly. Each
// takes a line's text and returns the line it becomes.

var todoPattern = /^(\s*)([-+*]|\d+[.)])(\s+)\[([ xX])\](?=\s|$)(.*)$/;
var itemPattern = /^(\s*)([-+*]|\d+[.)])(\s+)(.*)$/;
var headingPattern = /^( {0,3})(#{1,6})(?=\s|$)\s*(.*)$/;

// What Enter starts on the next line after a todo: an open box with the same
// marker (the next number for a numbered one), or "" when the todo was empty
// and Enter should end the list. null when the line is no todo.
function todoContinuation(line) {
    var match = line.match(todoPattern);
    if (!match)
        return null;
    if (match[5].trim().length === 0)
        return "";
    var marker = match[2];
    if (/^\d/.test(marker))
        marker = (parseInt(marker) + 1) + marker.slice(-1);
    return match[1] + marker + match[3] + "[ ] ";
}

// What Enter starts on the next line after a list item or quote: the same
// marker (the next number for a numbered one), "" when the item was empty and
// Enter should end the list, null when the line is neither. Todos first, with
// todoContinuation.
function listContinuation(line) {
    var match = line.match(/^(\s*)([-+*]|\d+[.)]|>+)\s+(.*)$/);
    if (!match)
        return null;
    if (match[3].length === 0)
        return "";
    var marker = match[2];
    if (/^\d/.test(marker))
        marker = (parseInt(marker) + 1) + marker.slice(-1);
    return match[1] + marker + " ";
}

// Ctrl+Enter: a todo is ticked or unticked, a list item gets a box, and any
// other line becomes a todo.
function toggleTodo(line) {
    var todo = line.match(todoPattern);
    if (todo)
        return todo[1] + todo[2] + todo[3] + "[" + (todo[4] === " " ? "x" : " ") + "]" + todo[5];
    var item = line.match(itemPattern);
    if (item)
        return item[1] + item[2] + item[3] + "[ ] " + item[4];
    var indent = line.match(/^\s*/)[0];
    return indent + "- [ ] " + line.slice(indent.length);
}

// Ctrl+Alt+1 to 6: the line becomes a heading of that level, or back to a
// paragraph when it already is one (and with 0).
function setHeading(line, level) {
    var match = line.match(headingPattern);
    var body = match ? match[3] : line.replace(/^\s+/, "");
    var current = match ? match[2].length : 0;
    if (level === 0 || level === current)
        return body;
    return "#".repeat(level) + " " + body;
}

// Alt+Up and Alt+Down: the lines the selection touches (or the caret's line)
// swap places with the line above or below. A selection ending at the very
// start of a line leaves that line where it is, and still ends at the start of
// the line after the moved ones. Returns the stretch of text to replace, what
// goes there, and where the selection's anchor and caret go; null at the
// document's top or bottom.
function moveLines(text, anchor, caret, direction) {
    var first = Math.min(anchor, caret), last = Math.max(anchor, caret);
    if (last > first && text.charAt(last - 1) === "\n")
        --last;
    var start = text.lastIndexOf("\n", first - 1) + 1;
    var end = text.indexOf("\n", Math.max(start, last));
    if (end < 0)
        end = text.length;
    var block = text.slice(start, end);
    var from, to, replacement, blockAt;
    if (direction < 0) {
        if (start === 0)
            return null;
        from = text.lastIndexOf("\n", start - 2) + 1;
        to = end;
        replacement = block + "\n" + text.slice(from, start - 1);
        blockAt = from;
    } else {
        if (end === text.length)
            return null;
        from = start;
        to = text.indexOf("\n", end + 1);
        if (to < 0)
            to = text.length;
        var next = text.slice(end + 1, to);
        replacement = next + "\n" + block;
        blockAt = start + next.length + 1;
    }
    // Inside the block a position keeps its place in it; just past the block
    // (a selection taking its last newline) it stays just past it, when the
    // block still has a line after it.
    var blockEnd = blockAt + block.length;
    var newlineAfter = blockEnd < from + replacement.length || to < text.length;
    var place = function(position) {
        return position <= end ? blockAt + position - start
                               : blockEnd + (newlineAfter ? 1 : 0);
    };
    return { start: from, end: to, text: replacement, anchor: place(anchor), caret: place(caret) };
}

// Brackets that close themselves as they're typed: "[" gives "[]" with the
// caret between, so "[[" is a wiki link waiting for its name and "- [ ]" a
// todo. Typing the closing one where it already stands steps over it.
var pairs = { "[": "]", "(": ")", "`": "`" };

function closingFor(character) {
    return pairs.hasOwnProperty(character) ? pairs[character] : "";
}

function isClosing(character) {
    return character === "]" || character === ")" || character === "`";
}

// Whether typing an opening character between previous and next should add
// its partner. Only before nothing, space or a closing mark, so "(" in front
// of a word stays one character; and a third backtick in a row ("```") stays
// one, so a code fence comes out as typed.
function shouldPair(character, previous, next) {
    if (closingFor(character) === "")
        return false;
    if (character === "`" && previous === "`")
        return false;
    // A backtick right after a letter is more likely closing code than opening it.
    if (character === "`" && /[\w]/.test(previous))
        return false;
    return next === "" || /\s/.test(next) || /[\]\)`.,;:!?]/.test(next);
}

// "[" typed just after a list item's marker ("- ", "* ", "1. ") makes the
// item a todo at once: what to write there, "[ ] ", or "" when "[" isn't
// typed there. before and after are the line's text either side of the caret.
function todoBoxFor(character, before) {
    return character === "[" && /^\s*([-+*]|\d+[.)])\s+$/.test(before) ? "[ ] " : "";
}

// Whether a typed character only repeats a box just filled in: after
// "- [ ] " at the end of a line, the " ", "]" and " " of typing the box out in
// full go nowhere, so "- [ ] milk" typed whole comes out as typed.
function repeatsTodoBox(character, before, after) {
    return (character === " " || character === "]") && after === ""
        && /^\s*([-+*]|\d+[.)])\s+\[ \] $/.test(before);
}

// Whether Backspace between previous and next should take both: an empty
// pair the writer just opened.
function isEmptyPair(previous, next) {
    return previous !== "" && closingFor(previous) !== "" && closingFor(previous) === next;
}

var listItemPattern = /^(\s*)([-+*]|\d+[.)])\s/;

function indentOf(line) {
    return line.match(/^\s*/)[0].replace(/\t/g, "    ").length;
}

function todoState(line) {
    var match = line.match(todoPattern);
    return match ? (match[4] === " " ? "open" : "done") : "";
}

// Ticked todos go to the bottom of their list, and unticked ones up to the
// end of the open ones; anything nested under a todo goes with it. A list is
// the items at one indent, up to a blank line or a line less indented.
// lineIndexes are the lines (of text split at "\n") just ticked or unticked.
// Returns the lines after the moves, and for every old line its new index.
function settleTodos(lines, lineIndexes) {
    lines = lines.slice();
    var place = [];
    for (var i = 0; i < lines.length; ++i)
        place.push(i);

    // Top to bottom, so several ticked at once keep their order.
    var ids = lineIndexes.slice().sort(function(a, b) { return a - b; });
    for (var k = 0; k < ids.length; ++k) {
        var at = place.indexOf(ids[k]);
        var state = todoState(lines[at]);
        if (at < 0 || state === "")
            continue;
        var indent = indentOf(lines[at]);
        var isSibling = function(line) {
            return listItemPattern.test(line) && indentOf(line) === indent;
        };
        var isInside = function(line) {
            return line.trim() !== "" && (indentOf(line) > indent || isSibling(line));
        };
        // The list around the todo, and the todo's own block.
        var first = at;
        while (first > 0 && isInside(lines[first - 1]))
            --first;
        var last = at;
        while (last + 1 < lines.length && isInside(lines[last + 1]))
            ++last;
        var blockEnd = at;
        while (blockEnd + 1 <= last && !isSibling(lines[blockEnd + 1]))
            ++blockEnd;
        var size = blockEnd - at + 1;

        // Where it goes, among the list without it: after everything when
        // ticked, after the last item that isn't done when unticked.
        var restLines = lines.slice(first, at).concat(lines.slice(blockEnd + 1, last + 1));
        var target = restLines.length;
        if (state === "open") {
            target = 0;
            for (var j = 0; j < restLines.length; ++j) {
                if (isSibling(restLines[j]) && todoState(restLines[j]) !== "done") {
                    target = j + 1;
                    while (target < restLines.length && !isSibling(restLines[target]))
                        ++target;
                }
            }
        }
        if (first + target === at)
            continue;
        var blockLines = lines.splice(at, size);
        var blockPlaces = place.splice(at, size);
        Array.prototype.splice.apply(lines, [first + target, 0].concat(blockLines));
        Array.prototype.splice.apply(place, [first + target, 0].concat(blockPlaces));
    }
    var newIndex = [];
    for (var n = 0; n < place.length; ++n)
        newIndex[place[n]] = n;
    return { lines: lines, newIndex: newIndex };
}

// The wiki link being typed at caret: after "[[" on the caret's line, with no
// "]]" or "|" between. Returns where the name starts, the name typed so far
// and, after a "#", the heading typed so far; null when the caret isn't in one.
function wikiLinkTyped(text, caret) {
    var lineStart = text.lastIndexOf("\n", caret - 1) + 1;
    var before = text.slice(lineStart, caret);
    var open = before.lastIndexOf("[[");
    if (open < 0)
        return null;
    var typed = before.slice(open + 2);
    if (typed.indexOf("]]") >= 0 || typed.indexOf("|") >= 0 || typed.indexOf("[") >= 0)
        return null;
    var hash = typed.indexOf("#");
    return {
        start: lineStart + open + 2,
        name: hash < 0 ? typed : typed.slice(0, hash),
        heading: hash < 0 ? null : typed.slice(hash + 1)
    };
}

// Names that fit what's typed, best first: those starting with it, then
// those with a word starting with it, then any containing it; alphabetical
// within each. With nothing typed, all of them as they came (a note's
// headings in the note's order). entries are maps with a "name".
function rankByName(entries, typed, limit) {
    var query = typed.trim().toLocaleLowerCase();
    if (query === "")
        return entries.slice(0, limit);
    var scored = [];
    for (var i = 0; i < entries.length; ++i) {
        var name = entries[i].name.toLocaleLowerCase();
        var rank = query === "" ? 0
                 : name.indexOf(query) === 0 ? 0
                 : new RegExp("[\\s/_\\-.(]" + query.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")).test(name) ? 1
                 : name.indexOf(query) >= 0 ? 2 : -1;
        if (rank >= 0)
            scored.push({ rank: rank, entry: entries[i] });
    }
    scored.sort(function(a, b) {
        return a.rank - b.rank || a.entry.name.localeCompare(b.entry.name);
    });
    return scored.slice(0, limit).map(function(item) { return item.entry; });
}

// The page's right-click menu: a line taken apart into its indent, quote
// markers ("> "), heading level, list marker, todo box (" ", "x" or "" for
// none), the indent between quote and marker, and its text.
function lineParts(line) {
    var match = line.match(/^(\s*)((?:>[ \t]?)*)(.*)$/);
    var parts = { indent: match[1], quote: match[2], heading: 0, inner: "", marker: "", box: "", body: match[3] };
    var heading = parts.body.match(headingPattern);
    if (heading) {
        parts.heading = heading[2].length;
        parts.body = heading[3];
    }
    var todo = parts.body.match(todoPattern);
    var item = parts.body.match(itemPattern);
    if (todo) {
        parts.inner = todo[1];
        parts.marker = todo[2];
        parts.box = todo[4];
        parts.body = todo[5].replace(/^[ \t]/, "");
    } else if (item) {
        parts.inner = item[1];
        parts.marker = item[2];
        parts.body = item[4];
    }
    return parts;
}

// What the menu ticks for a line: its heading level (0 for none), its list
// ("bullet", "numbered", "todo" or ""), and whether it is quoted.
function lineKind(line) {
    var parts = lineParts(line);
    return { heading: parts.heading, list: listKind(parts), quote: parts.quote !== "" };
}

function listKind(parts) {
    return parts.box !== "" ? "todo"
         : parts.marker === "" ? ""
         : /^\d/.test(parts.marker) ? "numbered" : "bullet";
}

// "Turn line into" in the menu: the lines become kind ("paragraph",
// "bullet", "numbered", "todo" or "quote"). Lines that all are that kind
// already lose it again: a list becomes plain lines, a todo list a list
// without boxes, a quote unquoted. Headings give way to a list; a
// paragraph is plain text, no marker of any kind left. Blank lines between
// others stay blank, and a lone blank line starts the kind.
function turnLines(lines, kind) {
    var parts = lines.map(lineParts);
    var filled = parts.filter(function(part, i) { return lines[i].trim() !== ""; });
    var undo = kind !== "paragraph" && filled.length > 0 && filled.every(function(part) {
        return kind === "quote" ? part.quote !== "" : listKind(part) === kind;
    });
    // Numbers count up at each depth on its own, in the style ("1." or
    // "1)") of the first numbered line.
    var numbers = {};
    var styled = filled.filter(function(part) { return listKind(part) !== "bullet" && /^\d/.test(part.marker); })[0];
    var close = styled ? styled.marker.slice(-1) : ".";
    return lines.map(function(line, i) {
        if (line.trim() === "" && filled.length > 0)
            return line;
        var part = parts[i];
        if (kind === "paragraph")
            return part.body;
        if (kind === "quote")
            return undo ? line.replace(/^(\s*)>[ \t]?/, "$1") : part.quote !== "" ? line : "> " + line;
        var lead = part.indent + part.quote + part.inner;
        if (undo)
            return kind === "todo" ? lead + part.marker + " " + part.body : lead + part.body;
        if (kind === "bullet")
            return lead + (/^[-+*]$/.test(part.marker) ? part.marker : "-") + " " + part.body;
        if (kind === "numbered") {
            numbers[lead] = (numbers[lead] || 0) + 1;
            return lead + numbers[lead] + close + " " + part.body;
        }
        return lead + (part.marker || "-") + " [" + (part.box || " ") + "] " + part.body;
    });
}

// The fenced code block (``` or ~~~) that line index is part of, fences
// included: the lines of its fences ({open, close}, close === lines.length
// when the note ends first), or null.
function fenceAround(lines, index) {
    var open = -1, marker = "";
    for (var i = 0; i < lines.length; ++i) {
        var fence = lines[i].match(/^ {0,3}(`{3,}|~{3,})/);
        if (open < 0) {
            if (i > index || (!fence && i === index))
                return null;
            if (fence && !(fence[1].charAt(0) === "`" && lines[i].indexOf("`", fence[0].length) >= 0)) {
                open = i;
                marker = fence[1];
            }
        } else if (fence && fence[1].charAt(0) === marker.charAt(0) && fence[1].length >= marker.length
                   && lines[i].slice(fence[0].length).trim() === "") {
            if (index <= i)
                return { open: open, close: i };
            open = -1;
        }
    }
    return open >= 0 ? { open: open, close: lines.length } : null;
}

// "Code block" in the menu: lines first to last go into a fenced block, or
// out of the one they are in. Returns the note's lines after, and where the
// code now starts and ends (line indexes).
function toggleCodeBlock(lines, first, last) {
    var fence = fenceAround(lines, first);
    if (fence) {
        var inside = lines.slice(fence.open + 1, fence.close);
        var after = lines.slice(0, fence.open).concat(inside, lines.slice(fence.close + 1));
        // An empty block leaves the caret on the line it stood on.
        var first = Math.max(0, Math.min(fence.open, after.length - 1));
        return { lines: after, first: first, last: first + Math.max(0, inside.length - 1) };
    }
    return {
        lines: lines.slice(0, first).concat(["```"], lines.slice(first, last + 1), ["```"], lines.slice(last + 1)),
        first: first + 1,
        last: last + 1
    };
}

// The `code` span the caret (column) is in or against on a line, as the
// toggles take a span: start and end with the backticks, contentStart and
// contentEnd without, textEnd = contentEnd. A run of backticks closes only
// with a run as long. null when the caret is in none.
function codeSpanAt(line, column) {
    for (var at = line.indexOf("`"); at >= 0;) {
        var size = 1;
        while (line.charAt(at + size) === "`")
            ++size;
        var close = -1;
        for (var next = line.indexOf("`", at + size); next >= 0;) {
            var run = 1;
            while (line.charAt(next + run) === "`")
                ++run;
            if (run === size) {
                close = next;
                break;
            }
            next = line.indexOf("`", next + run);
        }
        if (close < 0) {
            at = line.indexOf("`", at + size);
            continue;
        }
        if (column >= at && column <= close + size)
            return { start: at, end: close + size, contentStart: at + size, contentEnd: close, textEnd: close };
        at = line.indexOf("`", close + size);
    }
    return null;
}
