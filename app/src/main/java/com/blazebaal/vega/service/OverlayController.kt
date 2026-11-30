package com.blazebaal.vega.service

import android.graphics.PixelFormat
import android.view.Gravity
import android.view.WindowManager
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
import com.blazebaal.vega.ui.OverlayCard
import com.blazebaal.vega.ui.theme.VegaTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Quando dici "Ehi Vega" con l'app chiusa, mostra l'orb in sovrimpressione in basso sullo schermo,
 * sopra qualsiasi app, con quello che stai dicendo e la risposta.
 */
class OverlayController(private val app: VegaApp) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val windowManager = app.getSystemService(WindowManager::class.java)
    private var view: ComposeView? = null
    private var owner: OverlayOwner? = null
    private var hideJob: Job? = null

    fun start() {
        scope.launch {
            app.assistant.phase.collect { phase ->
                if (phase != Phase.IDLE) {
                    hideJob?.cancel()
                    if (shouldShow()) show()
                } else if (view != null) {
                    hideJob?.cancel()
                    hideJob = scope.launch {
                        delay(3_500)
                        hide()
                    }
                }
            }
        }
    }

    private fun shouldShow(): Boolean = app.prefs.overlay.value && !app.isInForeground && Access.overlay(app)

    private fun show() {
        if (view != null) return
        val newOwner = OverlayOwner().also { it.start() }
        val compose = ComposeView(app).apply {
            setViewTreeLifecycleOwner(newOwner)
            setViewTreeSavedStateRegistryOwner(newOwner)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                VegaTheme {
                    OverlayCard(app = app, onClose = { hide(); app.assistant.interrupt() })
                }
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM
            windowAnimations = android.R.style.Animation_InputMethod
        }
        runCatching {
            windowManager.addView(compose, params)
            view = compose
            owner = newOwner
        }.onFailure { newOwner.stop() }
    }

    fun hide() {
        hideJob?.cancel()
        view?.let { runCatching { windowManager.removeView(it) } }
        owner?.stop()
        view = null
        owner = null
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
}
