package app.shilex.android.local

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.SystemClock
import app.shilex.android.Diag
import app.shilex.android.audio.othersPlaying

/**
 * Runs a [Steps.Plan.Local] one step at a time on the main thread. Each step gets time to take
 * effect before the next (a video has to be playing before "skip the ad" means anything); the
 * first step that fails ends the run, and what was done is said in one reply.
 */
class StepRunner(context: Context, private val actions: LocalActions, private val main: Handler) {
    private val audio = context.getSystemService(AudioManager::class.java)

    /**
     * [before] readies the audio for a command (as for a single request), [after] records it;
     * [done] gets the reply to speak.
     */
    fun run(
        commands: List<LocalCommand>,
        heardFrom: Long,
        before: (LocalCommand) -> Unit,
        after: (LocalCommand, LocalResult) -> Unit,
        done: (LocalResult) -> Unit,
    ) {
        val replies = mutableListOf<String>()
        fun step(i: Int) {
            if (i == commands.size) return done(LocalResult(summary(replies)))
            val command = commands[i]
            before(command)
            val result = runCatching { actions.run(command, heardFrom) }.getOrElse {
                Diag.w("steps: ${command.javaClass.simpleName} failed (${it.javaClass.simpleName})")
                LocalResult("Sorry, that didn't work.")
            }
            Diag.i("steps: ${i + 1} of ${commands.size} ${command.javaClass.simpleName}")
            if (result.handOff || result.reply.startsWith("Sorry")) {
                val why = if (result.handOff) "Sorry, I couldn't do that part on the phone." else result.reply
                return done(LocalResult(summary(replies + why)))
            }
            after(command, result)
            replies += result.reply
            settle(command) { step(i + 1) }
        }
        step(0)
    }

    /** Waits until [command] has taken effect (or a fixed pause), then runs [next]. */
    private fun settle(command: LocalCommand, next: () -> Unit) {
        val playing = when {
            command is LocalCommand.PlayVideo -> PLAY_WAIT_MS
            command == LocalCommand.Media(MediaKey.Play) -> 3_000L
            else -> 0L
        }
        if (playing == 0L) return main.postDelayed(next, pauseAfter(command)).let { }
        val until = SystemClock.elapsedRealtime() + playing
        fun check() {
            when {
                othersPlaying(audio) -> main.postDelayed(next, SETTLE_MS) // an ad's Skip button needs a moment
                SystemClock.elapsedRealtime() > until -> {
                    Diag.i("steps: nothing playing yet, going on")
                    next()
                }
                else -> main.postDelayed(::check, POLL_MS)
            }
        }
        main.postDelayed(::check, POLL_MS)
    }

    private fun pauseAfter(command: LocalCommand): Long = when (command) {
        is LocalCommand.OpenApp -> 2_500L
        LocalCommand.Back, LocalCommand.Home, is LocalCommand.Scroll, is LocalCommand.TapNumber -> 1_200L
        else -> 400L
    }

    companion object {
        private const val PLAY_WAIT_MS = 12_000L
        private const val SETTLE_MS = 1_500L
        private const val POLL_MS = 500L

        /** The steps' replies as one sentence; "Done." when none had anything to say. Pure. */
        fun summary(replies: List<String>): String =
            replies.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(" ").ifEmpty { "Done." }
    }
}
