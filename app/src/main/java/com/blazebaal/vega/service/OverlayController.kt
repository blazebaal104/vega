package com.blazebaal.vega.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.blazebaal.vega.Access
import com.blazebaal.vega.VegaApp
import com.blazebaal.vega.assistant.Phase
import com.blazebaal.vega.ui.OverlayScreen
import com.blazebaal.vega.ui.theme.VegaTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Overlay a schermo intero in stile Gemini: quando dici "Ehi Vega" con l'app chiusa compare
 * un'onda luminosa dal basso con l'orb sopra il tasto home; quello che dici appare sopra l'orb,
 * la risposta occupa lo schermo. Il tasto indietro (o un tocco fuori) chiude e torni all'app di prima.
 */
class OverlayController(private val app: VegaApp) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val windowManager = app.getSystemService(WindowManager::class.java)
    private var root: BackAwareFrame? = null
    private var params: WindowManager.LayoutParams? = null
    private var owner: OverlayOwner? = null
    private var hideJob: Job? = null
    private var interactive = true

    /** Momento in cui è comparso: serve per mostrare solo domanda e risposta di questa sessione. */
    var shownAt = 0L
        private set

    fun start() {
        scope.launch {
            app.assistant.phase.collect { phase ->
                if (phase != Phase.IDLE) {
                    hideJob?.cancel()
                    if (root == null && shouldShow()) show()
                    // Mentre Vega usa le altre app (pensa ed esegue), l'overlay lascia passare i tocchi.
                    setInteractive(phase != Phase.THINKING)
                } else if (root != null) {
                    setInteractive(true)
                    hideJob?.cancel()
                    hideJob = scope.launch {
                        val hasAnswer = app.assistant.currentConversation.value?.turns
                            ?.any { !it.fromUser && it.time >= shownAt } == true
                        val keep = when (app.prefs.overlayHide.value) {
                            "short" -> 8_000L
                            "long" -> 120_000L
                            else -> 45_000L
                        }
                        delay(if (hasAnswer) keep else 1_800)
                        hide()
                    }
                }
            }
        }
    }

    private fun shouldShow(): Boolean = app.prefs.overlay.value && !app.isInForeground && Access.overlay(app)

    private fun show() {
        shownAt = System.currentTimeMillis() - 500
        val newOwner = OverlayOwner().also { it.start() }
        val navBar = navigationBarHeight()
        val frame = BackAwareFrame(app) { dismiss() }
        val compose = ComposeView(app).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                VegaTheme {
                    OverlayScreen(app = app, shownAt = shownAt, bottomInsetPx = navBar, onDismiss = { dismiss() })
                }
            }
        }
        frame.setViewTreeLifecycleOwner(newOwner)
        frame.setViewTreeSavedStateRegistryOwner(newOwner)
        frame.addView(compose)

        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            BASE_FLAGS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        interactive = true
        runCatching {
            windowManager.addView(frame, p)
            root = frame
            params = p
            owner = newOwner
        }.onFailure { newOwner.stop() }
    }

    private fun setInteractive(value: Boolean) {
        val frame = root ?: return
        val p = params ?: return
        if (interactive == value) return
        interactive = value
        p.flags = if (value) BASE_FLAGS else BASE_FLAGS or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        runCatching { windowManager.updateViewLayout(frame, p) }
    }

    /** Indietro / tocco fuori: chiude e ferma Vega se stava ancora parlando o ascoltando. */
    fun dismiss() {
        if (app.assistant.isBusy) app.assistant.interrupt()
        hide()
    }

    fun hide() {
        hideJob?.cancel()
        root?.let { runCatching { windowManager.removeView(it) } }
        owner?.stop()
        root = null
        params = null
        owner = null
    }

    @SuppressLint("InternalInsetResource", "DiscouragedApi")
    private fun navigationBarHeight(): Int {
        val id = app.resources.getIdentifier("navigation_bar_height", "dimen", "android")
        return if (id > 0) app.resources.getDimensionPixelSize(id) else 0
    }

    /** Contenitore che intercetta il tasto indietro (anche il gesto di indietro). */
    private class BackAwareFrame(context: Context, private val onBack: () -> Unit) : FrameLayout(context) {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) onBack()
                return true
            }
            return super.dispatchKeyEvent(event)
        }
    }

    /** Ciclo di vita minimo per far funzionare Compose fuori da un'Activity. */
    private class OverlayOwner : SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val controller = SavedStateRegistryController.create(this)

        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = controller.savedStateRegistry

        fun start() {
            controller.performRestore(null)
            registry.currentState = Lifecycle.State.RESUMED
        }

        fun stop() {
            registry.currentState = Lifecycle.State.DESTROYED
        }
    }

    private companion object {
        const val BASE_FLAGS = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
    }
}
