package app.shilex.android.notify

import org.json.JSONObject
import java.io.File

/**
 * What briefings have already spoken, shared by all briefings (all apps or one app): one-way
 * message ids ([Briefing.id]) with the time spoken, never any text. An id is added only after its
 * item finished being spoken, so a briefing stopped halfway resumes at the first unfinished item.
 * Kept across restarts; old ids are dropped after [KEEP_MS].
 */
class Briefed(private val file: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val spoken = mutableMapOf<String, Long>()

    init {
        runCatching { JSONObject(file.readText()) }.getOrNull()?.let { o -> o.keys().forEach { spoken[it] = o.getLong(it) } }
    }

    @Synchronized
    fun ids(): Set<String> = spoken.keys.toSet()

    @Synchronized
    fun mark(ids: Collection<String>) {
        val now = clock()
        ids.forEach { spoken[it] = now }
        spoken.entries.removeAll { now - it.value > KEEP_MS }
        while (spoken.size > MAX) spoken.remove(spoken.minBy { it.value }.key)
        runCatching { file.writeText(JSONObject(spoken.toMap()).toString()) }
    }

    @Synchronized
    fun clear() {
        spoken.clear()
        runCatching { file.delete() }
    }

    companion object {
        private const val KEEP_MS = 3 * 24 * 60 * 60 * 1000L
        private const val MAX = 3_000

        @Volatile private var instance: Briefed? = null

        fun get(context: android.content.Context): Briefed = instance ?: synchronized(this) {
            instance ?: Briefed(context.noBackupFilesDir.resolve("briefed.json")).also { instance = it }
        }
    }
}
