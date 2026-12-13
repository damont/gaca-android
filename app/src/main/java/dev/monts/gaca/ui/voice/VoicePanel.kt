package dev.monts.gaca.ui.voice

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.monts.gaca.data.repo.CrewMember
import dev.monts.gaca.ui.chatthread.LiveActivityRow
import dev.monts.gaca.ui.common.CrewAvatar
import dev.monts.gaca.ui.theme.BorderColor
import dev.monts.gaca.ui.theme.ChipBackground
import dev.monts.gaca.ui.theme.HeaderAccent
import dev.monts.gaca.ui.theme.OnAccent
import dev.monts.gaca.ui.theme.TextMeta
import dev.monts.gaca.ui.theme.TextPrimary
import dev.monts.gaca.ui.theme.crewColor
import dev.monts.gaca.ui.theme.crewInk
import dev.monts.gaca.ui.theme.crewSolid
import dev.monts.gaca.ui.theme.crewTint
import kotlin.math.abs
import kotlin.math.sin

/**
 * The big sheet that rises over the bottom of the chat while a voice conversation is on, so it is plain
 * that this is a different mode. The thread stays visible above it (the screen dims it and keeps the newest
 * message in view). Everything it shows comes from [state]; it only reports taps.
 */
@Composable
fun VoicePanel(
    state: VoiceState,
    member: CrewMember?,
    fallbackName: String?,
    currentTool: String?,
    runStartedAtMillis: Long?,
    graceMs: Long,
    onSendNow: () -> Unit,
    onCancel: () -> Unit,
    onTypeInstead: () -> Unit,
    onEnd: () -> Unit,
    onMic: () -> Unit,
    onHandsFree: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hex = member?.color
    val solid = hex?.let { crewSolid(it) } ?: HeaderAccent
    val ink = hex?.let { crewInk(it) } ?: HeaderAccent
    val tint = hex?.let { crewTint(it) } ?: ChipBackground
    val accent = hex?.let { crewColor(it) } ?: HeaderAccent
    val name = (member?.name ?: fallbackName ?: "Your crew").replaceFirstChar { it.uppercase() }
    val phase = state.phase

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        color = Color.White,
        shadowElevation = 16.dp,
    ) {
        Column(
            Modifier.navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.width(36.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(BorderColor))
            Spacer(8)
            // Hands-free: after the reply is read, the mic opens again by itself.
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (state.handsFree) tint else ChipBackground)
                    .clickable(role = Role.Switch, onClickLabel = if (state.handsFree) "Turn hands-free off" else "Turn hands-free on") { onHandsFree(!state.handsFree) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Filled.GraphicEq, contentDescription = null, tint = if (state.handsFree) ink else TextMeta, modifier = Modifier.size(14.dp))
                Text(
                    if (state.handsFree) "Hands-free on" else "Hands-free off",
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                    color = if (state.handsFree) ink else TextMeta,
                )
            }
            Spacer(6)
            Orb(name, hex, accent)
            Text(
                when (phase) {
                    VoicePhase.LISTENING -> "Listening…"
                    VoicePhase.SENDING -> "Sending in 1s…"
                    VoicePhase.WORKING -> "$name is working"
                    VoicePhase.SPEAKING -> "$name is speaking"
                    VoicePhase.PAUSED -> state.message ?: "Tap the mic to talk"
                },
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
                color = TextPrimary,
                textAlign = TextAlign.Center,
            )
            when (phase) {
                VoicePhase.LISTENING -> {
                    Transcript(state.transcript, "Say something…")
                    Spacer(12)
                    Waveform(active = true, color = accent)
                }
                VoicePhase.SENDING -> {
                    Transcript(state.transcript, "")
                    Spacer(16)
                    CountdownBar(graceMs, accent)
                }
                VoicePhase.WORKING -> {
                    Spacer(12)
                    LiveActivityRow(member, currentTool, runStartedAtMillis)
                    Spacer(10)
                    Text("The reply will be read aloud as it arrives", style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = TextMeta)
                }
                VoicePhase.SPEAKING -> {
                    Spacer(12)
                    Waveform(active = true, color = accent)
                    Spacer(8)
                    Text("Tap the mic to interrupt", style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = TextMeta)
                }
                VoicePhase.PAUSED -> Spacer(12)
            }
            Spacer(18)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically) {
                val canSend = phase == VoicePhase.SENDING || (phase == VoicePhase.LISTENING && state.transcript.isNotBlank())
                when (phase) {
                    VoicePhase.LISTENING, VoicePhase.SENDING -> {
                        VoiceButton(Icons.Filled.Keyboard, if (phase == VoicePhase.SENDING) "Edit" else "Type instead", Style.Quiet, true, onTypeInstead)
                        VoiceButton(Icons.AutoMirrored.Filled.Send, "Send now", Style.Primary(solid), canSend, onSendNow)
                        VoiceButton(Icons.Filled.Close, "Cancel", Style.Quiet, true, onCancel)
                    }
                    VoicePhase.WORKING -> {
                        VoiceButton(Icons.Filled.Keyboard, "Type instead", Style.Quiet, true, onTypeInstead)
                        VoiceButton(Icons.Filled.Mic, "Waiting", Style.Primary(solid), false, onMic)
                        VoiceButton(Icons.Filled.Close, "End", Style.Quiet, true, onEnd)
                    }
                    VoicePhase.SPEAKING, VoicePhase.PAUSED -> {
                        VoiceButton(Icons.Filled.Keyboard, "Type instead", Style.Quiet, true, onTypeInstead)
                        VoiceButton(Icons.Filled.Mic, "Tap to talk", Style.Primary(solid), true, onMic)
                        VoiceButton(Icons.Filled.Close, "End", Style.Quiet, true, onEnd)
                    }
                }
            }
        }
    }
}

