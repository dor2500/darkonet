package com.dorp.darkonet.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dorp.darkonet.check.Finding
import com.dorp.darkonet.check.Level
import kotlinx.coroutines.launch
import kotlin.random.Random

/** A rubber stamp: double frame, slight tilt, and ink that missed the paper in places. */
@Composable
fun StampSeal(title: String, line: String, color: Color, modifier: Modifier = Modifier, inked: Boolean = true) {
    val drop = remember(title) { Animatable(if (inked) 0f else 1f) }
    LaunchedEffect(title) { drop.animateTo(1f, tween(220, easing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.4f))) }
    val specks = remember(title) {
        val random = Random(title.hashCode())
        List(260) { Triple(random.nextFloat(), random.nextFloat(), random.nextFloat()) }
    }
    Column(
        modifier
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.Offscreen
                rotationZ = if (inked) -5f else 0f
                scaleX = 1.35f - 0.35f * drop.value
                scaleY = scaleX
                alpha = 0.2f + 0.8f * drop.value
            }
            .drawWithContent {
                drawContent()
                if (inked) specks.forEach { (x, y, r) ->
                    drawCircle(Color.Black, (0.3f + r * r * 1.5f).dp.toPx(), Offset(x * size.width, y * size.height), blendMode = BlendMode.DstOut)
                }
            }
            .border(if (inked) 3.dp else 1.5.dp, color, RoundedCornerShape(12.dp))
            .padding(6.dp)
            .border(1.dp, color, RoundedCornerShape(7.dp))
            .padding(horizontal = 26.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, color = color, fontFamily = Serif, fontWeight = FontWeight.Black, fontSize = 32.sp, lineHeight = 38.sp, textAlign = TextAlign.Center)
        Text(line, color = color, fontFamily = Mono, fontSize = 12.sp, style = LocalLtr)
    }
}

val LocalLtr = androidx.compose.ui.text.TextStyle(textDirection = TextDirection.Ltr)

@Composable
fun FindingRow(f: Finding) {
    val inks = LocalInks.current
    val color = when (f.level) {
        Level.PASS -> inks.green
        Level.PENDING -> inks.soft
        Level.FAIL -> inks.red
        else -> inks.amber
    }
    val status = when (f.level) {
        Level.PASS -> "תקין"
        Level.PENDING -> "בבדיקה"
        Level.WARN -> "דורש אישור"
        Level.UNKNOWN -> "לא נבדק"
        Level.SIGN_IN -> "נדרשת כניסה"
        Level.FAIL -> "סכנה"
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Mark(f.level, color, Modifier.padding(top = 1.dp))
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(f.check.title, Modifier.weight(1f), fontWeight = FontWeight.Medium)
                Text(status, color = color, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
            if (f.detail.isNotEmpty()) Text(f.detail, color = inks.soft, fontSize = 14.sp, lineHeight = 20.sp)
        }
    }
}

@Composable
private fun Mark(level: Level, color: Color, modifier: Modifier) {
    val turn = if (level == Level.PENDING) {
        rememberInfiniteTransition(label = "pending")
            .animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "turn").value
    } else 0f
    Canvas(modifier.size(22.dp)) {
        val w = size.width
        val stroke = 2.2.dp.toPx()
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(color, Offset(w * x1, w * y1), Offset(w * x2, w * y2), stroke, StrokeCap.Round)
        when (level) {
            Level.PENDING -> drawArc(
                color, turn, 100f, false, Offset(stroke, stroke), Size(w - 2 * stroke, w - 2 * stroke),
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
            Level.PASS -> { line(.16f, .54f, .4f, .78f); line(.4f, .78f, .86f, .24f) }
            Level.FAIL -> { line(.2f, .2f, .8f, .8f); line(.8f, .2f, .2f, .8f) }
            else -> { line(.5f, .14f, .5f, .6f); drawCircle(color, stroke * .75f, Offset(w * .5f, w * .86f)) }
        }
    }
}

@Composable
fun ActionButton(text: String, modifier: Modifier = Modifier, filled: Boolean = true, onClick: () -> Unit) {
    val inks = LocalInks.current
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(shape)
            .then(if (filled) Modifier.background(inks.ink) else Modifier.border(1.5.dp, inks.ink, shape))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (filled) inks.paper else inks.ink, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

/** Approval takes three seconds of holding, counted up to 1000%, so it can never happen by a stray tap. */
@Composable
fun HoldToApprove(onApproved: () -> Unit) {
    val inks = LocalInks.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    var held by remember { mutableStateOf(false) }
    val approve by rememberUpdatedState(onApproved)
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(inks.amber.copy(alpha = 0.16f))
            .border(1.5.dp, inks.amber, RoundedCornerShape(10.dp))
            .drawBehind {
                // Fills from the right, the way Hebrew reads.
                val w = size.width * progress.value
                drawRect(inks.amber, Offset(size.width - w, 0f), Size(w, size.height))
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    held = true
                    val job = scope.launch {
                        progress.animateTo(1f, tween(HOLD_MS, easing = LinearEasing))
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        approve()
                    }
                    waitForUpOrCancellation()
                    held = false
                    if (progress.value < 1f) {
                        job.cancel()
                        scope.launch { progress.animateTo(0f, tween(200)) }
                    }
                }
            }
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = "לאשר את הרשת למרות הממצאים"
                onClick { approve(); true }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (held) "${(progress.value * 1000).toInt()}%" else "להחזיק עד 1000% כדי לאשר",
            color = if (progress.value > 0.5f) inks.paper else inks.ink,
            fontWeight = FontWeight.Bold,
            fontSize = if (held) 22.sp else 16.sp,
        )
    }
}

private const val HOLD_MS = 3_000
