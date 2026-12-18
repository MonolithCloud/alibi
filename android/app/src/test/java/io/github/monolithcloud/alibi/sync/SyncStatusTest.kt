package io.github.monolithcloud.alibi.sync

import org.junit.Assert.assertEquals
import org.junit.Test

class SyncStatusTest {
    private fun state(folder: String = "idle", errors: Int = 0, need: Int = 0, online: List<String> = listOf("Desk"), behind: Boolean = false) =
        SyncStatus.decide(folder, errors, need, listOf("Desk", "Laptop"), online, behind).state

    @Test fun decidesAsTheDesktopDoes() {
        assertEquals("idle", state())
        assertEquals("offline", state(online = emptyList()))
        assertEquals("syncing", state(folder = "syncing"))
        assertEquals("syncing", state(folder = "scanning"))
        assertEquals("syncing", state(need = 3))
        assertEquals("syncing", state(behind = true))
        // Nothing to fetch from while nobody is online.
        assertEquals("offline", state(need = 3, online = emptyList()))
        assertEquals("error", state(errors = 1))
        assertEquals("error", state(folder = "error", online = emptyList()))
    }
}
