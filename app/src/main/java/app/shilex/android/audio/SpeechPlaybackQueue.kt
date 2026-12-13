package app.shilex.android.audio

/**
 * Pure sequential playback state machine shared by RIKA AI's TTS player.
 *
 * Guarantees:
 * - Only one session speaks at a time (no overlapping TTS sessions).
 * - Monotonic session, chunk, retry, and resume utterance IDs reject stale callbacks.
 * - Unexpected engine-side onStop events retry only the interrupted chunk instead of aborting.
 * - Temporary audio-focus pauses hold the active chunk index and resume without burning retries
 *   or repeating already-finished chunks.
 * - Engine binder reconnection preserves the active queue and resumes cleanly once ready.
 * - Queued notices wait behind an active assistant reply instead of truncating it.
 * - Shutdown is deferred until the active reply completes.
 */
class SpeechPlaybackQueue(private val maxRetriesPerChunk: Int = DEFAULT_MAX_RETRIES) {
    enum class Kind { Reply, Notice, Preview }

    data class Utterance(
        val sessionId: Long,
        val chunkIndex: Int,
        val totalChunks: Int,
        val chunk: SpeechChunk,
        val kind: Kind,
        val attempt: Int,
        val resumeCount: Int = 0,
        val delayMs: Long = 0L,
        val useFallbackLocale: Boolean = false,
    ) {
        val id: String
            get() = if (resumeCount == 0) {
                "$sessionId:$chunkIndex:$attempt"
            } else {
                "$sessionId:$chunkIndex:$attempt:r$resumeCount"
            }
    }

    data class Completion(
        val sessionId: Long,
        val kind: Kind,
        val allSucceeded: Boolean,
        val interrupted: Boolean,
    )

    data class Step(
        val stopEngine: Boolean = false,
        val next: Utterance? = null,
        val completedPart: Pair<Long, Int>? = null,
        val completed: Completion? = null,
        val shutdownNow: Boolean = false,
    )

    private data class QueuedJob(
        val sessionId: Long,
        val kind: Kind,
        val chunks: List<SpeechChunk>,
    )

    private var nextSessionId = 0L
    private var engineReady = false
    private var pausedForFocus = false
    private var pendingShutdown = false

    private var active: QueuedJob? = null
    private var chunkIndex = 0
    private var attempt = 0
    private var resumeCount = 0
    private var failedParts = mutableSetOf<Int>()
    private var anyFailure = false

    private val backlog = ArrayDeque<QueuedJob>()

    val isActive: Boolean @Synchronized get() = active != null

    val isPausedForFocus: Boolean @Synchronized get() = pausedForFocus

    @Synchronized
    fun currentKind(): Kind? = active?.kind

    @Synchronized
    fun currentSessionId(): Long? = active?.sessionId

    @Synchronized
    fun statusSummary(): String {
        val job = active ?: return "idle(ready=$engineReady,paused=$pausedForFocus,backlog=${backlog.size})"
        return "session=${job.sessionId}(${job.kind}) chunk=${chunkIndex + 1}/${job.chunks.size} attempt=$attempt r=$resumeCount ready=$engineReady paused=$pausedForFocus backlog=${backlog.size}"
    }

    /** Marks the underlying speech engine ready and dispatches any queued job waiting on warm-up/rebind. */
    @Synchronized
    fun onEngineReady(): Step {
        engineReady = true
        val job = active ?: return if (pendingShutdown) {
            pendingShutdown = false
            Step(shutdownNow = true)
        } else {
            Step()
        }
        if (pausedForFocus) return Step()
        return Step(next = buildUtterance(job, chunkIndex, attempt, delayMs = 0L))
    }

    /** Pauses dispatching while the dead Android TTS service rebinds, preserving exact chunk position. */
    @Synchronized
    fun onEngineReconnecting(): Step {
        engineReady = false
        if (active != null) {
            resumeCount++
        }
        return Step(stopEngine = active != null)
    }

    /** Temporarily suspends playback on transient audio focus loss without discarding the chunk or retries. */
    @Synchronized
    fun onFocusPaused(): Step {
        if (pausedForFocus) return Step()
        pausedForFocus = true
        val job = active ?: return Step()
        resumeCount++
        return Step(stopEngine = job.chunks.isNotEmpty())
    }

