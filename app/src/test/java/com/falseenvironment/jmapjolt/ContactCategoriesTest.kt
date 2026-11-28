package com.falseenvironment.jmapjolt

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The shared category list is the registry plus what the loaded cards carry; the same name
 * typed with different casing must collapse to one chip, and a new name keeps the input.
 */
class ContactCategoriesTest {

    @Test
    fun `registry comes first and contact names fill the rest`() {
        val merged = mergeCategoryNames(
            registry = listOf("Family", "Podcast"),
            fromContacts = listOf("Friends", "Family")
        )
        assertEquals(listOf("Family", "Podcast", "Friends"), merged)
    }

    @Test
    fun `names are deduplicated case-insensitively keeping the first spelling`() {
        val merged = mergeCategoryNames(
            registry = listOf("Colleagues"),
            fromContacts = listOf("colleagues", "COLLEAGUES", "Friends")
        )
        assertEquals(listOf("Colleagues", "Friends"), merged)
    }

    @Test
    fun `blank names are dropped and whitespace trimmed`() {
        val merged = mergeCategoryNames(listOf("  ", " Work "), listOf("", "  "))
        assertEquals(listOf("Work"), merged)
    }

    @Test
    fun `an existing spelling wins over the typed one`() {
        assertEquals(
            "Podcast",
            canonicalCategory(listOf("Family", "Podcast"), "podcast")
        )
    }

    @Test
    fun `a new name is trimmed and kept as typed`() {
        assertEquals("Book club", canonicalCategory(listOf("Family"), "  Book club "))
    }

    @Test
    fun `removing a category keeps the other spellings untouched`() {
        val remaining = withoutCategories(
            listOf("Family", "Podcast", "Friends"),
            listOf("podcast")
        )
        assertEquals(listOf("Family", "Friends"), remaining)
    }

    @Test
    fun `renaming a category updates every case variant and keeps one copy`() {
        val renamed = renamedCategory(
            listOf("family", "Podcast"),
            oldName = "Family",
            newName = "Household"
        )
        assertEquals(listOf("Household", "Podcast"), renamed)
    }

    @Test
    fun `renaming onto an existing name collapses the duplicate`() {
        val renamed = renamedCategory(
            listOf("Podcast", "Audio"),
            oldName = "Podcast",
            newName = "audio"
        )
        assertEquals(listOf("audio"), renamed)
    }
}
