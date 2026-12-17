package io.github.monolithcloud.alibi.vault

import java.io.File
import java.io.IOException
import java.text.Collator
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The notes folder, as plain files. The same rules as the Linux app's
 * Vault (src/vault.cpp): hidden entries belong to tools, conflict copies sit
 * under their note, the trash and backups live in .alibi/ (which Syncthing
 * leaves out, so each device keeps its own).
 */
class Vault(val root: File) {

    /** One row of the tree, in the order it is shown. */
    data class Entry(
        val file: File,
        val name: String,
        val depth: Int,
        val folder: Boolean = false,
        val expanded: Boolean = false,
        /** For a conflict copy: the file name of the note it disagrees with. */
        val conflictOf: String? = null,
        /** For a note: how many conflict copies it has. */
        val conflicts: Int = 0,
    )

    /** The tree, with the folders whose vault-relative paths are in [expanded] open. */
    fun entries(expanded: Set<String>): List<Entry> {
        val rows = mutableListOf<Entry>()
        scan(root, 0, expanded, rows)
        return rows
    }

    private fun scan(folder: File, depth: Int, expanded: Set<String>, into: MutableList<Entry>) {
        val children = folder.listFiles() ?: return
        val collator = Collator.getInstance(Locale.getDefault()).apply { strength = Collator.SECONDARY }
        val byName = Comparator<File> { a, b -> compareNatural(collator, a.name, b.name) }

        val folders = mutableListOf<File>()
        val notes = mutableListOf<File>()
        val copies = mutableMapOf<String, MutableList<File>>()
        for (child in children) {
            // Hidden entries belong to tools: .alibi, .stfolder, .stversions, .git.
            if (child.name.startsWith(".")) continue
            if (child.isDirectory) { folders += child; continue }
            if (!isNoteName(child.name)) continue
            val original = conflictOriginal(child.name)
            if (original != null && File(folder, original).exists()) {
                copies.getOrPut(original) { mutableListOf() } += child
            } else {
                notes += child
            }
        }
        for (sub in folders.sortedWith(byName)) {
            val open = relativePath(sub) in expanded
            into += Entry(sub, sub.name, depth, folder = true, expanded = open)
            if (open) scan(sub, depth + 1, expanded, into)
        }
        for (note in notes.sortedWith(byName)) {
            // Newest first, so the most recent disagreement is on top.
            val its = copies[note.name].orEmpty().sortedByDescending { it.lastModified() }
            into += Entry(note, note.name, depth, conflicts = its.size)
            its.forEach { into += Entry(it, it.name, depth + 1, conflictOf = note.name) }
        }
    }

    fun relativePath(file: File): String = file.absoluteFile.relativeTo(root.absoluteFile).path

    fun contains(file: File): Boolean {
        val path = file.absoluteFile.normalize().path
        val base = root.absoluteFile.normalize().path
        return path.startsWith("$base/")
    }

    /** Creates an empty note named Untitled (Untitled 2, …) in [folder], or the vault's top. */
    fun createNote(folder: File? = null): File {
        val target = folder?.takeIf { contains(it) && it.isDirectory } ?: root
        target.mkdirs()
        val file = File(target, uniqueName(target, "Untitled", ".md"))
        // createNewFile never overwrites a note that turned up meanwhile.
        if (!file.createNewFile()) throw IOException("Could not create a note in ${target.name}.")
        return file
    }

    /** Creates an empty folder named New folder (New folder 2, …) in [parent], or the vault's top. */
    fun createFolder(parent: File? = null): File {
        val target = parent?.takeIf { contains(it) && it.isDirectory } ?: root
        val folder = File(target, uniqueName(target, "New folder", ""))
        if (!folder.mkdirs()) throw IOException("Could not create a folder in ${target.name}.")
        return folder
    }

    /** Where [file] would go if renamed to [newName], or null if that name can't be used. */
    fun renameTarget(file: File, newName: String): File? {
        var name = newName.trim()
        if (name.isEmpty() || name == "." || name == ".." || name.startsWith(".") ||
            name.any { it == '/' || it.code < 0x20 || it.code == 0x7f }
        ) return null
        // A note keeps its kind: a name typed without an extension takes the old one.
        if (!file.isDirectory && !isNoteName(name)) name += "." + file.extension
        return File(file.parentFile, name)
    }

