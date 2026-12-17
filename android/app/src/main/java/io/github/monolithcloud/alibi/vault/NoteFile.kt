package io.github.monolithcloud.alibi.vault

import java.io.File
import java.io.IOException

/**
 * One open note and what Alibi last read from or wrote to it. Saving checks
 * the file still holds that text first, so a version that came in by sync
 * is never overwritten without asking (as Backend does on Linux).
 */
class NoteFile(file: File) {
    var file: File = file
        private set

    /** The file's text as Alibi last saw it; null if the file was never read. */
    var known: String? = null
        private set

    sealed interface Disk {
        /** The file holds what Alibi last saw. */
        data object Same : Disk
        data class Changed(val text: String) : Disk
        data object Removed : Disk
    }

    fun load(): String {
        val text = file.readText()
        known = text
        return text
    }

    /** What the file holds compared with what Alibi last saw. */
    fun check(): Disk {
        if (!file.exists()) return if (known == null) Disk.Same else Disk.Removed
        val text = try { file.readText() } catch (_: IOException) { return Disk.Same }
        return if (text == known) Disk.Same else Disk.Changed(text)
    }

    /**
     * Writes [text] unless the file changed elsewhere since Alibi last saw it;
     * then it returns what changed and writes nothing. [force] writes anyway.
     */
    fun save(text: String, force: Boolean = false): Disk {
        if (!force) {
            val disk = check()
            if (disk != Disk.Same) return disk
        }
        if (text == known && file.exists()) return Disk.Same
        // Written beside the note and moved over it, so a sync never picks up
        // half a file. Syncthing's .stignore keeps *.tmp out.
        val temp = File(file.parentFile, ".${file.name}.alibi.tmp")
        temp.writeText(text)
        if (!temp.renameTo(file)) {
            temp.delete()
            throw IOException("Could not save ${file.name}.")
        }
        known = text
        return Disk.Same
    }

    /** Accepts the version on disk as the one Alibi has seen (after keeping our own text). */
    fun accept(text: String?) {
        known = text
    }

    fun movedTo(target: File) {
        file = target
    }
}
