package com.falseenvironment.jmapjolt

import android.appwidget.AppWidgetManager
import android.content.Context
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * Widget action icons are the only way to refresh/open from the home screen; they
 * used to be 30–32dp, small enough that taps landed on the header instead.
 */
@RunWith(AndroidJUnit4::class)
class WidgetLayoutInstrumentedTest {

    private fun inflate(layout: Int): View {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return RemoteViews(context.packageName, layout)
            .apply(context, FrameLayout(context))
    }

    /** XML dp conversion rounds, so compare against dp with a one-pixel tolerance. */
    private fun assertDp(view: View, dp: Int) {
        val px = dp * view.resources.displayMetrics.density
        assertTrue(
            "width ${view.layoutParams.width} is not ${dp}dp (~$px)",
            abs(view.layoutParams.width - px) <= 1.5f
        )
        assertTrue(
            "height ${view.layoutParams.height} is not ${dp}dp (~$px)",
            abs(view.layoutParams.height - px) <= 1.5f
        )
    }

    @Test
    fun inboxWidgetActionsAre48dp() {
        val view = inflate(R.layout.widget_inbox)
        for (id in listOf(R.id.widgetCompose, R.id.widgetRefresh)) {
            assertDp(view.findViewById(id), 48)
        }
    }

    @Test
    fun calendarWidgetActionsAre48dp() {
        val view = inflate(R.layout.widget_calendar)
        for (id in listOf(R.id.widgetAdd, R.id.widgetRefresh)) {
            assertDp(view.findViewById(id), 48)
        }
    }

    @Test
    fun weekWidgetActionsAreAtLeast44dp() {
        val view = inflate(R.layout.widget_calendar_week)
        for (id in listOf(R.id.widgetPrev, R.id.widgetNext, R.id.widgetAdd, R.id.widgetRefresh)) {
            assertDp(view.findViewById(id), 44)
        }
    }

    /** The widget picker shows these labels instead of the app name for all three. */
    @Test
    fun widgetProvidersHaveDistinctLabels() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val labels = AppWidgetManager.getInstance(context).installedProviders
            .filter { it.provider.packageName == context.packageName }
            .associate { it.provider.className to it.loadLabel(context.packageManager).toString() }
        assertEquals("Unified Inbox", labels[InboxWidgetProvider::class.java.name])
        assertEquals("Calendar Agenda", labels[CalendarWidgetProvider::class.java.name])
        assertEquals("Calendar Grid", labels[CalendarWeekWidgetProvider::class.java.name])
    }
}
