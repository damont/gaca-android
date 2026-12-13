package dev.monts.gaca.ui.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class FakeListener : SpeechListener {
    var callbacks: SpeechListener.Callbacks? = null
    var starts = 0
    var finishes = 0
    var cancels = 0
    override fun start(callbacks: SpeechListener.Callbacks) { starts++; this.callbacks = callbacks }
    override fun finish() { finishes++; callbacks?.onFinal(lastPartial) }
    override fun cancel() { cancels++; callbacks = null }
    var destroys = 0
    override fun destroy() { destroys++; callbacks = null }
    var lastPartial = ""
    fun hear(text: String) { lastPartial = text; callbacks?.onPartial(text) }
}

private class FakeSpeaker : SpeechSpeaker {
    override var onIdle: (() -> Unit)? = null
    val spoken = ArrayList<String>()
    var stops = 0
    override fun speak(sentence: String) { spoken.add(sentence) }
    override fun stop() { stops++; spoken.clear() }
    fun finishSpeaking() { onIdle?.invoke() }
}

private class FakeClock : VoiceScheduler {
    private class Job(val at: Long, val block: () -> Unit) { var cancelled = false }
    private val jobs = ArrayList<Job>()
    var now = 0L
    override fun after(ms: Long, block: () -> Unit): () -> Unit {
        val j = Job(now + ms, block); jobs.add(j); return { j.cancelled = true }
    }
    fun advance(ms: Long) {
        val end = now + ms
        while (true) {
            val next = jobs.filter { !it.cancelled && it.at <= end }.minByOrNull { it.at } ?: break
            now = next.at; jobs.remove(next); next.block()
        }
        now = end
    }
}

private class FakeHost : VoiceHost {
    val sent = ArrayList<String>()
    var edited: String? = null
    var exited = 0
    override fun send(text: String) { sent.add(text) }
    override fun editInComposer(text: String) { edited = text }
    override fun exit() { exited++ }
}

class VoiceControllerTest {
    private lateinit var listener: FakeListener
    private lateinit var speaker: FakeSpeaker
    private lateinit var clock: FakeClock
    private lateinit var host: FakeHost
    private lateinit var c: VoiceController
    private val phase get() = c.state.value.phase

    @Before fun setUp() {
        listener = FakeListener(); speaker = FakeSpeaker(); clock = FakeClock(); host = FakeHost()
        c = VoiceController(listener, speaker, clock, host)
        c.start()
    }

    /** Say [text], wait out the pause and the grace period: the message is sent. */
    private fun sayAndSend(text: String) {
        listener.hear(text)
        clock.advance(2500)
        clock.advance(1000)
    }

    @Test fun startsListening() {
        assertEquals(VoicePhase.LISTENING, phase)
        assertEquals(1, listener.starts)
    }

    @Test fun showsWordsAsTheyArrive() {
        listener.hear("move my")
        listener.hear("move my dentist")
        assertEquals("move my dentist", c.state.value.transcript)
    }

    @Test fun aPauseEndsTheSentenceThenGraceThenSends() {
        listener.hear("move my dentist appointment")
        clock.advance(2499)
        assertEquals(VoicePhase.LISTENING, phase)
        clock.advance(1)
        assertEquals(VoicePhase.SENDING, phase)
        assertTrue(host.sent.isEmpty())
        clock.advance(1000)
        assertEquals(listOf("move my dentist appointment"), host.sent)
        assertEquals(VoicePhase.WORKING, phase)
    }

    @Test fun moreWordsRestartThePause() {
        listener.hear("move my")
        clock.advance(2000)
        listener.hear("move my dentist")
        clock.advance(2000)
        assertEquals(VoicePhase.LISTENING, phase)
        clock.advance(500)
        assertEquals(VoicePhase.SENDING, phase)
    }

    @Test fun aRecognizerThatEndsEarlyDoesNotEndTheSentence() {
        listener.hear("move my dentist")
        listener.callbacks!!.onFinal("move my dentist") // the phone's recognizer decided you were done
        assertEquals(VoicePhase.LISTENING, phase)
        assertEquals(2, listener.starts) // so we listen on
        listener.hear("appointment to Thursday")
        assertEquals("move my dentist appointment to Thursday", c.state.value.transcript)
        listener.callbacks!!.onFinal("appointment to Thursday")
        clock.advance(2500)
        assertEquals(VoicePhase.SENDING, phase)
        clock.advance(1000)
        assertEquals(listOf("move my dentist appointment to Thursday"), host.sent)
    }

