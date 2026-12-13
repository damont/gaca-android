package dev.monts.gaca.ui.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechTextTest {

    private fun spoken(text: String, final: Boolean = true) = SpeechText.takeSentences(text, 0, final).sentences

    @Test fun splitsIntoSentences() {
        assertEquals(listOf("Done.", "Your visit is Thursday at 2:30.", "Want me to move the reminder?"), spoken("Done. Your visit is Thursday at 2:30. Want me to move the reminder?"))
    }

    @Test fun holdsBackASentenceThatMayNotBeFinished() {
        // "2" could become "2.5" — nothing is spoken until whitespace follows the dot.
        val b = SpeechText.takeSentences("It costs 2.", 0, final = false)
        assertEquals(emptyList<String>(), b.sentences)
        assertEquals(0, b.next)
        val c = SpeechText.takeSentences("It costs 2.5 dollars. Next", 0, final = false)
        assertEquals(listOf("It costs 2.5 dollars."), c.sentences)
        assertEquals("It costs 2.5 dollars.".length, c.next)
    }

    @Test fun resumesWhereItLeftOff() {
        val text = "One. Two. Thr"
        val first = SpeechText.takeSentences(text, 0, false)
        assertEquals(listOf("One.", "Two."), first.sentences)
        val rest = SpeechText.takeSentences("$text" + "ee.", first.next, true)
        assertEquals(listOf("Three."), rest.sentences)
    }

    @Test fun abbreviationsAreNotSentenceEnds() {
        assertEquals(listOf("Ask Dr. Lee about it, e.g. tomorrow.", "Thanks."), spoken("Ask Dr. Lee about it, e.g. tomorrow. Thanks."))
    }

    @Test fun stripsMarkdown() {
        assertEquals("Here is the plan.", SpeechText.clean("**Here** is _the_ plan."))
        assertEquals("Read the docs for details.", SpeechText.clean("Read [the docs](https://example.com/x) for details."))
        assertEquals("Open link now.", SpeechText.clean("Open https://example.com/long/path now."))
        assertEquals("Heading text", SpeechText.clean("## Heading text"))
        assertEquals("run the build", SpeechText.clean("run `the build`"))
    }

    @Test fun listItemsBecomeSeparateSentencesWithoutMarkers() {
        assertEquals(listOf("Milk", "Eggs", "Bread"), spoken("- Milk\n- Eggs\n- Bread"))
        assertEquals(listOf("First thing", "Second thing"), spoken("1. First thing\n2. Second thing"))
    }

    @Test fun paragraphsSplit() {
        assertEquals(listOf("Hello there", "How are you today"), spoken("Hello there\n\nHow are you today"))
    }

    @Test fun codeBlocksAreNotRead() {
        val text = "Here you go.\n\n```kotlin\nval x = 1. Then more.\n```\n\nThat is it."
        assertEquals(listOf("Here you go.", "That is it."), spoken(text))
    }

    @Test fun anUnfinishedCodeBlockWaitsAndIsDroppedAtTheEnd() {
        val partial = "Here you go.\n\n```kotlin\nval x = 1"
        val mid = SpeechText.takeSentences(partial, 0, final = false)
        assertEquals(listOf("Here you go."), mid.sentences)
        val end = SpeechText.takeSentences(partial, mid.next, final = true)
        assertEquals(emptyList<String>(), end.sentences)
    }

    @Test fun nothingSpeakableIsDropped() {
        assertEquals(emptyList<String>(), spoken("---\n\n```\ncode\n```"))
        assertEquals(emptyList<String>(), spoken("   "))
    }
}
