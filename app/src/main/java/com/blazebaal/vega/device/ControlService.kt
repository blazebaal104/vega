package com.blazebaal.vega.device

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Il "controllo completo" del telefono: legge il testo sullo schermo di qualsiasi app,
 * tocca pulsanti, scorre, scrive nei campi e usa i tasti di sistema.
 * Va attivato a mano in Impostazioni > Accessibilità > Vega.
 */
class ControlService : AccessibilityService() {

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

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    /**
     * Finestra dell'app in primo piano, ignorando quelle di Vega (l'orb in sovrimpressione
     * non deve "coprire" l'app che Vega sta leggendo o usando).
     */
    private fun appRoot(): AccessibilityNodeInfo? {
        val own = packageName
        runCatching {
            windows
                .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                .sortedByDescending { it.layer }
                .forEach { w ->
                    val r = w.root
                    if (r != null && r.packageName?.toString() != own) return r
                }
        }
        return rootInActiveWindow
    }

    /** Testo visibile, una riga per elemento. "[tap]" = si può toccare, "[campo]" = si può scrivere. */
    fun screenText(maxChars: Int = 6000): String {
        val root = appRoot() ?: return "(non riesco a leggere lo schermo)"
        val sb = StringBuilder("App in primo piano: ${root.packageName}\n")
        collect(root, sb, 0)
        return if (sb.length > maxChars) sb.substring(0, maxChars) + "\n…(continua, usa scroll)" else sb.toString()
    }

    private fun collect(node: AccessibilityNodeInfo, sb: StringBuilder, depth: Int) {
        if (depth > 60 || !node.isVisibleToUser) return
        val label = (node.text ?: node.contentDescription)?.toString()?.trim()?.replace('\n', ' ')
        if (!label.isNullOrEmpty()) {
            if (node.isEditable) sb.append("[campo] ") else if (isTappable(node)) sb.append("[tap] ")
            sb.append(label).append('\n')
        }
        for (i in 0 until node.childCount) node.getChild(i)?.let { collect(it, sb, depth + 1) }
    }

    private fun isTappable(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var steps = 0
        while (current != null && steps < 4) {
            if (current.isClickable) return true
            current = current.parent
            steps++
        }
        return false
    }

    /** App in primo piano in questo momento. */
    fun currentPackage(): String? = appRoot()?.packageName?.toString()

    /** "Impronta" dello schermo: cambia quando cambia il contenuto. */
    private fun signature(): String {
        val root = appRoot() ?: return ""
        val sb = StringBuilder(root.packageName ?: "")
        var count = 0
        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            if (depth > 40 || count > 400) return
            count++
            n.text?.let { sb.append(it.length).append(it.take(8)) }
            for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, depth + 1) }
        }
        walk(root, 0)
        return sb.append('#').append(count).toString()
    }

    /**
     * Aspetta che lo schermo smetta di cambiare (app caricata) invece di aspettare secondi fissi.
     * Se [packageName] è indicato aspetta anche che quell'app sia in primo piano.
     */
    suspend fun waitStable(maxMs: Long = 3_000, quietMs: Long = 350, packageName: String? = null) {
        val start = System.currentTimeMillis()
        var last = ""
        var stableSince = start
        while (System.currentTimeMillis() - start < maxMs) {
            kotlinx.coroutines.delay(110)
            val pkgOk = packageName == null || currentPackage() == packageName
            val sig = signature()
            val now = System.currentTimeMillis()
            if (sig != last || !pkgOk) {
                last = sig
                stableSince = now
            } else if (now - stableSince >= quietMs && sig.length > 12) {
                return
            }
        }
    }

    /** Tocca il primo elemento cliccabile il cui testo corrisponde. Restituisce il testo toccato. */
    fun tapFirstMatching(pattern: Regex): String? {
        val root = appRoot() ?: return null
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.addLast(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 800) {
            val node = queue.removeFirst()
            visited++
            val label = (node.text ?: node.contentDescription)?.toString()?.trim().orEmpty()
            if (label.isNotEmpty() && label.length < 40 && node.isVisibleToUser && pattern.containsMatchIn(label)) {
                var current: AccessibilityNodeInfo? = node
                while (current != null) {
                    if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return label
                    current = current.parent
                }
                val r = Rect()
                node.getBoundsInScreen(r)
                if (tapAt(r.exactCenterX(), r.exactCenterY())) return label
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.addLast(it) }
        }
        return null
    }

    /** Tocca un elemento per id (es. il tasto invia di WhatsApp) o per descrizione. */
    fun tapByIdOrDescription(viewIds: List<String>, descriptions: List<String>): Boolean {
        val root = appRoot() ?: return false
        for (id in viewIds) {
            root.findAccessibilityNodeInfosByViewId(id).firstOrNull { it.isVisibleToUser }?.let { node ->
                if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                val r = Rect()
                node.getBoundsInScreen(r)
                if (tapAt(r.exactCenterX(), r.exactCenterY())) return true
            }
        }
        val pattern = Regex("^(" + descriptions.joinToString("|") { Regex.escape(it) } + ")$", RegexOption.IGNORE_CASE)
        return tapFirstMatching(pattern) != null
    }

    fun tapText(text: String): Boolean {
        val root = appRoot() ?: return false
        val node = root.findAccessibilityNodeInfosByText(text)
            .filter { it.isVisibleToUser }
            .minByOrNull { (it.text ?: it.contentDescription)?.length ?: Int.MAX_VALUE }
            ?: return false

        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            current = current.parent
        }
        // Nessun genitore cliccabile: tocca fisicamente al centro dell'elemento.
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        return tapAt(bounds.exactCenterX(), bounds.exactCenterY())
    }

    fun tapAt(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    fun scroll(down: Boolean): Boolean {
        val root = appRoot() ?: return false
        findScrollable(root)?.let { node ->
            val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            if (node.performAction(action)) return true
        }
        val metrics = resources.displayMetrics
        val x = metrics.widthPixels / 2f
        val (fromY, toY) = if (down) {
            metrics.heightPixels * 0.75f to metrics.heightPixels * 0.3f
        } else {
            metrics.heightPixels * 0.3f to metrics.heightPixels * 0.75f
        }
        val path = Path().apply {
            moveTo(x, fromY)
            lineTo(x, toY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 350))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    private fun findScrollable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.addLast(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 800) {
            val node = queue.removeFirst()
            visited++
            if (node.isScrollable && node.isVisibleToUser) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.addLast(it) }
        }
        return null
    }

    fun typeText(text: String): Boolean {
        val root = appRoot() ?: return false
        val field = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findEditable(root) ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun findEditable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { child -> findEditable(child)?.let { return it } }
        }
        return null
    }

    fun systemAction(action: String): Boolean {
        val global = when (action) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            "lock_screen" -> GLOBAL_ACTION_LOCK_SCREEN
            else -> return false
        }
        return performGlobalAction(global)
    }

    companion object {
        @Volatile
        var instance: ControlService? = null
            private set
    }
}
