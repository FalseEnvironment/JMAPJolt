package com.falseenvironment.jmapjolt

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Paragraph bounds drive compose alignment and its inheritance on Enter: a trailing
 * newline belongs to the paragraph it closes, and an empty line is its own paragraph.
 */
class ParagraphRangeTest {

    @Test
    fun emptyTextIsOneEmptyParagraph() {
        assertEquals(0 to 0, paragraphRangeOf("", 0))
    }

    @Test
    fun singleLineHasNoTrailingNewline() {
        assertEquals(0 to 3, paragraphRangeOf("abc", 0))
        assertEquals(0 to 3, paragraphRangeOf("abc", 2))
        assertEquals(0 to 3, paragraphRangeOf("abc", 3))
    }

    @Test
    fun trailingNewlineClosesItsParagraph() {
        assertEquals(0 to 4, paragraphRangeOf("abc\ndef", 2))
        assertEquals(4 to 7, paragraphRangeOf("abc\ndef", 4))
        assertEquals(4 to 7, paragraphRangeOf("abc\ndef", 7))
    }

    @Test
    fun emptyLineBetweenNewlinesIsItsOwnParagraph() {
        assertEquals(0 to 2, paragraphRangeOf("a\n\nb", 1))
        assertEquals(2 to 3, paragraphRangeOf("a\n\nb", 2))
        assertEquals(3 to 4, paragraphRangeOf("a\n\nb", 3))
    }

    @Test
    fun positionIsClampedToTheText() {
        assertEquals(0 to 1, paragraphRangeOf("\n", 0))
        assertEquals(1 to 1, paragraphRangeOf("\n", 1))
        assertEquals(0 to 3, paragraphRangeOf("abc", 99))
    }

    /**
     * SpannableStringBuilder throws unless a SPAN_PARAGRAPH range starts at 0/after a
     * newline and ends at the text end/after a newline. Every range used to set an
     * AlignmentSpan must satisfy this, or pressing Enter crashes the editor.
     */
    @Test
    fun rangesAlwaysSitOnParagraphBoundaries() {
        val samples = listOf("", "\n", "abc", "a\n\nb", "x\ny\n", "\n\n", "a\nb\n\nc")
        for (text in samples) {
            for (pos in 0..text.length) {
                val (start, end) = paragraphRangeOf(text, pos)
                assertEquals(
                    "bad start for $pos in ${text.replace("\n", "\\n")}",
                    true, start == 0 || text[start - 1] == '\n'
                )
                assertEquals(
                    "bad end for $pos in ${text.replace("\n", "\\n")}",
                    true, end == 0 || end == text.length || text[end - 1] == '\n'
                )
            }
        }
    }
}
