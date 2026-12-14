package org.rankoffline.app

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A single installed pack or the combined RankOfflineAll view. */
sealed interface ViewingScope {
    data class Pack(val packId: PackId) : ViewingScope
    data object All : ViewingScope
    companion object {
        /** Reserved virtual numeric ID; never a physical .pack, directory or catalog PackId. */
        const val ALL_ID = 0L
        fun fromStored(value: Long?): ViewingScope =
            if (value == null || value == ALL_ID) All
            else runCatching { Pack(PackId(value)) }.getOrDefault(All)
    }
    fun storedId(): Long = when (this) {
        All -> ALL_ID
        is Pack -> packId.value
    }
}

/** A page may belong to a pack or RankOfflineAll; null means no request yet. */
data class SearchPageState(
    val scope: ViewingScope? = null,
    val items: List<MediaListEntry> = emptyList(),
    val loadingInitial: Boolean = true,
    val hasMore: Boolean = true,
    val failed: Boolean = false,
    val query: String = "",
    /** Exact group representation used to build this page. */
    val mergedPacks: Set<PackId>? = null,
    val queryState: SearchUiState? = null
) {
    init { validatePageScope(scope, items) }
}

data class RankingResultState(
    val scope: ViewingScope? = null,
    val items: List<MediaListEntry> = emptyList(),
    val loading: Boolean = true,
    val failed: Boolean = false,
    val mergedPacks: Set<PackId>? = null,
    val queryState: RankingUiState? = null
) {
    init { validatePageScope(scope, items) }
}

internal fun SearchPageState.matchesRequest(
    scope: ViewingScope, query: SearchUiState, merges: Set<PackId>
): Boolean = this.scope == scope && queryState == query && mergedPacks == merges

internal fun RankingResultState.matchesRequest(
    scope: ViewingScope, query: RankingUiState, merges: Set<PackId>
): Boolean = this.scope == scope && queryState == query && mergedPacks == merges

private fun validatePageScope(scope: ViewingScope?, entries: List<MediaListEntry>) {
    when (scope) {
        is ViewingScope.Pack -> require(entries.all { it.packId == scope.packId }) {
            "Results for ${scope.packId.value} contain entries from another pack"
        }
        null -> require(entries.isEmpty()) { "Results must declare a viewing scope" }
        ViewingScope.All -> Unit
    }
}

/** Recalculate the display title from the retained aliases while a new query is loading. */
private fun MediaListEntry.withSearchTitle(query: String, findById: Boolean): MediaListEntry = when (this) {
    is MediaListEntry.Item -> {
        val matching = bestMatchingSearchTitle(value.title,
            value.aliases.map { it.title }, value.id, query, findById)
        if (value.searchDisplayTitle == matching) this else
            copy(value = value.copy(searchDisplayTitle = matching))
    }
    is MediaListEntry.Group -> {
        val matching = bestMatchingSearchTitle(value.displayTitle,
            value.aliases.map { it.title }, value.id, query,
            findById && value.id.equals(query.trim(), ignoreCase = true))
        if (value.searchDisplayTitle == matching) this else
            copy(value = value.copy(searchDisplayTitle = matching))
    }
}

internal fun SearchPageState.visibleItemsFor(
    activeScope: ViewingScope,
    activeQuery: String? = null,
    findById: Boolean = queryState?.findById == true
): List<MediaListEntry> {
    if (scope != activeScope || loadingInitial) return emptyList()
    val visible = if (activeQuery != null &&
        (query != activeQuery || (queryState?.findById ?: false) != findById)) {
        items.map { it.withSearchTitle(activeQuery, findById) }
    } else items
    return visible
}

internal fun RankingResultState.visibleItemsFor(activeScope: ViewingScope): List<MediaListEntry> =
    if (scope == activeScope && !loading) items else emptyList()

internal const val INITIAL_SEARCH_PAGE_SIZE = 200
internal const val NEXT_SEARCH_PAGE_SIZE = 50

/** Lazy per-pack revisions; inactive packs and purely visual updates do not invalidate others. */
internal class MediaRevisionTracker {
    private val _catalog = MutableStateFlow<Map<PackId, Long>>(emptyMap())
    val catalog: StateFlow<Map<PackId, Long>> = _catalog.asStateFlow()

    private val _ratings = MutableStateFlow<Map<PackId, Long>>(emptyMap())
    val ratings: StateFlow<Map<PackId, Long>> = _ratings.asStateFlow()

    fun catalogChanged(packId: PackId) = increment(_catalog, packId)

    fun ratingsChanged(packId: PackId) = increment(_ratings, packId)

    private fun increment(flow: MutableStateFlow<Map<PackId, Long>>, packId: PackId) {
        // Compare-and-set prevents lost revisions if independent jobs finish concurrently.
        while (true) {
            val current = flow.value
            val previous = current[packId] ?: 0L
            check(previous < Long.MAX_VALUE) { "Revision overflow for ${packId.value}" }
            if (flow.compareAndSet(current, current + (packId to previous + 1L))) return
        }
    }
}
