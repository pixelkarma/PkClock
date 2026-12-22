package com.pixelkarma.pkclock

import android.content.Intent
import android.media.AudioManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlin.math.roundToInt

@Composable
internal fun HighlightFrame(
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val color = MaterialTheme.colorScheme.primary
    val shape = MaterialTheme.shapes.large
    val frame =
        Modifier.fillMaxWidth()
            .clip(shape)
            .background(color.copy(.08f))
            .border(1.dp, color.copy(.28f), shape)
    Column(
        (if (onClick == null) frame else frame.clickable(role = Role.Button, onClick = onClick))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
internal fun PhoneVolume() {
    val ctx = LocalContext.current
    val audio = ctx.getSystemService(AudioManager::class.java)
    fun level() = audio.getStreamVolume(AudioManager.STREAM_ALARM)
    val maximum = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM).coerceAtLeast(1)
    var volume by remember { mutableIntStateOf(level()) }
    LifecycleResumeEffect(audio) {
        volume = level()
        onPauseOrDispose {}
    }
    HighlightFrame(
        onClick = {
            runCatching { ctx.startActivity(Intent(Settings.Panel.ACTION_VOLUME)) }
                .recoverCatching { ctx.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS)) }
                .onFailure {
                    Toast.makeText(
                            ctx,
                            "Open Sound in Android settings to change alarm volume.",
                            Toast.LENGTH_LONG,
                        )
                        .show()
                }
        }
    ) {
        val tint =
            if (volume == 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Phone alarm volume",
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                if (volume == 0) "Muted" else "$volume / $maximum",
                color = tint,
                style = MaterialTheme.typography.labelLarge,
            )
            Spacer(Modifier.width(8.dp))
            Icon(
                Icons.Default.Settings,
                "Android volume settings",
                Modifier.size(20.dp),
                tint = tint,
            )
        }
        LinearProgressIndicator(
            progress = { volume.toFloat() / maximum },
            modifier = Modifier.fillMaxWidth().height(6.dp),
            color = tint,
            trackColor = tint.copy(.14f),
        )
    }
}

@Composable
internal fun DetailGroup(
    title: String,
    summary: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(.55f))
    Row(
        Modifier.fillMaxWidth()
            .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
            .clickable(role = Role.Button) { expanded = !expanded }
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (!expanded)
                Text(
                    summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
        }
        Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null)
    }
    AnimatedVisibility(expanded) {
        Column(Modifier.fillMaxWidth().padding(bottom = 14.dp), content = content)
    }
}

@Composable
internal fun Toggle(text: String, on: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .toggleable(on, role = Role.Switch, onValueChange = change)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f))
        Switch(on, null)
    }
}

@Composable
internal fun Range(
    label: String,
    value: Int,
    range: IntRange,
    unit: String,
    zeroLabel: String = "Off",
    change: (Int) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Text(
            if (value == 0 && range.first == 0) zeroLabel else "$value$unit",
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
        )
    }
    Slider(
        value.toFloat(),
        { change(it.roundToInt()) },
        modifier = Modifier.semantics { contentDescription = label },
        valueRange = range.first.toFloat()..range.last.toFloat(),
        steps = if (range.last - range.first < 30) range.last - range.first - 1 else 0,
    )
}

@Composable
internal fun SnoozeOptions(a: Alert, set: (Alert) -> Unit) {
    val summary =
        if (a.snooze == 0) "Never"
        else "${a.snooze} min · Up to ${a.limit} " + if (a.limit == 1) "snooze" else "snoozes"
    DetailGroup("Snooze", summary) {
        Range("Snooze for", a.snooze, 0..30, " min", "Never") { set(a.copy(snooze = it)) }
        if (a.snooze > 0) {
            Range("Maximum snoozes", a.limit, 1..MAX_SNOOZES, "") { set(a.copy(limit = it)) }
            Toggle("Snoozes get shorter", a.shorter) { set(a.copy(shorter = it)) }
        }
    }
}

@Composable
internal fun RingOptions(a: Alert, set: (Alert) -> Unit) {
    DetailGroup("Until dismissed", a.ringSummary()) {
        Range("Ring for", a.ring, 1..30, " min") { set(a.copy(ring = it)) }
        Range("Try again", a.retries, 1..10, if (a.retries == 1) " time" else " times") {
            set(a.copy(retries = it))
        }
        Text(
            "After the last ring, you’ll get a missed alarm notification.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
internal fun SelectorPair(first: @Composable () -> Unit, second: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 312.dp * LocalDensity.current.fontScale) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) { first() }
                Column(Modifier.weight(1f)) { second() }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                first()
                second()
            }
        }
    }
}

@Composable
internal fun Pills(
    label: String,
    value: Int,
    values: List<Int>,
    labels: List<String> = listOf("Low", "Medium", "High"),
    choose: (Int) -> Unit,
) {
    val selected = values.minBy { kotlin.math.abs(value - it) }
    val colors = MaterialTheme.colorScheme
    Text(label, style = MaterialTheme.typography.labelLarge)
    Row(
        Modifier.fillMaxWidth().selectableGroup().clip(CircleShape)
            .background(colors.surfaceContainerHigh).padding(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        labels.forEachIndexed { index, name ->
            val active = selected == values[index]
            Box(
                Modifier.weight(name.length + 3f).heightIn(min = 48.dp).clip(CircleShape)
                    .background(if (active) colors.primary else colors.surfaceContainerHigh)
                    .selectable(active, role = Role.RadioButton) { choose(values[index]) },
                contentAlignment = Alignment.Center,
            ) {
                Text(name, style = MaterialTheme.typography.labelSmall,
                    color = if (active) colors.onPrimary else colors.onSurface)
            }
        }
    }
}
