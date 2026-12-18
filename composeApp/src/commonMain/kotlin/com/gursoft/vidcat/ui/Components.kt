package com.gursoft.vidcat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.offset

@Composable
fun ToolButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
    tint: Color = Palette.TextHi,
    /** A Pro feature: free users get the paywall instead, and a crown marks it. */
    pro: Boolean = false,
) {
    val locked = pro && !com.gursoft.vidcat.Pro.isPro
    Column(
        modifier
            .widthIn(min = 62.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) Palette.Raised else Color.Transparent)
            .clickable(enabled = enabled, role = Role.Button, onClick = { if (locked) com.gursoft.vidcat.Pro.openPaywall() else onClick() })
            .alpha(if (enabled) 1f else 0.35f)
            .padding(horizontal = 6.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        androidx.compose.foundation.layout.Box {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
            if (locked) ProBadge(Modifier.align(Alignment.TopEnd).offset(x = 9.dp, y = (-6).dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) Palette.TextHi else if (tint == Palette.TextHi) Palette.TextLo else tint,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Small crown that marks a Pro feature for free users. */
@Composable
fun ProBadge(modifier: Modifier = Modifier) {
    Text("👑", fontSize = 11.sp, modifier = modifier)
}

@Composable
fun ChoicePill(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, locked: Boolean = false) {
    Text(
        if (locked) "$text 👑" else text,
        style = MaterialTheme.typography.labelLarge,
        color = if (selected) Palette.Slate else Palette.TextHi,
        textAlign = TextAlign.Center,
        maxLines = 1,
        modifier = modifier
            .clip(CircleShape)
            .background(if (selected) Palette.TextHi else Palette.Raised)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

@Composable
fun <T> ChoiceRow(
    options: List<T>,
    selected: T?,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    /** Options only Pro members may pick; free users get the paywall. */
    pro: (T) -> Boolean = { false },
) {
    val member = com.gursoft.vidcat.Pro.isPro
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            val locked = !member && pro(option)
            ChoicePill(label(option), option == selected, onClick = { if (locked) com.gursoft.vidcat.Pro.openPaywall() else onSelect(option) }, locked = locked)
        }
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = Palette.TextHi, modifier = modifier.padding(top = 10.dp, bottom = 6.dp))
}

/**
 * Slider with a value readout. [onStart] fires once per drag so the whole drag is one undo step.
 */
@Composable
fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    format: (Float) -> String,
    onStart: () -> Unit,
    onChange: (Float) -> Unit,
    color: Color = Palette.VideoLane,
) {
    var dragging by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Palette.TextLo, modifier = Modifier.width(88.dp), maxLines = 1)
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = {
                if (!dragging) { onStart(); dragging = true }
                onChange(it)
            },
            onValueChangeFinished = { dragging = false },
            valueRange = range,
            colors = SliderDefaults.colors(thumbColor = Palette.TextHi, activeTrackColor = color, inactiveTrackColor = Palette.Raised),
            modifier = Modifier.weight(1f),
        )
        Text(
            format(value),
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = TabularNums),
            color = Palette.TextHi,
            textAlign = TextAlign.End,
            modifier = Modifier.width(52.dp),
        )
    }
}

@Composable
fun ColorDots(colors: List<Long>, selected: Long?, onSelect: (Long) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        colors.forEach { c ->
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(Color(c))
                    .border(if (c == selected) 3.dp else 1.dp, if (c == selected) Palette.TextHi else Palette.Rule, CircleShape)
                    .clickable(role = Role.RadioButton) { onSelect(c) }
            )
        }
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = Palette.TextHi, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Palette.Safelight, checkedThumbColor = Color.White),
        )
    }
}

@Composable
fun SmallAction(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(CircleShape)
            .background(Palette.Raised)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, tint = Palette.TextHi, modifier = Modifier.size(18.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = Palette.TextHi)
    }
}
