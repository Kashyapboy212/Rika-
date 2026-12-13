package app.shilex.android.control

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import app.shilex.android.Diag

/**
 * True when a node is part of an ad: it, or a small container around it (up to [LEVELS] levels,
 * each under [halfScreen] in area), carries an ad marking ("Sponsored", "Visit advertiser"…).
 * An ad card's button is often unlabelled while "Sponsored" sits next to it.
 */
object AdNearby {
    fun check(node: AccessibilityNodeInfo, halfScreen: Long): Boolean {
        val r = Rect()
        var budget = SCAN_NODES
        fun marked(n: AccessibilityNodeInfo, depth: Int): Boolean {
            if (budget-- <= 0 || depth > DEPTH) return false
            if (ActionGate.isAdMarking(n.contentDescription?.toString().orEmpty()) || ActionGate.isAdMarking(n.text?.toString().orEmpty())) return true
            for (i in 0 until n.childCount) n.getChild(i)?.let { if (marked(it, depth + 1)) return true }
            return false
        }
        var current: AccessibilityNodeInfo? = node
        var level = 0
        while (level < LEVELS) {
            val n = current ?: break
            n.getBoundsInScreen(r)
            if (r.width().toLong() * r.height() > halfScreen) break
            if (marked(n, 0)) return true.also { Diag.i("control: ad marking found $level level(s) up") }
            current = n.parent
            level++
        }
        return false
    }

    private const val SCAN_NODES = 300
    private const val DEPTH = 12
    private const val LEVELS = 8
}