    @Test fun anEarlyFinalFollowedByQuietIsSentAfterThePause() {
        listener.callbacks!!.onFinal("hello there")
        clock.advance(2499)
        assertEquals(VoicePhase.LISTENING, phase)
        clock.advance(1)
        assertEquals(VoicePhase.SENDING, phase)
        assertEquals("hello there", c.state.value.transcript)
    }

    @Test fun anEarlyFinalThenTheRecognizerTimingOutSendsWhatWasHeld() {
        listener.callbacks!!.onFinal("hello there")
        listener.callbacks!!.onError(ListenError.NO_SPEECH)
        assertEquals(VoicePhase.SENDING, phase)
    }

    @Test fun sendNowSkipsTheWait() {
        listener.hear("hello there")
        c.sendNow()
        assertEquals(listOf("hello there"), host.sent)
        assertEquals(VoicePhase.WORKING, phase)
    }

    @Test fun sendNowDuringGraceSendsAtOnce() {
        listener.hear("hello there")
        clock.advance(2500)
        c.sendNow()
        assertEquals(listOf("hello there"), host.sent)
        clock.advance(5000)
        assertEquals(1, host.sent.size) // the grace timer did not send it a second time
    }

    @Test fun cancelDuringGraceDiscardsAndListensAgain() {
        listener.hear("oops wrong")
        clock.advance(2500)
        c.cancel()
        clock.advance(5000)
        assertTrue(host.sent.isEmpty())
        assertEquals(VoicePhase.LISTENING, phase)
        assertEquals("", c.state.value.transcript)
        assertEquals(2, listener.starts)
    }

    @Test fun cancelWithNothingHeardLeavesVoiceMode() {
        c.cancel()
        assertEquals(1, host.exited)
    }

    @Test fun typeInsteadKeepsTheWordsForTheComposer() {
        listener.hear("move my dentist")
        c.typeInstead()
        assertEquals("move my dentist", host.edited)
    }

    @Test fun instantFailuresInARowStillPause() {
        // A recognizer that gives up at once, repeatedly, is broken, not waiting.
        repeat(4) { listener.callbacks?.onError(ListenError.NO_SPEECH); clock.advance(300) }
        assertEquals(VoicePhase.PAUSED, phase)
        assertEquals("Didn't catch that. Tap the mic to try again.", c.state.value.message)
        c.micTapped()
        assertEquals(VoicePhase.LISTENING, phase)
    }

    @Test fun aDroppedRecognizerConnectionIsRetriedNotGivenUpOn() {
        listener.callbacks!!.onError(ListenError.BUSY)
        assertEquals(VoicePhase.LISTENING, phase)
        clock.advance(500)
        assertEquals(2, listener.starts)
        listener.hear("hello")
        assertEquals("hello", c.state.value.transcript)
    }

    @Test fun keepsRetryingABrokenRecognizerOnlyAFewTimes() {
        repeat(3) { listener.callbacks!!.onError(ListenError.BUSY); clock.advance(2000) }
        assertEquals(VoicePhase.LISTENING, phase)
        listener.callbacks!!.onError(ListenError.BUSY)
        assertEquals(VoicePhase.PAUSED, phase)
    }

    @Test fun theRecognizersOwnTimeoutsAreJustTheWaitGoingOn() {
        // Five-second silent timeouts, over and over: it keeps listening, no pause, no error.
        repeat(20) { clock.advance(5000); listener.callbacks!!.onError(ListenError.NO_SPEECH); clock.advance(300) }
        assertEquals(VoicePhase.LISTENING, phase)
        assertEquals(21, listener.starts)
        listener.hear("finally, hello")
        assertEquals("finally, hello", c.state.value.transcript)
    }

    @Test fun aWaitAfterTheReplyIsJustAsPatient() {
        sayAndSend("hi")
        c.onThread(true, "Hello.", false, null)
        c.onThread(false, "", false, null)
        speaker.finishSpeaking()
        clock.advance(700)
        repeat(10) { clock.advance(5000); listener.callbacks!!.onError(ListenError.NO_SPEECH); clock.advance(300) }
        assertEquals(VoicePhase.LISTENING, phase)
    }

