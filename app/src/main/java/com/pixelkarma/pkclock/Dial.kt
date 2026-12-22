package com.pixelkarma.pkclock

import android.graphics.Paint
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import java.time.*
import kotlin.math.*
import kotlinx.coroutines.delay

@Composable
fun now(): ZonedDateTime {
    val stamp by
        produceState(ZonedDateTime.now()) {
            while (true) {
                value = ZonedDateTime.now()
                delay(1000 - System.currentTimeMillis() % 1000)
            }
        }
    return stamp
}

fun point(center: Offset, r: Float, degrees: Float): Offset {
    val a = degrees * PI / 180
    return center + Offset((sin(a) * r).toFloat(), (-cos(a) * r).toFloat())
}

@Composable
fun Face(store: Store, time: ZonedDateTime, modifier: Modifier) {
    val ink = MaterialTheme.colorScheme.onSurface
    val accent = MaterialTheme.colorScheme.primary
    val amDot = Color(0xFF2EAD63)
    val pmDot = Color(0xFFE77D24)
    val face = store.face
    val paper = MaterialTheme.colorScheme.surfaceContainerLow
    val text =
        remember(face) {
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                typeface =
                    Typeface.create(
                        if (face == 1) "serif" else "sans-serif-medium",
                        Typeface.NORMAL,
                    )
            }
        }
    val label = LocalContext.current.format(time.toLocalTime())
    Canvas(modifier.semantics { contentDescription = label }) {
        val r = size.minDimension / 2
        fun pos(rad: Float, d: Float) = point(center, r * rad, d)
        drawCircle(paper, r * .88f)
        if (face == 1)
            for (radius in listOf(.865f, .756f)) drawCircle(
                ink.copy(.48f),
                r * radius,
                style = Stroke(r * .004f),
            )
        repeat(60) { i ->
            val major = i % 5 == 0
            val d = i * 6f
            when (face) {
                0 ->
                    drawLine(
                        ink,
                        pos(if (major) .62f else .77f, d),
                        pos(.83f, d),
                        r * if (major) .062f else .018f,
                    )
                1 ->
                    drawLine(
                        ink,
                        pos(if (major) .76f else .8f, d),
                        pos(.85f, d),
                        r * if (major) .014f else .005f,
                    )
                2 ->
                    if (major) {
                        if (i % 15 == 0)
                            drawLine(ink, pos(.69f, d), pos(.81f, d), r * .03f, StrokeCap.Round)
                        else drawCircle(ink, r * .018f, pos(.78f, d))
                    }
            }
            if (face == 1 && major) {
                text.color = ink.toArgb()
                text.textSize = r * .175f
                val p = pos(.625f, d)
                drawContext.canvas.nativeCanvas.drawText(
                    (if (i == 0) 12 else i / 5).toString(),
                    p.x,
                    p.y - (text.ascent() + text.descent()) / 2,
                    text,
                )
            }
        }
        val min = time.minute + time.second / 60f
        fun hand(deg: Float, len: Float, w: Float) {
            if (face == 1) {
                val path = Path()
                listOf(pos(len, deg), pos(.14f, deg - 14), pos(-.12f, deg), pos(.14f, deg + 14))
                    .forEachIndexed { index, p ->
                        if (index == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
                    }
                path.close()
                drawPath(path, ink)
            } else
                drawLine(
                    ink,
                    pos(if (face == 0) -.14f else 0f, deg),
                    pos(len, deg),
                    r * w,
                    if (face == 2) StrokeCap.Round else StrokeCap.Butt,
                )
        }
        hand((time.hour % 12 + min / 60) * 30, .49f, if (face == 0) .092f else .064f)
        hand(min * 6, .735f, if (face == 0) .066f else .036f)
        val sec = time.second * 6f
        drawCircle(ink, r * .065f)
        drawLine(accent, pos(-.22f, sec), pos(if (face == 0) .62f else .79f, sec), r * .014f)
        if (face == 0) drawCircle(accent, r * .075f, pos(.615f, sec))
        drawCircle(accent, r * .04f)
        for (track in 0..1) drawCircle(
            accent.copy(.14f),
            r * (.918f + .057f * track),
            style = Stroke(r * .006f),
        )
        for (a in store.alarms) {
            val delta = a.due - time.toInstant().toEpochMilli()
            if (delta !in 1L..86400000L || a.phase == Phase.RINGING) continue
            val t = local(a.due, time.zone)
            drawCircle(
                if (t.hour < 12) amDot else pmDot,
                r * .024f,
                pos(if (delta <= 43200000) .918f else .975f, (t.hour % 12) * 30f + t.minute * .5f),
            )
        }
    }
}

