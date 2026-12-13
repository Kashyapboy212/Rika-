package app.shilex.android.tools

import android.accessibilityservice.AccessibilityService
import android.app.SearchManager
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.provider.MediaStore
import android.view.KeyEvent
import app.shilex.android.Branding
import app.shilex.android.Diag
import app.shilex.android.control.ControlService
import kotlinx.coroutines.delay
import org.json.JSONObject

/** Play a video on YouTube or a song in a music app, and pause / skip whatever is playing. */
object MediaTools {
    fun all(): List<PhoneTool> = listOf(PlayVideo, PlaySong, MediaControl)

    /**
     * Pressing Play by itself is a fixed script, but in the Play build an AI request never taps
     * the screen (Play's Accessibility rules), so there the user taps Play.
     */
    private val autoPress get() = app.shilex.android.BuildConfig.AI_SCREEN_CONTROL

    private object PlayVideo : PhoneTool {
        override val name = "play_video"

        override fun declaration() = Schema.function(
            name,
            "Plays a video on YouTube: a YouTuber or channel (e.g. \"Sourav Joshi vlog\"), vlogs, trailers, " +
                "episodes, podcasts, tutorials, reviews, comedy, news, cartoons, or anything the user wants to " +
                "watch. Use this, not play_song, unless the user clearly wants only a song or music.",
            Schema.string("query", "What to search on YouTube, in the user's words, e.g. \"Sourav Joshi vlog\".", required = true),
        )

        override suspend fun run(args: JSONObject, host: ToolHost): JSONObject {
            val query = args.text("query")
            if (query.isEmpty()) return Results.failed("no_query", "Ask what to watch.")
            val youtube = app.shilex.android.local.YouTubePick.YOUTUBE
            val search = Intent(Intent.ACTION_SEARCH).setPackage(youtube).putExtra(SearchManager.QUERY, query)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            val intent = if (search.resolveActivity(host.context.packageManager) != null) {
                search
            } else {
                Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=${Uri.encode(query)}"))
            }
            if (intent !== search || !autoPress || ControlService.instance == null) {
                return host.openApp(intent, "YouTube", "YouTube will open on \"$query\" after you speak; the user taps the video.")
            }
            return host.openApp(
                intent,
                "YouTube",
                "YouTube will open on \"$query\" after you speak and ${Branding.ASSISTANT_NAME} will play the top video.",
            ) { pressFirst(host) }
        }

        private suspend fun pressFirst(host: ToolHost): String? {
            val control = ControlService.instance ?: return "Phone control turned off; tell the user to tap the video."
            val youtube = app.shilex.android.local.YouTubePick.YOUTUBE
            if (!control.waitFor(youtube, OPEN_WAIT_MS)) return "YouTube didn't open in time; tell the user to tap the video."
            repeat(TRIES) {
                delay(600)
                val video = app.shilex.android.local.YouTubePick.firstVideo(control, host.context.resources.displayMetrics.widthPixels)
                if (video != null) {
                    if (!control.click(video)) return "The tap was refused; tell the user to tap the video."
                    Diag.i("youtube: pressed the first video (gemini)")
                    host.endSessionSoon()
                    return null
                }
            }
            return "${Branding.ASSISTANT_NAME} couldn't find a video; tell the user to tap one, or say show numbers."
        }

        private const val OPEN_WAIT_MS = 8_000L
        private const val TRIES = 16
    }

    private val APPS = mapOf(
        "youtube_music" to "com.google.android.apps.youtube.music",
        "spotify" to "com.spotify.music",
    )

    private object PlaySong : PhoneTool {
        override val name = "play_song"

        override fun declaration() = Schema.function(
            name,
            "Opens a music app on a song, singer, album or playlist. Only for songs and music; for " +
                "YouTubers, vlogs, videos or anything to watch, use play_video.",
            Schema.string("query", "What to play, e.g. \"Kesariya Arijit Singh\".", required = true),
            Schema.string("app", "Music app, if the user named one.", choices = APPS.keys.toList()),
        )

