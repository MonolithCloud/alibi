// EditorMutations.toggleWrap acts on an editor: this stand-in holds a text and
// a selection, so the shared cases can ask what text and selection it leaves.
// Loaded after src/EditorMutations.js by fill-expected.mjs and by the
// desktop's vault_tests (editingVectors).
function toggleWrapOn(text, start, end, marker, span) {
    var editor = {
        text: text, selectionStart: start, selectionEnd: end,
        get length() { return this.text.length; },
        rawText: function() { return this.text; },
        replaceText: function(from, to, replacement) {
            this.text = this.text.slice(0, from) + replacement + this.text.slice(to);
        },
        set cursorPosition(at) { this.selectionStart = this.selectionEnd = at; },
        select: function(a, b) { this.selectionStart = Math.min(a, b); this.selectionEnd = Math.max(a, b); }
    };
    toggleWrap(editor, marker, span || {});
    return { text: editor.text, start: editor.selectionStart, end: editor.selectionEnd };
}
