package dev.gabeparra.shieldfin.ui.nav

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlin.random.Random
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind

@Serializable
data object MainKey : NavKey

/** An item's page; for a series, [seasonId] picks the season to open on. */
@Serializable
data class DetailsKey(val itemId: String, val seasonId: String? = null) : NavKey

/** Different every time the app's process starts. */
object AppProcess {
    val id: Long = Random.nextLong()
}

/**
 * Plays [itemId]: a movie or episode directly, a series or season from its next
 * unwatched episode. [startMs] null resumes where the user left off; 0 starts over.
 * [processId] records which run of the app opened it (see [withoutStalePlayers]).
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class PlayerKey(
    val itemId: String,
    val startMs: Long? = null,
    @EncodeDefault val processId: Long = AppProcess.id,
) : NavKey

/**
 * Android saves the screen stack when it closes the app in the background and
 * restores it on the next launch, which would start the old episode playing by
 * itself. A player from an earlier run becomes that item's details page instead
 * (or is dropped, when its details page is already right under it).
 */
fun withoutStalePlayers(keys: List<NavKey>, processId: Long = AppProcess.id): List<NavKey> {
    val out = ArrayList<NavKey>(keys.size)
    for (key in keys) {
        if (key is PlayerKey && key.processId != processId) {
            val details = DetailsKey(key.itemId)
            if (out.lastOrNull() != details) out.add(details)
        } else {
            out.add(key)
        }
    }
    return out
}

@Serializable
data class PersonKey(val personId: String, val name: String) : NavKey

class Navigator(private val backStack: MutableList<NavKey>) {
    /** Pushes [key] unless it's already on top (a repeated click or deep link). */
    fun push(key: NavKey) {
        if (backStack.lastOrNull() != key) backStack.add(key)
    }

    fun open(item: BaseItemDto) {
        if (item.type == BaseItemKind.PROGRAM || item.type == BaseItemKind.TV_CHANNEL) return play(item)
        val key = when (item.type) {
            BaseItemKind.SEASON -> item.seriesId?.let { DetailsKey(it.toString(), seasonId = item.id.toString()) }
            BaseItemKind.PERSON -> PersonKey(item.id.toString(), item.name.orEmpty())
            else -> null
        } ?: DetailsKey(item.id.toString())
        push(key)
    }

    fun play(item: BaseItemDto, fromStart: Boolean = false) {
        // A guide programme plays the channel it's on.
        val id = if (item.type == BaseItemKind.PROGRAM) item.channelId ?: item.id else item.id
        push(PlayerKey(id.toString(), if (fromStart) 0L else null))
    }

    fun openPerson(id: String, name: String) = push(PersonKey(id, name))

    fun openId(id: java.util.UUID) = push(DetailsKey(id.toString()))

    fun back() {
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    }

    /** Replaces the player with another item (next episode) without stacking players. */
    fun replaceTop(key: NavKey) {
        if (backStack.isNotEmpty()) backStack[backStack.lastIndex] = key
    }
}

val LocalNavigator = staticCompositionLocalOf<Navigator> { error("No Navigator provided") }