        override suspend fun run(args: JSONObject, host: ToolHost): JSONObject {
            val query = args.text("query")
            if (query.isEmpty()) return Results.failed("no_query", "Ask what to play.")
            val app = APPS[args.text("app")] ?: APPS.getValue("youtube_music")
            val play = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
                .putExtra(SearchManager.QUERY, query)
                .setPackage(app)
            // Without the app installed, a YouTube Music search in the browser still works.
            val intent = if (play.resolveActivity(host.context.packageManager) != null) {
                play
            } else {
                Intent(Intent.ACTION_VIEW, Uri.parse("https://music.youtube.com/search?q=${Uri.encode(query)}"))
            }
            if (intent !== play || !autoPress || ControlService.instance == null) {
                return host.openApp(
                    intent,
                    "music",
                    "The music app will open on \"$query\" after you speak; the user taps Play on the top result.",
                )
            }
            return host.openApp(
                intent,
                "music",
                "The music app will open on \"$query\" after you speak and ${Branding.ASSISTANT_NAME} will press Play on the top result.",
            ) { pressPlay(app, host) }
        }

        /**
         * Free accounts only show search results, so press the top result's Play button
         * (described as "Play <title>"; the mini-player's "Play video" would resume the old
         * queue instead). Null when it worked.
         */
        private suspend fun pressPlay(app: String, host: ToolHost): String? {
            val control = ControlService.instance ?: return "Phone control turned off; tell the user to tap Play."
            if (!control.waitFor(app, OPEN_WAIT_MS)) return "The music app didn't open in time; tell the user to tap Play."
            var collapsedPlayer = false
            repeat(RESULT_TRIES) {
                // A song already open full screen hides the new results; minimise it once.
                if (!collapsedPlayer && control.findFirst { "audio_video_switch_toggle" in it.viewIdResourceName.orEmpty() } != null) {
                    collapsedPlayer = true
                    control.globalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                    delay(700)
                }
                // Song or album: "Play <title>". Artist: "Shuffle <name>". Later tries: the
                // first row marked "Song", for searches whose top result is something else.
                val play = control.findFirst { node ->
                    val label = node.contentDescription?.toString().orEmpty()
                    node.isClickable &&
                        node.packageName == app &&
                        (label.startsWith("Play ", ignoreCase = true) || label.startsWith("Shuffle ", ignoreCase = true)) &&
                        "mini_player" !in node.viewIdResourceName.orEmpty()
                } ?: if (it >= SONG_ROW_AFTER) control.findFirst { node ->
                    node.packageName == app && node.text?.toString().orEmpty().startsWith("Song •")
                } else {
                    null
                }
                if (play != null) {
                    control.click(play)
                    control.overlay.showActive()
                    Diag.i("music: pressed Play")
                    host.endSessionSoon()
                    return null
                }
                delay(500)
            }
            Diag.w("music: no Play button found")
            return "${Branding.ASSISTANT_NAME} couldn't find the Play button; tell the user to tap Play on the top result."
        }

        private const val OPEN_WAIT_MS = 8_000L
        private const val RESULT_TRIES = 16
        private const val SONG_ROW_AFTER = 6
    }

    private object MediaControl : PhoneTool {
        override val name = "media_control"

        override fun declaration() = Schema.function(
            name,
            "Controls whatever is playing on the phone.",
            Schema.string("action", "What to do.", required = true, choices = KEYS.keys.toList()),
        )

        override suspend fun run(args: JSONObject, host: ToolHost): JSONObject {
            val action = args.text("action")
            val key = KEYS[action] ?: return Results.failed("bad_action", "Ask whether to play, pause or skip.")
            val audio = host.context.getSystemService(AudioManager::class.java)
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
            // Music resumes when the session gives back audio focus, so play / next end it.
            if (action != "pause") host.endSessionSoon()
            return Results.done("Sent $action to the music app.")
        }

        private val KEYS = mapOf(
            "play" to KeyEvent.KEYCODE_MEDIA_PLAY,
            "pause" to KeyEvent.KEYCODE_MEDIA_PAUSE,
            "next" to KeyEvent.KEYCODE_MEDIA_NEXT,
            "previous" to KeyEvent.KEYCODE_MEDIA_PREVIOUS,
        )
    }
}
