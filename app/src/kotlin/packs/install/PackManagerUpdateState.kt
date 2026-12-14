package org.rankoffline.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

internal fun PackManager.markUpdateFailed(id: PackId) {
    synchronized(stateLock) {
        val current = _states.value[id] ?: return
        // A late terminal event cannot replace an active or already completed update.
        if (current.progress != null || current.updateVersion == null || !current.installed) return
        updateFailures.add(id)
        _states.value = _states.value + (id to current.copy(updateFailed = true))
    }
}

internal fun PackManager.clearUpdateFailure(id: PackId) {
    synchronized(stateLock) {
        updateFailures.remove(id)
        _states.value[id]?.let { current ->
            if (current.updateFailed) {
                _states.value = _states.value + (id to current.copy(updateFailed = false))
            }
        }
    }
}

/** Reconcile files and Room even if cancellation lands after the Room transaction. */
internal suspend fun PackManager.reconcileInterruptedUpdate(id: PackId): Boolean =
    withContext(NonCancellable + Dispatchers.IO) {
        runCatching {
            val phase = installer.recover(id)
            val directory = requireNotNull(installer.installedDirectory(id))
            val manifest = requireNotNull(readInstalledManifest(directory))
            withImportTurn { synchronizer.sync(manifest, directory) }
            if (phase == PackRecoveryState.AWAITING_UPDATE_COMMIT) installer.commitUpdate(id)
        }.isSuccess
    }
