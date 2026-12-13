package dev.monts.gaca.ui.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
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

private const val TAG = "GacaVoice"

/**
 * The phone's own speech recognizer ([SpeechRecognizer]). One instance serves the whole voice conversation:
 * Google's service drops the connection (error 11) when a recognizer is destroyed and another created straight
 * after, which is exactly what happens between one utterance and the next. [destroy] ends it for good.
 */
class AndroidSpeechListener(private val context: Context) : SpeechListener {
    private var recognizer: SpeechRecognizer? = null
    private var current: SpeechListener.Callbacks? = null

    override fun start(callbacks: SpeechListener.Callbacks) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            callbacks.onError(ListenError.UNAVAILABLE)
            return
        }
        current = callbacks
        val r = recognizer ?: create().also { recognizer = it }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            // The phone's own recognizer, on the phone, when it has the language downloaded.
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            // Some recognizers honor these; the controller's own pause covers the ones that do not.
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2500L)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2500L)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
        r.startListening(intent)
    }

    private fun create(): SpeechRecognizer {
        val r = SpeechRecognizer.createSpeechRecognizer(context)
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
            override fun onPartialResults(partialResults: Bundle?) {
                best(partialResults)?.let { current?.onPartial(it) }
            }

            override fun onResults(results: Bundle?) {
                val cb = current ?: return
                current = null
                cb.onFinal(best(results).orEmpty())
            }

            override fun onError(error: Int) {
                Log.w(TAG, "recognizer error $error")
                val cb = current ?: return
                current = null
                // The service went away: build a fresh recognizer next time, and have the caller try again.
                if (error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED || error == SpeechRecognizer.ERROR_CLIENT) discard()
                cb.onError(
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> ListenError.NO_SPEECH
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_SERVER_DISCONNECTED, SpeechRecognizer.ERROR_CLIENT -> ListenError.BUSY
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> ListenError.PERMISSION
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> ListenError.UNAVAILABLE
                        else -> ListenError.OTHER
                    },
                )
            }
        })
        return r
    }

    override fun finish() {
        recognizer?.stopListening()
    }

    /** Stop and forget the current utterance; the recognizer itself stays for the next one. */
    override fun cancel() {
        current = null
        runCatching { recognizer?.cancel() }
    }

    /** The conversation is over. */
    override fun destroy() {
        current = null
        discard()
    }

    private fun discard() {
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