    /** Renames [file], taking its conflict copies along. Returns the new file. */
    fun rename(file: File, newName: String): File {
        val target = renameTarget(file, newName)
            ?: throw IOException("\"${newName.trim()}\" can't be used as a name.")
        if (target == file) return file
        // Only a change of case may land on the "same" file (case-insensitive storage).
        if (target.exists() && !target.name.equals(file.name, ignoreCase = true))
            throw IOException("There is already a ${if (target.isDirectory) "folder" else "note"} called ${target.name}.")
        val copies = if (file.isFile) conflictCopiesOf(file) else emptyList()
        if (!file.renameTo(target)) throw IOException("Could not rename ${file.name}.")
        for (copy in copies) {
            val suffix = copy.name.removePrefix(file.nameWithoutExtension)
            copy.renameTo(File(target.parentFile, target.nameWithoutExtension + suffix))
        }
        return target
    }

    fun conflictCopiesOf(note: File): List<File> =
        note.parentFile?.listFiles()?.filter { conflictOriginal(it.name) == note.name }.orEmpty()

    /**
     * Moves [file] into .alibi/trash/<time>/, at its place in the vault, so
     * putting it back is a matter of moving it.
     */
    fun moveToTrash(file: File): File {
        if (!contains(file)) throw IOException("Only notes and folders inside the vault can be removed.")
        val target = File(File(internal("trash"), stamp()), relativePath(file))
        target.parentFile?.mkdirs()
        if (!file.renameTo(target)) throw IOException("Could not remove ${file.name}.")
        return target
    }

    /** Keeps [text] as "<name> <time> <reason>.<ext>" in .alibi/backups/, beside the note's place. */
    fun backup(note: File, text: String, reason: String): File {
        val folder = File(internal("backups"), relativePath(note.absoluteFile.parentFile ?: root))
        folder.mkdirs()
        val extension = note.extension.ifEmpty { "md" }
        val file = File(folder, "${note.nameWithoutExtension} ${stamp()} $reason.$extension")
        file.writeText(text)
        return file
    }

    private fun internal(kind: String) = File(File(root, ".alibi"), kind)

    /** Every note in the vault with its vault-relative path, tools' hidden folders left out. */
    fun notes(): Sequence<Pair<File, String>> = root.walkTopDown()
        .onEnter { it == root || !it.name.startsWith(".") }
        .filter { it.isFile && isNoteName(it.name) }
        .map { it to relativePath(it) }

    /** A note a link can name: by its name, or by its folders and name when two share a name. */
    data class LinkTarget(val name: String, val folder: String, val insert: String)

    fun linkTargets(): List<LinkTarget> {
        val all = notes().map { (_, relative) ->
            val name = relative.substringAfterLast('/').substringBeforeLast('.')
            val folder = relative.substringBeforeLast('/', "")
            Triple(name, folder, relative.substringBeforeLast('.'))
        }.toList()
        val counts = all.groupingBy { it.first.lowercase() }.eachCount()
        val collator = Collator.getInstance(Locale.getDefault()).apply { strength = Collator.SECONDARY }
        return all.sortedWith { a, b ->
            compareNatural(collator, a.first, b.first).takeIf { it != 0 } ?: compareNatural(collator, a.second, b.second)
        }.map { (name, folder, key) -> LinkTarget(name, folder, if ((counts[name.lowercase()] ?: 0) > 1) key else name) }
    }

    /** Lower-cased link keys of every note, without and with extension, for [hasLinkTarget]. */
    class LinkKeys(val plain: List<String>, val withExtension: List<String>)

    fun linkKeys(): LinkKeys {
        val relatives = notes().map { it.second.lowercase() }.toList()
        return LinkKeys(relatives.map { it.substringBeforeLast('.') }, relatives)
    }

    /** Whether a link names a note in the vault, as [resolveLink] would find it. */
    fun hasLinkTarget(target: String, keys: LinkKeys): Boolean {
        val name = linkName(target.substringBefore('#')).lowercase()
        if (name.isEmpty() || name == ".") return true
        val list = if (isNoteName(name.substringAfterLast('/'))) keys.withExtension else keys.plain
        return list.any { it == name || it.endsWith("/$name") }
    }

