package org.rankoffline.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalAppLogStoreTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun recentLinesSurviveReopenAndRotation() {
        val directory = File(temporary.root, "diagnostics")
        val store = LocalAppLogStore(directory, maxBytes = 24)
        store.append("first entry")
        store.append("second entry")
        store.append("third entry")
        assertEquals(listOf("second entry", "third entry"),
            LocalAppLogStore(directory, maxBytes = 24).readRecent())
        assertEquals(listOf("third entry"), store.readRecent(1))
        assertTrue(File(directory, "app.log.1").length() <= 24)
        assertTrue(File(directory, "app.log").length() <= 24)
    }

    @Test fun rejectsOversizeEntryWithoutOverwritingExistingLogs() {
        val directory = File(temporary.root, "diagnostics")
        val store = LocalAppLogStore(directory, maxBytes = 20)
        store.append("kept")
        store.append("x".repeat(30))
        assertEquals(listOf("kept"), store.readRecent())
        assertFalse(File(directory, "app.log.1").exists())
    }
}
