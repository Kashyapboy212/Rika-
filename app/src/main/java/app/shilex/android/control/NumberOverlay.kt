package app.shilex.android.control

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import app.shilex.android.Diag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * "Show numbers": big, high-contrast numbers beside the controls of the app in front, or a
 * numbered grid where the app exposes none. Saying a number taps that control through
 * [ControlService.click] / [ControlService.tapAt], so [ActionGate] judges every tap. The
 * overlay is its own accessibility window, never part of the controls it numbers, and it lets
 * every touch through to the app.
 */
class NumberOverlay(private val service: ControlService) {
    private val windows = service.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var view: Badges? = null
    @Volatile private var set: LabelSet? = null
    private val refresh = Runnable { relabel() }

    val showing: Boolean get() = set != null

    /** The outcome of saying a number, as a short spoken reply. */
    data class Picked(val reply: String, val tapped: Boolean, val askAgain: Boolean = false)

    /** Shows numbers (or the grid). Returns a spoken reply. */
    fun show(gridWanted: Boolean): String {
        val pkg = service.foregroundPackage()
        val gate = ActionGate.navigate(pkg, service.guardPackage(), service.locked())
        if (gate.verdict != ActionGate.Verdict.Allow || pkg.isEmpty()) {
            hide()
            return ActionGate.say(gate).ifEmpty { "There's nothing I can number here." }
        }
        val found = if (gridWanted) emptyList() else collect().first
        // No readable controls: say so; a grid of squares only when the user asks for one.
        if (!gridWanted && found.isEmpty()) {
            hide()
            return NO_CONTROLS
        }
        val labels = if (gridWanted) grid(pkg) else NumberLabels.assign(null, pkg, found, SystemClock.elapsedRealtime())
        display(labels)
        return if (labels.grid) "Grid on. Say a number to tap that square." else "Say a number to tap it, or say hide numbers."
    }

    fun hide() {
        main.removeCallbacks(refresh)
        set = null
        main.post {
            view?.let { if (it.isAttachedToWindow) windows.removeView(it) }
            view = null
        }
    }

    /** Screen changed (new window, scroll, content): renumber shortly after it settles. */
    fun onScreenEvent(event: AccessibilityEvent) {
        if (!showing || (event.packageName?.toString() == service.packageName && !Practice.active)) return
        main.removeCallbacks(refresh)
        main.postDelayed(refresh, SETTLE_MS)
    }

    /**
     * Taps the control labelled [number] if the labels are still current: they were on screen
     * before the user began speaking ([heardFrom]) and the screen has the same controls. Otherwise
     * renumber and ask again, never tapping with an old number.
     */
    fun pick(number: Int, heardFrom: Long): Picked {
        val current = set
        val (targets, nodes) = if (current?.grid == true) emptyList<Target>() to emptyList() else collect()
        val pkg = service.foregroundPackage()
        val pick = NumberLabels.check(current, number, pkg, targets.map { it.key }.toSet(), heardFrom)
        Diag.i("numbers: pick ${pick.name}")
        when (pick) {
            NumberLabels.Pick.NotShown -> return Picked("Say \"show numbers\" first.", false)
            NumberLabels.Pick.NoSuchNumber -> return Picked("There's no number $number. Say a number you can see.", false, askAgain = true)
            NumberLabels.Pick.Stale -> {
                relabel()
                return Picked("That one changed. Say the number again.", false, askAgain = true)
            }
            NumberLabels.Pick.Ok -> Unit
        }
        val target = current!!.targets.getValue(number)
        if (current.grid) return tapPoint(target, number)
        // The control the number meant, found again by what it is and where it sits.
        val node = nodes.getOrNull(targets.indexOfFirst { it.key == target.key })
            ?: return Picked("That one changed. Say the number again.", false, askAgain = true).also { relabel() }
        return tapNode(node, "number $number")
    }

