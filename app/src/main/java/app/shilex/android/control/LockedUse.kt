package app.shilex.android.control

import android.content.Context
import app.shilex.android.local.LocalCommand

/**
 * What anyone may ask JARVIS while the phone is locked. The wake phrase proves nothing about
 * who is speaking, so a locked phone allows only what is safe for a stranger to do: the time,
 * weather, battery, flashlight, volume, music controls, alarms and timers, general questions,
 * and phone calls to the user's contacts (always confirmed by voice first). Nothing personal is
 * read (messages, notifications, calendar, notes, the screen) and nothing is sent or opened.
 * Pure rules, unit-tested; [locked] is the one Android check.
 */
object LockedUse {
    /** Gemini tools that work on a locked phone. Every other tool answers "unlock first". */
    val TOOLS = setOf(
        "get_current_datetime", "get_weather", "device_control", "media_control",
        "set_alarm", "set_timer", "call_contact",
    )

    fun allowsTool(name: String): Boolean = name in TOOLS

    /** Phone commands that work on a locked phone (no screen, apps or personal data). */
    fun allows(command: LocalCommand): Boolean = when (command) {
        LocalCommand.Time, LocalCommand.Date, LocalCommand.Battery, LocalCommand.Stop, LocalCommand.Help, LocalCommand.StopListening, LocalCommand.TurnOff,
        is LocalCommand.Torch, is LocalCommand.SetVolume, is LocalCommand.StepVolume, is LocalCommand.Mute,
        is LocalCommand.Media, is LocalCommand.Timer, is LocalCommand.Alarm,
        -> true
        // Screen, apps, YouTube and turning hands-free off need the phone unlocked.
        else -> false
    }

    const val UNLOCK_FIRST = "That needs the phone unlocked."

    /** What Gemini is told when it asks for a tool a locked phone doesn't allow. */
    const val TOOL_REFUSAL =
        "The phone is locked, so this isn't available. Tell the user it needs the phone unlocked. " +
            "While locked: time, weather, flashlight, volume, music, alarms, timers and calls work."

    fun locked(context: Context): Boolean =
        context.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
}
