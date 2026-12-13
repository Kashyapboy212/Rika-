package app.shilex.android.local

import android.accessibilityservice.AccessibilityService
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import app.shilex.android.Diag
import app.shilex.android.assistant.VoiceService
import app.shilex.android.control.ActionGate
import app.shilex.android.control.ControlService
import app.shilex.android.control.ControlSession
import app.shilex.android.data.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Hands-free navigation commands, each one a direct instruction from the user's own speech,
 * carried out with a fixed rule (no model decides anything here). Every tap goes through
 * [ControlService.click], so [ActionGate] applies.
 */
class NavActions(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** [heardFrom]: when the user began this request (numbers shown later are stale). */
    fun run(command: LocalCommand, heardFrom: Long): LocalResult {
        if (command == LocalCommand.HandsFreeOff) return handsFreeOff()
        if (command == LocalCommand.Help) return LocalResult(HELP)
        if (command == LocalCommand.StopListening) return stopListening()
        if (command == LocalCommand.TurnOff) return turnOff()
        val control = ControlService.instance ?: return LocalResult(
            "Phone control is off. A caregiver needs to turn on ${app.shilex.android.Branding.ASSISTANT_NAME} under Accessibility settings once.",
        )
        return when (command) {
            LocalCommand.Back -> global(control, AccessibilityService.GLOBAL_ACTION_BACK)
            LocalCommand.Home -> global(control, AccessibilityService.GLOBAL_ACTION_HOME).also { control.numbers.hide() }
            is LocalCommand.Scroll -> if (control.scroll(command.down)) {
                LocalResult("", followUp = control.numbers.showing)
            } else {
                LocalResult("I can't scroll here.")
            }
            LocalCommand.ShowNumbers -> LocalResult(control.numbers.show(gridWanted = false), followUp = control.numbers.showing)
            LocalCommand.ShowGrid -> LocalResult(control.numbers.show(gridWanted = true), followUp = control.numbers.showing)
            LocalCommand.HideNumbers -> {
                control.numbers.hide()
                LocalResult("Numbers hidden.")
            }
            is LocalCommand.TapNumber -> {
                val picked = control.numbers.pick(command.number, heardFrom)
                // After a tap the screen usually changes: keep listening so the next number needs no wake word.
                LocalResult(picked.reply, followUp = picked.askAgain || (picked.tapped && control.numbers.showing))
            }
            is LocalCommand.TapLabel -> {
                val picked = control.numbers.tapLabel(command.label)
                LocalResult(picked.reply, followUp = picked.askAgain || (picked.tapped && control.numbers.showing))
            }
            is LocalCommand.PlayVideo -> playVideo(control, command.query)
            LocalCommand.SkipAd -> skipAd(control)
            else -> LocalResult("", handOff = true)
        }
    }

    private fun global(control: ControlService, action: Int): LocalResult {
        val decision = control.globalAction(action)
        return when (decision.verdict) {
            ActionGate.Verdict.Allow -> LocalResult("", followUp = control.numbers.showing)
            else -> LocalResult(ActionGate.say(decision).ifEmpty { "That didn't work." })
        }
    }

    /**
     * This turn ends and the numbers go away; the wake word keeps listening if it is on, and the
     * reply says truthfully which it is.
     */
    private fun stopListening(): LocalResult {
        ControlService.instance?.numbers?.hide()
        Diag.i("hands-free: stop listening by voice")
        return LocalResult(
            if (VoiceService.wakeWordWanted(context)) {
                "Okay, I've stopped. Say ${app.shilex.android.wake.WakePhrase.PHRASE} when you need me."
            } else {
                "Okay, I've stopped. The wake word is off, so open ${app.shilex.android.Branding.ASSISTANT_NAME} to talk again."
            },
        )
    }

    /**
     * "Turn off Rika": screen control ends (the display times out normally again), command
     * listening and any Gemini audio close; the wake word stays only if the user turned it on.
     */
    private fun turnOff(): LocalResult {
        ControlSession.end("turned off by voice")
        ControlService.instance?.numbers?.hide()
        app.shilex.android.assistant.VoiceSession.get(context).stop("turned off by voice")
        Diag.i("hands-free: Rika off by voice")
        return LocalResult("${app.shilex.android.Branding.ASSISTANT_NAME} off.")
    }

    /** "Microphone off": every RIKA AI recorder stops until someone switches listening on by touch. */
    private fun handsFreeOff(): LocalResult {
        // Settings first: anything stopping below must not restart the wake listener.
        Settings(context).apply {
            handsFree = false
            wakeWord = false
        }
        ControlSession.end("microphone off by voice")
        app.shilex.android.assistant.VoiceSession.get(context).stop("microphone off by voice")
        ControlService.instance?.numbers?.hide()
        VoiceService.start(context)
        Diag.i("hands-free: turned off by voice")
        return LocalResult("Microphone off. I won't listen for ${app.shilex.android.wake.WakePhrase.PHRASE} until someone turns hands-free on in ${app.shilex.android.Branding.ASSISTANT_NAME}.")
    }

    /**
     * Presses YouTube's "Skip ad". When the button isn't there yet (the first seconds of an
     * ad), it keeps watching for it for a few seconds. With no ad on screen, "skip" means Next.
     */
    private fun skipAd(control: ControlService): LocalResult {
        if (YouTubePick.skipButton(control) == null && !YouTubePick.adShowing(control)) {
            val onYouTube = control.foregroundPackage() == YouTubePick.YOUTUBE
            Diag.i("youtube: no ad on screen (${if (onYouTube) "youtube" else "other app: next"})")
            // On YouTube the ad already ended: keep the video playing. Elsewhere "skip" means Next.
            return if (onYouTube) {
                mediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY)
                LocalResult("No ad right now.")
            } else {
                mediaKey(android.view.KeyEvent.KEYCODE_MEDIA_NEXT)
                LocalResult("Skipping.")
            }
        }
        scope.launch {
            repeat(SKIP_TRIES) {
                val button = YouTubePick.skipButton(control)
                if (button != null) {
                    if (control.click(button)) Diag.i("youtube: ad skipped") else Diag.w("youtube: skip tap refused")
                    delay(STEP_MS)
                    mediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY) // the video after the ad keeps playing
                    return@launch
                }
                if (!YouTubePick.adShowing(control)) return@launch Diag.i("youtube: ad ended by itself")
                delay(STEP_MS)
            }
            Diag.w("youtube: ad has no skip button")
            LocalTurn.get(context).speak("This ad can't be skipped. It will end by itself.")
        }
        return LocalResult("")
    }

    private fun mediaKey(code: Int) {
        val audio = context.getSystemService(android.media.AudioManager::class.java)
        listOf(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.ACTION_UP).forEach {
            audio.dispatchMediaKeyEvent(android.view.KeyEvent(it, code))
        }
    }

    /**
     * Opens YouTube on [query] (or its home page), then taps the first video: a fixed script
     * for the user's own request. If no video is found, the user can say "show numbers".
     */
    private fun playVideo(control: ControlService, query: String): LocalResult {
        val intent = if (query.isEmpty()) {
            context.packageManager.getLaunchIntentForPackage(YOUTUBE)
        } else {
            Intent(Intent.ACTION_SEARCH).setPackage(YOUTUBE).putExtra(SearchManager.QUERY, query)
        } ?: return LocalResult("YouTube isn't installed.")
        // CLEAR_TASK: an advertiser's page opened from an ad lives on top of YouTube's own screens
        // and came back in front of every later "play…" (seen on the test phone).
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        val opened = runCatching { context.startActivity(intent.addFlags(flags)) }.isSuccess
        if (!opened) return LocalResult("YouTube didn't open.")
        Diag.i("youtube: opened (${if (query.isEmpty()) "home" else "search"})")
        scope.launch {
            if (!control.waitFor(YOUTUBE, OPEN_WAIT_MS)) {
                Diag.w("youtube: didn't come to the front (${control.foregroundPackage()})")
                return@launch LocalTurn.get(context).speak("YouTube didn't open. Say ${app.shilex.android.wake.WakePhrase.PHRASE}, go home, and try again.")
            }
            repeat(TRIES) {
                delay(STEP_MS)
                val video = YouTubePick.firstVideo(control, context.resources.displayMetrics.widthPixels)
                if (video != null) {
                    if (control.click(video)) Diag.i("youtube: pressed the first video") else Diag.w("youtube: tap refused")
                    return@launch
                }
            }
            Diag.w("youtube: no video found")
            LocalTurn.get(context).speak("I couldn't find a video to play. Say ${app.shilex.android.wake.WakePhrase.PHRASE}, show numbers, to pick one.")
        }
        return LocalResult(if (query.isEmpty()) "Opening YouTube." else "Playing $query on YouTube.")
    }

    private companion object {
        const val YOUTUBE = YouTubePick.YOUTUBE
        const val OPEN_WAIT_MS = 8_000L
        const val TRIES = 16
        const val STEP_MS = 600L
        const val SKIP_TRIES = 15 // about 9 s: YouTube offers Skip after 5 s
        const val HELP = "You can say: open YouTube, show numbers, tap five, tap Subscribe, scroll down, go back, " +
            "go home, hide numbers, cancel, or stop listening. In Hindi: numbers dikhao, paanch dabao, neeche scroll karo, wapas jao. " +
            "Microphone off turns listening off completely."
    }
}
