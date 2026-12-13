package app.shilex.android.local

import android.content.Context
import android.os.Handler
import app.shilex.android.control.ControlService
import app.shilex.android.control.WifiSwitch
import app.shilex.android.data.Network

/**
 * The answer to "There's no internet. Shall I turn on Wi-Fi?": on yes, Wi-Fi is switched on
 * ([WifiSwitch]) and, once connected, the request that needed the internet goes ahead.
 */
class WifiOffer(
    private val context: Context,
    private val main: Handler,
    private val reply: (LocalResult) -> Unit,
    private val handOff: (String?) -> Unit,
) {
    /** True if [texts] was a yes or a no (else it's a new request). */
    fun answer(texts: List<String>, pending: String): Boolean {
        val said = texts.firstOrNull().orEmpty()
        when {
            YesNo.yes(said) -> {
                val control = ControlService.instance ?: return true.also { reply(LocalResult("I can't switch Wi-Fi without phone control.")) }
                app.shilex.android.Diag.i("wifi: user said yes")
                WifiSwitch.turnOn(control) { on -> if (on) waitOnline(pending, WAIT_MS) else reply(LocalResult("I couldn't turn on Wi-Fi.")) }
            }
            YesNo.no(said) -> reply(LocalResult("Okay."))
            else -> return false
        }
        return true
    }

    private fun waitOnline(pending: String, leftMs: Long) {
        when {
            Network.online(context) && pending.isNotBlank() -> handOff(pending)
            Network.online(context) -> reply(LocalResult("Wi-Fi is on and connected."))
            leftMs <= 0 -> reply(LocalResult("Wi-Fi is on, but it isn't connected to a network yet."))
            else -> main.postDelayed({ waitOnline(pending, leftMs - STEP_MS) }, STEP_MS)
        }
    }

    private companion object {
        const val WAIT_MS = 15_000L
        const val STEP_MS = 1_000L
    }
}
