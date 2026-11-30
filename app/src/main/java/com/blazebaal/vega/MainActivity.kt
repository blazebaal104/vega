package com.blazebaal.vega

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.blazebaal.vega.service.VegaService
import com.blazebaal.vega.ui.ConversationScreen
import com.blazebaal.vega.ui.HistoryScreen
import com.blazebaal.vega.ui.HomeScreen
import com.blazebaal.vega.ui.SettingsScreen
import com.blazebaal.vega.ui.theme.VegaTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val app = application as VegaApp
            if (result[Manifest.permission.RECORD_AUDIO] == true && app.prefs.wakeWord.value) VegaService.start(this)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as VegaApp

        setContent {
            VegaTheme {
                // Navigazione semplice: home → cronologia → conversazione, home → impostazioni.
                var screen by rememberSaveable { mutableStateOf("home") }
                var openConversation by rememberSaveable { mutableStateOf<String?>(null) }

                BackHandler(enabled = screen != "home") {
                    screen = if (screen == "conversation") "history" else "home"
                }

                AnimatedContent(
                    targetState = screen,
                    transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(180)) },
                    label = "screen",
                ) { current ->
                    when (current) {
                        "history" -> HistoryScreen(
                            app,
                            onBack = { screen = "home" },
                            onOpen = {
                                openConversation = it
                                screen = "conversation"
                            },
                        )
                        "conversation" -> ConversationScreen(
                            app,
                            id = openConversation.orEmpty(),
                            onBack = { screen = "history" },
                            onResume = { screen = "home" },
                        )
                        "settings" -> SettingsScreen(app, onBack = { screen = "home" })
                        else -> HomeScreen(
                            app,
                            onOpenHistory = { screen = "history" },
                            onOpenSettings = { screen = "settings" },
                        )
                    }
                }
            }
        }

        askRuntimePermissions()
        if (app.prefs.wakeWord.value) VegaService.start(this)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        val app = application as VegaApp
        app.overlay.hide()
        if (app.prefs.autoUpdate.value) lifecycleScope.launch { app.updater.check() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_ASSIST || action == Intent.ACTION_VOICE_COMMAND) {
            (application as VegaApp).assistant.startVoiceSession()
        }
    }

    private fun askRuntimePermissions() {
        val wanted = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.READ_CALENDAR)
            add(Manifest.permission.WRITE_CALENDAR)
            add(Manifest.permission.READ_CONTACTS)
            add(Manifest.permission.CALL_PHONE)
            add(Manifest.permission.SEND_SMS)
            add(if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { !Access.granted(this, it) }
        if (wanted.isNotEmpty()) permissionLauncher.launch(wanted.toTypedArray())
    }
}
