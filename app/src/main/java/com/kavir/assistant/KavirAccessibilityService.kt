package com.kavir.assistant

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

enum class TileResult { DONE, ALREADY, NOT_FOUND }

/**
 * Used only when you ask by voice: presses the system screenshot action and the quick settings
 * tiles (Wi-Fi, Bluetooth, mobile data, airplane mode...). Android does not let apps switch these
 * directly, so this opens the quick settings panel, taps the tile and closes the panel.
 */
class KavirAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    /** Blocking (~1-4 s): call from a worker thread. [wantOn] null means just toggle. */
    fun setTile(labels: List<String>, wantOn: Boolean?): TileResult {
        performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
        try {
            var tile: AccessibilityNodeInfo? = null
            for (i in 0 until 10) {
                Thread.sleep(300)
                val root = rootInActiveWindow ?: continue
                tile = findTile(root, labels)
                if (tile != null) break
            }
            if (tile == null) return TileResult.NOT_FOUND
            val state = stateOf(tile)
            if (wantOn != null && state == wantOn) return TileResult.ALREADY
            if (!tile.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                var p = tile.parent
                while (p != null && !p.performAction(AccessibilityNodeInfo.ACTION_CLICK)) p = p.parent
            }
            Thread.sleep(500)
            return TileResult.DONE
        } finally {
            performGlobalAction(GLOBAL_ACTION_BACK)
        }
    }

    /** Waits up to [timeoutMs] for a button whose text or description equals one of [labels], then presses it. */
    fun clickExact(labels: List<String>, timeoutMs: Long): Boolean {
        val wanted = labels.map { it.lowercase() }
        val end = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < end) {
            Thread.sleep(400)
            val root = rootInActiveWindow ?: continue
            val node = findExact(root, wanted) ?: continue
            if (pressUp(node)) return true
        }
        return false
    }

    private fun findExact(root: AccessibilityNodeInfo, wanted: List<String>): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            val text = (n.text ?: "").toString().trim().lowercase()
            val desc = (n.contentDescription ?: "").toString().trim().lowercase()
            if (text in wanted || desc in wanted) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return null
    }

    private fun pressUp(start: AccessibilityNodeInfo): Boolean {
        var c: AccessibilityNodeInfo? = start
        while (c != null) {
            if (c.isClickable && c.isEnabled && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            c = c.parent
        }
        return false
    }

    private fun findTile(root: AccessibilityNodeInfo, labels: List<String>): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            val label = ((n.text ?: "").toString() + " " + (n.contentDescription ?: "")).lowercase()
            if (label.isNotBlank() && labels.any { label.contains(it.lowercase()) }) {
                var c: AccessibilityNodeInfo? = n
                while (c != null && !c.isClickable) c = c.parent
                if (c != null) return c
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return null
    }

    private fun collect(n: AccessibilityNodeInfo, sb: StringBuilder, depth: Int) {
        sb.append(n.text ?: "").append(' ').append(n.contentDescription ?: "").append(' ')
        if (Build.VERSION.SDK_INT >= 30) sb.append(n.stateDescription ?: "").append(' ')
        if (depth < 3) for (i in 0 until n.childCount) n.getChild(i)?.let { collect(it, sb, depth + 1) }
    }

    private fun stateOf(n: AccessibilityNodeInfo): Boolean? {
        val sb = StringBuilder()
        collect(n, sb, 0)
        val s = sb.toString().lowercase()
        return when {
            Regex("\\boff\\b|خاموش|غیرفعال").containsMatchIn(s) -> false
            Regex("\\bon\\b|روشن|فعال").containsMatchIn(s) -> true
            else -> null
        }
    }

    companion object {
        @Volatile var instance: KavirAccessibilityService? = null

        fun isEnabled(ctx: Context): Boolean {
            val v = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            return v.contains(ctx.packageName) && v.contains("KavirAccessibilityService")
        }
    }
}
