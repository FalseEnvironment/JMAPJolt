package com.falseenvironment.jmapjolt

import android.content.Context
import java.util.Locale
import org.json.JSONArray

/**
 * Contact categories are JSContact keywords on each card, so what the user picks for one
 * contact already reaches the server. JMAP has no separate "category" object: the shared
 * list is the union of every loaded card's keywords plus a small local registry that keeps
 * the names the user created but has not attached to a card yet, and survives restarts.
 */
internal object ContactCategories {

    /** Written into a fresh registry; deletable afterwards like any other category. */
    private val SEEDS = listOf("Family", "Friends", "Colleagues")

    private const val PREFS = "contact_categories"
    private const val KEY_PREFIX = "categories_"

    /** Registry scope: the current mail account, so two servers do not mix their lists. */
    fun scope(activity: MainActivity): String = activity.currentAccountEmail ?: "local"

    /** Seeds, registry and every category already present on a loaded contact. */
    fun suggestions(context: Context, scope: String, contacts: List<Contact>): List<String> =
        mergeCategoryNames(registry(context, scope), contacts.flatMap { it.categories })

    /** Stores [name] (first spelling wins) and returns the canonical form to select. */
    fun remember(context: Context, scope: String, name: String): String {
        val current = registry(context, scope)
        val canonical = canonicalCategory(current, name)
        if (current.none { it.equals(canonical, ignoreCase = true) }) {
            save(context, scope, current + canonical)
        }
        return canonical
    }

    fun forget(context: Context, scope: String, name: String) {
        val current = registry(context, scope)
        val remaining = current.filterNot { it.equals(name, ignoreCase = true) }
        if (remaining.size != current.size) save(context, scope, remaining)
    }

    private fun registry(context: Context, scope: String): List<String> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_PREFIX + scope, null)
        if (raw != null) return parseCategories(raw)
        // First run for this scope: the old hardcoded defaults become the starting list,
        // and from here on they are ordinary categories the user can delete.
        save(context, scope, SEEDS)
        return SEEDS
    }

    private fun save(context: Context, scope: String, names: List<String>) {
        val array = JSONArray()
        names.forEach { array.put(it) }
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_PREFIX + scope, array.toString()).apply()
    }

    private fun parseCategories(raw: String): List<String> = runCatching {
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { index ->
            array.optString(index).takeIf { it.isNotBlank() }
        }
    }.getOrDefault(emptyList())
}

/** Case-insensitive union; the first spelling seen for a name wins and order is stable. */
internal fun mergeCategoryNames(
    registry: Iterable<String>,
    fromContacts: Iterable<String>
): List<String> {
    val seen = LinkedHashMap<String, String>()
    (registry.asSequence() + fromContacts.asSequence()).forEach { raw ->
        val name = raw.trim()
        if (name.isNotEmpty()) seen.putIfAbsent(name.lowercase(Locale.ROOT), name)
    }
    return seen.values.toList()
}

/** The spelling already in use for [name], or the trimmed input when it is new. */
internal fun canonicalCategory(existing: Iterable<String>, name: String): String {
    val trimmed = name.trim()
    return existing.firstOrNull { it.equals(trimmed, ignoreCase = true) } ?: trimmed
}

/** Drops every name in [names] (case-insensitively) from one contact's categories. */
internal fun withoutCategories(categories: List<String>, names: Collection<String>): List<String> =
    categories.filterNot { existing -> names.any { it.equals(existing, ignoreCase = true) } }

/** Renames [oldName] to [newName] on one card, collapsing a case-insensitive duplicate. */
internal fun renamedCategory(
    categories: List<String>,
    oldName: String,
    newName: String
): List<String> = categories
    .map { if (it.equals(oldName, ignoreCase = true)) newName else it }
    .distinctBy { it.lowercase(Locale.ROOT) }
