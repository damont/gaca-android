package dev.monts.gaca.ui.voice

/**
 * Turns the agent's Markdown reply into what a voice should say, a sentence at a time.
 *
 * The reply streams in as `assistant.delta` text, so [takeSentences] only ever hands back sentences that
 * are certainly finished (followed by whitespace), and holds back an unclosed code fence rather than read
 * half a code block aloud. When the run is over, [takeSentences] is called with `final = true` to flush the rest.
 */
object SpeechText {

    /** The next batch of finished sentences in [text] from [from], already cleaned for speech, and where to resume. */
    data class Batch(val sentences: List<String>, val next: Int)

    private val ABBREVIATIONS = setOf("e.g", "i.e", "dr", "mr", "mrs", "ms", "vs", "etc", "st", "no", "approx", "a.m", "p.m")

    fun takeSentences(text: String, from: Int, final: Boolean): Batch {
        var limit = text.length
        // An open code fence: speak only what comes before it until the fence closes (or the run ends).
        val fenceStart = openFenceStart(text, from)
        if (fenceStart != null) {
            if (!final) limit = fenceStart
        }
        val sentences = ArrayList<String>()
        var start = from
        var i = from
        while (i < limit) {
            // A finished code block is skipped whole (its dots are not sentence ends); an unfinished one stops the scan.
            if (text.startsWith("```", i)) {
                val close = text.indexOf("```", i + 3)
                if (close < 0 || close + 3 > limit) break
                i = close + 3
                continue
            }
            val c = text[i]
            val boundary = when {
                c == '\n' && i + 1 < limit && text[i + 1] == '\n' -> true
                c == '\n' && isListLine(text, i + 1) -> true
                c == '.' || c == '!' || c == '?' -> endsSentence(text, i, limit)
                else -> false
            }
            if (boundary) {
                var end = i + 1
                while (end < limit && (text[end] == '.' || text[end] == '!' || text[end] == '?' || text[end] == ')' || text[end] == '"' || text[end] == '*' || text[end] == '_')) end++
                addCleaned(sentences, text.substring(start, end))
                start = end
                i = end
            } else i++
        }
        var next = start
        if (final) {
            addCleaned(sentences, text.substring(start, text.length))
            next = text.length
        }
        return Batch(sentences, next)
    }

    /** A `.`/`!`/`?` at [i] ends a sentence only if whitespace follows it (so "2.5" and a half-streamed "e.g" never split). */
    private fun endsSentence(text: String, i: Int, limit: Int): Boolean {
        var j = i + 1
        while (j < limit && (text[j] == '.' || text[j] == '!' || text[j] == '?' || text[j] == ')' || text[j] == '"' || text[j] == '*' || text[j] == '_')) j++
        if (j >= limit || !text[j].isWhitespace()) return false
        if (text[i] == '.') {
            val word = text.substring(0, i).takeLastWhile { !it.isWhitespace() }.lowercase().trimStart('(', '"', '*', '_')
            if (word in ABBREVIATIONS) return false
            // "1." / "2." at the start of a numbered list line is a marker, not a sentence.
            if (word.isNotEmpty() && word.all { it.isDigit() } && lineIsJustMarker(text, i)) return false
        }
        return true
    }

    private fun lineIsJustMarker(text: String, dot: Int): Boolean {
        val lineStart = text.lastIndexOf('\n', dot - 1) + 1
        return text.substring(lineStart, dot).trim().all { it.isDigit() }
    }

    private fun isListLine(text: String, i: Int): Boolean {
        var j = i
        while (j < text.length && text[j] == ' ') j++
        if (j >= text.length) return false
        return text[j] == '-' || text[j] == '*' || text[j] == '•' || text[j] == '#' || text[j].isDigit()
    }

    /** Index of a ``` that opens a block never closed in [text] after [from], else null. */
    private fun openFenceStart(text: String, from: Int): Int? {
        var open: Int? = null
        var i = from
        while (true) {
            val at = text.indexOf("```", i)
            if (at < 0) break
            open = if (open == null) at else null
            i = at + 3
        }
        return open
    }

    private fun addCleaned(out: MutableList<String>, raw: String) {
        val cleaned = clean(raw)
        if (cleaned.any { it.isLetterOrDigit() }) out.add(cleaned)
    }

    private val FENCE = Regex("```[\\s\\S]*?```")
    private val INLINE_CODE = Regex("`([^`]*)`")
    private val IMAGE = Regex("!\\[([^\\]]*)]\\([^)]*\\)")
    private val LINK = Regex("\\[([^\\]]+)]\\([^)]*\\)")
    private val URL = Regex("https?://\\S+")
    private val HTML_TAG = Regex("</?[a-zA-Z][^>]*>")
    private val HEADING = Regex("(?m)^\\s{0,3}#{1,6}\\s*")
    private val BULLET = Regex("(?m)^\\s*(?:[-*•+]|\\d+[.)])\\s+")
    private val QUOTE = Regex("(?m)^\\s*>\\s?")
    private val RULE = Regex("(?m)^\\s*(?:-{3,}|\\*{3,}|_{3,}|\\|?[-:| ]{3,}\\|?)\\s*$")
    private val EMPHASIS = Regex("(\\*{1,3}|_{1,3}|~~)(?=\\S)([^*_~\\n]+?)(?<=\\S)\\1")

    /** Plain words only: no Markdown marks, no code, no URLs. Blank when nothing speakable is left. */
    fun clean(markdown: String): String {
        var s = markdown
        s = FENCE.replace(s, " ")
        // An unclosed fence in a flushed tail: drop from the fence on.
        s.indexOf("```").takeIf { it >= 0 }?.let { s = s.substring(0, it) }
        s = IMAGE.replace(s, "$1")
        s = LINK.replace(s, "$1")
        s = URL.replace(s, "link")
        s = HTML_TAG.replace(s, " ")
        s = INLINE_CODE.replace(s, "$1")
        s = RULE.replace(s, " ")
        s = HEADING.replace(s, "")
        s = BULLET.replace(s, "")
        s = QUOTE.replace(s, "")
        s = EMPHASIS.replace(s, "$2")
        s = s.replace("|", ", ")
        // Leftover stray marks from a half-closed emphasis.
        s = s.replace("**", "").replace("__", "")
        s = s.replace(Regex("\\s+"), " ").trim()
        return s
    }
}
