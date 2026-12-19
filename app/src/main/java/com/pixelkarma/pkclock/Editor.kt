package com.pixelkarma.pkclock

import android.app.Activity
import android.app.DatePickerDialog
import android.content.Intent
import android.media.*
import android.net.Uri
import android.text.format.DateFormat
import android.view.HapticFeedbackConstants
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleStartEffect
import java.time.*
import java.time.format.DateTimeFormatter
import kotlin.math.*
import kotlinx.coroutines.launch
import org.json.JSONObject

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Choices(names: List<String>, selected: Int, choose: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        names.forEachIndexed { i, name -> FilterChip(i == selected, { choose(i) }, { Text(name) }) }
    }
}

@Composable
fun Wheel(labels: List<String>, initial: Int, modifier: Modifier, select: (Int) -> Unit) {
    val view = LocalView.current
    val loop = labels.size > 2
    val state = rememberLazyListState(if (loop) labels.size * 500 + initial else initial)
    val scope = rememberCoroutineScope()
    val middle by remember {
        derivedStateOf {
            state.firstVisibleItemIndex +
                if (
                    state.firstVisibleItemScrollOffset >
                        with(view.resources.displayMetrics) { 24 * density }
                )
                    1
                else 0
        }
    }
    val callback by rememberUpdatedState(select)
    LaunchedEffect(middle) {
        if (state.isScrollInProgress) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        callback(middle % labels.size)
    }
    LazyColumn(
        modifier.height(144.dp),
        state = state,
        contentPadding = PaddingValues(vertical = 48.dp),
        flingBehavior = rememberSnapFlingBehavior(state),
    ) {
        items(if (loop) labels.size * 1000 else labels.size) { i ->
            Box(
                Modifier.fillMaxWidth().height(48.dp).clickable {
                    scope.launch { state.animateScrollToItem(i) }
                },
                Alignment.Center,
            ) {
                Text(
                    labels[i % labels.size],
                    fontSize = if (labels.size == 2) 20.sp else 32.sp,
                    color =
                        if (i == middle) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface.copy(.36f),
                )
            }
        }
    }
}

@Composable
fun TimeWheels(time: LocalTime, set: (LocalTime) -> Unit) {
    val full = DateFormat.is24HourFormat(LocalContext.current)
    val latest by rememberUpdatedState(time)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxWidth()
                .height(48.dp)
                .background(MaterialTheme.colorScheme.primary.copy(.09f), RoundedCornerShape(14.dp))
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Wheel(
                List(if (full) 24 else 12) {
                    if (full) "%02d".format(it) else (if (it == 0) 12 else it).toString()
                },
                if (full) time.hour else time.hour % 12,
                Modifier.weight(1f),
            ) {
                set(latest.withHour(if (full) it else latest.hour / 12 * 12 + it))
            }
            Text(":", fontSize = 26.sp)
            Wheel(List(60) { "%02d".format(it) }, time.minute, Modifier.weight(1f)) {
                set(latest.withMinute(it))
            }
            if (!full)
                Wheel(listOf("AM", "PM"), time.hour / 12, Modifier.weight(.8f)) {
                    set(latest.withHour(latest.hour % 12 + it * 12))
                }
        }
    }
}

@Composable
fun Section(text: String) {
    Text(
        text,
        Modifier.padding(top = 20.dp, bottom = 6.dp),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
    )
}

@Composable
private fun AlarmPreview(store: Store, alarm: Alarm, close: () -> Unit) {
    val ctx = LocalContext.current
    var playing by rememberSaveable { mutableStateOf(true) }
    val playback = remember { Playback(ctx) }
    Dialog(
        onDismissRequest = {},
        properties =
            DialogProperties(
                usePlatformDefaultWidth = false,
                dismissOnClickOutside = false,
                dismissOnBackPress = false,
                decorFitsSystemWindows = false,
            ),
    ) {
        LifecycleStartEffect(playing) {
            if (playing && store.ringing == null) playback.play(alarm.alert)
            onStopOrDispose { playback.stop(cancelVibration = store.ringing == null) }
        }
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Alarm preview",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    OutlinedButton({ playing = !playing }) {
                        Text(if (playing) "Stop" else "Preview")
                    }
                }
                RingScreen(alarm, onDismiss = close, onSnooze = close)
            }
        }
    }
}

