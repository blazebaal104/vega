package com.blazebaal.vega.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blazebaal.vega.VegaApp
import com.blazebaal.vega.assistant.Conversation
import com.blazebaal.vega.assistant.Phase
import com.blazebaal.vega.ui.theme.VegaColors
import com.blazebaal.vega.ui.theme.VegaType
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun HistoryScreen(app: VegaApp, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val all by app.conversations.all.collectAsState()
    val conversations = all.filter { it.turns.isNotEmpty() }
    var confirmClear by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        AuroraBackground(Phase.IDLE, Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            TopBar("Cronologia", onBack) {
                if (conversations.isNotEmpty()) {
                    IconButton(onClick = { confirmClear = true }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Cancella tutto", tint = VegaColors.TextDim)
                    }
                }
            }
            if (conversations.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "Qui troverai le tue conversazioni con Vega.",
                        style = VegaType.BodyDim.copy(fontSize = 15.sp),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(32.dp),
                    )
                }
            } else {
                val grouped = conversations.groupBy { dayLabel(it.updated) }
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    grouped.forEach { (day, list) ->
                        item(key = "h-$day") { SectionHeader(day) }
                        items(list, key = { it.id }) { c -> ConversationRow(c) { onOpen(c.id) } }
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Cancellare tutta la cronologia?") },
            text = { Text("Le conversazioni verranno eliminate da questo telefono.") },
            confirmButton = {
                TextButton(onClick = {
                    app.conversations.clear()
                    app.assistant.newConversation()
                    confirmClear = false
                }) { Text("Cancella", color = VegaColors.Danger) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Annulla") } },
            containerColor = VegaColors.SurfaceHigh,
        )
    }
}

@Composable
private fun ConversationRow(c: Conversation, onClick: () -> Unit) {
    GlassCard(padding = PaddingValues(horizontal = 18.dp, vertical = 14.dp), onClick = onClick) {
        Text(c.title, style = VegaType.Body.copy(fontWeight = FontWeight.Medium), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(6.dp))
        val lastAnswer = c.turns.lastOrNull { !it.fromUser }?.text
        if (lastAnswer != null) {
            Text(lastAnswer, style = VegaType.BodyDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
        }
        Text(
            "${time(c.updated)} · ${c.turns.size} messaggi",
            style = VegaType.BodyDim.copy(color = VegaColors.Muted, fontSize = 12.sp),
        )
    }
}

@Composable
fun ConversationScreen(app: VegaApp, id: String, onBack: () -> Unit, onResume: () -> Unit) {
    val all by app.conversations.all.collectAsState()
    val conversation = all.firstOrNull { it.id == id }
    Box(Modifier.fillMaxSize()) {
        AuroraBackground(Phase.IDLE, Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            TopBar(conversation?.let { dayLabel(it.started) + ", " + time(it.started) } ?: "Conversazione", onBack) {
                if (conversation != null) {
                    IconButton(onClick = {
                        app.conversations.delete(id)
                        onBack()
                    }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Elimina", tint = VegaColors.TextDim)
                    }
                }
            }
            if (conversation == null) return@Column
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(conversation.turns) { t ->
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (t.fromUser) Alignment.End else Alignment.Start) {
                        Text(
                            if (t.fromUser) "TU" else "VEGA",
                            style = VegaType.Label.copy(color = if (t.fromUser) VegaColors.Cyan else VegaColors.Violet),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            t.text,
                            style = if (t.fromUser) VegaType.Body else VegaType.Answer.copy(fontSize = VegaType.Body.fontSize, lineHeight = VegaType.Body.lineHeight),
                            textAlign = if (t.fromUser) TextAlign.End else TextAlign.Start,
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.Center) {
                PrimaryButton("Riprendi questa conversazione", Modifier.fillMaxWidth()) {
                    app.assistant.resume(id)
                    onResume()
                }
            }
            Spacer(Modifier.width(0.dp))
        }
    }
}

private val zone: ZoneId = ZoneId.systemDefault()

private fun dayLabel(millis: Long): String {
    val day = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
    val today = LocalDate.now(zone)
    return when (day) {
        today -> "Oggi"
        today.minusDays(1) -> "Ieri"
        else -> DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ITALIAN).format(day).replaceFirstChar { it.uppercase() }
    }
}

private fun time(millis: Long): String =
    DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(millis).atZone(zone))

