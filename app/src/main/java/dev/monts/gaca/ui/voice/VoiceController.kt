package dev.monts.gaca.ui.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Where a voice conversation is: the panel shows one of these. */
enum class VoicePhase {
    /** The microphone is open and the words so far are in [VoiceState.transcript]. */
    LISTENING,

    /** The sentence is done; it is sent when the short grace period ends, unless cancelled. */
    SENDING,

    /** Sent; waiting for the reply to start. */
    WORKING,

    /** The reply is being read aloud (the run may still be going). */
    SPEAKING,

    /** Not listening and not speaking: waiting for a tap on the mic (hands-free off, or something went wrong). */
    PAUSED,
}

data class VoiceState(
    val phase: VoicePhase = VoicePhase.LISTENING,
    val transcript: String = "",
    val handsFree: Boolean = true,
    /** Shown in the panel when paused because of a problem. */
    val message: String? = null,
)

enum class ListenError { NO_SPEECH, BUSY, PERMISSION, UNAVAILABLE, OTHER }

/** The speech-to-text side. One [start] is one utterance: partials, then a final (or an error). */
interface SpeechListener {
    interface Callbacks {
        fun onPartial(text: String)
        fun onFinal(text: String)
        fun onError(error: ListenError)
    }

    fun start(callbacks: Callbacks)

    /** Stop listening and deliver what was heard so far through [Callbacks.onFinal]. */
    fun finish()

    /** Stop and forget this utterance: no more callbacks for it. */
    fun cancel()

    /** The conversation is over: release the recognizer. */
    fun destroy()
}

/** The text-to-speech side: sentences are queued, and [onIdle] fires when the queue has been spoken out. */
interface SpeechSpeaker {
    var onIdle: (() -> Unit)?
    fun speak(sentence: String)
    fun stop()
}

/** Delayed callbacks, so the controller has no clock of its own and tests can drive time. */
interface VoiceScheduler {
    /** Runs [block] after [ms]; the returned function cancels it. */
    fun after(ms: Long, block: () -> Unit): () -> Unit
}

/** What a voice conversation does to the chat around it. */
interface VoiceHost {
    /** Send [text] as the person's message. */
    fun send(text: String)

    /** Leave voice mode and put [text] in the composer to edit (empty: leave the composer alone). */
    fun editInComposer(text: String)

    /** Leave voice mode. */
    fun exit()
}

data class VoiceConfig(
    /** Quiet after the last word before the sentence counts as finished. */
    val pauseMs: Long = 2500,
    /** The last chance to cancel, once the sentence is finished. */
    val graceMs: Long = 1000,
    /** A listen that ends in silence sooner than this is a failure, not the recognizer's own wait for speech. */
    val realWaitMs: Long = 1500,
    /** Failures like that in a row before hands-free gives up and waits for a tap. */
    val maxSilentListens: Int = 4,
    /** How long the mic keeps waiting for the person to start talking before it pauses (the phone's recognizer
     * gives up every few seconds; each of those is simply restarted, as if it had been one long wait). */
    val maxWaitMs: Long = 5 * 60_000,
    /** Times in a row the recognizer may be busy or drop its connection before giving up. */
    val maxBusyRetries: Int = 3,
    /** Let the speaker's tail die away before the microphone opens again. */
    val resumeListenMs: Long = 700,
)

/**
 * The voice conversation loop: listen, send after a pause, wait for the reply, read it aloud as it streams in,
 * then listen again. It knows nothing about Android: speech, time and the chat are all handed in, and the chat
 * tells it what the run is doing through [onThread].
 */
