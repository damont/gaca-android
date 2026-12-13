package dev.monts.gaca.ui.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import dev.monts.gaca.ui.theme.OnAccent
import dev.monts.gaca.ui.theme.TextMeta
import dev.monts.gaca.ui.theme.TextPrimary
import dev.monts.gaca.ui.theme.TextSecondary
import dev.monts.gaca.ui.theme.crewInk
import dev.monts.gaca.ui.theme.crewSolid
import dev.monts.gaca.ui.theme.crewTint

/**
 * One screen's voice mode: the mic starts it (after a one-time explainer and the microphone permission),
 * [controller] is non-null while it is on. Create with [rememberVoiceMode].
 */
class VoiceMode internal constructor(
    private val context: Context,
    private val onSend: (String) -> Unit,
    private val onEdit: (String) -> Unit,
) {
    /** The running conversation, or null when voice mode is off. */
    var controller by mutableStateOf<VoiceController?>(null)
        private set

    /** The one-time "Talk to …" explainer is up. */
    var showIntro by mutableStateOf(false)
        private set

    internal var askForPermission: () -> Unit = {}
    private var speaker: AndroidSpeaker? = null
    private val prefs get() = context.getSharedPreferences("gaca_voice", Context.MODE_PRIVATE)

    /** The mic was tapped. */
    fun open() {
        if (controller != null || showIntro) return
        if (!prefs.getBoolean(INTRO_SEEN, false)) showIntro = true else proceed()
    }

    fun introContinue() {
        prefs.edit().putBoolean(INTRO_SEEN, true).apply()
        showIntro = false
        proceed()
    }

    fun introDismiss() {
        showIntro = false
    }

    private fun proceed() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) begin()
        else askForPermission()
    }

    internal fun permissionResult(granted: Boolean) {
        if (granted) begin()
        else Toast.makeText(context, "Voice chat needs microphone access. You can turn it on in the phone's settings.", Toast.LENGTH_LONG).show()
    }

    private fun begin() {
        val spk = AndroidSpeaker(context)
        speaker = spk
        val host = object : VoiceHost {
            override fun send(text: String) = onSend(text)
            override fun editInComposer(text: String) {
                close()
                if (text.isNotBlank()) onEdit(text)
            }
            override fun exit() = close()
        }
        val c = VoiceController(AndroidSpeechListener(context), spk, MainThreadScheduler(), host)
        controller = c
        c.start()
    }

    private fun close() {
        speaker?.shutdown()
        speaker = null
        controller = null
    }

    internal fun dispose() {
        controller?.destroy()
        close()
    }

    private companion object {
        const val INTRO_SEEN = "intro_seen"
    }
}

@Composable
fun rememberVoiceMode(onSend: (String) -> Unit, onEdit: (String) -> Unit): VoiceMode {
    val context = LocalContext.current
    val send by rememberUpdatedState(onSend)
    val edit by rememberUpdatedState(onEdit)
    val mode = remember { VoiceMode(context, { send(it) }, { edit(it) }) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { mode.permissionResult(it) }
    mode.askForPermission = { launcher.launch(Manifest.permission.RECORD_AUDIO) }
    DisposableEffect(mode) { onDispose { mode.dispose() } }
    return mode
}

/** The first time the mic is tapped: what voice chat is, before the phone asks for the microphone. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceIntroSheet(crewName: String, crewColorHex: String?, onContinue: () -> Unit, onDismiss: () -> Unit) {
    val name = crewName.replaceFirstChar { it.uppercase() }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = androidx.compose.ui.graphics.Color.White) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp).padding(bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.size(64.dp).clip(CircleShape).background(crewColorHex?.let { crewTint(it) } ?: androidx.compose.ui.graphics.Color(0xFFD8DFE6)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Mic, contentDescription = null, tint = crewColorHex?.let { crewInk(it) } ?: TextPrimary, modifier = Modifier.size(30.dp))
            }
            Text("Talk to $name", style = MaterialTheme.typography.titleLarge.copy(fontSize = 22.sp, fontWeight = FontWeight.Medium), color = TextPrimary, modifier = Modifier.padding(top = 16.dp))
            Text(
                "Say your message and hear the reply read aloud. It uses your phone’s own speech recognition and voices. You can still type any time.",
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 22.sp),
                color = TextSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 10.dp, bottom = 24.dp),
            )
            Text("Your phone will ask for microphone access next.", style = MaterialTheme.typography.bodySmall, color = TextMeta, modifier = Modifier.padding(bottom = 16.dp))
            Button(
                onClick = onContinue,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = crewColorHex?.let { crewSolid(it) } ?: TextPrimary, contentColor = OnAccent),
            ) { Text("Continue", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
            TextButton(onClick = onDismiss, modifier = Modifier.padding(top = 4.dp)) { Text("Not now", color = TextSecondary, fontSize = 15.sp) }
        }
    }
}