@Composable
fun Track(
    modifier: Modifier,
    value: Float,
    dismiss: Boolean,
    change: (Float) -> Unit,
    done: () -> Unit = {},
) {
    val view = LocalView.current
    val color = MaterialTheme.colorScheme.primary
    val surface = MaterialTheme.colorScheme.surface
    val latest by rememberUpdatedState(value)
    val finish by rememberUpdatedState(done)
    Canvas(
        modifier.pointerInput(dismiss) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val r = min(size.width, size.height) * .445f
            fun degrees(p: Offset) =
                (atan2(p.x - c.x, c.y - p.y) * 180f / PI.toFloat() + 360f) % 360f
            var last = 0f
            var travel = 0f
            var tracking = false
            detectDragGestures(
                onDragStart = { p ->
                    last = degrees(p)
                    tracking =
                        abs((p - c).getDistance() - r) < r * .26f &&
                            (!dismiss || abs(progressDelta(0f, last)) < 28)
                    travel = if (dismiss) 0f else last
                },
                onDragCancel = { if (dismiss) change(0f) },
                onDragEnd = { if (dismiss) change(0f) },
            ) { event, _ ->
                if (!tracking) return@detectDragGestures
                val p = event.position
                if (abs((p - c).getDistance() - r) > r * .38f) {
                    tracking = false
                    if (dismiss) change(0f)
                    return@detectDragGestures
                }
                val deg = degrees(p)
                val delta = progressDelta(last, deg)
                last = deg
                if (dismiss && abs(delta) > 70f) {
                    tracking = false
                    change(0f)
                    return@detectDragGestures
                }
                travel = if (dismiss) travel + delta else (travel + delta).coerceIn(6f, 360f)
                val snapped = if (dismiss) travel else (travel / 6).roundToInt() * 6f
                val step = if (dismiss) 30 else 6
                if ((latest / step).toInt() != (snapped / step).toInt())
                    view.performHapticFeedback(
                        if (dismiss || snapped % 30 == 0f) HapticFeedbackConstants.CLOCK_TICK
                        else HapticFeedbackConstants.TEXT_HANDLE_MOVE
                    )
                change(snapped)
                if (dismiss && abs(travel) >= 350) {
                    tracking = false
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    finish()
                }
            }
        }
    ) {
        val r = min(size.width, size.height) * .445f
        drawCircle(color.copy(.16f), r, style = Stroke(r * .053f))
        drawArc(
            color,
            -90f,
            value,
            false,
            center - Offset(r, r),
            androidx.compose.ui.geometry.Size(2 * r, 2 * r),
            style = Stroke(r * .053f, cap = StrokeCap.Round),
        )
        repeat(60) { i ->
            val d = i * 6f
            val lit = if (value >= 0) d <= value else 360 - d <= -value
            drawCircle(
                color.copy(if (lit) 1f else .4f),
                r * if (i % 5 == 0) .022f else .009f,
                point(center, r * .91f, d),
            )
        }
        val handle = point(center, r, value)
        if (dismiss) {
            // A horizontal arrow at twelve o'clock stays tangent as it travels.
            rotate(value, pivot = handle) {
                val path =
                    Path().apply {
                        moveTo(handle.x - r * .109f, handle.y - r * .093f)
                        lineTo(handle.x + r * .132f, handle.y)
                        lineTo(handle.x - r * .109f, handle.y + r * .093f)
                        lineTo(handle.x - r * .052f, handle.y)
                        close()
                    }
                drawPath(path, surface, style = Stroke(r * .046f, join = StrokeJoin.Round))
                drawPath(path, color)
                drawPath(path, color, style = Stroke(r * .016f, join = StrokeJoin.Round))
            }
        } else {
            drawCircle(color, r * .099f, handle)
            drawCircle(Color.White, r * .026f, handle)
        }
    }
}

@Composable
private fun DismissWheel(
    a: Alarm,
    onDismiss: () -> Unit,
    onSnooze: () -> Unit,
    modifier: Modifier,
) {
    var angle by remember { mutableFloatStateOf(0f) }
    Box(modifier, contentAlignment = Alignment.Center) {
        Track(
            Modifier.matchParentSize().semantics { contentDescription = "Circle to dismiss" },
            angle,
            true,
            { angle = it },
            onDismiss,
        )
        if (a.snoozeSeconds > 0)
            Button(
                onClick = onSnooze,
                modifier = Modifier.fillMaxSize(.46f),
                shape = CircleShape,
                contentPadding = PaddingValues(0.dp),
            ) {
                Text("Snooze\n${a.snoozeLabel}", textAlign = TextAlign.Center)
            }
    }
}

@Composable
fun RingScreen(a: Alarm, onDismiss: () -> Unit, onSnooze: () -> Unit) {
    val time = now()
    val ctx = LocalContext.current
    val accessible =
        ctx.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
            .isTouchExplorationEnabled
    @Composable
    fun Heading() {
        Text(
            ctx.format(time.toLocalTime()),
            style = MaterialTheme.typography.displayLarge,
            textAlign = TextAlign.Center,
        )
        Text(
            a.title.ifBlank { "Alarm" },
            style = MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center,
            maxLines = 3,
        )
    }
    @Composable
    fun Remaining() {
        if (a.snoozeSeconds > 0) {
            val count = a.alert.limit - a.snoozes
            Text(
                if (count == 1) "1 snooze left" else "$count snoozes left",
                style = MaterialTheme.typography.headlineSmall,
                fontSize = 24.sp,
                textAlign = TextAlign.Center,
            )
        }
        if (accessible) TextButton(onClick = onDismiss) { Text("Dismiss alarm") }
    }
    BoxWithConstraints(
        Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (maxWidth > maxHeight && maxWidth >= 480.dp) {
            val diameter = minOf(maxHeight, maxWidth * .48f, 380.dp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Heading()
                    Spacer(Modifier.height(16.dp))
                    Remaining()
                }
                DismissWheel(a, onDismiss, onSnooze, Modifier.size(diameter))
            }
        } else {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Heading()
                DismissWheel(
                    a,
                    onDismiss,
                    onSnooze,
                    Modifier.widthIn(max = 380.dp).fillMaxWidth().aspectRatio(1f),
                )
                Remaining()
            }
        }
    }
}
