package com.falseenvironment.jmapjolt

/**
 * Rebuilds the folder window in server order from the ids the query just returned.
 * Unchanged emails come from [cached], changed or new ones from [refreshed]; an id that
 * was requested but did not come back was destroyed in the meantime, so it is dropped
 * instead of falling back to the stale copy.
 *
 * Kept free of Android so the delta merge stays unit-testable.
 */
internal fun mergeEmailWindow(
    windowIds: List<String>,
    cached: Map<String, JMapClient.EmailSummary>,
    refreshed: Map<String, JMapClient.EmailSummary>,
    requested: Set<String>
): List<JMapClient.EmailSummary> = windowIds.mapNotNull { id ->
    refreshed[id] ?: if (id in requested) null else cached[id]
}