@Composable
private fun Options(
    store: Store,
    title: String,
    a: Alert,
    nap: Boolean = false,
    set: (Alert) -> Unit,
) {
    val ctx = LocalContext.current
    var preview by rememberSaveable { mutableStateOf(false) }
    if (preview && store.ringing == null) {
        val sample = remember { Alarm(title = title, alert = a) }
        AlarmPreview(store, sample) { preview = false }
    }
    val document =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null)
                runCatching {
                        ctx.contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION,
                        )
                        set(a.copy(sound = uri.toString()))
                    }
                    .onFailure {
                        android.widget.Toast.makeText(
                                ctx,
                                "Choose a local audio file with lasting access",
                                android.widget.Toast.LENGTH_LONG,
                            )
                            .show()
                    }
        }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (it.resultCode == Activity.RESULT_OK) {
                val uri =
                    it.data?.let { data ->
                        androidx.core.content.IntentCompat.getParcelableExtra(
                            data,
                            RingtoneManager.EXTRA_RINGTONE_PICKED_URI,
                            Uri::class.java,
                        )
                    }
                if (uri != null) set(a.copy(sound = uri.toString()))
            }
        }
    val selected = presets.values.indexOf(a)
    Spacer(Modifier.height(18.dp))
    HighlightFrame {
        Text(
            "Alarm preset",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Choices(presets.keys.toList(), selected) { set(presets.values.elementAt(it)) }
    }
    Spacer(Modifier.height(12.dp))
    PhoneVolume()
    Spacer(Modifier.height(16.dp))
    val sounds = listOf("", "bloom", "pulse", "silent")
    val soundLabel =
        when (a.sound) {
            "" -> "Default"
            "bloom" -> "Bloom"
            "pulse" -> "Pulse"
            "silent" -> "Silent"
            else ->
                remember(a.sound) {
                    runCatching {
                            RingtoneManager.getRingtone(ctx, Uri.parse(a.sound))?.getTitle(ctx)
                        }
                        .getOrNull() ?: "Custom sound"
                }
        }
    DetailGroup(
        "Sound",
        if (a.sound == "silent") soundLabel
        else "$soundLabel · ${a.volume}%" + if (a.fade > 0) " · ${a.fade} sec fade-in" else "",
    ) {
        Choices(listOf("Default", "Bloom", "Pulse", "Silent"), sounds.indexOf(a.sound)) {
            set(a.copy(sound = sounds[it]))
        }
        Row {
            TextButton({
                runCatching {
                        picker.launch(
                            Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                                .putExtra(
                                    RingtoneManager.EXTRA_RINGTONE_TYPE,
                                    RingtoneManager.TYPE_ALARM,
                                )
                                .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                        )
                    }
                    .onFailure { document.launch(arrayOf("audio/*")) }
            }) {
                Text("System tones")
            }
            TextButton({ document.launch(arrayOf("audio/*")) }) { Text("Audio file") }
        }
        if (a.sound !in sounds) Text(soundLabel, style = MaterialTheme.typography.labelLarge)
        if (a.sound != "silent") {
            Range(if (nap) "Nap volume" else "This alarm’s volume", a.volume, 1..100, "%") {
                set(a.copy(volume = it))
            }
            Range("Fade in", a.fade, 0..60, " sec") { set(a.copy(fade = it)) }
        }
    }
    val patterns = listOf("Off", "Steady", "Bursts")
    val strength = ctx.getSystemService(android.os.Vibrator::class.java).hasAmplitudeControl()
    DetailGroup("Vibration", patterns[a.pattern]) {
        Choices(patterns, a.pattern) { set(a.copy(pattern = it)) }
        if (a.pattern != 0 && strength)
            Range("Strength", a.strength, 1..255, "") { set(a.copy(strength = it)) }
    }
    SnoozeOptions(a, set)
    RingOptions(a, set)
    if (a.snooze > 0 || a.retries != 0) {
        HorizontalDivider()
        Toggle("Intensify after snoozes or retries", a.escalate) { set(a.copy(escalate = it)) }
        if (a.escalate)
            Text(
                when {
                    a.sound == "silent" -> "Vibration gets stronger. Sound stays off."
                    a.pattern == 0 -> "Volume increases. Pulse plays from the fourth ring."
                    else -> "Sound and vibration get stronger. Pulse plays from the fourth ring."
                },
                style = MaterialTheme.typography.bodySmall,
            )
    }
    if (a.sound == "silent" && a.pattern == 0)
        Text("Choose a sound or turn on vibration.", color = MaterialTheme.colorScheme.error)
    OutlinedButton({ preview = true }, Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Text("Preview")
    }
    Spacer(Modifier.height(18.dp))
}

