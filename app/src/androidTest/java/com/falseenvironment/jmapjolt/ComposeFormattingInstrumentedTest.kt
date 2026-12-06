package com.falseenvironment.jmapjolt

import android.graphics.Typeface
import android.text.Html
import android.text.Layout
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ComposeFormattingInstrumentedTest {

    @Test
    fun formatPainterCopiesSourceAndClearsFormatsTheSourceLacks() {
        ActivityScenario.launch(MainActivity::class.java).onActivity { activity ->
            activity.showComposeView()
            val body = activity.composeBodyInput
            body.setText("bold target")

            // Source: bold + italic.
            body.setSelection(0, 4)
            activity.toggleFormat("bold")
            body.setSelection(0, 4)
            activity.toggleFormat("italic")

            // Target: struck through, which the source does not have.
            body.setSelection(5, 11)
            activity.toggleFormat("strike")

            body.setSelection(0, 4)
            activity.toggleFormatPainter()
            body.setSelection(5, 11)
            activity.toggleFormatPainter()

            val text = body.text
            val styles = text.getSpans(5, 11, StyleSpan::class.java).map { it.style }
            assertTrue("target should be bold: $styles", Typeface.BOLD in styles)
            assertTrue("target should be italic: $styles", Typeface.ITALIC in styles)
            assertFalse(
                "target kept a format the source lacks",
                text.getSpans(5, 11, StrikethroughSpan::class.java).isNotEmpty()
            )
            val sourceStyles = text.getSpans(0, 4, StyleSpan::class.java).map { it.style }
            assertTrue("source lost its formats: $sourceStyles", Typeface.BOLD in sourceStyles)
        }
    }

    /**
     * JMAP stores the body as an HTML string: the alignment must be encoded in the
     * markup that leaves the editor, not only in the on-screen spans.
     */
    @Test
    fun centeredParagraphSerializesToHtmlWithTextAlign() {
        ActivityScenario.launch(MainActivity::class.java).onActivity { activity ->
            activity.showComposeView()
            val body = activity.composeBodyInput
            body.setText("hello")
            body.setSelection(body.text.length)
            activity.setComposeAlignment(Layout.Alignment.ALIGN_CENTER)

            val html = Html.toHtml(body.text, Html.TO_HTML_PARAGRAPH_LINES_INDIVIDUAL)
            assertTrue("alignment missing from JMAP body: $html", html.contains("text-align:center"))
            assertTrue("body is not a complete paragraph: $html", html.trim().endsWith("</p>"))
        }
    }
}
