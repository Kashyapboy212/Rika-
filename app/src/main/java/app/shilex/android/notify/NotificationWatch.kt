package app.shilex.android.notify

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import app.shilex.android.Diag

/**
 * Keeps the last notifications in memory so "what did I miss?" can be answered. Nothing is
 * stored on disk or logged (the log gets counts only), and nothing leaves the phone until the
 * user asks; then [Triage] sorts them and the model gets only its summary.
 */
class NotificationWatch : NotificationListenerService() {
    override fun onListenerConnected() {
        Diag.i("notifications: access on")
        runCatching { activeNotifications?.forEach { keep(it); note(it) } }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        note(sbn)
        keep(sbn)?.let { MessageWatch.posted(this, it) }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        synchronized(active) { active.remove(sbn.key) }
    }

    override fun onListenerDisconnected() {
        Diag.i("notifications: access off")
        synchronized(active) { active.clear() }
    }

    /** The notification as the briefing reads it ([Briefing]): its messages, in memory only. */
    private fun note(sbn: StatusBarNotification) {
        val n = sbn.notification ?: return
        val extras = n.extras
        val style = runCatching { NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n) }.getOrNull()
        val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString() }.getOrDefault(sbn.packageName)
        val ranking = Ranking()
        val silent = runCatching { currentRanking.getRanking(sbn.key, ranking) && ranking.importance < android.app.NotificationManager.IMPORTANCE_DEFAULT }.getOrDefault(false)
        val note = Briefing.Note(
            key = sbn.key,
            packageName = sbn.packageName,
            app = label,
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
            text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty(),
            atMillis = sbn.postTime,
            conversation = style?.conversationTitle?.toString().orEmpty(),
            messages = style?.messages.orEmpty().map { Briefing.Msg(it.person?.name?.toString().orEmpty(), it.text?.toString().orEmpty(), it.timestamp) },
            groupSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            ongoing = sbn.isOngoing || n.category in BACKGROUND,
            silent = silent,
        )
        synchronized(active) { active[sbn.key] = note }
    }

    /** Remembers [sbn] and returns it as JARVIS keeps it, or null when it isn't kept. */
    private fun keep(sbn: StatusBarNotification): Seen? {
        val n = sbn.notification ?: return null
        if (sbn.isOngoing || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        val extras = n.extras
        val label = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        }.getOrDefault(sbn.packageName)
        val group = extras.getBoolean(NotificationCompat.EXTRA_IS_GROUP_CONVERSATION) ||
            extras.getCharSequence(NotificationCompat.EXTRA_CONVERSATION_TITLE) != null
        val seen = Seen(
            packageName = sbn.packageName,
            app = label,
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
            text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty(),
            atMillis = sbn.postTime,
            group = group,
            category = n.category.orEmpty(),
        ).let { s ->
            // Only people's own chats can be answered hands-free, never groups.
            if (group) s else s.copy(replyId = Replies.register(sbn.key, s.title.ifBlank { label }, label, sbn.packageName, n, sbn.postTime))
        }
        synchronized(recent) {
            recent.removeAll { it.atMillis < System.currentTimeMillis() - KEEP_MS }
            recent.add(seen)
            while (recent.size > MAX_KEPT) recent.removeAt(0)
        }
        return seen
    }

    companion object {
        private val recent = mutableListOf<Seen>()
        private val active = LinkedHashMap<String, Briefing.Note>()
        private val BACKGROUND = setOf(Notification.CATEGORY_SERVICE, Notification.CATEGORY_PROGRESS, Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_SYSTEM)

        /** Notifications showing now, for the briefing (reading them never removes them). */
        fun showing(): List<Briefing.Note> = synchronized(active) { active.values.toList() }
        private const val MAX_KEPT = 60
        private const val KEEP_MS = 12 * 60 * 60 * 1000L

        /** The kept notifications since [sinceMillis], oldest first. */
        fun since(sinceMillis: Long): List<Seen> = synchronized(recent) { recent.filter { it.atMillis >= sinceMillis } }

        fun clear() = synchronized(recent) { recent.clear() }

        /** Whether the user gave JARVIS notification access in Android settings. */
        fun allowed(context: Context): Boolean {
            val me = ComponentName(context, NotificationWatch::class.java).flattenToString()
            return Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty().split(':').contains(me)
        }
    }
}
