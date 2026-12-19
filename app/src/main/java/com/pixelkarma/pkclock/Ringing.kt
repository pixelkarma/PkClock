package com.pixelkarma.pkclock

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.media.*
import android.net.Uri
import android.os.*
import android.text.format.DateFormat
import android.view.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import java.time.LocalTime
import java.time.format.DateTimeFormatter

fun Context.format(time: LocalTime): String =
    time.format(
        DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(this)) "HH:mm" else "h:mm a")
    )

const val channel = "ring"

fun Context.channels(): NotificationManager =
    getSystemService(NotificationManager::class.java).apply {
        createNotificationChannel(
            NotificationChannel(channel, "Ringing alarms", NotificationManager.IMPORTANCE_HIGH)
                .apply {
                    setSound(null, null)
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                }
        )
        createNotificationChannel(
            NotificationChannel("missed", "Missed alarms", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

fun Context.missed(a: Alarm) {
    if (
        Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
    )
        return
    val label = if (a.title.isBlank()) "" else " “${a.title}”"
    channels()
        .notify(
            a.id,
            2,
            Notification.Builder(this, "missed")
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("Missed alarm")
                .setContentText("You missed your ${format(a.time)}$label alarm.")
                .setAutoCancel(true)
                .setContentIntent(
                    PendingIntent.getActivity(
                        this,
                        0,
                        Intent(this, MainActivity::class.java),
                        PendingIntent.FLAG_IMMUTABLE,
                    )
                )
                .build(),
        )
}

class Playback(private val context: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private val vibrator = context.getSystemService(Vibrator::class.java)
    private val attributes =
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

    fun stop(cancelVibration: Boolean = true) {
        handler.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        if (cancelVibration) vibrator.cancel()
    }

    fun play(a: Alert, level: Int = 0) {
        stop()
        if (a.pattern != 0 && vibrator.hasVibrator()) {
            val timings =
                if (a.pattern == 2 || level >= 2) longArrayOf(0, 260, 120, 260, 120, 400, 400)
                else longArrayOf(0, 500, 900)
            val amplitudes =
                IntArray(timings.size) {
                    if (it % 2 == 0) 0
                    else if (vibrator.hasAmplitudeControl()) minOf(255, a.strength + level * 25)
                    else -1
                }
            val effect = VibrationEffect.createWaveform(timings, amplitudes, 0)
            if (Build.VERSION.SDK_INT >= 33)
                vibrator.vibrate(
                    effect,
                    VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_ALARM).build(),
                )
            else {
                @Suppress("DEPRECATION") vibrator.vibrate(effect, attributes)
            }
        }
        if (a.sound == "silent") return
        val bloom = Uri.parse("android.resource://${context.packageName}/${R.raw.bloom}")
        val source =
            when {
                level >= 3 || a.sound == "pulse" ->
                    Uri.parse("android.resource://${context.packageName}/${R.raw.pulse}")
                a.sound == "bloom" -> bloom
                a.sound.isEmpty() -> RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                else -> Uri.parse(a.sound)
            }
        val volume = minOf(100, a.volume + level * 10) / 100f
        fun prepare(uri: Uri) {
            val p = MediaPlayer()
            player = p
            fun fallback() {
                if (player !== p) return
                p.release()
                player = null
                if (uri != bloom) prepare(bloom)
            }
            try {
                p.setAudioAttributes(attributes)
                p.setDataSource(context, uri)
                p.isLooping = true
                p.setOnErrorListener { _, _, _ ->
                    fallback()
                    true
                }
                p.setOnPreparedListener {
                    if (player !== p) return@setOnPreparedListener
                    val start = SystemClock.elapsedRealtime()
                    fun adjust() {
                        if (player !== p) return
                        val fraction =
                            if (a.fade == 0) 1f
                            else
                                ((SystemClock.elapsedRealtime() - start) / (a.fade * 1000f))
                                    .coerceIn(.08f, 1f)
                        p.setVolume(volume * fraction, volume * fraction)
                        if (fraction < 1) handler.postDelayed({ adjust() }, 200)
                    }
                    adjust()
                    p.start()
                }
                p.prepareAsync()
            } catch (_: Exception) {
                fallback()
            }
        }
        prepare(source)
    }
}

class RingService : Service() {
    private lateinit var playback: Playback
    private var active: Alarm? = null
    private val deadline = Handler(Looper.getMainLooper())
    private lateinit var wake: PowerManager.WakeLock

    override fun onCreate() {
        super.onCreate()
        playback = Playback(this)
        wake =
            getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PkClock:ring")
                .apply { setReferenceCounted(false) }
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val a =
            Store.get(this).ringing
                ?: run {
                    stopSelf()
                    return START_NOT_STICKY
                }
        if (a == active) return START_STICKY
        channels()
        val open =
            PendingIntent.getActivity(
                this,
                1,
                Intent(this, RingActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
        val notification =
            Notification.Builder(this, channel)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setCategory(Notification.CATEGORY_ALARM)
                .setOngoing(true)
                .setContentTitle(a.title.ifBlank { format(a.time) })
                .setContentText("Open to snooze or circle to dismiss")
                .setContentIntent(open)
                .apply {
                    if (Build.VERSION.SDK_INT >= 31)
                        setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                }
                .setFullScreenIntent(open, true)
                .build()
        startForeground(1, notification)
        active = a
        deadline.removeCallbacksAndMessages(null)
        deadline.postDelayed(
            { Store.get(this).update() },
            maxOf(1L, a.due - System.currentTimeMillis() + 100),
        )
        wake.acquire(a.alert.ring * 60000L + 5000)
        playback.play(a.alert, a.level)
        return START_STICKY
    }

    override fun onDestroy() {
        deadline.removeCallbacksAndMessages(null)
        playback.stop()
        if (wake.isHeld) wake.release()
        super.onDestroy()
    }
}

class RingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val store = Store.get(this)
        setContent {
            BackHandler {}
            val a = store.ringing
            if (a == null) LaunchedEffect(Unit) { finishAndRemoveTask() }
            else
                ClockTheme(store) {
                    key(a.id, a.due) {
                        RingScreen(
                            store,
                            a,
                            onDismiss = {
                                store.change(a, a.complete(java.time.ZonedDateTime.now()))
                            },
                            onSnooze = { store.change(a, a.snoozed(System.currentTimeMillis())) },
                        )
                    }
                }
        }
    }

    private fun volume(code: Int) =
        code == KeyEvent.KEYCODE_VOLUME_UP ||
            code == KeyEvent.KEYCODE_VOLUME_DOWN ||
            code == KeyEvent.KEYCODE_VOLUME_MUTE

    override fun onKeyDown(keyCode: Int, event: KeyEvent) =
        volume(keyCode) || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent) =
        volume(keyCode) || super.onKeyUp(keyCode, event)
}