    /** Resumes the exact interrupted chunk once Android restores audio focus. */
    @Synchronized
    fun onFocusResumed(delayMs: Long = FOCUS_RESUME_DELAY_MS): Step {
        if (!pausedForFocus) return Step()
        pausedForFocus = false
        val job = active ?: return Step()
        if (!engineReady) return Step()
        return Step(next = buildUtterance(job, chunkIndex, attempt, delayMs = delayMs))
    }

    /** Starts a primary reply or preview, replacing an earlier preview/reply without losing pending order. */
    @Synchronized
    fun start(kind: Kind, chunks: List<SpeechChunk>): Pair<Long, Step> {
        pendingShutdown = false
        val id = ++nextSessionId
        if (chunks.isEmpty()) {
            return id to Step(completed = Completion(id, kind, allSucceeded = true, interrupted = false))
        }
        // Notices never interrupt an active reply or preview; they wait neatly behind it.
        if (kind == Kind.Notice && active != null) {
            backlog.addLast(QueuedJob(id, kind, chunks))
            return id to Step()
        }
        val previous = active
        if (kind == Kind.Reply || kind == Kind.Preview) {
            backlog.removeAll { it.kind == Kind.Preview }
        }
        val job = QueuedJob(id, kind, chunks)
        val completedPrev = previous?.let { Completion(it.sessionId, it.kind, allSucceeded = false, interrupted = true) }
        activate(job)
        val dispatch = if (engineReady && !pausedForFocus) buildUtterance(job, 0, 0, delayMs = 0L) else null
        return id to Step(stopEngine = previous != null, next = dispatch, completed = completedPrev)
    }

    /** Handles normal completion for [utteranceId]; ignores callbacks from superseded sessions or attempts. */
    @Synchronized
    fun onDone(utteranceId: String?): Step {
        val job = active ?: return Step()
        if (!matchesCurrent(job, utteranceId)) return Step()

        val finishedChunk = job.chunks[chunkIndex]
        val nextIndex = chunkIndex + 1
        val isEndOfPart = nextIndex >= job.chunks.size || job.chunks[nextIndex].partIndex != finishedChunk.partIndex
        val partCompleted = if (isEndOfPart && finishedChunk.partIndex !in failedParts) {
            job.sessionId to finishedChunk.partIndex
        } else {
            null
        }

        if (nextIndex < job.chunks.size) {
            chunkIndex = nextIndex
            attempt = 0
            resumeCount = 0
            return Step(
                next = if (engineReady && !pausedForFocus) buildUtterance(job, chunkIndex, 0, delayMs = 0L) else null,
                completedPart = partCompleted,
            )
        }
        return finishActive(job, interrupted = false, completedPart = partCompleted)
    }

    /** Retries only the failing chunk up to [maxRetriesPerChunk] before skipping ahead safely. */
    @Synchronized
    fun onError(utteranceId: String?): Step {
        val job = active ?: return Step()
        if (pausedForFocus || !matchesCurrent(job, utteranceId)) return Step()
        return retryOrAdvance(job, RETRY_BASE_DELAY_MS)
    }

    /**
     * Handles engine-initiated stop for the currently active utterance. Intentional stops clear
     * [active] via [cancelAll] beforehand, so any matching callback here is an external engine
     * interruption (e.g., background binder blip or transient system focus clash) and should retry
     * only the interrupted chunk rather than abandoning the remaining response.
     */
    @Synchronized
    fun onStopped(utteranceId: String?, interrupted: Boolean): Step {
        val job = active ?: return Step()
        if (pausedForFocus || !matchesCurrent(job, utteranceId)) return Step()
        return if (interrupted) {
            retryOrAdvance(job, STOP_RETRY_DELAY_MS)
        } else {
            onDone(utteranceId)
        }
    }

