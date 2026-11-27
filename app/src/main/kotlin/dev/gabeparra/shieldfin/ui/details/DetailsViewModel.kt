package dev.gabeparra.shieldfin.ui.details

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.gabeparra.shieldfin.data.MediaRepository
import dev.gabeparra.shieldfin.data.toDashedUuid
import dev.gabeparra.shieldfin.ui.Loadable
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import java.util.UUID

data class DetailsState(
    val item: BaseItemDto,
    /** Series: its seasons. */
    val seasons: List<BaseItemDto> = emptyList(),
    val selectedSeason: Int = 0,
    /** Series: the selected season's episodes. Episode: its season's episodes. */
    val episodes: List<BaseItemDto> = emptyList(),
    /** Series: the episode the Play button plays. */
    val nextUp: BaseItemDto? = null,
    val similar: List<BaseItemDto> = emptyList(),
    /** Box set: its movies. */
    val children: List<BaseItemDto> = emptyList(),
)

class DetailsViewModel(
    private val repo: MediaRepository,
    private val itemId: UUID,
    private val initialSeasonId: UUID?,
) : ViewModel() {
    val state = MutableStateFlow<Loadable<DetailsState>>(Loadable.Loading)

    /** Which control had focus, to restore it when coming back: "play", or "episode:<index>". */
    var focusTarget: String = "play"
    private var episodesJob: Job? = null

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            runCatching { fetch() }
                .onSuccess { state.value = Loadable.Ready(it) }
                .onFailure { if (state.value !is Loadable.Ready) state.value = Loadable.Failed(it) }
        }
    }

    private suspend fun fetch(): DetailsState {
        val item = repo.item(itemId)
        val similar = viewModelScope.async { runCatching { repo.similar(itemId) }.getOrDefault(emptyList()) }
        return when (item.type) {
            BaseItemKind.SERIES -> {
                val seasons = viewModelScope.async { repo.seasons(item.id) }
                val next = viewModelScope.async { runCatching { repo.nextUp(limit = 1, seriesId = item.id).firstOrNull() }.getOrNull() }
                val seasonList = seasons.await()
                val nextUp = next.await()
                // Open on the requested season, else the one with the next episode, else the first.
                val seasonIndex = seasonList.indexOfFirst { it.id == initialSeasonId }.takeIf { it >= 0 }
                    ?: seasonList.indexOfFirst { it.id == nextUp?.seasonId }.takeIf { it >= 0 }
                    ?: 0
                val episodes = seasonList.getOrNull(seasonIndex)?.let { repo.episodes(item.id, it.id) }.orEmpty()
                DetailsState(item, seasonList, seasonIndex, episodes, nextUp, similar.await())
            }
            BaseItemKind.EPISODE -> {
                val episodes = item.seriesId?.let { sid -> runCatching { repo.episodes(sid, item.seasonId) }.getOrNull() }.orEmpty()
                DetailsState(item, episodes = episodes, similar = emptyList())
            }
            BaseItemKind.BOX_SET -> DetailsState(item, children = repo.children(item.id))
            else -> DetailsState(item, similar = similar.await())
        }
    }

    fun selectSeason(index: Int) {
        val current = (state.value as? Loadable.Ready)?.value ?: return
        if (index == current.selectedSeason) return
        val season = current.seasons.getOrNull(index) ?: return
        state.value = Loadable.Ready(current.copy(selectedSeason = index, episodes = emptyList()))
        episodesJob?.cancel()
        episodesJob = viewModelScope.launch {
            val episodes = runCatching { repo.episodes(current.item.id, season.id) }.getOrDefault(emptyList())
            state.update { s -> (s as? Loadable.Ready)?.let { Loadable.Ready(it.value.copy(episodes = episodes)) } ?: s }
        }
    }

    fun togglePlayed() = mutateItem { item ->
        val played = item.userData?.played != true
        repo.setPlayed(item.id, played)
    }

    fun toggleFavorite() = mutateItem { item ->
        repo.setFavorite(item.id, item.userData?.isFavorite != true)
    }

    /** Applies a change on the server, then reloads so badges and progress reflect it. */
    private fun mutateItem(change: suspend (BaseItemDto) -> Unit) {
        val item = (state.value as? Loadable.Ready)?.value?.item ?: return
        viewModelScope.launch {
            runCatching { change(item) }
            load()
        }
    }

    companion object {
        fun parse(id: String): UUID = UUID.fromString(id.toDashedUuid())
    }
}