    @Test fun veryLongSilenceEventuallyPauses() {
        while (clock.now < 5 * 60_000 + 10_000 && phase == VoicePhase.LISTENING) {
            clock.advance(5000); listener.callbacks?.onError(ListenError.NO_SPEECH); clock.advance(300)
        }
        assertEquals(VoicePhase.PAUSED, phase)
        assertEquals("Still there? Tap the mic to talk.", c.state.value.message)
    }

    @Test fun talkingStopsTheLongWaitClock() {
        listener.hear("hello")
        clock.advance(10 * 60_000)
        assertTrue(phase != VoicePhase.PAUSED)
    }

    @Test fun permissionDeniedPauses() {
        listener.callbacks!!.onError(ListenError.PERMISSION)
        assertEquals(VoicePhase.PAUSED, phase)
    }

    // ---- the reply ----

    @Test fun readsTheReplyAsItStreamsAndListensAgainWhenDone() {
        sayAndSend("what is on today")
        c.onThread(running = true, liveText = "", sending = false, error = null)
        assertEquals(VoicePhase.WORKING, phase)
        c.onThread(true, "You have a dentist visit. Soc", false, null)
        assertEquals(listOf("You have a dentist visit."), speaker.spoken)
        assertEquals(VoicePhase.SPEAKING, phase)
        c.onThread(true, "You have a dentist visit. Soccer is at five.", false, null)
        assertEquals(listOf("You have a dentist visit."), speaker.spoken) // the second sentence is not finished yet
        c.onThread(false, "", false, null) // the run ended; the live text is cleared with it
        assertEquals(listOf("You have a dentist visit.", "Soccer is at five."), speaker.spoken)
        assertEquals(1, listener.starts)
        speaker.finishSpeaking()
        clock.advance(700)
        assertEquals(VoicePhase.LISTENING, phase)
        assertEquals(2, listener.starts)
    }

    @Test fun speakerGoingIdleMidReplyDoesNotEndTheTurn() {
        sayAndSend("hi")
        c.onThread(true, "Hello there. How", false, null)
        speaker.finishSpeaking() // caught up with the text, but the run is still going
        assertEquals(VoicePhase.SPEAKING, phase)
        assertEquals(1, listener.starts)
    }

    @Test fun aReplyWithNothingToSayJustListensAgain() {
        sayAndSend("do the thing")
        c.onThread(true, "", false, null)
        c.onThread(false, "", false, null)
        clock.advance(700)
        assertEquals(VoicePhase.LISTENING, phase)
    }

    @Test fun handsFreeOffWaitsForTheMic() {
        c.setHandsFree(false)
        sayAndSend("hi")
        c.onThread(true, "Hello.", false, null)
        c.onThread(false, "", false, null)
        speaker.finishSpeaking()
        clock.advance(1000)
        assertEquals(VoicePhase.PAUSED, phase)
        assertEquals(1, listener.starts)
    }

    @Test fun tappingTheMicInterruptsTheReply() {
        sayAndSend("tell me a story")
        c.onThread(true, "Once upon a time. There was", false, null)
        c.micTapped()
        assertTrue(speaker.stops > 0)
        assertEquals(VoicePhase.LISTENING, phase)
        // the rest of the old reply is not read
        c.onThread(true, "Once upon a time. There was a cat. It sat.", false, null)
        assertTrue(speaker.spoken.isEmpty())
    }

    @Test fun aFailedSendPausesWithTheError() {
        sayAndSend("hello")
        c.onThread(running = false, liveText = "", sending = false, error = "No connection")
        assertEquals(VoicePhase.PAUSED, phase)
        assertEquals("No connection", c.state.value.message)
    }

    @Test fun whileTheMessageIsStillBeingSentAnOldErrorIsNotAFailure() {
        sayAndSend("hello")
        c.onThread(running = false, liveText = "", sending = true, error = "No connection")
        assertEquals(VoicePhase.WORKING, phase)
    }

    @Test fun endStopsEverything() {
        c.end()
        assertEquals(1, host.exited)
        assertTrue(speaker.stops > 0)
        assertFalse(speaker.onIdle != null)
    }

    @Test fun nothingHappensAfterEnd() {
        listener.hear("hello")
        c.end()
        clock.advance(10_000)
        assertTrue(host.sent.isEmpty())
    }
}
