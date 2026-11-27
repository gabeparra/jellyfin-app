package dev.gabeparra.shieldfin.data

import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.api.client.extensions.showApi
import org.jellyfin.sdk.api.client.extensions.userDataApi
import org.jellyfin.sdk.api.client.extensions.userViewApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CollectionType
import org.jellyfin.sdk.model.api.ImageType
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.ItemFilter
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.MediaType
import org.jellyfin.sdk.model.api.SortOrder
import org.jellyfin.sdk.model.api.request.GetEpisodesRequest
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import org.jellyfin.sdk.model.api.request.GetLatestMediaRequest
import org.jellyfin.sdk.model.api.request.GetNextUpRequest
import org.jellyfin.sdk.model.api.request.GetResumeItemsRequest
import org.jellyfin.sdk.model.api.request.GetSeasonsRequest
import org.jellyfin.sdk.model.api.request.GetSimilarItemsRequest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class LibrarySort(val label: String, val sortBy: List<ItemSortBy>, val order: SortOrder) {
    Title("Title", listOf(ItemSortBy.SORT_NAME), SortOrder.ASCENDING),
    DateAdded("Recently added", listOf(ItemSortBy.DATE_CREATED, ItemSortBy.SORT_NAME), SortOrder.DESCENDING),
    ReleaseDate("Release date", listOf(ItemSortBy.PREMIERE_DATE, ItemSortBy.SORT_NAME), SortOrder.DESCENDING),
    Rating("Rating", listOf(ItemSortBy.COMMUNITY_RATING, ItemSortBy.SORT_NAME), SortOrder.DESCENDING),
    Runtime("Runtime", listOf(ItemSortBy.RUNTIME, ItemSortBy.SORT_NAME), SortOrder.ASCENDING),
    Random("Random", listOf(ItemSortBy.RANDOM), SortOrder.ASCENDING),
}

enum class LibraryFilter(val label: String) { All("All"), Unwatched("Unwatched"), Favorites("Favorites") }

data class Page(val items: List<BaseItemDto>, val total: Int)

/**
 * Every server query the screens make. List queries ask for the few fields the
 * cards and the hero need, so pages stay small and come back fast.
 */
