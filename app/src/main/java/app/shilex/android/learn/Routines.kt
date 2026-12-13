package app.shilex.android.learn

import app.shilex.android.Diag
import app.shilex.android.local.LocalCommand
import app.shilex.android.local.LocalRouter
import app.shilex.android.local.MediaKey
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * "Learn my routines" (opt-in): what JARVIS may do for the user without being asked, and the
 * phrases the user taught it. Kept in one small file on the phone. Only structured facts are
 * stored: command kinds ("numbers"), app names ("youtube"), session numbers and times. Never
 * screen text, notifications, messages, contacts, typed or dictated text, audio or transcripts;
 * a phrase of the user's own is stored only after they confirmed it.
 *
 * A routine is offered after the same follow-up succeeded in at least [MIN_SESSIONS] separate
 * sessions and is the usual follow-up there ([USUAL]). Only reversible JARVIS preferences can be
 * routines ([AUTO]: showing the numbers), and only after opening an app through JARVIS.
 */
class Routines(private val file: File, private val clock: () -> Long = System::currentTimeMillis) {
    /** An approved routine: after JARVIS opens [app], it does [action] (a [RoutineKeys] key). */
    data class Routine(val app: String, val action: String)

    private val contexts = mutableMapOf<String, MutableSet<Long>>() // "open:youtube" → sessions
    private val pairs = mutableMapOf<String, MutableSet<Long>>() // "open:youtube>numbers" → sessions
    private val routines = mutableListOf<Routine>()
    private val declined = mutableSetOf<String>()
    private val askedAt = mutableMapOf<String, Long>()
    private val aliases = mutableMapOf<String, String>() // normalized phrase → key

    init {
        load()
    }

    /** A user-issued command succeeded in [session], after [previous] in the same session. */
    @Synchronized
    fun observe(session: Long, previous: LocalCommand?, command: LocalCommand) {
        if (command is LocalCommand.OpenApp) contexts.getOrPut(context(command)) { mutableSetOf() }.addRecent(session)
        val action = RoutineKeys.key(command)?.takeIf { it in AUTO } ?: return
        if (previous !is LocalCommand.OpenApp) return
        pairs.getOrPut("${context(previous)}>$action") { mutableSetOf() }.addRecent(session)
        save()
    }

    /** A routine worth offering now for [app] (just done by hand again), or null. */
    @Synchronized
    fun suggestion(app: String): Routine? {
        val ctx = "open:${app.lowercase()}"
        val seen = contexts[ctx]?.size ?: return null
        for (action in AUTO) {
            val pair = "$ctx>$action"
            val times = pairs[pair]?.size ?: 0
            Diag.i("routine: $action after this app in $times of $seen sessions") // counts only
            if (times < MIN_SESSIONS || times < seen * USUAL) continue
            if (pair in declined || routines.any { it.app == app.lowercase() && it.action == action }) continue
            if (askedAt[pair]?.let { clock() - it < ASK_AGAIN_MS } == true) continue
            return Routine(app.lowercase(), action)
        }
        return null
    }

    @Synchronized
    fun asked(routine: Routine) {
        askedAt["open:${routine.app}>${routine.action}"] = clock()
        save()
    }

    @Synchronized
    fun approve(routine: Routine) {
        if (routines.none { it == routine }) routines += routine
        save()
    }

    /** "Don't ask again". */
    @Synchronized
    fun decline(routine: Routine) {
        declined += "open:${routine.app}>${routine.action}"
        save()
    }

    /** What to do after JARVIS opened [app] at the user's request, or null. */
    @Synchronized
    fun after(app: String): Routine? = routines.firstOrNull { it.app == app.lowercase() }

    @Synchronized
    fun routines(): List<Routine> = routines.toList()

    /** Forgets the routines for [app] (and stops offering them again). Returns how many. */
    @Synchronized
    fun forgetApp(app: String): Int {
        val gone = routines.filter { it.app == app.lowercase() }
        routines.removeAll(gone)
        gone.forEach { declined += "open:${it.app}>${it.action}" }
        save()
        return gone.size
    }

    /** A phrase the user confirmed, for [command] (allowlisted kinds only). */
    @Synchronized
    fun teach(phrase: String, command: LocalCommand): Boolean {
        val key = RoutineKeys.key(command) ?: return false
        val p = LocalRouter.normalize(phrase).takeIf { it.isNotEmpty() } ?: return false
        aliases[p] = key
        save()
        return true
    }

    @Synchronized
    fun alias(alternatives: List<String>): LocalCommand? =
        alternatives.firstNotNullOfOrNull { aliases[LocalRouter.normalize(it)]?.let(RoutineKeys::command) }

    @Synchronized
    fun aliases(): Map<String, String> = aliases.toMap()

    /** Everything learned: observations, routines, refusals and phrases. */
    @Synchronized
    fun forgetAll() {
        contexts.clear(); pairs.clear(); routines.clear(); declined.clear(); askedAt.clear(); aliases.clear()
        save()
    }

    private fun context(open: LocalCommand.OpenApp) = "open:${open.name.lowercase()}"

    private fun MutableSet<Long>.addRecent(session: Long) {
        add(session)
        while (size > KEEP_SESSIONS) remove(min())
    }

