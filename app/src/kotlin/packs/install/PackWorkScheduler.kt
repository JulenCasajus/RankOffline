package org.rankoffline.app

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext

/** Only schedules durable operations; never downloads or imports any pack content. */
internal object PackWorkScheduler {
    const val KEY_PACK_ID = "pack_id"
    const val KEY_ACTION = "action"
    const val KEY_FAILURE_REASON = "failure_reason"
    const val KEY_ATTEMPTS = "attempts"
    const val KEY_QUEUE_SEQUENCE = "queue_sequence"
    const val MAX_ATTEMPTS = 3

    internal const val ALL_TAG = "rankoffline-pack-work"
    private const val PACK_TAG_PREFIX = "rankoffline-pack-id:"
    private const val ACTION_TAG_PREFIX = "rankoffline-pack-action:"

    fun enqueue(context: Context, packId: PackId, action: PackWorkAction) {
        AppLog.i("RankOfflinePackWork", "pack=${packId.value} action=$action enqueue requested")
        val work = WorkManager.getInstance(context)
        if (action == PackWorkAction.INSTALL) {
            val sequence = nextPackInstallSequence(context)
            // Durable chain: initial covers cannot be lost if the process dies immediately
            // after committing Room but before scheduling a second WorkRequest.
            work.beginUniqueWork(uniqueName(packId, action), ExistingWorkPolicy.KEEP,
                request(packId, PackWorkAction.INSTALL, sequence))
                .then(request(packId, PackWorkAction.INITIAL_COVERS))
                .enqueue()
        } else {
            val sequence = if (action == PackWorkAction.UPDATE) nextPackInstallSequence(context) else null
            work.enqueueUniqueWork(uniqueName(packId, action), ExistingWorkPolicy.KEEP,
                request(packId, action, sequence))
        }
    }

    fun cancel(context: Context, packId: PackId) {
        AppLog.i("RankOfflinePackWork", "pack=${packId.value} work cancelled")
        val manager = WorkManager.getInstance(context)
        PackWorkAction.entries.forEach { manager.cancelUniqueWork(uniqueName(packId, it)) }
    }

    /** Cancels ONLY the optional stage; doesn't cancel the already-running install. */
    suspend fun cancelInitialCovers(context: Context, packId: PackId) = withContext(Dispatchers.IO) {
        val manager = WorkManager.getInstance(context)
        val installChain = manager.getWorkInfosForUniqueWork(uniqueName(packId, PackWorkAction.INSTALL)).get()
        val separate = manager.getWorkInfosForUniqueWork(uniqueName(packId, PackWorkAction.INITIAL_COVERS)).get()
        val active = (installChain + separate)
            .filter { it.tags.contains(actionTag(PackWorkAction.INITIAL_COVERS)) && !it.state.isFinished }
            .distinctBy { it.id }
        active.forEach { manager.cancelWorkById(it.id).result.get() }
    }

