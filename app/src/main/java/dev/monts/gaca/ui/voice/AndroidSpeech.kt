package dev.monts.gaca.ui.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** [VoiceScheduler] on the main thread. */
class MainThreadScheduler : VoiceScheduler {
    private val handler = Handler(Looper.getMainLooper())
    override fun after(ms: Long, block: () -> Unit): () -> Unit {
        val r = Runnable(block)
        handler.postDelayed(r, ms)
        return { handler.removeCallbacks(r) }
    }
}

/** The phone's own speech recognizer ([SpeechRecognizer]); a new one per utterance, which is the reliable way to use it. */
class AndroidSpeechListener(private val context: Context) : SpeechListener {
    private var recognizer: SpeechRecognizer? = null

    override fun start(callbacks: SpeechListener.Callbacks) {
        release()
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            callbacks.onError(ListenError.UNAVAILABLE)
            return
        }
        val r = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
            override fun onPartialResults(partialResults: Bundle?) {
                if (recognizer !== r) return
                best(partialResults)?.let { callbacks.onPartial(it) }
            }

            override fun onResults(results: Bundle?) {
                if (recognizer !== r) return
                callbacks.onFinal(best(results).orEmpty())
            }

            override fun onError(error: Int) {
                if (recognizer !== r) return
                callbacks.onError(
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> ListenError.NO_SPEECH
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> ListenError.BUSY
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> ListenError.PERMISSION
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> ListenError.UNAVAILABLE
                        else -> ListenError.OTHER
                    },
                )
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            // The phone's own recognizer, on the phone, when it has the language downloaded.
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
        r.startListening(intent)
    }

    override fun finish() {
        recognizer?.stopListening()
    }

    override fun cancel() = release()

    private fun release() {
        val r = recognizer ?: return
        recognizer = null
        runCatching { r.cancel() }
        runCatching { r.destroy() }
    }

    private fun best(bundle: Bundle?): String? =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }
}

/** The phone's own voice ([TextToSpeech]): sentences queue up and [onIdle] fires when the last one has been spoken. */
class AndroidSpeaker(context: Context) : SpeechSpeaker {
    override var onIdle: (() -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private var ready = false
    private var failed = false
    private val waiting = ArrayList<String>()
    private var pending = 0
    private var counter = 0
    private var tts: TextToSpeech? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            main.post {
                if (status == TextToSpeech.SUCCESS) {
                    val t = tts
                    t?.language = Locale.getDefault()
                    t?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) = Unit
                        override fun onDone(utteranceId: String?) = spoken()
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) = spoken()
                    })
                    ready = true
                    waiting.forEach { enqueue(it) }
                    waiting.clear()
                } else {
                    failed = true
                    // No voice on this phone: nothing will be spoken, so the turn is over as soon as it is asked for.
                    if (waiting.isNotEmpty()) { waiting.clear(); pending = 0; onIdle?.invoke() }
                }
            }
        }
    }

    override fun speak(sentence: String) {
        if (failed) { main.post { onIdle?.invoke() }; return }
        pending++
        if (ready) enqueue(sentence) else waiting.add(sentence)
    }

    private fun enqueue(sentence: String) {
        tts?.speak(sentence, TextToSpeech.QUEUE_ADD, null, "gaca-${counter++}")
    }

    private fun spoken() {
        main.post {
            if (pending == 0) return@post // a late callback from speech that was stopped
            pending--
            if (pending == 0) onIdle?.invoke()
        }
    }

    override fun stop() {
        waiting.clear()
        pending = 0
        tts?.stop()
    }

    fun shutdown() {
        onIdle = null
        stop()
        tts?.shutdown()
        tts = null
    }
}