class MediaRepository(private val sessions: SessionManager) {
    /** Network and JSON parsing both stay off the main thread. */
    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }

    private val api get() = sessions.requireSession().api
    private val userId get() = sessions.requireSession().userId

    private val listFields = listOf(
        ItemFields.OVERVIEW,
        ItemFields.GENRES,
        ItemFields.PRIMARY_IMAGE_ASPECT_RATIO,
        ItemFields.CHILD_COUNT,
    )
    private val listImages = listOf(ImageType.PRIMARY, ImageType.BACKDROP, ImageType.THUMB, ImageType.LOGO)

    suspend fun libraries(): List<BaseItemDto> = io {
        api.userViewApi.getUserViews(userId = userId).content.items
            .filter { it.collectionType in browsableCollections }
    }

    suspend fun continueWatching(limit: Int = 24): List<BaseItemDto> = io {
        api.libraryApi.getResumeItems(
            GetResumeItemsRequest(
                userId = userId,
                limit = limit,
                fields = listFields,
                mediaTypes = listOf(MediaType.VIDEO),
                enableImageTypes = listImages,
                imageTypeLimit = 1,
                enableUserData = true,
            ),
        ).content.items
    }

    suspend fun nextUp(limit: Int = 24, seriesId: UUID? = null): List<BaseItemDto> = io {
        api.showApi.getNextUp(
            GetNextUpRequest(
                userId = userId,
                seriesId = seriesId,
                limit = limit,
                fields = listFields,
                enableImageTypes = listImages,
                imageTypeLimit = 1,
                enableUserData = true,
                enableResumable = false,
                enableRewatching = false,
            ),
        ).content.items
    }

    suspend fun latest(library: BaseItemDto, limit: Int = 24): List<BaseItemDto> = io {
        api.libraryApi.getLatestMedia(
            GetLatestMediaRequest(
                userId = userId,
                parentId = library.id,
                fields = listFields,
                enableImageTypes = listImages,
                imageTypeLimit = 1,
                enableUserData = true,
                limit = limit,
                groupItems = true,
            ),
        ).content
    }

    suspend fun libraryPage(
        library: BaseItemDto,
        sort: LibrarySort,
        filter: LibraryFilter,
        startIndex: Int,
        limit: Int,
    ): Page = io {
        val result = api.libraryApi.getItems(
            GetItemsRequest(
                userId = userId,
                parentId = library.id,
                recursive = true,
                includeItemTypes = itemTypesFor(library.collectionType),
                sortBy = sort.sortBy,
                sortOrder = listOf(sort.order),
                filters = when (filter) {
                    LibraryFilter.All -> null
                    LibraryFilter.Unwatched -> listOf(ItemFilter.IS_UNPLAYED)
                    LibraryFilter.Favorites -> listOf(ItemFilter.IS_FAVORITE)
                },
                fields = listFields,
                enableImageTypes = listImages,
                imageTypeLimit = 1,
                enableUserData = true,
                startIndex = startIndex,
                limit = limit,
                enableTotalRecordCount = true,
            ),
        ).content
        Page(result.items, result.totalRecordCount)
    }

    /** Full details for one item, including media sources, people and trickplay info. */
    suspend fun item(id: UUID): BaseItemDto = io {
        api.libraryApi.getItem(itemId = id, userId = userId).content
    }

    suspend fun seasons(seriesId: UUID): List<BaseItemDto> = io {
        api.showApi.getSeasons(
            GetSeasonsRequest(
                seriesId = seriesId,
                userId = userId,
                fields = listFields,
                enableUserData = true,
                enableImages = true,
            ),
        ).content.items
    }

    suspend fun episodes(seriesId: UUID, seasonId: UUID? = null): List<BaseItemDto> = io {
        api.showApi.getEpisodes(
            GetEpisodesRequest(
                seriesId = seriesId,
                userId = userId,
                seasonId = seasonId,
                fields = listFields + ItemFields.MEDIA_SOURCES,
                enableUserData = true,
                enableImages = true,
            ),
        ).content.items
    }

    /** The episode after [episode] in its series (crossing into the next season), if any. */
    suspend fun nextEpisode(episode: BaseItemDto): BaseItemDto? = io {
        val seriesId = episode.seriesId ?: return@io null
        api.showApi.getEpisodes(
            GetEpisodesRequest(
                seriesId = seriesId,
                userId = userId,
                startItemId = episode.id,
                limit = 2,
                isMissing = false,
                fields = listFields,
                enableUserData = true,
                enableImages = true,
            ),
        ).content.items.getOrNull(1)
    }

    /** What "Play" on a series or season means: the next unwatched episode, else the first. */
    suspend fun episodeToPlay(container: BaseItemDto): BaseItemDto? = when (container.type) {
        BaseItemKind.SERIES -> nextUp(limit = 1, seriesId = container.id).firstOrNull()
            ?: episodes(container.id).firstOrNull()
        BaseItemKind.SEASON -> {
            val episodes = container.seriesId?.let { episodes(it, container.id) }.orEmpty()
            episodes.firstOrNull { it.userData?.played != true } ?: episodes.firstOrNull()
        }
        else -> container
    }

    suspend fun children(parentId: UUID): List<BaseItemDto> = io {
        api.libraryApi.getItems(
            GetItemsRequest(
                userId = userId,
                parentId = parentId,
                fields = listFields,
                enableUserData = true,
                sortBy = listOf(ItemSortBy.PREMIERE_DATE, ItemSortBy.SORT_NAME),
            ),
        ).content.items
    }

    suspend fun similar(id: UUID, limit: Int = 16): List<BaseItemDto> = io {
        api.libraryApi.getSimilarItems(
            GetSimilarItemsRequest(itemId = id, userId = userId, limit = limit, fields = listFields),
        ).content.items
    }

    suspend fun personItems(personId: UUID): List<BaseItemDto> = io {
        api.libraryApi.getItems(
            GetItemsRequest(
                userId = userId,
                personIds = listOf(personId),
                recursive = true,
                includeItemTypes = listOf(BaseItemKind.MOVIE, BaseItemKind.SERIES),
                sortBy = listOf(ItemSortBy.PREMIERE_DATE),
                sortOrder = listOf(SortOrder.DESCENDING),
                fields = listFields,
                enableUserData = true,
            ),
        ).content.items
    }

    suspend fun search(term: String, limit: Int = 60): List<BaseItemDto> = io {
        api.libraryApi.getItems(
            GetItemsRequest(
                userId = userId,
                searchTerm = term,
                recursive = true,
                includeItemTypes = listOf(
                    BaseItemKind.MOVIE,
                    BaseItemKind.SERIES,
                    BaseItemKind.EPISODE,
                    BaseItemKind.BOX_SET,
                ),
                fields = listFields,
                enableUserData = true,
                limit = limit,
            ),
        ).content.items
    }

    suspend fun setPlayed(id: UUID, played: Boolean): Unit = io {
        if (played) api.userDataApi.markPlayedItem(itemId = id, userId = userId)
        else api.userDataApi.markUnplayedItem(itemId = id, userId = userId)
    }

    suspend fun setFavorite(id: UUID, favorite: Boolean): Unit = io {
        if (favorite) api.userDataApi.markFavoriteItem(itemId = id, userId = userId)
        else api.userDataApi.unmarkFavoriteItem(itemId = id, userId = userId)
    }

    private fun itemTypesFor(type: CollectionType?): List<BaseItemKind> = when (type) {
        CollectionType.MOVIES -> listOf(BaseItemKind.MOVIE)
        CollectionType.TVSHOWS -> listOf(BaseItemKind.SERIES)
        CollectionType.BOXSETS -> listOf(BaseItemKind.BOX_SET)
        CollectionType.MUSICVIDEOS -> listOf(BaseItemKind.MUSIC_VIDEO)
        CollectionType.HOMEVIDEOS -> listOf(BaseItemKind.VIDEO, BaseItemKind.PHOTO_ALBUM)
        else -> listOf(BaseItemKind.MOVIE, BaseItemKind.SERIES, BaseItemKind.VIDEO)
    }

    companion object {
        /** Video libraries and Live TV; music, books and photos aren't handled yet. */
        val browsableCollections = setOf(
            CollectionType.MOVIES,
            CollectionType.LIVETV,
            CollectionType.TVSHOWS,
            CollectionType.BOXSETS,
            CollectionType.HOMEVIDEOS,
            CollectionType.MUSICVIDEOS,
            null,
        )
    }
}
