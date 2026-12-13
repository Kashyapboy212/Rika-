package app.shilex.android.local

import android.view.accessibility.AccessibilityNodeInfo
import app.shilex.android.control.ControlService

/** Finds the first video on YouTube's screen (search results, home or a paused watch page). */
object YouTubePick {
    const val YOUTUBE = "com.google.android.youtube"
    /** Shorts open the swipe player; sponsored tiles open an advertiser's page. */
    private val NOT_A_VIDEO = listOf("Shorts", "Sponsored", "Visit advertiser")
    private val VIEWS = Regex("\\d[\\d.,KMLkml ]* views", RegexOption.IGNORE_CASE)

    /**
     * On search results each row is described "<title> - <length> - … - play video"; on the home
     * page the top video often plays as an inline preview whose overlay ("player_overlays") opens it.
     */
    fun firstVideo(control: ControlService, screenWidth: Int): AccessibilityNodeInfo? {
        val bounds = android.graphics.Rect()
        fun wide(node: AccessibilityNodeInfo) = bounds.also(node::getBoundsInScreen).width() > screenWidth * 0.6
        return control.findFirst { node ->
            val desc = node.contentDescription?.toString().orEmpty()
            node.packageName == YOUTUBE && node.isClickable && wide(node) && NOT_A_VIDEO.none { desc.contains(it, ignoreCase = true) } &&
                (desc.contains("play video", ignoreCase = true) || VIEWS.containsMatchIn(desc))
        } ?: control.findFirst { node ->
            node.packageName == YOUTUBE && node.isClickable && wide(node) &&
                node.viewIdResourceName.orEmpty().endsWith("/player_overlays")
        } ?: control.findFirst { node ->
            node.packageName == YOUTUBE && node.isClickable &&
                node.contentDescription?.toString().orEmpty().equals("Play video", ignoreCase = true)
        }
    }

    /** YouTube's "Skip ad" / "Skip ads" button, once it can be pressed. */
    fun skipButton(control: ControlService): AccessibilityNodeInfo? = control.findFirst { node ->
        if (node.packageName != YOUTUBE || !node.isVisibleToUser) return@findFirst false
        val id = node.viewIdResourceName.orEmpty()
        val label = (node.contentDescription ?: node.text)?.toString().orEmpty().trim()
        SKIP_LABEL.matches(label) || (node.isClickable && "skip_ad" in id && !COUNTDOWN.containsMatchIn(label))
    }

    /** An ad is playing in YouTube (its "Sponsored" badge, ad progress or countdown). */
    fun adShowing(control: ControlService): Boolean = control.findFirst { node ->
        if (node.packageName != YOUTUBE || !node.isVisibleToUser) return@findFirst false
        val id = node.viewIdResourceName.orEmpty()
        val label = (node.contentDescription ?: node.text)?.toString().orEmpty()
        AD_IDS.any { it in id } || AD_LABEL.containsMatchIn(label)
    } != null

    private val SKIP_LABEL = Regex("^skip( ad| ads)?$", RegexOption.IGNORE_CASE)
    private val COUNTDOWN = Regex("\\d")
    private val AD_IDS = listOf("ad_progress", "ad_badge", "ad_countdown", "skip_ad", "ad_text", "ad_info")
    private val AD_LABEL = Regex("^(sponsored|ad\\b|ad ·|ad ⋅|video will play after ad|skip in \\d|ad \\d of \\d)", RegexOption.IGNORE_CASE)
}
