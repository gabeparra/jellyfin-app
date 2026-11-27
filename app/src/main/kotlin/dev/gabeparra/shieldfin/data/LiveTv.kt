package dev.gabeparra.shieldfin.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.api.client.extensions.liveTvApi
import org.jellyfin.sdk.api.client.extensions.userDataApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.ImageType
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.GetProgramsDto
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

/** One guide entry, with its times as real instants (the server sends UTC). */
data class GuideProgram(
    val id: UUID,
    val channelId: UUID,
    val title: String,
    val subtitle: String?,
    val overview: String?,
    val start: Instant,
    val end: Instant,
    val category: String?,
) {
    fun isOn(at: Instant) = !at.isBefore(start) && at.isBefore(end)

    /** 0..1 through the programme at [at]. */
    fun progress(at: Instant): Float {
        val total = (end.toEpochMilli() - start.toEpochMilli()).coerceAtLeast(1)
        return ((at.toEpochMilli() - start.toEpochMilli()).toFloat() / total).coerceIn(0f, 1f)
    }
}

/**
 * The Jellyfin SDK turns the server's UTC dates into the device's local wall-clock time
 * (and back), so a LocalDateTime from it is local, not UTC.
 */
fun LocalDateTime.deviceInstant(): Instant = atZone(ZoneId.systemDefault()).toInstant()
fun Instant.deviceLocal(): LocalDateTime = LocalDateTime.ofInstant(this, ZoneId.systemDefault())

fun BaseItemDto.toGuideProgram(): GuideProgram? {
    val channel = channelId ?: return null
    val s = startDate ?: return null
    val e = endDate ?: return null
    return GuideProgram(
        id = id,
        channelId = channel,
        title = name.orEmpty(),
        subtitle = episodeTitle?.takeIf { it.isNotBlank() && it != name },
        overview = overview,
        start = s.deviceInstant(),
        end = e.deviceInstant(),
        category = when {
            isSports == true -> "Sports"
            isNews == true -> "News"
            isKids == true -> "Kids"
            isMovie == true -> "Movie"
            isSeries == true -> "Series"
            else -> genres?.firstOrNull()
        },
    )
}

/** The channel number as shown on the remote's world: "2", "4.1", or nothing. */
val BaseItemDto.channelNumberText: String? get() = (number ?: channelNumber)?.takeIf { it.isNotBlank() }

/**
 * Live TV on the server: its channels (cached for a few minutes, since the
 * player's channel up/down needs the order too), the guide, and what's on now.
 */
class LiveTvRepository(private val sessions: SessionManager) {
    private val lock = Mutex()
    private var cached: Pair<Long, List<BaseItemDto>>? = null
    private var cachedFor: String? = null

    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }

    /** Every channel, in channel-number order, each with what's on now. */
    suspend fun channels(force: Boolean = false): List<BaseItemDto> = lock.withLock {
        val session = sessions.requireSession()
        val key = session.server.id + session.user.id
        val now = System.currentTimeMillis()
        cached?.takeIf { !force && cachedFor == key && now - it.first < CHANNEL_CACHE_MS }?.let { return it.second }
        val items = io {
            session.api.liveTvApi.getLiveTvChannels(
                userId = session.userId,
                addCurrentProgram = true,
                enableImages = true,
                imageTypeLimit = 1,
                enableImageTypes = listOf(ImageType.PRIMARY, ImageType.THUMB),
                enableUserData = true,
                enableFavoriteSorting = false,
                sortBy = listOf(ItemSortBy.SORT_NAME),
            ).content.items
        }.sortedWith(channelOrder)
        cached = now to items
        cachedFor = key
        items
    }

    fun cachedChannels(): List<BaseItemDto> = cached?.second.orEmpty()

    /** Programmes overlapping [from]..[to], grouped by channel and in time order. */
    suspend fun guide(from: Instant, to: Instant, channelIds: List<UUID>? = null): Map<UUID, List<GuideProgram>> {
        val session = sessions.requireSession()
        val items = io {
            session.api.liveTvApi.getPrograms(
                GetProgramsDto(
                    channelIds = channelIds,
                    userId = session.userId,
                    minEndDate = from.deviceLocal(),
                    maxStartDate = to.deviceLocal(),
                    sortBy = listOf(ItemSortBy.START_DATE),
                    enableImages = false,
                    enableTotalRecordCount = false,
                    enableUserData = false,
                    fields = listOf(ItemFields.OVERVIEW, ItemFields.GENRES),
                ),
            ).content.items
        }
        return items.mapNotNull { it.toGuideProgram() }
            .filter { it.end.isAfter(from) && it.start.isBefore(to) }
            .groupBy { it.channelId }
            .mapValues { (_, list) -> list.sortedBy { it.start } }
    }

    /** Programmes airing right now that the server recommends, for Home, each with its channel's logo. */
    suspend fun onNow(limit: Int = 20): List<BaseItemDto> {
        val session = sessions.requireSession()
        val logos = runCatching { channels() }.getOrDefault(emptyList()).associate { it.id to it.imageTags?.get(ImageType.PRIMARY) }
        return io {
            session.api.liveTvApi.getRecommendedPrograms(
                userId = session.userId,
                limit = limit,
                isAiring = true,
                enableImages = true,
                imageTypeLimit = 1,
                enableUserData = false,
                fields = listOf(ItemFields.OVERVIEW, ItemFields.CHANNEL_INFO),
            ).content.items
        }.map { p -> if (p.channelPrimaryImageTag == null) p.copy(channelPrimaryImageTag = logos[p.channelId]) else p }
    }

    suspend fun setFavorite(channel: BaseItemDto, favorite: Boolean) {
        val session = sessions.requireSession()
        io {
            if (favorite) session.api.userDataApi.markFavoriteItem(itemId = channel.id, userId = session.userId)
            else session.api.userDataApi.unmarkFavoriteItem(itemId = channel.id, userId = session.userId)
        }
        lock.withLock { cached = null }
    }

    companion object {
        private const val CHANNEL_CACHE_MS = 5 * 60_000L

        /** Numbered channels first, by number ("2" < "10" < "10.1"), then the rest by name. */
        val channelOrder: Comparator<BaseItemDto> = compareBy<BaseItemDto>(
            { it.channelNumberText == null },
            { it.channelNumberText?.substringBefore('.')?.toIntOrNull() ?: Int.MAX_VALUE },
            { it.channelNumberText?.substringAfter('.', "")?.toIntOrNull() ?: 0 },
            { it.name.orEmpty().lowercase() },
        )
    }
}
