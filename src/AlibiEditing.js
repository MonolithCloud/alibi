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
