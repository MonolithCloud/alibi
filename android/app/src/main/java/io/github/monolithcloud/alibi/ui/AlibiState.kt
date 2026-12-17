package io.github.monolithcloud.alibi.ui

import android.content.Context
import android.os.Environment
import android.os.FileObserver
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import io.github.monolithcloud.alibi.vault.NoteFile
import io.github.monolithcloud.alibi.vault.Vault
import java.io.File
import java.io.IOException

/** Everything the screens show, and what they can do with it. Lives as long as the activity. */
class AlibiState(context: Context) {
    private val prefs = context.getSharedPreferences("alibi", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())

    // Syncthing-Fork's folder for alibi-texts on the phone.
    val vault = Vault(File(prefs.getString("vault", null)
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
        if (editor == null) prefs.getString("open", null)?.let { path ->
            File(path).takeIf { it.isFile }?.let { open(it) }
        }
        editor?.checkDisk()
    }

    fun onStop() {
        editor?.save()
    }

    fun rescan() {
        if (!hasAccess) return
        rows = if (vault.root.isDirectory) vault.entries(expanded) else emptyList()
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
                if (path != null && path.startsWith(".")) return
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

    fun newNote(folder: File? = null) = attempt {
        val file = vault.createNote(folder)
        folder?.let { expanded = expanded + vault.relativePath(it) }
        rescan()
        open(file, fresh = true)
    }

    fun rename(entry: Vault.Entry, name: String): Boolean {
        var done = false
        attempt {
            val target = vault.rename(entry.file, name)
            editor?.let { if (it.note.file == entry.file) it.movedTo(target) }
            done = true
        }
        rescan()
        return done
    }

    fun trash(entry: Vault.Entry) = attempt {
        editor?.let { val path = it.note.file.path
            if (path == entry.file.path || path.startsWith(entry.file.path + "/")) close(save = false) }
        vault.moveToTrash(entry.file)
        message = "${entry.name} moved to the trash"
        rescan()
    }

    fun open(file: File, fresh: Boolean = false) {
        editor?.let { close() }
        attempt {
            editor = Editor(NoteFile(file), fresh)
            prefs.edit().putString("open", file.path).apply()
        }
    }

    /** Saves and leaves the note; a new note nobody wrote in is dropped again. */
    fun close(save: Boolean = true) {
        val current = editor ?: return
        if (save) current.save()
        if (current.fresh && current.text.text.isEmpty() && current.note.file.length() == 0L)
            current.note.file.delete()
        editor = null
        prefs.edit().remove("open").apply()
        rescan()
    }

    /** One open note: its text, and whether the file changed underneath it. */
    inner class Editor(val note: NoteFile, val fresh: Boolean) {
        var text by mutableStateOf(TextFieldValue(note.load()))
            private set
        var title by mutableStateOf(note.file.nameWithoutExtension)
        /** The file changed or went away elsewhere while this text had changes of its own. */
        var problem by mutableStateOf<NoteFile.Disk?>(null)
            private set
        val conflictOf: String? get() = Vault.conflictOriginal(note.file.name)

        val modified get() = text.text != note.known

        fun edit(value: TextFieldValue) { text = value }

        fun save() {
            if (problem != null || !modified) return
            try {
                when (val disk = note.save(text.text)) {
                    NoteFile.Disk.Same -> {}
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
