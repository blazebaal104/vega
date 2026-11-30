package com.blazebaal.vega.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blazebaal.vega.ui.theme.VegaColors
import com.blazebaal.vega.ui.theme.VegaType

val CardShape = RoundedCornerShape(22.dp)

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(0.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(VegaColors.Glass)
            .border(1.dp, VegaColors.Line, CardShape)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(padding),
        content = content,
    )
}

@Composable
fun SectionHeader(text: String) {
    Text(
        text.uppercase(),
        style = VegaType.Section,
        modifier = Modifier.padding(start = 6.dp, top = 22.dp, bottom = 10.dp),
    )
}

@Composable
fun TopBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Indietro", tint = VegaColors.Text)
        }
        Text(title, style = VegaType.Title, modifier = Modifier.weight(1f).padding(start = 4.dp))
        actions()
    }
}

/** Riga impostazione: titolo, sottotitolo e un controllo a destra. */
@Composable
fun SettingRow(
    title: String,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = VegaType.Body.copy(fontWeight = FontWeight.Medium))
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, style = VegaType.BodyDim)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

@Composable
fun ToggleRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    SettingRow(title = title, subtitle = subtitle, onClick = { onChange(!checked) }) {
        VegaSwitch(checked, onChange)
    }
}

@Composable
fun VegaSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    Switch(
        checked = checked,
        onCheckedChange = onChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color.Black,
            checkedTrackColor = VegaColors.Cyan,
            checkedBorderColor = Color.Transparent,
            uncheckedThumbColor = VegaColors.TextDim,
            uncheckedTrackColor = Color.Transparent,
            uncheckedBorderColor = VegaColors.Muted,
        ),
    )
}

@Composable
fun RowDivider() {
    HorizontalDivider(Modifier.padding(start = 18.dp), thickness = 1.dp, color = VegaColors.Line)
}

@Composable
fun StatusDot(color: Color, size: Dp = 8.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(color))
}

/** Pillola con bordo luminoso: pulsanti secondari e chip. */
@Composable
fun Pill(
    text: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    Row(
        modifier
            .clip(shape)
            .background(if (selected) VegaColors.Cyan.copy(alpha = 0.14f) else VegaColors.Glass)
            .border(1.dp, if (selected) VegaColors.Cyan.copy(alpha = 0.6f) else VegaColors.Line, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = if (selected) VegaColors.Cyan else VegaColors.TextDim, modifier = Modifier.size(16.dp))
        Text(text, style = VegaType.Body.copy(fontSize = 14.sp, color = if (selected) VegaColors.Text else VegaColors.TextDim))
    }
}

/** Pulsante principale con gradiente. */
@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier
            .clip(shape)
            .background(
                if (enabled) Brush.horizontalGradient(listOf(VegaColors.Cyan, VegaColors.Violet))
                else Brush.horizontalGradient(listOf(VegaColors.GlassStrong, VegaColors.GlassStrong)),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = VegaType.Body.copy(fontWeight = FontWeight.SemiBold, color = if (enabled) Color.Black else VegaColors.Muted))
    }
}

/** Banner informativo (aggiornamento, chiave mancante, errori). */
@Composable
fun Banner(text: String, accent: Color, action: String? = null, detail: String? = null, onAction: (() -> Unit)? = null) {
    GlassCard(padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp), onClick = onAction) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(accent)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(text, style = VegaType.BodyDim.copy(color = VegaColors.Text))
                if (!detail.isNullOrBlank()) {
                    Text(detail, style = VegaType.BodyDim.copy(fontSize = 11.sp, color = VegaColors.Muted), maxLines = 3)
                }
            }
            if (action != null) {
                Spacer(Modifier.width(10.dp))
                Text(action.uppercase(), style = VegaType.Label.copy(color = accent))
            }
        }
    }
}