    /**
     * "Tap Subscribe": one visible control with that label is tapped (same safety check as a
     * number); several are numbered and the user picks; none, and nothing is tapped.
     */
    fun tapLabel(label: String): Picked {
        val pkg = service.foregroundPackage()
        val gate = ActionGate.navigate(pkg, service.guardPackage(), service.locked())
        if (gate.verdict != ActionGate.Verdict.Allow) return Picked(ActionGate.say(gate).ifEmpty { "I can't tap here." }, false)
        val (targets, nodes) = collect()
        val hits = LabelMatch.find(label, targets.map { it.label })
        Diag.i("numbers: label matched ${hits.size}")
        return when (hits.size) {
            0 -> Picked("I can't see \"${ScreenText.shorten(label)}\" here. Say show numbers to pick by number.", false, askAgain = true)
            1 -> tapNode(nodes[hits.first()], label)
            else -> {
                val labels = NumberLabels.assign(set?.takeIf { it.packageName == pkg }, pkg, targets, SystemClock.elapsedRealtime())
                display(labels)
                val numbers = hits.mapNotNull { i -> labels.targets.entries.firstOrNull { it.value.key == targets[i].key }?.key }.sorted()
                Picked("I see ${hits.size} of those: number ${numbers.joinToString(" or ")}. Say the number.", false, askAgain = true)
            }
        }
    }

    private fun tapNode(node: AccessibilityNodeInfo, fallbackName: String): Picked {
        val decision = service.decide(node)
        return when (decision.verdict) {
            ActionGate.Verdict.Allow -> if (service.click(node)) Picked("", true) else Picked("That tap didn't go through.", false)
            ActionGate.Verdict.Refuse -> Picked(ActionGate.say(decision), false)
            ActionGate.Verdict.NeedsApproval -> {
                val key = service.approvalKey(node)
                val what = "Tap \"${ScreenText.shorten(service.labelOf(node).ifEmpty { fallbackName })}\""
                scope.launch {
                    val approval = service.overlay.approve(what, key)
                    if (approval != null) service.click(node, approval)
                }
                Picked(ActionGate.say(decision), false)
            }
        }
    }

    private fun tapPoint(target: Target, number: Int): Picked {
        val ok = service.tapAt(target.box.centerX, target.box.centerY)
        if (ok) return Picked("", true)
        val node = service.nodeAt(target.box.centerX, target.box.centerY)
        val decision = node?.let(service::decide)
        return Picked(decision?.let(ActionGate::say)?.ifEmpty { null } ?: "I can't tap square $number.", false)
    }

    private fun relabel() {
        val old = set ?: return
        val pkg = service.foregroundPackage()
        if (pkg.isEmpty() || ActionGate.navigate(pkg, service.guardPackage(), service.locked()).verdict != ActionGate.Verdict.Allow) {
            hide()
            return
        }
        if (old.grid) {
            if (old.packageName != pkg) display(grid(pkg))
            return
        }
        val found = collect().first
        if (found.isEmpty()) {
            // The new screen has nothing to number: say so instead of guessing squares.
            hide()
            app.shilex.android.local.LocalTurn.get(service).speak("Numbers off. Nothing here I can number.")
            return
        }
        val next = NumberLabels.assign(old.takeIf { it.packageName == pkg }, pkg, found, SystemClock.elapsedRealtime())
        if (next !== old) display(next)
    }

    private fun display(labels: LabelSet) {
        set = labels
        Diag.i("numbers: ${labels.targets.size} ${if (labels.grid) "grid squares" else "controls"}")
        main.post {
            val badges = view ?: Badges(service).also {
                view = it
                runCatching { windows.addView(it, params()) }.onFailure { Diag.w("numbers: overlay failed") }
            }
            badges.update(labels)
        }
    }

    private fun grid(pkg: String): LabelSet {
        val m = service.resources.displayMetrics
        return NumberLabels.grid(pkg, m.widthPixels.toFloat(), m.heightPixels.toFloat(), top = statusBar(), now = SystemClock.elapsedRealtime())
    }

