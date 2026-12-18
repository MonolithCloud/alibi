package io.github.monolithcloud.alibi.ui

import io.github.monolithcloud.alibi.sync.SyncStatus
import io.github.monolithcloud.alibi.sync.Syncthing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.content.Context
import android.os.Environment
import android.os.FileObserver
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import io.github.monolithcloud.alibi.editing.Editing
import io.github.monolithcloud.alibi.editing.Markup
import io.github.monolithcloud.alibi.editing.Outline
import io.github.monolithcloud.alibi.editing.Typing
import io.github.monolithcloud.alibi.vault.NoteFile
import io.github.monolithcloud.alibi.vault.Vault
import java.io.File
import java.io.IOException

/**
 * Everything the screens show, and what they can do with it. Lives as long as
 * the activity. Tests give it their own settings and vault.
 */
class AlibiState(
    private val context: Context,
    settings: String = "alibi",
    vaultFolder: File? = null,
) {
    private val prefs = context.getSharedPreferences(settings, Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())

    // Syncthing-Fork's folder for alibi-texts on the phone.
    val vault = Vault(vaultFolder ?: File(prefs.getString("vault", null)
        ?: File(Environment.getExternalStorageDirectory(), "Alibi-texts").path))

    var hasAccess by mutableStateOf(Environment.isExternalStorageManager())
        private set
    var rows by mutableStateOf(emptyList<Vault.Entry>())
        private set
    var expanded by mutableStateOf(prefs.getStringSet("expanded", emptySet())!!.toSet())
        private set
    var editor by mutableStateOf<Editor?>(null)
        private set
    /** A short line for the snackbar: what went wrong, or what happened. */
    var message by mutableStateOf<String?>(null)

    private var observer: FileObserver? = null
    private var watched = emptyList<File>()
    private val rescanSoon = Runnable { rescan(); editor?.checkDisk() }

    fun onResume() {
        hasAccess = Environment.isExternalStorageManager()
        if (!hasAccess) return
        rescan()
        if (editor == null) {
            // The tabs come back as they were left, the one in front in front.
            val front = prefs.getString("open", null)
            if (tabs.isEmpty() && front != null) tabs = listOf(front)
            tabs = tabs.filter { File(it).isFile }
            keepTabs()
            (front?.takeIf { it in tabs } ?: tabs.firstOrNull())?.let { open(File(it)) }
        }
        editor?.checkDisk()
    }

    fun onStop() {
        editor?.let(::keepPlace)
        keepTabs()
        editor?.save()
    }

    /**
     * The notes open as tabs, as on the desktop (src/tablist.h): in order,
     * one of them in front. Each remembers where the caret was, and they
     * come back on the next start.
     */
    var tabs by mutableStateOf(prefs.getString("tabs", "")!!.split('\n').filter { it.isNotEmpty() })
        private set
    private fun places(key: String) = prefs.getString(key, "")!!.split('\n').mapNotNull { line ->
        line.substringBefore('\t').toIntOrNull()?.let { line.substringAfter('\t') to it }
    }.toMap(mutableMapOf())
    /** Where the writer was in each tab: the caret, and how far the page was scrolled. */
    private val carets = places("carets")
    private val scrolls = places("scrolls")

    private fun keepPlace(editor: Editor) {
        carets[editor.note.file.path] = editor.text.selection.start
        scrolls[editor.note.file.path] = editor.scroll
    }

    private fun keepTabs() {
        carets.keys.retainAll(tabs.toSet())
        scrolls.keys.retainAll(tabs.toSet())
        fun lines(map: Map<String, Int>) = map.entries.joinToString("\n") { "${it.value}\t${it.key}" }
        prefs.edit()
            .putString("tabs", tabs.joinToString("\n"))
            .putString("carets", lines(carets))
            .putString("scrolls", lines(scrolls))
            .apply()
    }

    /** Tabs closed, the last closed last, for bringing back as the desktop's Ctrl+Shift+T does. */
    private val closed = mutableStateListOf<String>()
    val canReopen get() = closed.isNotEmpty()

    fun reopenClosed() {
        while (closed.isNotEmpty()) {
            val path = closed.removeAt(closed.lastIndex)
            if (File(path).isFile && path !in tabs) { open(File(path), newTab = true); return }
        }
    }

    /** A tab dragged to another place in the list; the note in front stays in front. */
    fun moveTab(from: Int, to: Int) {
        if (from !in tabs.indices || to !in tabs.indices || from == to) return
        tabs = tabs.toMutableList().apply { add(to, removeAt(from)) }
        keepTabs()
    }

    /** The next tab (or, back, the one before), round the end, as Ctrl+Tab on the desktop. */
    fun cycleTab(step: Int) {
        val front = tabs.indexOf(editor?.note?.file?.path)
        if (tabs.size < 2 || front < 0) return
        showTab(tabs[(front + step).mod(tabs.size)])
    }

    /** Brings a tab to the front. */
    fun showTab(path: String) {
        if (path != editor?.note?.file?.path) open(File(path))
    }

    /** Closes a tab; when it was in front, the one to its right (or left) takes its place. */
    fun closeTab(path: String) {
        val index = tabs.indexOf(path)
        if (index < 0) return
        closed.remove(path)
        closed.add(path)
        if (path != editor?.note?.file?.path) {
            tabs = tabs - path
            keepTabs()
            return
        }
        val next = tabs.getOrNull(index + 1) ?: tabs.getOrNull(index - 1)
        close()
        tabs = tabs.filterIndexed { i, _ -> i != index }
        keepTabs()
        next?.let { open(File(it)) }
    }

    /** Tabs on a note or folder that went: they close, and the one in front makes way for a neighbour. */
    private fun dropTabs(gone: File) {
        fun under(path: String) = path == gone.path || path.startsWith(gone.path + "/")
        val front = editor?.note?.file?.path
        if (front != null && under(front)) {
            val index = tabs.indexOf(front)
            val next = (tabs.drop(index + 1) + tabs.take(index).reversed()).firstOrNull { !under(it) }
            close(save = false)
            tabs = tabs.filterNot(::under)
            keepTabs()
            next?.let { open(File(it)) }
        } else {
            tabs = tabs.filterNot(::under)
            keepTabs()
        }
    }

    /** What links can name, refreshed with the tree: for the [[ picker and fainter missing links. */
    var linkTargets by mutableStateOf(emptyList<Vault.LinkTarget>())
        private set
    var linkKeys by mutableStateOf(Vault.LinkKeys(emptyList(), emptyList()))
        private set

    /** The desktop's theme, shared in the vault; null until it shares one. */
    var palette by mutableStateOf<Palette?>(null)
        private set

    fun rescan() {
        if (!hasAccess) return
        Palette.of(vault.root).let { if (it != palette) palette = it }
        rows = if (vault.root.isDirectory) vault.entries(expanded) else emptyList()
        linkTargets = vault.linkTargets()
        linkKeys = vault.linkKeys()
        watch()
    }

    // FileObserver watches single folders, so every folder in the vault gets
    // one: a change inside a closed folder is there when it opens.
    private fun watch() {
        val folders = vault.root.walkTopDown()
            .onEnter { it == vault.root || !it.name.startsWith(".") }
            .filter { it.isDirectory }.toList()
        if (folders == watched) return
        observer?.stopWatching()
        watched = folders
        val mask = FileObserver.CREATE or FileObserver.DELETE or FileObserver.MOVED_FROM or
            FileObserver.MOVED_TO or FileObserver.CLOSE_WRITE or FileObserver.DELETE_SELF
        observer = object : FileObserver(folders, mask) {
            override fun onEvent(event: Int, path: String?) {
                // Tools' hidden files aside, but the shared theme counts.
                if (path != null && path.startsWith(".") && path != Palette.FILE_NAME) return
                main.removeCallbacks(rescanSoon)
                main.postDelayed(rescanSoon, 300)
            }
        }.also { it.startWatching() }
    }

    fun toggle(folder: Vault.Entry) {
        val key = vault.relativePath(folder.file)
        expanded = if (key in expanded) expanded - key else expanded + key
        prefs.edit().putStringSet("expanded", expanded).apply()
        rescan()
    }

    private fun attempt(action: () -> Unit) {
        try { action() } catch (e: IOException) { message = e.message }
    }

    /** The note last open, lit in the list as the desktop lights the open one. */
    var current by mutableStateOf(prefs.getString("current", null))
        private set

    /** A new folder, ready to be named: the list asks for its name at once. */
    var naming by mutableStateOf<Vault.Entry?>(null)

    fun newFolder(parent: File? = null) = attempt {
        val folder = vault.createFolder(parent)
        parent?.let { expanded = expanded + vault.relativePath(it) }
        rescan()
        naming = Vault.Entry(folder, folder.name, 0, folder = true)
    }

    /** A new note, in a tab of its own, as the desktop's + starts one. */
    fun newNote(folder: File? = null) = attempt {
        val file = vault.createNote(folder)
        folder?.let { expanded = expanded + vault.relativePath(it) }
        rescan()
        open(file, fresh = true, newTab = true)
    }

    fun rename(entry: Vault.Entry, name: String): Boolean {
        var done = false
        attempt {
            val target = vault.rename(entry.file, name)
            // Tabs follow the note, or the notes in a folder.
            fun follow(path: String) = when {
                path == entry.file.path -> target.path
                path.startsWith(entry.file.path + "/") -> target.path + path.removePrefix(entry.file.path)
                else -> path
            }
            tabs = tabs.map(::follow)
            carets.keys.toList().forEach { old -> follow(old).takeIf { it != old }?.let { carets[it] = carets.remove(old)!! } }
            keepTabs()
            editor?.let { val path = it.note.file.path
                if (follow(path) != path) it.movedTo(File(follow(path))) }
            if (current == entry.file.path) {
                current = target.path
                prefs.edit().putString("current", target.path).apply()
            }
            done = true
        }
        rescan()
        return done
    }

    fun trash(entry: Vault.Entry) = attempt {
        editor?.save()
        vault.moveToTrash(entry.file)
        dropTabs(entry.file)
        message = "${entry.name} moved to the trash"
        rescan()
    }

    /** Notes left by following a link, with the caret there, for Back. */
    private val history = mutableStateListOf<Pair<File, Int>>()
    val canGoBack get() = history.isNotEmpty()

    /**
     * Opens a note: in its own tab when it has one, otherwise in place of
     * the note in front (as picking from the list or following a link does on
     * the desktop), or in a new tab after it when [newTab].
     */
    fun open(
        file: File, fresh: Boolean = false, caret: Int? = null, heading: String? = null,
        remember: Boolean = false, newTab: Boolean = false,
    ) {
        val front = editor?.note?.file?.path
        editor?.let {
            keepPlace(it)
            if (remember) history.add(it.note.file to it.text.selection.start) else history.clear()
            close(keepHistory = true)
        }
        val path = file.path
        val index = tabs.indexOf(front)
        tabs = when {
            path in tabs -> tabs
            index < 0 -> tabs + path
            newTab -> tabs.toMutableList().apply { add(index + 1, path) }
            else -> tabs.toMutableList().apply { set(index, path) }
        }.filter { it == path || File(it).exists() } // a new note left empty went with its tab
        keepTabs()
        attempt {
            val opened = Editor(NoteFile(file), fresh)
            // A tab coming back shows where it was left, caret and scroll; anything else, where it was asked to.
            val back = caret == null && heading.isNullOrBlank()
            if (back) scrolls[path]?.let { opened.scroll = it }
            when {
                caret != null -> opened.placeCaret(caret)
                back -> carets[path]?.let { opened.placeCaret(it, reveal = scrolls[path] == null) }
            }
            editor = opened
            heading?.takeIf { it.isNotBlank() }?.let {
                if (!opened.goToHeading(it)) message = "There's no heading $it there."
            }
            prefs.edit().putString("open", file.path).putString("current", file.path).apply()
            current = file.path
        }
    }

    /** Back over followed links; false when there is none to go back to. */
    fun back(): Boolean {
        val (file, caret) = history.removeLastOrNull() ?: return false
        val left = history.toList()
        if (!file.exists()) return back()
        open(file, caret = caret)
        history.addAll(left)
        return true
    }

    /** Opens what a link names: a web address in the browser, a note here (made if it isn't there yet). */
    fun followLink(destination: String, wiki: Boolean) {
        val current = editor ?: return
        if (!wiki && Markup.isWebAddress(destination)) {
            val url = if (destination.startsWith("www.", ignoreCase = true)) "https://$destination" else destination.trim()
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) { message = "No app opens $url." }
            return
        }
        val written = if (wiki) destination else Uri.decode(destination)
        val name = written.substringBefore('#').trim()
        val heading = if ('#' in written) written.substringAfter('#').trimStart('#').trim() else ""
        val from = current.note.file
        if (!wiki && name.isNotEmpty()) {
            // A Markdown link names a file, from the linking note's folder.
            val local = File(if (name.startsWith("/")) vault.root else from.parentFile, name).normalize()
            if (local.isFile && Vault.isNoteName(local.name)) {
                open(local, heading = heading, remember = true)
                return
            }
        }
        val target = if (name.isEmpty()) from else vault.resolveLink(name, from)
        if (target == from) {
            if (heading.isNotEmpty() && !current.goToHeading(heading)) message = "There's no heading $heading here."
            return
        }
        if (target != null) { open(target, heading = heading, remember = true); return }
        if (!wiki) { message = "$destination isn't there."; return }
        attempt {
            val made = vault.createLinkedNote(name)
            message = "Made the note $name."
            rescan()
            open(made, remember = true)
        }
    }

    /** Saves and leaves the note; a new note nobody wrote in is dropped again. */
    fun close(save: Boolean = true, keepHistory: Boolean = false) {
        if (!keepHistory) history.clear()
        val current = editor ?: return
        if (save) current.save()
        if (current.fresh && current.text.text.isEmpty() && current.note.file.length() == 0L)
            current.note.file.delete()
        editor = null
        prefs.edit().remove("open").apply()
        rescan()
    }

    /** Whether a ticked todo moves to the end of its list, as the desktop's setting of that name; off, as there. */
    var settleTodos by mutableStateOf(prefs.getBoolean("settleTodos", false))
        private set
    fun changeSettleTodos(on: Boolean) { settleTodos = on; prefs.edit().putBoolean("settleTodos", on).apply() }

    /** Syncthing-Fork's API key, copied from its settings: without it, only whether it runs. */
    var syncKey by mutableStateOf(prefs.getString("syncKey", "")!!)
        private set
    fun changeSyncKey(key: String) { syncKey = key.trim(); prefs.edit().putString("syncKey", syncKey).apply() }
    var sync by mutableStateOf(SyncStatus("off"))
        private set
    /** When the vault was last seen in step with the others, in milliseconds. */
    var lastSynced by mutableStateOf<Long?>(null)
        private set
    private val syncthing = Syncthing()

    /** Asks Syncthing how things stand; off the main thread. */
    suspend fun refreshSync() {
        val key = syncKey
        val status = withContext(Dispatchers.IO) { syncthing.status(key, vault.root) }
        if (key != syncKey) return
        sync = status
        if (status.state == "idle") lastSynced = System.currentTimeMillis()
    }

    /** One open note: its text, and whether the file changed underneath it. */
    inner class Editor(val note: NoteFile, val fresh: Boolean) {
        val settleTodos get() = this@AlibiState.settleTodos

        var text by mutableStateOf(TextFieldValue(note.load()))
            private set
        var title by mutableStateOf(note.file.nameWithoutExtension)
        /** The file changed or went away elsewhere while this text had changes of its own. */
        var problem by mutableStateOf<NoteFile.Disk?>(null)
            private set
        val conflictOf: String? get() = Vault.conflictOriginal(note.file.name)

        // Read by the modified flag, so the band's dot goes when the words are written.
        private var writes by mutableStateOf(0)
        val modified get() = writes.let { text.text != note.known }

        /** When the page was last tapped: a tap on a todo's box ticks it, on a link follows it. */
        var tappedAt = 0L
        /** Whether the page had the keyboard before that tap. */
        var typingBeforeTap = false
        /** Set when a tap ticked or followed something while nobody was typing: the keyboard goes away again. */
        var dropKeyboard by mutableStateOf(0)

        fun edit(value: TextFieldValue) {
            val old = text
            if (value.text == old.text) {
                val tap = SystemClock.uptimeMillis() - tappedAt < 700
                if (tap && value.selection.collapsed && old.composition == null) {
                    tappedAt = 0
                    if (tapped(old, value.selection.start)) {
                        if (!typingBeforeTap) dropKeyboard++
                        return
                    }
                }
                text = value
                return
            }
            val typed = Typing.apply(
                Typing.State(old.text, old.selection.min, old.selection.max),
                Typing.State(value.text, value.selection.min, value.selection.max),
            )
            text = if (typed == null) value else TextFieldValue(typed.text, TextRange(typed.start, typed.end))
        }

        private val todoBox = Regex("""^(\s*(?:[-+*]|\d+[.)])\s+)\[([ xX])\](?=\s|$)""")

        /** A tap at [at]: true when it ticked a todo or followed a link, so the caret stays put. */
        private fun tapped(old: TextFieldValue, at: Int): Boolean {
            val source = old.text
            val lineStart = source.lastIndexOf('\n', at - 1) + 1
            val lineEnd = source.indexOf('\n', at).let { if (it < 0) source.length else it }
            val line = source.substring(lineStart, lineEnd)
            if (Typing.insideFence(source, lineStart)) return false
            todoBox.find(line)?.let { m ->
                val box = lineStart + m.groupValues[1].length
                if (at in box..box + 3) { tick(old, lineStart); return true }
            }
            val oldCaret = if (old.selection.start in lineStart..lineEnd) old.selection.start - lineStart else -1
            val column = at - lineStart
            for (item in Markup.inlineMarkup(line)) {
                if (item.kind != Markup.Kind.Link && item.kind != Markup.Kind.WikiLink) continue
                // A link being edited takes the caret like any text.
                if (item.isLink && item.showsSyntax(oldCaret)) continue
                if (column < item.content.start || column > item.content.end) continue
                followLink(line.substring(item.destination.start, item.destination.end), item.kind == Markup.Kind.WikiLink)
                return true
            }
            return false
        }

        /** Ticks or unticks the todo on the line at [lineStart], and lets its list settle when that's on. */
        private fun tick(old: TextFieldValue, lineStart: Int) {
            val lines = old.text.split('\n')
            val index = old.text.substring(0, lineStart).count { it == '\n' }
            val toggled = lines.toMutableList().also { it[index] = Editing.toggleTodo(it[index]) }
            val settled = Editing.settleTodos(toggled, if (settleTodos) listOf(index) else emptyList())
            // The caret keeps its place in its line, wherever the line went.
            val caret = old.selection.start
            val caretLine = old.text.substring(0, caret).count { it == '\n' }
            val column = caret - (old.text.lastIndexOf('\n', caret - 1) + 1)
            val newLine = settled.newIndex[caretLine]
            val joined = settled.lines.joinToString("\n")
            val newLineStart = settled.lines.take(newLine).sumOf { it.length + 1 }
            text = TextFieldValue(joined, TextRange((newLineStart + column).coerceAtMost(newLineStart + settled.lines[newLine].length)))
        }

        /** A bar key's change: the text and selection it gives, or nothing when it doesn't apply here. */
        fun format(change: (Typing.State) -> Typing.State?) {
            val s = text.selection
            val result = change(Typing.State(text.text, s.min, s.max)) ?: return
            text = TextFieldValue(result.text, TextRange(result.start, result.end))
        }

        fun placeCaret(at: Int, reveal: Boolean = true) {
            text = text.copy(selection = TextRange(at.coerceIn(0, text.text.length)))
            if (reveal) this.reveal++
        }

        /** How far the page is scrolled, kept with the tab. */
        var scroll = 0

        /** Asks the page to scroll the caret into view, after the caret moved there without typing. */
        var reveal by mutableStateOf(0)
            private set

        fun headings() = Outline.headings(text.text)

        fun goToHeading(title: String): Boolean {
            val heading = headings().firstOrNull { it.title.equals(title.trim(), ignoreCase = true) } ?: return false
            placeCaret(heading.textStart)
            return true
        }

        /** Puts a name chosen in the [[ picker in the link being typed, closes it, caret after. */
        fun chooseLink(insert: String, forHeading: Boolean) {
            val caret = text.selection.start
            val typed = Editing.wikiLinkTyped(text.text, caret) ?: return
            val from = if (forHeading) typed.start + typed.name.length + 1 else typed.start
            val closed = text.text.startsWith("]]", caret)
            val end = if (closed) caret + 2 else caret
            val replacement = "$insert]]"
            text = TextFieldValue(text.text.replaceRange(from, end, replacement), TextRange(from + replacement.length))
        }

        fun save() {
            if (problem != null || !modified) return
            try {
                when (val disk = note.save(text.text)) {
                    NoteFile.Disk.Same -> writes++
                    else -> problem = disk
                }
            } catch (e: IOException) { message = e.message }
        }

        /** After a sync: take the new version if there is nothing of ours to lose, else ask. */
        fun checkDisk() {
            when (val disk = note.check()) {
                NoteFile.Disk.Same -> if (problem !is NoteFile.Disk.Removed) problem = null
                is NoteFile.Disk.Changed -> if (modified) problem = disk else take(disk.text)
                NoteFile.Disk.Removed -> problem = disk
            }
        }

        private fun take(fresh: String) {
            note.accept(fresh)
            writes++
            val caret = text.selection.start.coerceAtMost(fresh.length)
            text = TextFieldValue(fresh, TextRange(caret))
            problem = null
        }

        /** Takes the other version; ours goes to the backups. */
        fun reload() = attempt {
            vault.backup(note.file, text.text, "unsaved")
            take(note.load())
        }

        /** Writes ours over the other version, which goes to the backups. */
        fun keepMine() = attempt {
            when (val disk = note.check()) {
                is NoteFile.Disk.Changed -> vault.backup(note.file, disk.text, "replaced")
                else -> {}
            }
            note.save(text.text, force = true)
            writes++
            problem = null
            rescan()
        }

        /** Renames the note after its title; a bad name goes back to the old one. */
        fun commitTitle() {
            if (title.trim() == note.file.nameWithoutExtension) return
            val old = note.file
            val ok = rename(Vault.Entry(old, old.name, 0), title)
            if (!ok) title = note.file.nameWithoutExtension
        }

        fun movedTo(target: File) {
            note.movedTo(target)
            title = target.nameWithoutExtension
            prefs.edit().putString("open", target.path).apply()
        }

        /** For a conflict copy: the note it belongs to. */
        fun original(): File? = conflictOf?.let { File(note.file.parentFile, it) }?.takeIf { it.exists() }
    }
}