@Composable
private fun Spacer(dp: Int) = androidx.compose.foundation.layout.Spacer(Modifier.height(dp.dp))

@Composable
private fun Transcript(text: String, placeholder: String) {
    Text(
        text.ifBlank { placeholder },
        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 22.sp, lineHeight = 30.sp),
        color = if (text.isBlank()) TextMeta else TextPrimary,
        textAlign = TextAlign.Center,
        maxLines = 4,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp),
    )
}

/** The crew avatar on two soft rings, like the design: rings are the crew color at low alpha. */
@Composable
private fun Orb(name: String, hex: String?, accent: Color) {
    Box(Modifier.size(128.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(128.dp).clip(CircleShape).background(accent.copy(alpha = 0.08f)))
        Box(Modifier.size(108.dp).clip(CircleShape).background(accent.copy(alpha = 0.14f)))
        CrewAvatar(name, hex, 80.dp)
    }
}

private sealed interface Style {
    data object Quiet : Style
    data class Primary(val color: Color) : Style
}

@Composable
private fun VoiceButton(icon: ImageVector, label: String, style: Style, enabled: Boolean, onClick: () -> Unit) {
    val primary = style is Style.Primary
    val size = if (primary) 76.dp else 56.dp
    val bg = when {
        style is Style.Primary && enabled -> style.color
        style is Style.Primary -> BorderColor
        else -> ChipBackground
    }
    Column(Modifier.width(92.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(bg)
                .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = label, tint = if (primary) OnAccent else HeaderAccent, modifier = Modifier.size(if (primary) 30.dp else 24.dp))
        }
        Text(label, style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp), color = if (enabled) TextPrimary else TextMeta, textAlign = TextAlign.Center)
    }
}

/** Bars that move while the microphone is open or the reply is being read. Purely decorative. */
@Composable
private fun Waveform(active: Boolean, color: Color) {
    val phase by rememberInfiniteTransition(label = "wave").animateFloat(
        initialValue = 0f,
        targetValue = (2 * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
        label = "wave",
    )
    Canvas(Modifier.fillMaxWidth().height(32.dp)) {
        val bar = 3.dp.toPx()
        val gap = 3.dp.toPx()
        val count = (size.width / (bar + gap)).toInt().coerceAtMost(48)
        val total = count * (bar + gap) - gap
        val left = (size.width - total) / 2
        for (i in 0 until count) {
            val level = if (active) 0.25f + 0.75f * abs(sin(phase + i * 0.55f) * sin(phase * 0.7f + i * 0.21f)) else 0.12f
            val h = size.height * level
            drawRoundRect(color, Offset(left + i * (bar + gap), (size.height - h) / 2), Size(bar, h), CornerRadius(bar / 2))
        }
    }
}

/** Fills over [durationMs]: how long is left to cancel before the sentence is sent. */
@Composable
private fun CountdownBar(durationMs: Long, color: Color) {
    val progress = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(durationMs) { progress.animateTo(1f, tween(durationMs.toInt(), easing = LinearEasing)) }
    Box(Modifier.width(240.dp).height(5.dp).clip(RoundedCornerShape(3.dp)).background(ChipBackground)) {
        Box(Modifier.fillMaxWidth(progress.value).height(5.dp).clip(RoundedCornerShape(3.dp)).background(color))
    }
}