    private fun load() {
        val json = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return
        fun sets(name: String, into: MutableMap<String, MutableSet<Long>>) {
            val o = json.optJSONObject(name) ?: return
            o.keys().forEach { k -> val a = o.getJSONArray(k); into[k] = (0 until a.length()).map { a.getLong(it) }.toMutableSet() }
        }
        sets("contexts", contexts)
        sets("pairs", pairs)
        json.optJSONArray("routines")?.let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.forEach { routines += Routine(it.getString("app"), it.getString("action")) }
        }
        json.optJSONArray("declined")?.let { a -> (0 until a.length()).forEach { declined += a.getString(it) } }
        json.optJSONObject("asked")?.let { o -> o.keys().forEach { askedAt[it] = o.getLong(it) } }
        json.optJSONObject("aliases")?.let { o -> o.keys().forEach { aliases[it] = o.getString(it) } }
    }

    private fun save() {
        val json = JSONObject()
            .put("contexts", JSONObject(contexts.mapValues { JSONArray(it.value.toList()) }))
            .put("pairs", JSONObject(pairs.mapValues { JSONArray(it.value.toList()) }))
            .put("routines", JSONArray(routines.map { JSONObject().put("app", it.app).put("action", it.action) }))
            .put("declined", JSONArray(declined.toList()))
            .put("asked", JSONObject(askedAt.toMap()))
            .put("aliases", JSONObject(aliases.toMap()))
        runCatching { file.writeText(json.toString()) }
    }

    companion object {
        const val MIN_SESSIONS = 3
        const val USUAL = 0.6
        const val KEEP_SESSIONS = 20
        const val ASK_AGAIN_MS = 7 * 24 * 60 * 60 * 1000L
        /** What a routine may do by itself: reversible JARVIS preferences only. */
        val AUTO = listOf("numbers")

        @Volatile private var instance: Routines? = null

        fun get(context: android.content.Context): Routines = instance ?: synchronized(this) {
            instance ?: Routines(context.noBackupFilesDir.resolve("routines.json")).also { instance = it }
        }
    }
}

/**
 * The commands a learned phrase or routine may stand for: navigation and simple, reversible phone
 * settings. Never taps (a number or label means the screen of the moment), never sending, calling,
 * paying, deleting, typing, turning the microphone off, or anything that approves a confirmation.
 */
object RoutineKeys {
    fun key(command: LocalCommand): String? = when (command) {
        LocalCommand.ShowNumbers -> "numbers"
        LocalCommand.HideNumbers -> "hidenumbers"
        LocalCommand.ShowGrid -> "grid"
        LocalCommand.Back -> "back"
        LocalCommand.Home -> "home"
        is LocalCommand.Scroll -> if (command.down) "scroll:down" else "scroll:up"
        LocalCommand.Help -> "help"
        LocalCommand.StopListening -> "stoplistening"
        LocalCommand.Time -> "time"
        LocalCommand.Date -> "date"
        LocalCommand.Battery -> "battery"
        is LocalCommand.Torch -> if (command.on) "torch:on" else "torch:off"
        is LocalCommand.Media -> "media:${command.key.name.lowercase()}"
        is LocalCommand.StepVolume -> if (command.up) "volume:up" else "volume:down"
        is LocalCommand.SetVolume -> "volume:${command.percent}"
        is LocalCommand.OpenApp -> "open:${command.name.lowercase()}"
        else -> null
    }

    fun command(key: String): LocalCommand? = when {
        key == "numbers" -> LocalCommand.ShowNumbers
        key == "hidenumbers" -> LocalCommand.HideNumbers
        key == "grid" -> LocalCommand.ShowGrid
        key == "back" -> LocalCommand.Back
        key == "home" -> LocalCommand.Home
        key == "scroll:down" -> LocalCommand.Scroll(true)
        key == "scroll:up" -> LocalCommand.Scroll(false)
        key == "help" -> LocalCommand.Help
        key == "stoplistening" -> LocalCommand.StopListening
        key == "time" -> LocalCommand.Time
        key == "date" -> LocalCommand.Date
        key == "battery" -> LocalCommand.Battery
        key == "torch:on" -> LocalCommand.Torch(true)
        key == "torch:off" -> LocalCommand.Torch(false)
        key.startsWith("media:") -> MediaKey.entries.firstOrNull { it.name.equals(key.substringAfter(':'), true) }?.let { LocalCommand.Media(it) }
        key == "volume:up" -> LocalCommand.StepVolume(true)
        key == "volume:down" -> LocalCommand.StepVolume(false)
        key.startsWith("volume:") -> key.substringAfter(':').toIntOrNull()?.let { LocalCommand.SetVolume(it) }
        key.startsWith("open:") -> LocalCommand.OpenApp(key.substringAfter(':'))
        else -> null
    }

    /** "show the numbers", for read-backs. */
    fun describe(key: String): String = when {
        key == "numbers" -> "show the numbers"
        key == "hidenumbers" -> "hide the numbers"
        key == "grid" -> "show the grid"
        key == "back" -> "go back"
        key == "home" -> "go to the home screen"
        key == "scroll:down" -> "scroll down"
        key == "scroll:up" -> "scroll up"
        key == "help" -> "say what you can ask"
        key == "stoplistening" -> "stop listening"
        key.startsWith("torch:") -> "turn the flashlight ${key.substringAfter(':')}"
        key.startsWith("media:") -> "press ${key.substringAfter(':')} on the music"
        key == "volume:up" -> "turn the volume up"
        key == "volume:down" -> "turn the volume down"
        key.startsWith("volume:") -> "set the volume to ${key.substringAfter(':')} percent"
        key.startsWith("open:") -> "open ${key.substringAfter(':')}"
        else -> "tell you the $key"
    }
}
