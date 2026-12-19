package com.pixelkarma.pkclock

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.*
import android.provider.AlarmClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import java.time.*
import java.time.format.*
import java.util.Locale
import kotlin.math.*
import kotlinx.coroutines.launch
import org.json.JSONObject

val accents =
    listOf(0xffea553a, 0xff1679db, 0xff00876d, 0xff9353ce, 0xffcd3979, 0xffad7200).map { Color(it) }

@Composable
fun ClockTheme(store: Store, content: @Composable () -> Unit) {
    val dark =
        when (store.theme) {
            1 -> false
            2 -> true
            else -> isSystemInDarkTheme()
        }
    val tint = accents[store.color]
    val primary =
        androidx.compose.ui.graphics.lerp(
            tint,
            if (dark) Color.White else Color.Black,
            if (dark) .36f else .18f,
        )
    val colors =
        if (dark)
            darkColorScheme(
                surface = Color.Black,
                background = Color.Black,
                surfaceContainerLow = Color(0xff171719),
                onPrimary = Color.Black,
            )
        else
            lightColorScheme(
                surface = Color(0xfffcfbf9),
                surfaceContainerLow = Color(0xfff1f0ed),
                onPrimary = Color.White,
            )
    MaterialTheme(
        colorScheme =
            colors.copy(
                primary = primary,
                secondary = primary,
                secondaryContainer = primary.copy(.16f),
                primaryContainer = primary.copy(.14f),
                onPrimaryContainer = primary,
            )
    ) {
        Surface(Modifier.fillMaxSize()) { content() }
    }
}

class MainActivity : ComponentActivity() {
    private var resumeCount by mutableIntStateOf(0)

    override fun onResume() {
        super.onResume()
        resumeCount++
        Store.get(this).update()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = Store.get(this)
        channels()
        val draft =
            if (intent.action == AlarmClock.ACTION_SET_ALARM && savedInstanceState == null)
                runCatching {
                        val h = intent.getIntExtra(AlarmClock.EXTRA_HOUR, -1)
                        val m = intent.getIntExtra(AlarmClock.EXTRA_MINUTES, 0)
                        val days =
                            intent
                                .getIntegerArrayListExtra(AlarmClock.EXTRA_DAYS)
                                .orEmpty()
                                .filter { it in 1..7 }
                                .map { (it + 5) % 7 + 1 }
                                .toSet()
                        Alarm(
                            title =
                                intent.getStringExtra(AlarmClock.EXTRA_MESSAGE).orEmpty().take(100),
                            time =
                                if (h in 0..23 && m in 0..59) LocalTime.of(h, m) else Alarm().time,
                            days = days,
                            alert =
                                Alert(
                                    pattern =
                                        if (intent.getBooleanExtra(AlarmClock.EXTRA_VIBRATE, true))
                                            1
                                        else 0,
                                    sound =
                                        if (
                                            intent.getStringExtra(AlarmClock.EXTRA_RINGTONE) ==
                                                AlarmClock.VALUE_RINGTONE_SILENT
                                        )
                                            "silent"
                                        else "",
                                ),
                        )
                    }
                    .getOrNull()
            else null
        setContent { ClockTheme(store) { Home(store, draft, resumeCount) } }
    }
}

