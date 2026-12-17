package io.github.monolithcloud.alibi.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class VaultTest {
    @get:Rule val temp = TemporaryFolder()

    private fun vault() = Vault(temp.root)
    private fun write(path: String, text: String = "") =
        File(temp.root, path).apply { parentFile?.mkdirs(); writeText(text) }

    @Test fun conflictNames() {
        assertEquals("Note.md", Vault.conflictOriginal("Note.sync-conflict-20261210-201738-HND6FXD.md"))
        assertEquals("a.b.txt", Vault.conflictOriginal("a.b.sync-conflict-20261210-201738-ABCD234.txt"))
        assertNull(Vault.conflictOriginal("Note.md"))
        assertNull(Vault.conflictOriginal(".sync-conflict-20261210-201738-ABCD234.md"))
        assertNull(Vault.conflictOriginal("Note.sync-conflict-2026121-201738-ABCD234.md"))
    }

    @Test fun treeHidesToolsAndOrdersNaturally() {
        write("Note 10.md"); write("note 2.md"); write("Apple.txt"); write("image.png")
        write(".stfolder/x"); write(".alibi/trash/a.md"); write("Folder/Inside.md")
        val names = vault().entries(emptySet()).map { it.name }
        assertEquals(listOf("Folder", "Apple.txt", "note 2.md", "Note 10.md"), names)
    }

    @Test fun openFoldersShowTheirNotes() {
        write("Folder/Inside.md"); write("Folder/Deeper/Deepest.md")
        val rows = vault().entries(setOf("Folder"))
        assertEquals(listOf("Folder" to 0, "Deeper" to 1, "Inside.md" to 1), rows.map { it.name to it.depth })
        assertTrue(rows[0].expanded)
        assertFalse(rows[1].expanded)
    }

    @Test fun conflictCopiesSitUnderTheirNote() {
        write("Note.md")
        write("Note.sync-conflict-20261210-201738-HND6FXD.md").setLastModified(1_000_000)
        write("Note.sync-conflict-20261211-201738-HND6FXD.md").setLastModified(2_000_000)
        // A copy whose note is gone is just a note.
        write("Gone.sync-conflict-20261210-201738-HND6FXD.md")
        val rows = vault().entries(emptySet())
        assertEquals(
            listOf(
                "Gone.sync-conflict-20261210-201738-HND6FXD.md",
                "Note.md",
                "Note.sync-conflict-20261211-201738-HND6FXD.md",
                "Note.sync-conflict-20261210-201738-HND6FXD.md",
            ),
            rows.map { it.name },
        )
        assertEquals(2, rows[1].conflicts)
        assertEquals("Note.md", rows[2].conflictOf)
        assertEquals(1, rows[2].depth)
    }

    @Test fun newNotesGetUniqueNames() {
        val v = vault()
        assertEquals("Untitled.md", v.createNote().name)
        assertEquals("Untitled 2.md", v.createNote().name)
        File(temp.root, "Sub").mkdir()
        assertEquals("Sub/Untitled.md", v.relativePath(v.createNote(File(temp.root, "Sub"))))
    }

    @Test fun renameKeepsTheKindAndTakesConflictsAlong() {
        val note = write("Old.md", "text")
        write("Old.sync-conflict-20261210-201738-HND6FXD.md", "theirs")
        val v = vault()
        val renamed = v.rename(note, "New")
        assertEquals("New.md", renamed.name)
        assertEquals("text", renamed.readText())
        assertTrue(File(temp.root, "New.sync-conflict-20261210-201738-HND6FXD.md").exists())
        assertNull(v.renameTarget(renamed, ".hidden"))
        assertNull(v.renameTarget(renamed, "a/b"))
        assertNull(v.renameTarget(renamed, "  "))
        assertEquals("Plain.txt", v.renameTarget(renamed, "Plain.txt")?.name)
    }

    @Test(expected = java.io.IOException::class)
    fun renameNeverOverwrites() {
        write("Taken.md"); val note = write("Mine.md")
        vault().rename(note, "Taken")
    }

    @Test fun trashKeepsThePlaceInTheVault() {
        val note = write("Folder/Note.md", "text")
        val v = vault()
        val trashed = v.moveToTrash(note)
        assertFalse(note.exists())
        assertEquals("text", trashed.readText())
        assertTrue(v.relativePath(trashed).matches(Regex("""\.alibi/trash/\d{4}-\d\d-\d\d \d{6}/Folder/Note\.md""")))
    }

    @Test fun backupsGoBesideTheNotesPlace() {
        val v = vault()
        val backup = v.backup(write("Folder/Note.md"), "mine", "unsaved")
        assertEquals("mine", backup.readText())
        assertTrue(v.relativePath(backup).matches(Regex("""\.alibi/backups/Folder/Note \d{4}-\d\d-\d\d \d{6} unsaved\.md""")))
    }
}

class NoteFileTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun savesWhenNothingChangedElsewhere() {
        val file = File(temp.root, "Note.md").apply { writeText("one") }
        val note = NoteFile(file)
        assertEquals("one", note.load())
        assertEquals(NoteFile.Disk.Same, note.save("two"))
        assertEquals("two", file.readText())
        assertFalse(File(temp.root, ".Note.md.alibi.tmp").exists())
    }

    @Test fun neverOverwritesAChangeFromElsewhere() {
        val file = File(temp.root, "Note.md").apply { writeText("one") }
        val note = NoteFile(file)
        note.load()
        file.writeText("synced")
        assertEquals(NoteFile.Disk.Changed("synced"), note.save("mine"))
        assertEquals("synced", file.readText())
        // Keeping ours is a deliberate choice.
        assertEquals(NoteFile.Disk.Same, note.save("mine", force = true))
        assertEquals("mine", file.readText())
    }

    @Test fun noticesRemoval() {
        val file = File(temp.root, "Note.md").apply { writeText("one") }
        val note = NoteFile(file)
        note.load()
        file.delete()
        assertEquals(NoteFile.Disk.Removed, note.check())
        assertEquals(NoteFile.Disk.Removed, note.save("mine"))
    }
}

class VaultLinkTest {
    @get:Rule val temp = TemporaryFolder()

    private fun write(path: String) = File(temp.root, path).apply { parentFile?.mkdirs(); writeText("") }

    @Test fun linksFindNotesAsTheDesktopDoes() {
        val top = write("Note.md")
        val inFolder = write("Folder/Note.md")
        val other = write("Folder/Other.txt")
        val v = Vault(temp.root)
        // Beside the linking note first, then fewest folders down.
        assertEquals(top, v.resolveLink("Note", write("Here.md")))
        assertEquals(inFolder, v.resolveLink("Note", other))
        assertEquals(inFolder, v.resolveLink("folder/note", null))
        assertEquals(other, v.resolveLink("Other.txt", null))
        assertNull(v.resolveLink("Missing", null))
        assertNull(v.resolveLink("", null))
    }

    @Test fun targetsNameTheFolderOnlyWhenNamesRepeat() {
        write("Note.md"); write("Folder/Note.md"); write("Folder/Unique.md"); write(".alibi/trash/x/Note.md")
        val targets = Vault(temp.root).linkTargets()
        assertEquals(listOf("Note", "Folder/Note", "Unique"), targets.map { it.insert })
    }

    @Test fun missingLinks() {
        write("Folder/Note.md")
        val v = Vault(temp.root)
        val keys = v.linkKeys()
        assertTrue(v.hasLinkTarget("Note", keys))
        assertTrue(v.hasLinkTarget("note#Heading", keys))
        assertTrue(v.hasLinkTarget("Folder/Note.md", keys))
        assertFalse(v.hasLinkTarget("Other", keys))
        assertTrue(v.hasLinkTarget("#Here", keys))
    }

    @Test fun linkedNotesAreMade() {
        val v = Vault(temp.root)
        assertEquals("Ideas/New.md", v.relativePath(v.createLinkedNote("Ideas/New")))
        assertEquals("New", Vault.linkName("/Ideas/../New/"))
    }
}