@Composable
private fun AlarmDate(a: Alarm, change: (LocalDate?) -> Unit) {
    val context = LocalContext.current
    val current = now()
    val next = a.schedule(current)?.let { local(it.due) }
    val today = current.toLocalDate()
    val format = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy")
    var picking by rememberSaveable { mutableStateOf(false) }
    if (picking) {
        DisposableEffect(context) {
            val date = a.start?.takeUnless { it.isBefore(today) } ?: next?.toLocalDate() ?: today
            val dialog =
                DatePickerDialog(
                    context,
                    { _, y, m, d -> change(LocalDate.of(y, m + 1, d)) },
                    date.year,
                    date.monthValue - 1,
                    date.dayOfMonth,
                )
            dialog.datePicker.minDate = today.atStartOfDay(current.zone).toInstant().toEpochMilli()
            dialog.setOnDismissListener { picking = false }
            dialog.show()
            onDispose {
                dialog.setOnDismissListener(null)
                dialog.dismiss()
            }
        }
    }
    val date =
        a.start?.takeUnless { a.repeating && it.isBefore(today) } ?: next?.toLocalDate() ?: today
    val dateTitle =
        when (date) {
            today -> "Today"
            today.plusDays(1) -> "Tomorrow"
            else -> date.format(DateTimeFormatter.ofPattern("EEEE"))
        }
    Surface(
        onClick = { picking = true },
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.large,
    ) {
        Row(
            Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(
                Icons.Default.DateRange,
                null,
                Modifier.size(30.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Column(Modifier.weight(1f)) {
                Text(
                    if (a.repeating) "Start date" else "Alarm date",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "$dateTitle, ${date.format(DateTimeFormatter.ofPattern("MMM d, yyyy"))}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                "Change",
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val day =
            when (next?.toLocalDate()) {
                today -> "today"
                today.plusDays(1) -> "tomorrow"
                else -> next?.format(format)
            }
        Text(
            if (next == null) "Choose a future date or time"
            else "Rings $day at ${context.format(next.toLocalTime())}",
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color =
                if (next == null) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.primary,
        )
        if (a.start != null) TextButton({ change(null) }) { Text("Reset date") }
    }
}

@Composable
private fun Schedule(a: Alarm, change: (Alarm) -> Unit) {
    var rememberedDays by rememberSaveable { mutableStateOf(a.days.toIntArray()) }
    Section("Schedule")
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        listOf("Once", "Weekly").forEachIndexed { index, label ->
            SegmentedButton(
                selected = a.repeating == (index == 1),
                shape = SegmentedButtonDefaults.itemShape(index, 2),
                onClick = {
                    if (index == 0 && a.repeating) {
                        rememberedDays = a.days.toIntArray()
                        change(a.once(ZonedDateTime.now()))
                    } else if (index == 1 && !a.repeating) {
                        val day =
                            a.schedule(ZonedDateTime.now())?.let { local(it.due).dayOfWeek.value }
                                ?: LocalDate.now().dayOfWeek.value
                        change(
                            a.copy(
                                days = rememberedDays.toSet().ifEmpty { setOf(day) },
                                skip = null,
                            )
                        )
                    }
                },
            ) {
                Text(label)
            }
        }
    }
    if (a.repeating) {
        Row(Modifier.fillMaxWidth().padding(top = 10.dp)) {
            (1..7).forEach { day ->
                val selected = day in a.days
                Box(
                    Modifier.weight(1f)
                        .heightIn(min = 48.dp)
                        .semantics { contentDescription = DayOfWeek.of(day).name.lowercase() }
                        .toggleable(selected, role = Role.Checkbox) { enabled ->
                            val days = if (enabled) a.days + day else a.days - day
                            if (days.isEmpty()) {
                                rememberedDays = a.days.toIntArray()
                                change(a.once(ZonedDateTime.now()))
                            } else change(a.copy(days = days, skip = null))
                        },
                    Alignment.Center,
                ) {
                    Box(
                        Modifier.padding(horizontal = 2.dp)
                            .sizeIn(maxWidth = 44.dp, maxHeight = 44.dp)
                            .aspectRatio(1f)
                            .clip(CircleShape)
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surfaceContainerLow
                            ),
                        Alignment.Center,
                    ) {
                        Text(
                            DayOfWeek.of(day).name.take(2).lowercase().replaceFirstChar {
                                it.uppercase()
                            },
                            color =
                                if (selected) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
    AlarmDate(a) { change(a.copy(start = it, skip = null)) }
}

@Composable
fun Editor(store: Store, initial: Alarm, refresh: Int, close: () -> Unit) {
    val old = remember { store.alarms.find { it.id == initial.id } }
    var a by
        rememberSaveable(stateSaver = alarmSaver) {
            mutableStateOf(
                if (initial.phase != Phase.READY || initial.nap)
                    initial.copy(
                        time = local(initial.due).toLocalTime().withSecond(0).withNano(0),
                        start = local(initial.due).toLocalDate(),
                        nap = false,
                    )
                else initial
            )
        }
    var error by rememberSaveable { mutableStateOf("") }
    BackHandler { close() }
    Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 18.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(close) { Text("Cancel") }
            Text(
                if (old == null) "New alarm" else "Edit alarm",
                style = MaterialTheme.typography.titleMedium,
            )
            Button({
                val result = a.copy(title = a.title.trim()).schedule(ZonedDateTime.now())
                when {
                    !store.exact -> error = "Allow exact alarms first"
                    result == null -> error = "Choose a future date and time"
                    a.alert.sound == "silent" && a.alert.pattern == 0 ->
                        error = "Select sound or vibration"
                    else -> {
                        store.change(old, result)
                        close()
                    }
                }
            }) {
                Text("Save")
            }
        }
        Access(store, refresh)
        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
        Column(Modifier.verticalScroll(rememberScrollState())) {
            TimeWheels(a.time) {
                a = a.copy(time = it)
                error = ""
            }
            OutlinedTextField(
                a.title,
                { a = a.copy(title = it.take(100)) },
                Modifier.fillMaxWidth(),
                label = { Text("Title (optional)") },
                singleLine = true,
            )
            Schedule(a) {
                a = it
                error = ""
            }
            Options(store, a.title, a.alert) {
                a = a.copy(alert = it)
                error = ""
            }
            if (old != null)
                TextButton({
                    store.change(old, null)
                    close()
                }) {
                    Text("Delete alarm", color = MaterialTheme.colorScheme.error)
                }
        }
    }
}

@Composable
fun Nap(store: Store, refresh: Int, close: () -> Unit) {
    var minutes by rememberSaveable { mutableIntStateOf(store.napMinutes) }
    var alert by
        rememberSaveable(
            stateSaver =
                Saver<Alert, String>(
                    save = { it.json().toString() },
                    restore = { JSONObject(it).alert() },
                )
        ) {
            mutableStateOf(store.napAlert)
        }
    val ctx = LocalContext.current
    BackHandler { close() }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 18.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "Nap",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
            )
            TextButton(close) { Text("Cancel") }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Access(store, refresh)
            val wake = now().plusMinutes(minutes.toLong())
            Box(
                Modifier.align(Alignment.CenterHorizontally)
                    .widthIn(max = 300.dp)
                    .fillMaxWidth()
                    .aspectRatio(1f),
                contentAlignment = Alignment.Center,
            ) {
                Track(
                    Modifier.matchParentSize(),
                    minutes * 6f,
                    false,
                    { minutes = (it / 6).roundToInt().coerceIn(1, 60) },
                )
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("$minutes", style = MaterialTheme.typography.displayLarge)
                    Text(if (minutes == 1) "minute" else "minutes")
                    Text(
                        "Until ${ctx.format(wake.toLocalTime())}",
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text("0", Modifier.align(Alignment.TopCenter).padding(top = 28.dp))
            }
            Options(store, "Nap", alert, nap = true) { alert = it }
        }
        Button(
            {
                val wake = ZonedDateTime.now().plusMinutes(minutes.toLong())
                store.napAlert = alert
                store.napMinutes = minutes
                store.settings()
                store.change(
                    null,
                    Alarm(
                        title = "Nap",
                        time = wake.toLocalTime(),
                        start = wake.toLocalDate(),
                        due = wake.toInstant().toEpochMilli(),
                        nap = true,
                        alert = alert,
                    ),
                )
                close()
            },
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp).heightIn(min = 52.dp),
            enabled = store.exact && (alert.sound != "silent" || alert.pattern != 0),
        ) {
            Text("Start napping")
        }
    }
}
