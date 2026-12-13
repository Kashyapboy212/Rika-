package app.shilex.android.local

/**
 * A safety net for several requests said to Gemini at once ("torch off, then what time is it"):
 * Gemini sometimes answers one and drops a simple phone action. After its turn, the phone
 * checks what the user said against the tools Gemini called, and does the missed actions itself.
 * Only simple, safe phone settings (flashlight, volume, mute, play/pause), only when the sentence
 * held two or more requests, and never when Gemini touched that setting at all. Pure; unit-tested.
 */
object SkippedSteps {
    /** One tool call Gemini made: its name and its "action" argument (may be empty). */
    data class Used(val tool: String, val action: String)

    fun find(heard: String, used: List<Used>): List<LocalCommand> {
        val parts = Steps.split(heard)
        if (parts.size < 2) return emptyList()
        return parts.mapNotNull { LocalRouter.match(it) }
            .filter { kind(it) != null }
            .distinct()
            .filter { command -> used.none { kind(it) == kind(command) } }
    }

    /** "turn the flashlight off", for the note that lets Gemini tell the user. */
    fun describe(command: LocalCommand): String = when (command) {
        is LocalCommand.Torch -> "turned the flashlight ${if (command.on) "on" else "off"}"
        is LocalCommand.SetVolume -> "set the volume to ${command.percent} percent"
        is LocalCommand.StepVolume -> "turned the volume ${if (command.up) "up" else "down"}"
        is LocalCommand.Mute -> if (command.on) "muted the phone" else "unmuted the phone"
        is LocalCommand.Media -> "pressed ${command.key.name.lowercase()} on the music"
        else -> command.label.lowercase()
    }

    private enum class Kind { Torch, Volume, Media }

    private fun kind(command: LocalCommand): Kind? = when (command) {
        is LocalCommand.Torch -> Kind.Torch
        is LocalCommand.SetVolume, is LocalCommand.StepVolume, is LocalCommand.Mute -> Kind.Volume
        is LocalCommand.Media -> Kind.Media
        else -> null
    }

    private fun kind(used: Used): Kind? = when {
        used.tool == "device_control" && used.action.startsWith("torch") -> Kind.Torch
        used.tool == "device_control" && (used.action.startsWith("volume") || used.action.endsWith("mute")) -> Kind.Volume
        used.tool == "media_control" || used.tool == "play_song" || used.tool == "play_video" -> Kind.Media
        else -> null
    }
}
