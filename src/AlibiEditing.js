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
