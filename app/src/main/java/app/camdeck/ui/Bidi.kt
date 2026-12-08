package app.camdeck.ui

import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection

/**
 * Text that mixes Hebrew (right to left) and English / numbers (left to right).
 *
 * Android decides the direction of a whole line from its FIRST letter. That goes wrong in three
 * common cases here:
 *  - an English line that starts with a Hebrew word (a fact like "כ״ה כסלו is the first night of...")
 *    is laid out right to left, so the English words come out in the wrong order;
 *  - a Hebrew name placed after English or a time ("7:30pm חתונה") can drag the time or a "+2"
 *    to the wrong side;
 *  - separators like " · " at the start of a Hebrew line end up at the far (right) end.
 *
 * These helpers use invisible Unicode direction marks so each piece keeps its own order and the
 * line reads the way the screen around it does. They only add marks when Hebrew is present, so
 * English-only text is untouched. Display only: never store the result.
 */
object Bidi {
    const val LRM = "\u200E"   // left-to-right mark
    const val RLM = "\u200F"   // right-to-left mark
    private const val LRE = "\u202A"
    private const val RLE = "\u202B"
    private const val PDF = "\u202C"

    fun isHebrew(c: Char): Boolean = c in '\u0590'..'\u05FF' || c in '\uFB1D'..'\uFB4F'

    fun hasHebrew(s: String): Boolean = s.any { isHebrew(it) }

    /** Mostly Hebrew: more Hebrew letters than other letters. Better than "first letter decides". */
    fun isRtl(s: String): Boolean {
        var he = 0
        var other = 0
        for (c in s) {
            if (isHebrew(c)) he++ else if (Character.isLetter(c)) other++
        }
        return he > other
    }

    /** A piece inside a left-to-right line: keeps its own order and doesn't pull its neighbours. */
    fun inLtr(s: String): String = when {
        s.isEmpty() || !hasHebrew(s) -> s
        isRtl(s) -> RLE + s + PDF + LRM
        else -> LRE + s + PDF + LRM
    }

    /** A piece inside a right-to-left line. */
    fun inRtl(s: String): String = when {
        s.isEmpty() -> s
        isRtl(s) -> RLE + s + PDF + RLM
        s.any { Character.isLetterOrDigit(it) } -> LRE + s + PDF + RLM
        else -> s
    }

    /**
     * A whole line laid out left to right, lined up with the English text around it, even when it
     * is (or starts with) Hebrew. The Hebrew inside still reads right to left.
     */
    fun ltrLine(s: String): String = if (hasHebrew(s)) LRM + inLtr(s) else s

    /** Joins pieces into one line in reading order: right to left when [rtl], else left to right. */
    fun join(parts: List<String>, sep: String, rtl: Boolean): String {
        if (parts.isEmpty()) return ""
        return if (rtl) RLM + parts.joinToString(sep) { inRtl(it) }
        else (if (parts.any { hasHebrew(it) }) LRM else "") + parts.joinToString(sep) { inLtr(it) }
    }

    /**
     * Paragraph direction for longer text (AI facts, vorts) from what most of it is written in,
     * instead of its first letter. Right-to-left text also aligns to the right.
     */
    @Composable
    fun style(s: String): TextStyle =
        LocalTextStyle.current.copy(textDirection = if (isRtl(s)) TextDirection.Rtl else TextDirection.Ltr)
}