    fun request(packId: PackId, action: PackWorkAction, sequence: Long? = null): OneTimeWorkRequest {
        val builder = OneTimeWorkRequestBuilder<PackBackgroundWorker>()
        val input = Data.Builder()
                .putLong(KEY_PACK_ID, packId.value)
                .putString(KEY_ACTION, action.name)
        if (sequence != null) {
            require(action in setOf(PackWorkAction.INSTALL, PackWorkAction.UPDATE) && sequence > 0)
            input.putLong(KEY_QUEUE_SEQUENCE, sequence)
            builder.addTag(packInstallSequenceTag(sequence))
        }
        return builder.setInputData(input.build())
            .setConstraints(Constraints.Builder()
                .setRequiredNetworkType(if (action == PackWorkAction.RECOVER) {
                    NetworkType.NOT_REQUIRED
                } else {
                    NetworkType.CONNECTED
                }).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag(ALL_TAG)
            .addTag(packTag(packId))
            .addTag(actionTag(action))
            .build()
    }

    internal fun uniqueName(packId: PackId, action: PackWorkAction): String =
        "rankoffline-pack-${packId.value}-${action.name.lowercase(java.util.Locale.ROOT)}"

    /** Restore ongoing work only: terminal records may belong to previous attempts. */
    suspend fun reconcilePersistentWork(context: Context, manager: PackManager) =
        withContext(Dispatchers.IO) {
            reconcile(manager, WorkManager.getInstance(context).getWorkInfosByTag(ALL_TAG).get(), emptySet())
        }

    /** Observe real transitions rather than replaying historical FAILED/CANCELLED jobs. */
    suspend fun observePersistentWork(context: Context, manager: PackManager) {
        var previouslyActive = emptySet<UUID>()
        WorkManager.getInstance(context).getWorkInfosByTagFlow(ALL_TAG).collect { infos ->
            val installs = infos.filter { it.tags.contains(actionTag(PackWorkAction.INSTALL)) ||
                it.tags.contains(actionTag(PackWorkAction.UPDATE)) }
            val newlyFailed = installs.filter { info ->
                info.id in previouslyActive &&
                    (info.state == WorkInfo.State.FAILED || info.state == WorkInfo.State.CANCELLED)
            }.map { it.id }.toSet()
            reconcile(manager, infos, newlyFailed)
            previouslyActive = installs.filterNot { it.state.isFinished }.map { it.id }.toSet()
        }
    }

    private suspend fun reconcile(
        manager: PackManager, infos: List<WorkInfo>, newlyFailed: Set<UUID>
    ) {
        val installs = infos.filter { it.tags.contains(actionTag(PackWorkAction.INSTALL)) ||
            it.tags.contains(actionTag(PackWorkAction.UPDATE)) }
        // A RUNNING install can be finishing its import after PackManager clears its
        // progress. Recreating QUEUED there briefly shows "Waiting to download".
        val queued = installs.filter { info ->
            info.state == WorkInfo.State.ENQUEUED || info.state == WorkInfo.State.BLOCKED ||
                (info.state == WorkInfo.State.RUNNING &&
                    info.progress.getString("phase") == PackInstallPhase.QUEUED.name)
        }.mapNotNull(::packIdFromTags).toSet()
        val failed = installs.filter { it.id in newlyFailed }.mapNotNull(::packIdFromTags).toSet()
        manager.reconcileQueuedInstallStates(queued, failed)
        relevantFailedUpdates(infos, newlyFailed).forEach(manager::markUpdateFailed)
    }

    /** Only the newest attempt for a pack may report a terminal update failure. */
    internal fun relevantFailedUpdates(infos: List<WorkInfo>, newlyFailed: Set<UUID>): Set<PackId> {
        val updates = infos.filter { it.tags.contains(actionTag(PackWorkAction.UPDATE)) }
        return updates.filter { it.id in newlyFailed &&
            it.state in setOf(WorkInfo.State.FAILED, WorkInfo.State.CANCELLED) }
            .mapNotNull { failed ->
                val id = packIdFromTags(failed) ?: return@mapNotNull null
                val sequence = failed.packInstallSequence() ?: 0L
                id.takeUnless { candidate -> updates.any { other ->
                    other.id != failed.id && packIdFromTags(other) == candidate &&
                        (other.packInstallSequence() ?: 0L) > sequence
                } }
            }.toSet()
    }

    private fun packIdFromTags(info: WorkInfo): PackId? = info.tags
        .firstOrNull { it.startsWith(PACK_TAG_PREFIX) }
        ?.removePrefix(PACK_TAG_PREFIX)
        ?.let { runCatching { PackId.parse(it) }.getOrNull() }

    private fun packTag(packId: PackId) = PACK_TAG_PREFIX + packId.value.toString()
    private fun actionTag(action: PackWorkAction) = ACTION_TAG_PREFIX + action.name

}
