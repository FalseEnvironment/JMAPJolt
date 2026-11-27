package com.falseenvironment.jmapjolt

import org.junit.Assert.assertEquals
import org.junit.Test

class EmailDeltaTest {

    private fun summary(id: String, subject: String = id) =
        JMapClient.EmailSummary(
            id = id,
            subject = subject,
            from = "sender",
            fromEmail = "sender@example.com",
            preview = "",
            seen = false
        )

    @Test
    fun `unchanged ids keep the cached summary`() {
        val cached = mapOf("a" to summary("a", "cached-a"), "b" to summary("b", "cached-b"))
        val merged = mergeEmailWindow(
            windowIds = listOf("a", "b"),
            cached = cached,
            refreshed = emptyMap(),
            requested = emptySet()
        )
        assertEquals(listOf("cached-a", "cached-b"), merged.map { it.subject })
    }

    @Test
    fun `refreshed summaries replace the cached ones`() {
        val merged = mergeEmailWindow(
            windowIds = listOf("a"),
            cached = mapOf("a" to summary("a", "old")),
            refreshed = mapOf("a" to summary("a", "new")),
            requested = setOf("a")
        )
        assertEquals("new", merged.single().subject)
    }

    @Test
    fun `a requested id that did not come back is dropped`() {
        val merged = mergeEmailWindow(
            windowIds = listOf("a", "b"),
            cached = mapOf("a" to summary("a"), "b" to summary("b")),
            refreshed = mapOf("a" to summary("a")),
            requested = setOf("b")
        )
        assertEquals(listOf("a"), merged.map { it.id })
    }

    @Test
    fun `new ids come only from the refreshed set`() {
        val merged = mergeEmailWindow(
            windowIds = listOf("new", "a"),
            cached = mapOf("a" to summary("a")),
            refreshed = mapOf("new" to summary("new")),
            requested = setOf("new")
        )
        assertEquals(listOf("new", "a"), merged.map { it.id })
    }

    @Test
    fun `server order is preserved`() {
        val cached = mapOf("c" to summary("c"), "a" to summary("a"), "b" to summary("b"))
        val merged = mergeEmailWindow(
            windowIds = listOf("c", "b", "a"),
            cached = cached,
            refreshed = emptyMap(),
            requested = emptySet()
        )
        assertEquals(listOf("c", "b", "a"), merged.map { it.id })
    }
}