@Composable
fun Access(store: Store, refresh: Int, details: Boolean = false) {
    val ctx = LocalContext.current
    var changed by remember(refresh) { mutableIntStateOf(0) }
    val request =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { changed++ }
    val manager = ctx.getSystemService(NotificationManager::class.java)
    val uri = Uri.parse("package:${ctx.packageName}")
    fun launch(i: Intent) {
        runCatching { ctx.startActivity(i) }
            .onFailure {
                ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
            }
    }
    val readyColor = MaterialTheme.colorScheme.primary
    @Composable
    fun Check(title: String, ok: Boolean, action: () -> Unit) {
        if (ok && !details) return
        Surface(
            onClick = action,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp),
            shape = MaterialTheme.shapes.medium,
            color =
                if (ok) MaterialTheme.colorScheme.surfaceContainerLow
                else MaterialTheme.colorScheme.errorContainer,
        ) {
            Row(
                Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Text(
                    if (ok) "Enabled" else "Set up  ›",
                    color = if (ok) readyColor else MaterialTheme.colorScheme.onErrorContainer,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
    key(changed) {
        if (Build.VERSION.SDK_INT >= 31 && !store.exact)
            Check("Exact alarms", false) {
                launch(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, uri))
            }
        val enabled = manager.areNotificationsEnabled()
        Check("Alarm notifications", enabled) {
            if (!enabled && Build.VERSION.SDK_INT >= 33 && changed == 0 && !details)
                request.launch(Manifest.permission.POST_NOTIFICATIONS)
            else
                launch(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                )
        }
        if (enabled || details)
            Check(
                "Ringing alarm pop-ups",
                manager.getNotificationChannel(channel).importance >=
                    NotificationManager.IMPORTANCE_HIGH,
            ) {
                launch(
                    Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                        .putExtra(Settings.EXTRA_CHANNEL_ID, channel)
                )
            }
        if (Build.VERSION.SDK_INT >= 34)
            Check("Full-screen alerts on lock screen", manager.canUseFullScreenIntent()) {
                launch(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, uri))
            }
    }
}

fun Alarm.summary(now: ZonedDateTime): String {
    val date = local(due).toLocalDate()
    val day =
        when (date) {
            now.toLocalDate() -> "Today"
            now.toLocalDate().plusDays(1) -> "Tomorrow"
            else -> date.format(DateTimeFormatter.ofPattern("EEE, MMM d"))
        }
    val schedule =
        when (days) {
            emptySet<Int>() -> day
            (1..7).toSet() -> "Every day"
            (1..5).toSet() -> "Mon–Fri"
            setOf(6, 7) -> "Weekends"
            else ->
                days.sorted().joinToString(", ") {
                    DayOfWeek.of(it).getDisplayName(TextStyle.SHORT, Locale.getDefault())
                }
        }
    return when (phase) {
        Phase.SNOOZED -> "Snoozed · $day"
        Phase.RETRY -> "Retry · $day"
        Phase.RINGING -> "Ringing"
        else ->
            if (repeating && (skipping(now) || start?.isAfter(now.toLocalDate()) == true))
                "$schedule · Next $day"
            else schedule
    }
}

internal val alarmSaver =
    Saver<Alarm, String>(save = { it.json().toString() }, restore = { JSONObject(it).alarm() })

@Composable
fun Home(store: Store, draft: Alarm?, refresh: Int) {
    val now = now()
    val ctx = LocalContext.current
    var editing by
        rememberSaveable(
            stateSaver =
                Saver<Alarm?, String>(
                    save = { it?.json()?.toString().orEmpty() },
                    restore = { if (it.isEmpty()) null else JSONObject(it).alarm() },
                )
        ) {
            mutableStateOf(draft)
        }
    var settings by rememberSaveable { mutableStateOf(false) }
    var nap by rememberSaveable { mutableStateOf(false) }
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val alarms =
        store.alarms.sortedWith(compareByDescending<Alarm> { it.repeating }.thenBy { it.due })
    val next = alarms.minByOrNull { it.due }
    val active = store.ringing
    if (active != null) {
        LaunchedEffect(active) {
            editing = null
            nap = false
            settings = false
            ctx.startActivity(
                Intent(ctx, RingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
    fun remove(a: Alarm) {
        store.change(a, null)
        scope.launch {
            snack.currentSnackbarData?.dismiss()
            if (
                snack.showSnackbar("Alarm deleted", "Undo", duration = SnackbarDuration.Short) ==
                    SnackbarResult.ActionPerformed
            )
                store.change(null, a)
        }
    }
    if (editing != null) {
        Editor(store, editing!!, refresh) { editing = null }
        return
    }
    if (settings) {
        SettingsScreen(store, refresh) { settings = false }
        return
    }
    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "PkClock",
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-1).sp,
                    modifier = Modifier.weight(1f),
                )
                IconButton({ settings = true }) {
                    Icon(Icons.Default.Settings, contentDescription = "Settings")
                }
            }
            Access(store, refresh)
            LazyColumn(state = list, contentPadding = PaddingValues(bottom = 108.dp)) {
                item("clock") {
                    Column(
                        Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Face(
                            store,
                            now,
                            Modifier.widthIn(max = 296.dp)
                                .fillMaxWidth(.82f)
                                .aspectRatio(1f)
                                .graphicsLayer {
                                    val offset =
                                        if (list.firstVisibleItemIndex == 0)
                                            list.firstVisibleItemScrollOffset.toFloat()
                                        else size.height
                                    val fraction =
                                        (1 - offset / size.height.coerceAtLeast(1f)).coerceIn(
                                            0f,
                                            1f,
                                        )
                                    scaleX = fraction
                                    scaleY = fraction
                                    translationY = size.height * (1 - fraction) / 2
                                    alpha = (fraction * 3).coerceAtMost(1f)
                                }
                                .clip(CircleShape)
                                .clickable { settings = true },
                        )
                        Text(
                            now.format(DateTimeFormatter.ofPattern("EEEE, MMMM d")),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        val mins =
                            next?.let {
                                max(0L, (it.due - now.toInstant().toEpochMilli() + 59999) / 60000)
                            }
                        Text(
                            when {
                                active != null -> "Open ringing alarm"
                                mins == null -> "No upcoming alarms"
                                else ->
                                    "Next alarm in " +
                                        listOfNotNull(
                                                if (mins >= 1440) "${mins/1440}d" else null,
                                                if (mins >= 60) "${mins/60%24}h" else null,
                                                "${mins%60}m",
                                            )
                                            .joinToString(" ")
                            },
                            Modifier.clickable(enabled = active != null) {
                                    ctx.startActivity(
                                        Intent(ctx, RingActivity::class.java)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                                .padding(6.dp),
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.height(14.dp))
                    }
                }
                items(alarms, key = { it.id }) { a ->
                    val swipe =
                        key(a.due) {
                            rememberSwipeToDismissBoxState(
                                confirmValueChange = {
                                    if (
                                        it != SwipeToDismissBoxValue.Settled &&
                                            a.phase != Phase.RINGING
                                    )
                                        remove(a)
                                    false
                                }
                            )
                        }
                    SwipeToDismissBox(
                        swipe,
                        backgroundContent = {
                            Box(
                                Modifier.fillMaxSize()
                                    .background(MaterialTheme.colorScheme.error)
                                    .padding(22.dp),
                                Alignment.CenterEnd,
                            ) {
                                Text("Delete", color = MaterialTheme.colorScheme.onError)
                            }
                        },
                        enableDismissFromStartToEnd = false,
                    ) {
                        Column(
                            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                        ) {
                            HorizontalDivider(
                                Modifier.padding(horizontal = 22.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(.48f),
                            )
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable {
                                        if (a.phase == Phase.RINGING)
                                            ctx.startActivity(
                                                Intent(ctx, RingActivity::class.java)
                                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            )
                                        else editing = a
                                    }
                                    .padding(
                                        start = 22.dp,
                                        end = 10.dp,
                                        top = 14.dp,
                                        bottom = 14.dp,
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val time =
                                    ctx.format(
                                        if (a.phase == Phase.RINGING) a.time
                                        else local(a.due).toLocalTime()
                                    )
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        a.title.ifBlank { time },
                                        fontSize = 22.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        (if (a.title.isBlank()) "" else "$time · ") +
                                            a.summary(now),
                                        color =
                                            if (next == a) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                                if (a.repeating) {
                                    Text(
                                        "↻",
                                        fontSize = 22.sp,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    if (a.phase == Phase.READY)
                                        TextButton({
                                            store.change(a, a.skipOrRestore(ZonedDateTime.now()))
                                        }) {
                                            Text(if (a.skipping(now)) "Undo skip" else "Skip next")
                                        }
                                }
                            }
                        }
                    }
                }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter)) {
            SnackbarHost(snack)
            Row(
                Modifier.background(MaterialTheme.colorScheme.surface)
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FilledTonalButton({ nap = true }, Modifier.weight(1f).height(54.dp)) { Text("Nap") }
                Button({ editing = Alarm() }, Modifier.weight(1.45f).height(54.dp)) {
                    Text("＋  Add alarm")
                }
            }
        }
    }
    if (nap) Nap(store, refresh) { nap = false }
}

@Composable
private fun SettingsScreen(store: Store, refresh: Int, close: () -> Unit) {
    BackHandler { close() }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text(
                "Settings",
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-1).sp,
            )
        }
        Column(
            Modifier.verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 12.dp)
        ) {
            Face(store, now(), Modifier.align(Alignment.CenterHorizontally).size(198.dp))
            Section("Clock face")
            // Keep stored face IDs independent of their display order.
            val ids = listOf(2, 0, 1)
            Choices(listOf("Minimal", "Station", "Classic"), ids.indexOf(store.face)) {
                store.face = ids[it]
                store.settings()
            }
            Section("Theme")
            Choices(listOf("System", "Light", "Dark"), store.theme) {
                store.theme = it
                store.settings()
            }
            Section("Accent")
            Row(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                accents.forEachIndexed { i, color ->
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(color).clickable(
                            onClickLabel =
                                listOf("Coral", "Blue", "Jade", "Violet", "Rose", "Amber")[i]
                        ) {
                            store.color = i
                            store.settings()
                        },
                        Alignment.Center,
                    ) {
                        if (i == store.color) Text("✓", color = Color.White)
                    }
                }
            }
            Text(
                "The inner track shows the next 12 hours. The outer track shows the following 12.",
                style = MaterialTheme.typography.bodySmall,
            )

            Section("Lock-screen alarms")
            Access(store, refresh, details = true)
            Text(
                "Preview runs inside PkClock. To check the lock screen, set a short nap and lock your phone.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