    private fun retryOrAdvance(job: QueuedJob, baseDelayMs: Long): Step {
        if (attempt < maxRetriesPerChunk) {
            attempt++
            val retryDelay = baseDelayMs * attempt
            return Step(next = if (engineReady && !pausedForFocus) buildUtterance(job, chunkIndex, attempt, delayMs = retryDelay) else null)
        }

        anyFailure = true
        failedParts += job.chunks[chunkIndex].partIndex
        val nextIndex = chunkIndex + 1
        if (nextIndex < job.chunks.size) {
            chunkIndex = nextIndex
            attempt = 0
            resumeCount = 0
            return Step(next = if (engineReady && !pausedForFocus) buildUtterance(job, chunkIndex, 0, delayMs = 0L) else null)
        }
        return finishActive(job, interrupted = false, completedPart = null)
    }

    /** Explicitly stops playback on user interruption (tap orb, Stop button, unplugged headphones, phone call). */
    @Synchronized
    fun cancelAll(): Step {
        val previous = active
        backlog.clear()
        active = null
        pausedForFocus = false
        chunkIndex = 0
        attempt = 0
        resumeCount = 0
        failedParts.clear()
        anyFailure = false
        val shutdown = pendingShutdown
        pendingShutdown = false
        return Step(
            stopEngine = previous != null,
            completed = previous?.let { Completion(it.sessionId, it.kind, allSucceeded = false, interrupted = true) },
            shutdownNow = shutdown,
        )
    }

    /** Fails the pending job waiting on engine warm-up if initialization timed out or returned an error. */
    @Synchronized
    fun onEngineUnavailable(): Step {
        engineReady = false
        pausedForFocus = false
        val previous = active
        backlog.clear()
        active = null
        chunkIndex = 0
        attempt = 0
        resumeCount = 0
        failedParts.clear()
        anyFailure = false
        pendingShutdown = false
        return Step(
            completed = previous?.let { Completion(it.sessionId, it.kind, allSucceeded = false, interrupted = false) },
            shutdownNow = true,
        )
    }

    /** Releases the engine right away when idle, or waits until the active response finishes speaking. */
    @Synchronized
    fun requestShutdown(): Boolean {
        if (active == null && backlog.isEmpty()) {
            engineReady = false
            pendingShutdown = false
            return true
        }
        pendingShutdown = true
        return false
    }

    private fun activate(job: QueuedJob) {
        active = job
        chunkIndex = 0
        attempt = 0
        resumeCount = 0
        failedParts = mutableSetOf()
        anyFailure = false
    }

    private fun finishActive(job: QueuedJob, interrupted: Boolean, completedPart: Pair<Long, Int>?): Step {
        val completion = Completion(job.sessionId, job.kind, allSucceeded = !anyFailure && !interrupted, interrupted = interrupted)
        val queuedNext = backlog.removeFirstOrNull()
        if (queuedNext != null && !pendingShutdown) {
            activate(queuedNext)
            return Step(
                next = if (engineReady && !pausedForFocus) buildUtterance(queuedNext, 0, 0, delayMs = 0L) else null,
                completedPart = completedPart,
                completed = completion,
            )
        }
        active = null
        pausedForFocus = false
        chunkIndex = 0
        attempt = 0
        resumeCount = 0
        failedParts.clear()
        anyFailure = false
        val shutdown = pendingShutdown
        if (shutdown) {
            pendingShutdown = false
            engineReady = false
        }
        return Step(completedPart = completedPart, completed = completion, shutdownNow = shutdown)
    }

    private fun buildUtterance(job: QueuedJob, index: Int, attempt: Int, delayMs: Long): Utterance = Utterance(
        sessionId = job.sessionId,
        chunkIndex = index,
        totalChunks = job.chunks.size,
        chunk = job.chunks[index],
        kind = job.kind,
        attempt = attempt,
        resumeCount = resumeCount,
        delayMs = delayMs,
        useFallbackLocale = attempt >= 2,
    )

    private fun matchesCurrent(job: QueuedJob, utteranceId: String?): Boolean {
        val expected = if (resumeCount == 0) {
            "${job.sessionId}:$chunkIndex:$attempt"
        } else {
            "${job.sessionId}:$chunkIndex:$attempt:r$resumeCount"
        }
        return utteranceId == expected
    }

    companion object {
        const val DEFAULT_MAX_RETRIES = 3
        const val RETRY_BASE_DELAY_MS = 200L
        const val STOP_RETRY_DELAY_MS = 350L
        const val FOCUS_RESUME_DELAY_MS = 120L
    }
}
