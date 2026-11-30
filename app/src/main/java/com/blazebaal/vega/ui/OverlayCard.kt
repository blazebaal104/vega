package com.blazebaal.vega.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blazebaal.vega.VegaApp
import com.blazebaal.vega.assistant.Phase
import com.blazebaal.vega.ui.theme.VegaColors
import com.blazebaal.vega.ui.theme.VegaType

/** La scheda che compare in basso sopra le altre app quando dici "Ehi Vega". */
@Composable
fun OverlayCard(app: VegaApp, onClose: () -> Unit) {
    val phase by app.assistant.phase.collectAsState()
    val caption by app.voice.caption.collectAsState()
    val micLevel by app.voice.level.collectAsState()
    val voiceLevel by app.speaker.level.collectAsState()
    val conversation by app.assistant.currentConversation.collectAsState()
    val error by app.assistant.error.collectAsState()
    val lastAnswer = conversation?.turns?.lastOrNull { !it.fromUser }?.text
    val lastQuestion = conversation?.turns?.lastOrNull { it.fromUser }?.text

    val (label, color) = when (phase) {
        Phase.IDLE -> "VEGA" to VegaColors.TextDim
        Phase.LISTENING -> "TI ASCOLTO" to VegaColors.Cyan
        Phase.TRANSCRIBING -> "CAPISCO" to VegaColors.Magenta
        Phase.THINKING -> "PENSO" to VegaColors.Magenta
        Phase.SPEAKING -> "VEGA" to VegaColors.Amber
    }
    val text = when (phase) {
        Phase.LISTENING -> caption.ifBlank { "Dimmi pure…" }
        Phase.TRANSCRIBING -> caption.ifBlank { "…" }
        Phase.THINKING -> lastQuestion ?: "…"
        Phase.SPEAKING, Phase.IDLE -> error?.message ?: lastAnswer ?: ""
    }

    val shape = RoundedCornerShape(30.dp)
    Box(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 28.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(Brush.verticalGradient(listOf(Color(0xF2101322), Color(0xF5070810))))
                .border(1.dp, Brush.linearGradient(listOf(VegaColors.Cyan.copy(alpha = 0.45f), VegaColors.Violet.copy(alpha = 0.35f))), shape)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    if (phase == Phase.IDLE) app.assistant.startVoiceSession() else app.assistant.interrupt()
                }
                .padding(start = 6.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Orb(
                phase = phase,
                level = if (phase == Phase.SPEAKING) voiceLevel else micLevel,
                modifier = Modifier.size(88.dp),
                compact = true,
            )
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                Text(label, style = VegaType.Label.copy(color = color, fontSize = 10.sp))
                Spacer(Modifier.height(4.dp))
                AnimatedContent(
                    targetState = text,
                    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(180)) },
                    label = "overlayText",
                ) { t ->
                    Text(
                        t,
                        style = VegaType.Body.copy(fontSize = 16.sp, lineHeight = 22.sp),
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.Close, contentDescription = "Chiudi", tint = VegaColors.Muted)
            }
        }
    }
}
