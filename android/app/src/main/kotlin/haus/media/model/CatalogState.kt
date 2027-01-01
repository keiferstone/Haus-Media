package haus.media.model

internal data class CatalogState(
    val titles: List<Title> = emptyList(),
    val filters: List<String> = listOf("All", "Recent"),
    val isLoading: Boolean = false,
    val isPullRefreshing: Boolean = false,
    val errorMessage: String? = null,
    val isOffline: Boolean = false,
)

internal fun createCatalogState(
    titles: List<Title>,
    isOffline: Boolean = false,
    errorMessage: String? = null,
): CatalogState {
    val categories =
        titles
            .map { it.category }
            .filter { it.isNotBlank() }
            .toSortedSet(String.CASE_INSENSITIVE_ORDER)
    return CatalogState(
        titles = titles,
        filters = listOf("All", "Recent", MOVIES_FILTER, SHOWS_FILTER, MUSIC_FILTER) + categories.map { FOLDER_FILTER + it },
        isOffline = isOffline,
        errorMessage = errorMessage,
    )
}