    private fun statusBar(): Float {
        val id = service.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) service.resources.getDimensionPixelSize(id).toFloat() else 0f
    }

    /** Visible actionable controls of the app in front (never password fields), with their nodes. */
    private fun collect(): Pair<List<Target>, List<AccessibilityNodeInfo>> {
        val root = service.appRoot() ?: return emptyList<Target>() to emptyList()
        val pkg = root.packageName?.toString().orEmpty()
        if ((pkg == service.packageName && !Practice.active) || ControlRules.blocked(pkg)) return emptyList<Target>() to emptyList()
        val screen = Rect(0, 0, service.resources.displayMetrics.widthPixels, service.resources.displayMetrics.heightPixels)
        val targets = mutableListOf<Target>()
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        val r = Rect()
        val minSide = MIN_SIDE_DP * service.resources.displayMetrics.density
        fun visit(node: AccessibilityNodeInfo, depth: Int) {
            if (!node.isVisibleToUser || depth > MAX_DEPTH) return
            node.getBoundsInScreen(r)
            if (!r.intersect(screen)) return
            val actionable = node.isClickable || node.isEditable || node.isCheckable || node.isLongClickable
            // A control sitting on top of one already numbered (same button seen twice in the full
            // tree) gets no second number.
            val duplicate = targets.any { NumberLabels.sameSpot(it.box, Box(r.left.toFloat(), r.top.toFloat(), r.width().toFloat(), r.height().toFloat())) }
            if (actionable && !duplicate && r.width() >= minSide && r.height() >= minSide && !node.isPassword) {
                targets += Target(
                    Box(r.left.toFloat(), r.top.toFloat(), r.width().toFloat(), r.height().toFloat()),
                    service.labelOf(node),
                    node.viewIdResourceName.orEmpty(),
                    node.className?.toString().orEmpty(),
                )
                nodes += node
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { visit(it, depth + 1) }
        }
        visit(root, 0)
        return targets to nodes
    }

    private fun params() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }

    /**
     * Draws the labels: no fill, so what's under a number stays fully visible; a bold black number
     * with a thick white outline (readable on light and dark apps) inside a thin outlined box.
     */
    private class Badges(context: Context) : View(context) {
        private var labels: LabelSet? = null
        private val density = context.resources.displayMetrics.density
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(EDGE_ALPHA, 0, 0, 0)
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
        }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 22f * density
            isFakeBoldText = true
            textAlign = Paint.Align.CENTER
        }
        private val halo = Paint(text).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 5f * density
            strokeJoin = Paint.Join.ROUND
        }
        private val line = Paint().apply {
            color = Color.argb(170, 0, 0, 0)
            strokeWidth = 2f * density
        }
        private val at = IntArray(2)

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }

        fun update(next: LabelSet) {
            labels = next
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val set = labels ?: return
            getLocationOnScreen(at)
            val pad = 6f * density
            for ((number, t) in set.targets) {
                val left = t.box.left - at[0]
                val top = t.box.top - at[1]
                if (set.grid) {
                    canvas.drawRect(left, top, left + t.box.width, top + t.box.height, line.apply { style = Paint.Style.STROKE })
                }
                val label = number.toString()
                val w = text.measureText(label) + pad * 2
                val h = text.textSize + pad
                val x = if (set.grid) left + t.box.width / 2 - w / 2 else left
                val y = if (set.grid) top + t.box.height / 2 - h / 2 else top
                val badge = RectF(x, y, x + w, y + h)
                canvas.drawRoundRect(badge, 8f * density, 8f * density, edge)
                val baseline = badge.bottom - pad * 0.9f - text.descent() / 2
                canvas.drawText(label, badge.centerX(), baseline, halo)
                canvas.drawText(label, badge.centerX(), baseline, text)
            }
        }
    }

    private companion object {
        const val SETTLE_MS = 450L
        const val MIN_SIDE_DP = 16
        const val MAX_DEPTH = 40
        const val NO_CONTROLS = "This screen has no buttons I can read. You can say go back, go home, help, or show grid to tap by squares."
        const val EDGE_ALPHA = 140
    }
}
