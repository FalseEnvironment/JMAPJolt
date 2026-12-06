package com.falseenvironment.jmapjolt

import android.text.Layout
import android.text.style.AlignmentSpan
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Pressing Enter on an aligned line used to crash with "PARAGRAPH span must end at
 * paragraph boundary": the inherited span ended on the newline instead of past it.
 */
@RunWith(AndroidJUnit4::class)
class ComposeAlignmentInstrumentedTest {

    @Test
    fun enterOnCenteredLineInheritsAlignment() {
        ActivityScenario.launch(MainActivity::class.java).onActivity { activity ->
            activity.showComposeView()
            val body = activity.composeBodyInput
            body.setText("hello")
            body.setSelection(body.text.length)
            activity.setComposeAlignment(Layout.Alignment.ALIGN_CENTER)

            // Enter at the end of the centered line: this is where the crash happened.
            body.text.insert(body.text.length, "\n")
            body.setSelection(body.text.length)
            assertEquals(Layout.Alignment.ALIGN_CENTER, activity.currentParagraphAlignment())

            // The first character typed on the new line keeps the alignment...
            body.text.insert(body.text.length, "x")
            body.setSelection(body.text.length)
            assertEquals(Layout.Alignment.ALIGN_CENTER, activity.currentParagraphAlignment())

            // ...and must not steal it from the line above.
            val firstLine = body.text.getSpans(0, 4, AlignmentSpan::class.java)
                .map { it.alignment }
            assertTrue("first line lost its alignment: $firstLine", Layout.Alignment.ALIGN_CENTER in firstLine)
        }
    }

    @Test
    fun splittingACenteredLineKeepsBothHalvesCentered() {
        ActivityScenario.launch(MainActivity::class.java).onActivity { activity ->
            activity.showComposeView()
            val body = activity.composeBodyInput
            body.setText("hello")
            body.setSelection(2)
            activity.setComposeAlignment(Layout.Alignment.ALIGN_CENTER)

            body.text.insert(2, "\n")
            body.setSelection(body.text.length)

            assertEquals(Layout.Alignment.ALIGN_CENTER, activity.currentParagraphAlignment())
            val firstLine = body.text.getSpans(0, 1, AlignmentSpan::class.java).map { it.alignment }
            assertTrue("first half lost its alignment: $firstLine", Layout.Alignment.ALIGN_CENTER in firstLine)
        }
    }

    @Test
    fun emptyLineBetweenCenteredLinesDoesNotBreakThem() {
        ActivityScenario.launch(MainActivity::class.java).onActivity { activity ->
            activity.showComposeView()
            val body = activity.composeBodyInput
            body.setText("hello")
            body.setSelection(body.text.length)
            activity.setComposeAlignment(Layout.Alignment.ALIGN_CENTER)

            body.text.insert(body.text.length, "\n")
            body.setSelection(body.text.length)
            body.text.insert(body.text.length, "\n")
            body.setSelection(body.text.length)
            body.text.insert(body.text.length, "x")
            body.setSelection(body.text.length)

            val firstLine = body.text.getSpans(0, 4, AlignmentSpan::class.java).map { it.alignment }
            assertTrue("first line lost its alignment: $firstLine", Layout.Alignment.ALIGN_CENTER in firstLine)
            assertEquals(Layout.Alignment.ALIGN_CENTER, activity.currentParagraphAlignment())
        }
    }
}
