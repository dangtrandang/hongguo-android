package com.hongguo.subengine.pipeline

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Priority-aware, deduplicating [TaskScheduler].
 *
 * Contract rules enforced:
 * - Never schedules two concurrent tasks for the same [PipelineTaskKey].
 * - Submitting an already-active or queued task with higher priority promotes it in place
 *   and returns [TaskSubmitOutcome.PROMOTED_PRIORITY].
 * - Cancelling a task aborts its coroutine immediately and advances the next queued task.
 */
class DefaultTaskScheduler(
    private val scope: CoroutineScope,
    private val maxConcurrentTasks: Int = 1,
    private val runner: suspend (SubtitleTask) -> Unit,
) : TaskScheduler {

    init {
        require(maxConcurrentTasks > 0) { "maxConcurrentTasks must be > 0" }
    }

    private class Entry(
        val task: SubtitleTask,
        var priority: TaskPriority,
        var job: Job? = null,
    )

    private val lock = Any()
    private val active = LinkedHashMap<PipelineTaskKey, Entry>()
    private val pending = LinkedHashMap<PipelineTaskKey, Entry>()

    override fun submit(task: SubtitleTask): TaskSubmitOutcome {
        val outcome: TaskSubmitOutcome
        synchronized(lock) {
            val existingActive = active[task.key]
            if (existingActive != null) {
                return if (isHigherPriority(task.priority, existingActive.priority)) {
                    existingActive.priority = task.priority
                    TaskSubmitOutcome.PROMOTED_PRIORITY
                } else {
                    TaskSubmitOutcome.DEDUPED_EXISTING
                }
            }

            val existingPending = pending[task.key]
            if (existingPending != null) {
                return if (isHigherPriority(task.priority, existingPending.priority)) {
                    existingPending.priority = task.priority
                    TaskSubmitOutcome.PROMOTED_PRIORITY
                } else {
                    TaskSubmitOutcome.DEDUPED_EXISTING
                }
            }

            pending[task.key] = Entry(task, task.priority)
            outcome = TaskSubmitOutcome.STARTED
            drainLocked()
        }
        return outcome
    }

    override fun reprioritize(key: PipelineTaskKey, priority: TaskPriority): Boolean = synchronized(lock) {
        active[key]?.let {
            it.priority = priority
            return true
        }
        pending[key]?.let {
            it.priority = priority
            return true
        }
        false
    }

    override fun cancel(key: PipelineTaskKey) {
        val jobToCancel: Job? = synchronized(lock) {
            pending.remove(key)
            val removed = active.remove(key)
            val job = removed?.job
            drainLocked()
            job
        }
        jobToCancel?.cancel(CancellationException("Task cancelled: $key"))
    }

    override fun cancelAll() {
        val jobsToCancel: List<Job> = synchronized(lock) {
            pending.clear()
            val jobs = active.values.mapNotNull { it.job }
            active.clear()
            jobs
        }
        jobsToCancel.forEach { it.cancel(CancellationException("All subtitle tasks cancelled")) }
    }

    private fun drainLocked() {
        while (active.size < maxConcurrentTasks && pending.isNotEmpty()) {
            val nextEntry = pickHighestPriorityPendingLocked() ?: break
            pending.remove(nextEntry.task.key)
            active[nextEntry.task.key] = nextEntry
            nextEntry.job = scope.launch {
                try {
                    runner(nextEntry.task)
                } finally {
                    synchronized(lock) {
                        if (active[nextEntry.task.key] === nextEntry) {
                            active.remove(nextEntry.task.key)
                            drainLocked()
                        }
                    }
                }
            }
        }
    }

    private fun pickHighestPriorityPendingLocked(): Entry? {
        var best: Entry? = null
        for (entry in pending.values) {
            if (best == null || isHigherPriority(entry.priority, best.priority)) {
                best = entry
            }
        }
        return best
    }

    private fun isHigherPriority(candidate: TaskPriority, current: TaskPriority): Boolean =
        priorityRank(candidate) > priorityRank(current)

    private fun priorityRank(priority: TaskPriority): Int = when (priority) {
        TaskPriority.FOREGROUND_ACTIVE -> 3
        TaskPriority.BACKGROUND_PREFETCH -> 2
        TaskPriority.LOW -> 1
    }
}