    /**
     * The note a link names: by name or by its last folders and name, case
     * aside. Beside the linking note first, then fewest folders down; an exact
     * case and a .md file win a tie.
     */
    fun resolveLink(target: String, from: File?): File? {
        val name = linkName(target)
        if (name.isEmpty() || name == ".") return null
        val hasExtension = isNoteName(name.substringAfterLast('/'))
        val fromFolder = from?.absoluteFile?.parentFile
        var best: File? = null
        var bestRank = 0
        for ((file, relative) in notes()) {
            val key = if (hasExtension) relative else relative.substringBeforeLast('.')
            if (!key.equals(name, ignoreCase = true) && !key.lowercase().endsWith("/" + name.lowercase())) continue
            val rank = (if (file.absoluteFile.parentFile == fromFolder) 0 else 1000) +
                relative.count { it == '/' } * 10 +
                (if (key.endsWith(name)) 0 else 2) +
                (if (file.extension.equals("md", ignoreCase = true)) 0 else 1)
            if (best == null || rank < bestRank || (rank == bestRank && file.path < best.path)) {
                best = file
                bestRank = rank
            }
        }
        return best
    }

    /** Makes the note a link names (in folders from the vault's top), or finds it there. */
    fun createLinkedNote(target: String): File {
        val name = linkName(target)
        if (name.isEmpty() || name.startsWith(".") || "/." in name || '\\' in name)
            throw IOException("A note can't be named ${target.trim()}.")
        val file = File(root, if (isNoteName(name.substringAfterLast('/'))) name else "$name.md")
        if (!contains(file)) throw IOException("Could not create the note $name.")
        file.parentFile?.mkdirs()
        if (!file.exists() && !file.createNewFile()) throw IOException("Could not create the note $name.")
        return file
    }

    companion object {
        private val conflictPattern =
            Regex("""^(.*)\.sync-conflict-\d{8}-\d{6}-[A-Z0-9]{7}(\.[^.]*)?$""")
        private val stampFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HHmmss")

        /** A link's name as a note's path would have it: without stray slashes or dots. */
        fun linkName(target: String): String {
            val parts = ArrayDeque<String>()
            for (part in target.trim().split('/')) when (part) {
                "", "." -> {}
                ".." -> if (parts.isNotEmpty() && parts.last() != "..") parts.removeLast() else parts.addLast("..")
                else -> parts.addLast(part)
            }
            return parts.joinToString("/").ifEmpty { if (target.trim().isEmpty()) "" else "." }
        }

        fun isNoteName(name: String): Boolean {
            val extension = name.substringAfterLast('.', "").lowercase()
            return !name.startsWith(".") && extension in setOf("md", "markdown", "txt")
        }

        /**
         * The note a Syncthing conflict copy belongs to, or null. The device
         * part names the device that made the conflicting change, which is not
         * always the one whose text the copy holds, so nothing is read into it.
         */
        fun conflictOriginal(name: String): String? {
            val match = conflictPattern.matchEntire(name) ?: return null
            val base = match.groupValues[1]
            return if (base.isEmpty()) null else base + match.groupValues[2]
        }

        fun uniqueName(folder: File, base: String, extension: String): String =
            generateSequence(1) { it + 1 }
                .map { n -> (if (n == 1) base else "$base $n") + extension }
                .first { !File(folder, it).exists() }

        fun stamp(): String = LocalDateTime.now().format(stampFormat)

        /** Names compared as people read them: "Note 2" before "Note 10", case aside. */
        fun compareNatural(collator: Collator, a: String, b: String): Int {
            val chunks = Regex("""\d+|\D+""")
            val left = chunks.findAll(a).map { it.value }.toList()
            val right = chunks.findAll(b).map { it.value }.toList()
            for (i in 0 until minOf(left.size, right.size)) {
                val x = left[i]
                val y = right[i]
                val result = if (x[0].isDigit() && y[0].isDigit()) {
                    x.trimStart('0').length.compareTo(y.trimStart('0').length)
                        .takeIf { it != 0 } ?: x.trimStart('0').compareTo(y.trimStart('0'))
                } else collator.compare(x, y)
                if (result != 0) return result
            }
            return left.size.compareTo(right.size)
        }
    }
}
