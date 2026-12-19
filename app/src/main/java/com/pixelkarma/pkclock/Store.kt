package com.pixelkarma.pkclock

import android.app.*
import android.content.*
import android.os.Build
import androidx.compose.runtime.*
import java.time.*
import org.json.JSONArray
import org.json.JSONObject

fun Alert.json() =
    JSONObject()
        .put("sound", sound)
        .put("volume", volume)
        .put("fade", fade)
        .put("pattern", pattern)
        .put("strength", strength)
        .put("snooze", snooze)
        .put("limit", limit)
        .put("shorter", shorter)
        .put("escalate", escalate)
        .put("ring", ring)
        .put("pause", pause)
        .put("retries", retries)

fun JSONObject.alert() =
    Alert(
        getString("sound"),
        getInt("volume"),
        getInt("fade"),
        getInt("pattern"),
        getInt("strength"),
        getInt("snooze"),
        getInt("limit"),
        getBoolean("shorter"),
        getBoolean("escalate"),
        getInt("ring"),
        getInt("pause"),
        getInt("retries"),
    )

fun Alarm.json() =
    JSONObject()
        .put("id", id)
        .put("title", title)
        .put("time", time.toString())
        .put("start", start?.toString())
        .put("days", JSONArray(days))
        .put("skip", skip?.toString())
        .put("alert", alert.json())
        .put("due", due)
        .put("phase", phase.name)
        .put("snoozes", snoozes)
        .put("attempts", attempts)
        .put("nap", nap)

fun JSONObject.alarm() =
    Alarm(
        getString("id"),
        getString("title"),
        LocalTime.parse(getString("time")),
        optString("start").takeIf { it.isNotEmpty() }?.let(LocalDate::parse),
        getJSONArray("days").run { (0 until length()).map { getInt(it) }.toSet() },
        optString("skip").takeIf { it.isNotEmpty() }?.let(LocalDate::parse),
        getJSONObject("alert").alert(),
        getLong("due"),
        Phase.valueOf(getString("phase")),
        getInt("snoozes"),
        getInt("attempts"),
        getBoolean("nap"),
    )

class Store private constructor(val context: Context) {
    companion object {
        private var instance: Store? = null

        fun get(c: Context) =
            instance
                ?: Store(c.applicationContext.createDeviceProtectedStorageContext()).also {
                    instance = it
                }
    }

    private val prefs = context.getSharedPreferences("clock", Context.MODE_PRIVATE)
    var face by mutableIntStateOf(prefs.getInt("face", 0))
    var color by mutableIntStateOf(prefs.getInt("color", 0))
    var theme by mutableIntStateOf(prefs.getInt("theme", 0))
    var napMinutes = prefs.getInt("minutes", 20)
    var napAlert = prefs.getString("nap", null)?.let { JSONObject(it).alert() } ?: Alert()

    fun settings() {
        prefs
            .edit()
            .putInt("face", face)
            .putInt("color", color)
            .putInt("theme", theme)
            .putInt("minutes", napMinutes)
            .putString("nap", napAlert.json().toString())
            .apply()
    }

    var alarms by
        mutableStateOf(
            JSONArray(prefs.getString("alarms", "[]")!!).run {
                List(length()) { getJSONObject(it).alarm() }
            }
        )
        private set

    val ringing
        get() = alarms.firstOrNull { it.phase == Phase.RINGING }

    private val manager = context.getSystemService(AlarmManager::class.java)
    val exact
        get() = Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()

    fun change(old: Alarm?, new: Alarm?) {
        if (old != null && old !in alarms) return
        update(alarms.filterNot { it == old || it.id == new?.id } + listOfNotNull(new))
    }

    fun update(input: List<Alarm> = alarms, rebase: Boolean = false, recovering: Boolean = false) {
        val next = advance(input, ZonedDateTime.now(), rebase, recovering) { context.missed(it) }
        val previous = ringing
        if (alarms != next) {
            prefs.edit().putString("alarms", JSONArray(next.map { it.json() }).toString()).commit()
            alarms = next
        }
        val pending =
            PendingIntent.getBroadcast(
                context,
                0,
                Intent(context, WakeReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE,
            )
        val target = ringing ?: alarms.minByOrNull { it.due }
        if (target == null) manager.cancel(pending)
        else if (exact && ringing != null) {
            // A ringing deadline should not appear as the user's next alarm.
            manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, target.due, pending)
        } else if (exact) {
            val show =
                PendingIntent.getActivity(
                    context,
                    0,
                    Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE,
                )
            manager.setAlarmClock(AlarmManager.AlarmClockInfo(target.due, show), pending)
        }
        val service = Intent(context, RingService::class.java)
        if (ringing != null && exact) context.startForegroundService(service)
        else if (previous != null) context.stopService(service)
    }
}

class WakeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Store.get(context)
            .update(
                rebase =
                    intent.action == Intent.ACTION_TIMEZONE_CHANGED ||
                        intent.action == Intent.ACTION_TIME_CHANGED,
                recovering = intent.action == Intent.ACTION_LOCKED_BOOT_COMPLETED,
            )
    }
}