class VoiceController(
    private val listener: SpeechListener,
    private val speaker: SpeechSpeaker,
    private val scheduler: VoiceScheduler,
    private val host: VoiceHost,
    private val config: VoiceConfig = VoiceConfig(),
) {
    private val _state = MutableStateFlow(VoiceState())
    val state: StateFlow<VoiceState> = _state.asStateFlow()

    private var cancelSilence: (() -> Unit)? = null
    private var cancelGrace: (() -> Unit)? = null
    private var cancelResume: (() -> Unit)? = null
    private var silentListens = 0
    /** Words the recognizer already finalized in this sentence: it may end an utterance sooner than our pause does. */
    private var held = ""
    private var busyRetries = 0
    private var listenedLongEnough = false
    private var cancelWait: (() -> Unit)? = null
    private var cancelRealWait: (() -> Unit)? = null
    private var destroyed = false

    // The reply being read: how much of the streamed text has been handed to the speaker, and whether the run is over.
    private var sawRunning = false
    private var runFinished = false
    private var interrupted = false
    private var lastLive = ""
    private var spokenFrom = 0
    private var queuedAny = false

    init {
        speaker.onIdle = { onSpeakerIdle() }
    }

    fun start() = listen()

    // ---- what the person does ----

    /** "Send now": skip the rest of the pause (or the grace period). */
    fun sendNow() {
        when (_state.value.phase) {
            VoicePhase.LISTENING -> {
                val text = _state.value.transcript.trim()
                if (text.isEmpty()) return
                stopListening()
                commit(text)
            }
            VoicePhase.SENDING -> {
                cancelGrace?.invoke()
                commit(_state.value.transcript.trim())
            }
            else -> Unit
        }
    }

    /** "Cancel": throw away what was heard and listen again; with nothing heard yet, leave voice mode. */
    fun cancel() {
        val s = _state.value
        if (s.phase != VoicePhase.LISTENING && s.phase != VoicePhase.SENDING) return
        stopListening()
        cancelGrace?.invoke()
        if (s.transcript.isBlank()) end() else listen()
    }

    /** "Type instead": go back to the composer, keeping the words heard so far. */
    fun typeInstead() {
        val s = _state.value
        val keep = if (s.phase == VoicePhase.LISTENING || s.phase == VoicePhase.SENDING) s.transcript.trim() else ""
        shutDown()
        host.editInComposer(keep)
    }

    /** "End": leave voice mode. */
    fun end() {
        shutDown()
        host.exit()
    }

    /** The mic: while the reply is being read, or paused, stop talking and listen. */
    fun micTapped() {
        when (_state.value.phase) {
            VoicePhase.SPEAKING -> {
                interrupted = true
                speaker.stop()
                listen()
            }
            VoicePhase.PAUSED -> listen()
            else -> Unit
        }
    }

    fun setHandsFree(on: Boolean) {
        _state.update { it.copy(handsFree = on) }
    }

    /** Free everything; the controller is not used again. */
    fun destroy() {
        shutDown()
    }

    // ---- what the chat tells it ----

    /** Call whenever the thread's run state changes. */
    fun onThread(running: Boolean, liveText: String, sending: Boolean, error: String?) {
        if (destroyed || interrupted) return
        val phase = _state.value.phase
        if (phase != VoicePhase.WORKING && phase != VoicePhase.SPEAKING) return
        if (running) {
            if (liveText.length < lastLive.length) spokenFrom = 0 // a fresh run's text started over
            sawRunning = true
            lastLive = liveText
            speakNew(final = false)
        } else if (sawRunning && !runFinished) {
            runFinished = true
            speakNew(final = true)
            if (!queuedAny) {
                if (error != null) pause(error) else afterReply()
            }
            // else: the speaker's idle callback ends the turn once the last sentence is out.
        } else if (!sawRunning && !sending && error != null) {
            pause(error)
        }
    }

    // ---- the loop ----

    private fun listen() {
        if (destroyed) return
        cancelResume?.invoke()
        cancelSilence?.invoke()
        interrupted = false
        _state.update { it.copy(phase = VoicePhase.LISTENING, transcript = "", message = null) }
        held = ""
        listenedLongEnough = false
        cancelRealWait?.invoke()
        cancelRealWait = scheduler.after(config.realWaitMs) { listenedLongEnough = true }
        // One long wait for the person to start talking, however many times the recognizer times out inside it.
        if (cancelWait == null) cancelWait = scheduler.after(config.maxWaitMs) {
            cancelWait = null
            if (_state.value.phase == VoicePhase.LISTENING && _state.value.transcript.isBlank()) pause("Still there? Tap the mic to talk.")
        }
        startRecognizer()
    }

    private fun startRecognizer() {
        listener.start(object : SpeechListener.Callbacks {
            override fun onPartial(text: String) = heardPartial(text)
            override fun onFinal(text: String) = heardFinal(text)
            override fun onError(error: ListenError) = listenFailed(error)
        })
    }

    private fun join(a: String, b: String) = if (a.isBlank()) b.trim() else if (b.isBlank()) a.trim() else "${a.trim()} ${b.trim()}"

    /** Our own end-of-sentence timer: the same pause on every phone, whatever the recognizer thinks. */
    private fun armPause() {
        cancelSilence?.invoke()
        cancelSilence = scheduler.after(config.pauseMs) {
            if (_state.value.phase == VoicePhase.LISTENING && _state.value.transcript.isNotBlank()) {
                stopListening()
                beginSending(_state.value.transcript.trim())
            }
        }
    }

    private fun stopWaiting() {
        cancelWait?.invoke()
        cancelWait = null
        cancelRealWait?.invoke()
        cancelRealWait = null
    }

    private fun stopListening() {
        cancelSilence?.invoke()
        cancelSilence = null
        listener.cancel()
    }

    private fun heardPartial(text: String) {
        if (_state.value.phase != VoicePhase.LISTENING) return
        busyRetries = 0
        if (text.isNotBlank()) stopWaiting()
        val whole = join(held, text)
        _state.update { it.copy(transcript = whole) }
        if (whole.isNotBlank()) armPause() else cancelSilence?.invoke()
    }

    private fun heardFinal(text: String) {
        if (_state.value.phase != VoicePhase.LISTENING) return
        val heard = text.trim()
        if (heard.isEmpty()) {
            if (held.isNotBlank()) { cancelSilence?.invoke(); beginSending(held.trim()) } else { cancelSilence?.invoke(); listenAgainOrPause() }
            return
        }
        // The recognizer thinks you are done; we give the pause time to run out, and listen on in case you go on.
        stopWaiting()
        held = join(held, heard)
        _state.update { it.copy(transcript = held) }
        armPause()
        startRecognizer()
    }

    private fun listenFailed(error: ListenError) {
        if (_state.value.phase != VoicePhase.LISTENING) return
        cancelSilence?.invoke()
        val partial = _state.value.transcript.trim()
        when (error) {
            ListenError.NO_SPEECH -> if (partial.isNotEmpty()) beginSending(partial) else listenAgainOrPause()
            ListenError.BUSY -> if (held.isNotBlank()) beginSending(held.trim()) else {
                busyRetries++
                if (busyRetries > config.maxBusyRetries) pause("Couldn't hear you. Tap the mic to try again.")
                else cancelResume = scheduler.after(500L * busyRetries) { if (_state.value.phase == VoicePhase.LISTENING) listen() }
            }
            ListenError.PERMISSION -> pause("Microphone access is turned off for GACA.")
            ListenError.UNAVAILABLE -> pause("Speech recognition isn't available on this phone.")
            ListenError.OTHER -> if (partial.isNotEmpty()) beginSending(partial) else pause("Couldn't hear you. Tap the mic to try again.")
        }
    }

    private fun listenAgainOrPause() {
        // The recognizer timing out after a real wait is just the wait going on: listen again, quietly.
        if (listenedLongEnough) silentListens = 0 else silentListens++
        if (silentListens >= config.maxSilentListens) {
            pause("Didn't catch that. Tap the mic to try again.")
        } else {
            cancelResume = scheduler.after(250) { if (_state.value.phase == VoicePhase.LISTENING) listen() }
        }
    }

    private fun beginSending(text: String) {
        silentListens = 0
        _state.update { it.copy(phase = VoicePhase.SENDING, transcript = text) }
        cancelGrace = scheduler.after(config.graceMs) { commit(text) }
    }

    private fun commit(text: String) {
        busyRetries = 0
        stopWaiting()
        if (_state.value.phase != VoicePhase.LISTENING && _state.value.phase != VoicePhase.SENDING) return
        cancelGrace?.invoke()
        sawRunning = false
        runFinished = false
        interrupted = false
        lastLive = ""
        spokenFrom = 0
        queuedAny = false
        _state.update { it.copy(phase = VoicePhase.WORKING, transcript = text, message = null) }
        host.send(text)
    }

    private fun speakNew(final: Boolean) {
        val batch = SpeechText.takeSentences(lastLive, spokenFrom, final)
        spokenFrom = batch.next
        if (batch.sentences.isEmpty()) return
        queuedAny = true
        if (_state.value.phase == VoicePhase.WORKING) _state.update { it.copy(phase = VoicePhase.SPEAKING) }
        batch.sentences.forEach { speaker.speak(it) }
    }

    private fun onSpeakerIdle() {
        if (destroyed || interrupted) return
        if (runFinished && _state.value.phase == VoicePhase.SPEAKING) afterReply()
    }

    /** The reply is over and read out: listen again if hands-free, else wait for the mic. */
    private fun afterReply() {
        if (_state.value.handsFree) {
            cancelResume = scheduler.after(config.resumeListenMs) { listen() }
        } else {
            pause(null)
        }
    }

    private fun pause(message: String?) {
        stopWaiting()
        stopListening()
        _state.update { it.copy(phase = VoicePhase.PAUSED, message = message) }
    }

    private fun shutDown() {
        destroyed = true
        stopWaiting()
        cancelSilence?.invoke()
        cancelGrace?.invoke()
        cancelResume?.invoke()
        listener.cancel()
        listener.destroy()
        speaker.stop()
        speaker.onIdle = null
    }
}
