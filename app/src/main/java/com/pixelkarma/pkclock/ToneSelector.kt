package com.pixelkarma.pkclock

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal fun Context.toneUri(sound: String): Uri =
    when (sound) {
        "" -> RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        "bloom" -> Uri.parse("android.resource://$packageName/${R.raw.bloom}")
        "pulse" -> Uri.parse("android.resource://$packageName/${R.raw.pulse}")
        else -> Uri.parse(sound)
    }

private fun Context.displayTitle(uri: Uri): String? {
    val fileName =
        runCatching {
                contentResolver
                    .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use {
                        if (it.moveToFirst())
                            it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
                        else null
                    }
            }
            .getOrNull()
    if (uri.authority != "media" && !fileName.isNullOrBlank()) return fileName
    return runCatching { RingtoneManager.getRingtone(this, uri)?.getTitle(this) }.getOrNull()
        ?: fileName
}

@Composable
internal fun soundTitle(sound: String): String {
    val ctx = LocalContext.current
    val fallback =
        when (sound) {
            "bloom" -> return "Bloom"
            "pulse" -> return "Pulse"
            "silent" -> return "Silent"
            "" -> "Phone default"
            else -> "Custom sound"
        }
    var title by remember(sound) { mutableStateOf(fallback) }
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        refresh++
        onPauseOrDispose {}
    }
    LaunchedEffect(sound, refresh) {
        title =
            withContext(Dispatchers.IO) {
                runCatching {
                        val uri =
                            if (sound.isEmpty())
                                RingtoneManager.getActualDefaultRingtoneUri(
                                    ctx,
                                    RingtoneManager.TYPE_ALARM,
                                )
                            else ctx.toneUri(sound)
                        uri?.let { ctx.displayTitle(it) }
                    }
                    .getOrNull() ?: fallback
            }
    }
    return title
}

private data class Tone(val value: String, val title: String)

private fun Context.systemTones(): List<Tone> {
    val tones = RingtoneManager(this).apply { setType(RingtoneManager.TYPE_ALARM) }
    return tones.cursor.use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                val title = cursor.getString(RingtoneManager.TITLE_COLUMN_INDEX)
                val uri = tones.getRingtoneUri(cursor.position) ?: continue
                add(Tone(uri.toString(), title))
            }
        }
    }
}

// Sampling stays on the media stream and never changes the device's alarm or media settings.
@Composable
private fun Sample(sound: String, stop: () -> Unit) {
    val ctx = LocalContext.current
    val latestStop by rememberUpdatedState(stop)
    DisposableEffect(sound) {
        val player = MediaPlayer()
        var active = true
        fun failed() {
            if (!active) return
            Toast.makeText(ctx, "Couldn’t play this sound", Toast.LENGTH_SHORT).show()
            latestStop()
        }
        try {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            player.setDataSource(ctx, ctx.toneUri(sound))
            player.setVolume(.4f, .4f)
            player.setOnCompletionListener { if (active) latestStop() }
            player.setOnErrorListener { _, _, _ ->
                failed()
                true
            }
            player.setOnPreparedListener { if (active) it.start() }
            player.prepareAsync()
        } catch (_: Exception) {
            failed()
        }
        onDispose {
            active = false
            player.release()
        }
    }
    LaunchedEffect(sound) {
        delay(6000)
        latestStop()
    }
}

@Composable
private fun SampleButton(label: String, playing: Boolean, onClick: () -> Unit) {
    if (playing) TextButton(onClick) { Text("Stop") }
    else IconButton(onClick) { Icon(Icons.Default.PlayArrow, "Play $label") }
}

@Composable
internal fun ToneSelector(
    sound: String,
    label: String,
    preview: Boolean,
    select: (String) -> Unit,
) {
    val ctx = LocalContext.current
    var picking by rememberSaveable { mutableStateOf(false) }
    var playing by remember { mutableStateOf<String?>(null) }
    fun toggle(value: String) {
        playing = if (playing == value) null else value
    }
    fun choose(value: String) {
        playing = null
        picking = false
        select(value)
    }
    LifecycleResumeEffect(Unit) { onPauseOrDispose { playing = null } }
    LaunchedEffect(preview) { if (preview) playing = null }
    if (!preview) playing?.let { Sample(it) { playing = null } }
    val file =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null)
                runCatching {
                        ctx.contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION,
                        )
                        choose(uri.toString())
                    }
                    .onFailure {
                        Toast.makeText(
                                ctx,
                                "Choose a local audio file with lasting access",
                                Toast.LENGTH_LONG,
                            )
                            .show()
                    }
        }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.weight(1f)
                    .clickable {
                        playing = null
                        picking = true
                    }
                    .padding(14.dp)
            ) {
                Text(
                    when (sound) {
                        "" -> "Phone default"
                        "bloom",
                        "pulse" -> "PkClock"
                        "silent" -> "Select sound"
                        else ->
                            if (Uri.parse(sound).authority == "media") "System tone"
                            else "Audio file"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    label,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            if (sound != "silent") SampleButton(label, playing == sound) { toggle(sound) }
        }
    }
    Row {
        TextButton({
            playing = null
            picking = true
        }) {
            Text("Choose tone")
        }
        TextButton({
            playing = null
            file.launch(arrayOf("audio/*"))
        }) {
            Text("Audio file")
        }
    }
    if (picking) {
        val system by
            produceState<List<Tone>?>(null) {
                value =
                    withContext(Dispatchers.IO) {
                        runCatching { ctx.systemTones() }.getOrDefault(emptyList())
                    }
            }
        val defaultTitle = soundTitle("")
        fun cancel() {
            playing = null
            picking = false
        }
        AlertDialog(
            onDismissRequest = ::cancel,
            title = { Text("Choose tone") },
            text = {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    val choices =
                        listOf(
                            Tone("", "Default · $defaultTitle"),
                            Tone("bloom", "Bloom"),
                            Tone("pulse", "Pulse"),
                            Tone("silent", "Silent"),
                        )
                    items(choices + system.orEmpty()) { tone ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Row(
                                Modifier.weight(1f)
                                    .clickable { choose(tone.value) }
                                    .heightIn(min = 48.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(sound == tone.value, onClick = null)
                                Text(
                                    tone.title,
                                    Modifier.padding(start = 10.dp),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (tone.value != "silent")
                                SampleButton(tone.title, playing == tone.value) {
                                    toggle(tone.value)
                                }
                        }
                    }
                    if (system == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    else if (system.isNullOrEmpty())
                        item {
                            Text(
                                "No system tones available",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                }
            },
            confirmButton = { TextButton(::cancel) { Text("Cancel") } },
        )
    }
}
