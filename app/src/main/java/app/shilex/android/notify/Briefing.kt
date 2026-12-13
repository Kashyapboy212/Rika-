package app.shilex.android.notify

import java.security.MessageDigest

/**
 * The spoken notification briefing, built on the phone from what notifications show: titles,
 * visible previews, senders and counts. Pure, so it is unit-tested; nothing here is logged.
 *
 * - One unit per message (a chat notification carries several; a plain one is one unit). Each
 *   unit has a one-way [Unit.id], so a repost of three old messages and one new one yields one
 *   new unit, and a changed text ("Meeting cancelled") is a new unit, announced once.
 * - "New" means not yet spoken in any briefing ([delivered] holds ids, never text).
 * - Group summaries, ongoing and silent notices, JARVIS's own, and unselected apps are skipped.
 * - Codes, banking and payment alerts are named, never read. A hidden preview is said to be hidden.
 * - On a locked phone, counts only.
 */
object Briefing {
    data class Msg(val sender: String, val text: String, val atMillis: Long)

    /** One notification as captured ([NotificationWatch]). */
    data class Note(
        val key: String,
        val packageName: String,
        val app: String,
        val title: String,
        val text: String,
        val atMillis: Long,
        val conversation: String = "",
        val messages: List<Msg> = emptyList(),
        val groupSummary: Boolean = false,
        val ongoing: Boolean = false,
        val silent: Boolean = false,
    )

    data class Unit(val id: String, val sender: String, val text: String, val atMillis: Long)

    /** One spoken line: a conversation or an app's notifications, with the units it covers. */
    data class Item(val app: String, val packageName: String, val conversation: String, val units: List<Unit>, val spoken: String, val full: String)

    data class Result(val items: List<Item>, val more: Int, val intro: String)

    data class Prefs(
        val apps: Set<String>,
        val priorityApps: Set<String> = emptySet(),
        val priorityConversations: Set<String> = emptySet(),
        val ownPackage: String = "",
    )

    /** The new units of [notes] for [onlyApp] (a package, or null for all selected apps). */
    fun build(notes: List<Note>, delivered: Set<String>, prefs: Prefs, locked: Boolean, onlyApp: String? = null, max: Int = MAX_ITEMS): Result {
        val usable = notes.filter {
            !it.groupSummary && !it.ongoing && !it.silent && it.packageName != prefs.ownPackage &&
                it.packageName in prefs.apps && (onlyApp == null || it.packageName == onlyApp)
        }
        // A chat by its conversation (or chat name); a plain notification by who it's from.
        val groups = usable.groupBy { it.packageName to it.conversation.ifBlank { it.title } }
        val items = groups.mapNotNull { (key, group) ->
            val units = group.flatMap(::units).distinctBy { it.id }.filter { it.id !in delivered }.sortedBy { it.atMillis }
            if (units.isEmpty()) return@mapNotNull null
            val first = group.first()
            item(first.app, key.first, key.second, units, sensitive(first.packageName, units))
        }.sortedWith(
            compareByDescending<Item> { it.packageName in prefs.priorityApps || it.conversation in prefs.priorityConversations }
                .thenByDescending { it.units.maxOf(Unit::atMillis) },
        )
        if (items.isEmpty()) return Result(emptyList(), 0, NOTHING_NEW)
        val count = items.sumOf { it.units.size }
        if (locked) {
            val apps = items.map { it.app }.distinct().size
            return Result(emptyList(), 0, "You have $count new notification${s(count)} from $apps app${s(apps)}. Unlock the phone to hear them.")
        }
        val shown = items.take(max)
        val intro = if (items.size > max) "${items.size} new. The first $max:" else ""
        return Result(shown, items.size - shown.size, intro)
    }

    /** The messages a notification shows, each with a one-way id. */
    fun units(n: Note): List<Unit> {
        // A plain notification has no message time of its own (an app refreshing it changes the post
        // time), so its id is its words; chat messages keep their own stable times.
        val msgs = n.messages.ifEmpty { listOf(Msg(n.title, n.text, 0L)) }
        // No times in the id (apps refresh them when they repost): the same words from the same person
        // in the same chat are told apart by their order, so a second "ok" is still new.
        val seen = mutableMapOf<String, Int>()
        return msgs.map { m ->
            val words = "${m.sender}|${m.text.trim()}"
            val nth = seen.merge(words, 1, Int::plus)!!
            Unit(id(n.packageName, n.conversation.ifBlank { n.title }, m, nth), m.sender, m.text.trim(), if (n.messages.isEmpty()) n.atMillis else m.atMillis)
        }
    }

    fun id(pkg: String, conversation: String, m: Msg, nth: Int = 1): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("$pkg|$conversation|${m.sender}|${m.text.trim()}|$nth".toByteArray())
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    private fun item(app: String, pkg: String, conversation: String, units: List<Unit>, sensitive: Boolean): Item {
        val n = units.size
        val where = conversation.ifBlank { units.last().sender.ifBlank { app } }
        val hidden = units.all { hiddenPreview(it.text) }
        val spoken = when {
            sensitive -> "$app: $n ${if (CODE.containsMatchIn(units.joinToString(" ") { it.text })) "security code" else "private alert"}${s(n)}, not read aloud."
            hidden -> "You have ${if (n == 1) "a new" else "$n new"} $app notification${s(n)}; the preview is hidden."
            n == 1 -> "$app, ${line(units[0], conversation)}"
            else -> "$app, $where: $n new messages. Latest: ${line(units.last(), conversation)}"
        }
        val full = if (sensitive || hidden) spoken else "$app, $where: " + units.joinToString(" Then ") { line(it, conversation) }
        return Item(app, pkg, conversation, units, spoken, full)
    }

    /** "Papa said: Meeting cancelled." The words as shown, shortened only at a word boundary. */
    private fun line(u: Unit, conversation: String): String {
        val who = u.sender.ifBlank { "someone" }
        val text = u.text.let { if (it.length > MAX_CHARS) it.take(MAX_CHARS).substringBeforeLast(' ') + "…" else it }
        return if (conversation.isNotBlank() && who != conversation) "$who said: $text" else "$who: $text"
    }

    fun hiddenPreview(text: String): Boolean = text.isBlank() || HIDDEN.matches(text.trim())

    private fun sensitive(pkg: String, units: List<Unit>): Boolean =
        pkg in BANKS || units.any { CODE.containsMatchIn(it.text) || MONEY.containsMatchIn(it.text) }

    private fun s(n: Int) = if (n == 1) "" else "s"

    const val NOTHING_NEW = "Kuch naya nahi aaya."
    const val MAX_ITEMS = 3
    private const val MAX_CHARS = 140
    private val HIDDEN = Regex("(?i)^(\\d+ )?new (messages?|notifications?)( from .*)?$|^contents? hidden$|^message hidden$|^sensitive notification content hidden$")
    private val CODE = Regex("(?i)\\b(otp|one[- ]time|verification|passcode|security code|login code|code is|auth code)\\b")
    private val MONEY = Regex("(?i)\\b(debited|credited|a/c|acct|account no|upi|txn|transaction|balance|card ending|rs\\.? ?\\d|₹ ?\\d|inr ?\\d)")
    private val BANKS = setOf(
        "com.google.android.apps.nbu.paisa.user", "net.one97.paytm", "com.phonepe.app", "in.org.npci.upiapp", "com.sbi.lotusintouch",
        "com.csam.icici.bank.imobile", "com.snapwork.hdfc", "com.axis.mobile", "com.msf.kbank.mobile",
    )
}
