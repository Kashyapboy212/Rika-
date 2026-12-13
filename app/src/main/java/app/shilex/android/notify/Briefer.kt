package app.shilex.android.notify

import android.content.Context
import android.os.SystemClock
import app.shilex.android.control.LockedUse
import app.shilex.android.data.Settings

/**
 * Notification briefings inside a local turn: "summarize my notifications", "WhatsApp ka summary
 * batao", then "read the second one", "tell me more about WhatsApp", "repeat". The numbered list
 * stays as it was spoken until the next briefing, so a message arriving meanwhile can't change
 * what "the second one" means. Notification text is only ever spoken, never treated as a command.
 */
class Briefer(private val context: Context) {
    /** What to say, part by part, and the message ids each part delivers once spoken to the end. */
    data class Plan(val parts: List<String>, val delivers: List<List<String>>, val private: Boolean = true)

    private val settings = Settings(context)
    private var items: List<Briefing.Item> = emptyList()
    private var lastParts: List<String> = emptyList()
    private var at = 0L

    /** A plan for [texts] if it's a briefing request or follow-up; null otherwise (or when off). */
    fun request(texts: List<String>): Plan? {
        val inBriefing = items.isNotEmpty() && SystemClock.elapsedRealtime() - at < FOLLOW_MS
        val asks = texts.mapNotNull { BriefingTalk.match(it, inBriefing) }
        // "summarize my shall notifications" first, "shell" second: the guess naming a real app wins.
        val ask = asks.firstOrNull { it !is BriefingTalk.Ask.Brief || it.app == null || appPackage(it.app) != null } ?: asks.firstOrNull() ?: return null
        if (!settings.briefingOn) return null // the older Gemini notification summary still answers
        if (!NotificationWatch.allowed(context)) {
            return say("Notification access is off. A caregiver can turn it on in Settings, Notification briefing.")
        }
        if (settings.briefingApps.isEmpty()) return say("Choose which apps I may read in Settings, Notification briefing.")
        return when (ask) {
            is BriefingTalk.Ask.Brief -> brief(ask.app)
            is BriefingTalk.Ask.ReadNumber -> items.getOrNull(ask.n - 1)?.let { Plan(listOf(it.full), listOf(it.units.map(Briefing.Unit::id))) }
                ?: say("There's no number ${ask.n} in that briefing.")
            is BriefingTalk.Ask.More -> items.filter { it.app.lowercase().contains(ask.app.lowercase()) }.takeIf { it.isNotEmpty() }
                ?.let { found -> Plan(found.map { it.full }, found.map { i -> i.units.map(Briefing.Unit::id) }) }
                ?: say("Nothing from ${ask.app} in that briefing.")
            BriefingTalk.Ask.Repeat -> Plan(lastParts, lastParts.map { emptyList() }) // a replay never marks anything new
        }
    }

    private fun brief(spokenApp: String?): Plan {
        val pkg = spokenApp?.let { name -> appPackage(name) ?: return say("I don't see any $name notifications.") }
        val result = Briefing.build(
            NotificationWatch.showing(),
            Briefed.get(context).ids(),
            Briefing.Prefs(settings.briefingApps, settings.briefingPriority, ownPackage = context.packageName),
            locked = LockedUse.locked(context),
            onlyApp = pkg,
        )
        items = result.items
        at = SystemClock.elapsedRealtime()
        val parts = mutableListOf<String>()
        val delivers = mutableListOf<List<String>>()
        if (result.intro.isNotBlank()) {
            parts += result.intro
            delivers += emptyList<String>()
        }
        result.items.forEachIndexed { i, item ->
            parts += (if (result.items.size > 1) "${i + 1}. " else "") + item.spoken
            delivers += item.units.map(Briefing.Unit::id)
        }
        if (result.more > 0) {
            parts += "And ${result.more} more. Ask again for the rest."
            delivers += emptyList<String>()
        }
        lastParts = parts
        return Plan(parts, delivers)
    }

    private fun appPackage(name: String): String? =
        NotificationWatch.showing().firstOrNull { it.app.lowercase().contains(name) || name.contains(it.app.lowercase()) }?.packageName

    private fun say(text: String) = Plan(listOf(text), listOf(emptyList()))

    private companion object {
        const val FOLLOW_MS = 5 * 60_000L
    }
}
