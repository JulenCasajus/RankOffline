package org.rankoffline.app

import androidx.work.WorkInfo
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PackUpdateStateTest {
    @get:Rule val temporary = TemporaryFolder()
    private val id = PackId(11)

    @Test fun newAttemptClearsPreviousFailureFromObservableState() {
        val manager = manager()
        manager._states.value = mapOf(id to state())
        manager.markUpdateFailed(id)
        assertTrue(manager.states.value.getValue(id).updateFailed)

        manager.clearUpdateFailure(id)
        assertFalse(manager.states.value.getValue(id).updateFailed)
        assertFalse(id in manager.updateFailures)
        manager.tracker.set(id, PackInstallProgress(PackInstallPhase.IMPORTING))
        manager.markUpdateFailed(id)
        assertFalse(manager.states.value.getValue(id).updateFailed)
        manager.tracker.phase(id, PackInstallPhase.FINALIZING)
        manager.markUpdateFailed(id)
        assertFalse(manager.states.value.getValue(id).updateFailed)
    }

    @Test fun onlyTerminalFailureForCurrentPendingUpdateIsShown() {
        val manager = manager()
        manager._states.value = mapOf(id to state())
        manager.markUpdateFailed(id)
        assertTrue(manager.states.value.getValue(id).updateFailed)
        manager.clearUpdateFailure(id)
        manager._states.value = mapOf(id to state().copy(
            manifest = TestFixtures.manifest().copy(version = "fixture-v2"),
            updateVersion = null))
        manager.markUpdateFailed(id)
        assertFalse(manager.states.value.getValue(id).updateFailed)
    }

    @Test fun obsoleteWorkerEventsCannotFailNewerAttempt() {
        val oldFailed = work(WorkInfo.State.FAILED, 1)
        val oldCancelled = work(WorkInfo.State.CANCELLED, 2)
        val newerRunning = work(WorkInfo.State.RUNNING, 3)
        val newerSucceeded = work(WorkInfo.State.SUCCEEDED, 3)
        val newestFailed = work(WorkInfo.State.FAILED, 3)

        assertEquals(emptySet<PackId>(), PackWorkScheduler.relevantFailedUpdates(
            listOf(oldFailed, oldCancelled, newerRunning), setOf(oldFailed.id, oldCancelled.id)))
        assertEquals(emptySet<PackId>(), PackWorkScheduler.relevantFailedUpdates(
            listOf(oldFailed, newerSucceeded), setOf(oldFailed.id)))
        assertEquals(setOf(id), PackWorkScheduler.relevantFailedUpdates(
            listOf(oldFailed, newestFailed), setOf(oldFailed.id, newestFailed.id)))
        assertEquals(setOf(id), PackWorkScheduler.relevantFailedUpdates(
            listOf(oldFailed), setOf(oldFailed.id)))
    }

    private fun state() = PackState(id, TestFixtures.manifest(), true, true,
        PackRuntimeStatus.READY, null, PackStorageSnapshot(0, 0),
        updateVersion = "fixture-v2")

    private fun work(status: WorkInfo.State, sequence: Long) = WorkInfo(
        UUID.randomUUID(), status, setOf("rankoffline-pack-id:${id.value}",
            "rankoffline-pack-action:UPDATE", packInstallSequenceTag(sequence)))

    private fun manager() = PackManager(temporary.newFolder(), temporary.newFolder(),
        PackSourceRegistry(), PackArchiveDownloader { _, _, _ -> PackOperationResult.NETWORK_ERROR },
        PackCatalogSynchronizer { _, _ -> }, PackCatalogCleaner {}, "0.2.4-debug.1")
}
