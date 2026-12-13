package app.shilex.android.control

import android.accessibilityservice.AccessibilityService
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityNodeInfo
import app.shilex.android.Diag

/**
 * Turns Wi-Fi on after the user said yes to "Shall I turn on Wi-Fi?". Android doesn't let apps
 * switch Wi-Fi themselves, so this opens Quick Settings, presses the Wi-Fi tile only if Wi-Fi is
 * off, and closes the panel. A fixed action for one spoken yes: it never touches another tile and
 * never turns Wi-Fi off. [done] gets whether Wi-Fi is on afterwards.
 */
object WifiSwitch {
    private val main = Handler(Looper.getMainLooper())

    fun turnOn(service: ControlService, done: (Boolean) -> Unit) {
        val wifi = service.applicationContext.getSystemService(WifiManager::class.java)
        if (on(wifi)) return done(true)
        if (!service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)) return done(false).also { Diag.w("wifi: quick settings didn't open") }
        Diag.i("wifi: quick settings opened")
        main.postDelayed({
            val tile = findTile(service)
            val pressed = tile?.let { node ->
                var target: AccessibilityNodeInfo? = node
                while (target != null && !target.isClickable) target = target.parent
                target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            } == true
            Diag.i("wifi: tile ${if (tile == null) "not found" else if (pressed) "pressed" else "not pressable"}")
            main.postDelayed({
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) // close the panel
                done(on(wifi))
            }, CLOSE_MS)
        }, OPEN_MS)
    }

    private fun on(wifi: WifiManager) = runCatching { wifi.isWifiEnabled }.getOrDefault(false)

    /** The Wi-Fi tile in the shade ("Wi-Fi", "Wi-Fi, Off", "WLAN"), never another tile. */
    private fun findTile(service: ControlService): AccessibilityNodeInfo? {
        val roots = runCatching { service.windows.mapNotNull { it.root } }.getOrDefault(emptyList())
        for (root in roots) {
            val queue = ArrayDeque(listOf(root))
            var seen = 0
            while (queue.isNotEmpty() && seen++ < MAX_NODES) {
                val node = queue.removeFirst()
                val words = "${node.contentDescription ?: ""} ${node.text ?: ""}".trim()
                if (TILE.containsMatchIn(words) && !words.contains("calling", ignoreCase = true)) return node
                for (i in 0 until node.childCount) node.getChild(i)?.let(queue::addLast)
            }
        }
        return null
    }

    private val TILE = Regex("^(wi-?fi|wlan)\\b", RegexOption.IGNORE_CASE)
    private const val OPEN_MS = 900L
    private const val CLOSE_MS = 1_500L
    private const val MAX_NODES = 600
}
