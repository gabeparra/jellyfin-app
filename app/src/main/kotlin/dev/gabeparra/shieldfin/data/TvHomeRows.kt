package dev.gabeparra.shieldfin.data

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.core.net.toUri
import androidx.tvprovider.media.tv.ChannelLogoUtils
import androidx.tvprovider.media.tv.PreviewChannel
import androidx.tvprovider.media.tv.PreviewChannelHelper
import androidx.tvprovider.media.tv.PreviewProgram
import androidx.tvprovider.media.tv.TvContractCompat
import androidx.tvprovider.media.tv.WatchNextProgram
import dev.gabeparra.shieldfin.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import java.time.ZoneId

/**
 * Puts what you're watching on the Android TV home screen: each in-progress or
 * next episode in the launcher's Play Next row, and a "Shieldfin" channel with
 * Continue Watching and Next Up. Picking one opens Shieldfin straight into it.
 *
 * Refreshed whenever Shieldfin loads its own Home or finishes playing something;
 * there's no background job.
 */
class TvHomeRows(
    private val context: Context,
    private val sessions: SessionManager,
    private val repo: MediaRepository,
    private val scope: CoroutineScope,
) {
    private val lock = Mutex()
    private val prefs = context.getSharedPreferences("tv_home", Context.MODE_PRIVATE)
    private var pending: Job? = null

    /** Fetches Continue Watching and Next Up, then updates the home screen (after [delayMs]). */
    fun refresh(delayMs: Long = 0) {
        pending?.cancel()
        pending = scope.launch(Dispatchers.IO) {
            delay(delayMs)
            runCatching {
                val resume = repo.continueWatching(limit = 12)
                val next = repo.nextUp(limit = 12)
                update(resume, next)
            }.onFailure { Log.w(TAG, "couldn't refresh home screen rows", it) }
        }
    }

    /** Updates the home screen from rows that were already fetched (Shieldfin's own Home). */
    fun update(resume: List<BaseItemDto>, next: List<BaseItemDto>) {
        val session = sessions.current ?: return
        scope.launch(Dispatchers.IO) {
            lock.withLock {
                runCatching { syncWatchNext(session.api, resume, next) }.onFailure { Log.w(TAG, "Play Next sync failed", it) }
                runCatching { syncChannel(session.api, (resume + next).distinctBy { it.id }) }.onFailure { Log.w(TAG, "channel sync failed", it) }
            }
        }
    }

    /** Signed out: take everything off the home screen. */
    fun clear() {
        scope.launch(Dispatchers.IO) {
            lock.withLock {
                runCatching { ownWatchNext().forEach { (_, row) -> deleteWatchNext(row.id) } }
                runCatching { channelId()?.let { id -> clearChannel(id) } }
            }
        }
    }

    // ---- Play Next ----

    private data class Row(val id: Long, val browsable: Boolean)

    @SuppressLint("RestrictedApi")
    private fun ownWatchNext(): Map<String, Row> {
        val out = mutableMapOf<String, Row>()
        context.contentResolver.query(TvContractCompat.WatchNextPrograms.CONTENT_URI, WatchNextProgram.PROJECTION, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val p = WatchNextProgram.fromCursor(c)
                val key = p.internalProviderId ?: continue
                out[key] = Row(p.id, p.isBrowsable)
            }
        }
        return out
    }

    private fun deleteWatchNext(id: Long) {
        context.contentResolver.delete(TvContractCompat.buildWatchNextProgramUri(id), null, null)
    }

    private fun syncWatchNext(api: ApiClient, resume: List<BaseItemDto>, next: List<BaseItemDto>) {
        val wanted = (resume.map { it to TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE } +
            next.map { it to TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_NEXT })
            .distinctBy { it.first.id }
        val existing = ownWatchNext()
        val keep = mutableSetOf<String>()
        for ((item, type) in wanted) {
            val key = item.id.toString()
            keep += key
            val row = existing[key]
            // The user removed it from Play Next: leave it removed.
            if (row != null && !row.browsable) continue
            val program = watchNextProgram(api, item, type)
            if (row == null) {
                context.contentResolver.insert(TvContractCompat.WatchNextPrograms.CONTENT_URI, program.toContentValues())
            } else {
                context.contentResolver.update(TvContractCompat.buildWatchNextProgramUri(row.id), program.toContentValues(), null, null)
            }
        }
        existing.filterKeys { it !in keep }.values.forEach { deleteWatchNext(it.id) }
    }

    @SuppressLint("RestrictedApi")
    private fun watchNextProgram(api: ApiClient, item: BaseItemDto, type: Int): WatchNextProgram {
        val b = WatchNextProgram.Builder()
            .setWatchNextType(type)
            .setInternalProviderId(item.id.toString())
            .setLastEngagementTimeUtcMillis(lastEngaged(item))
            .setIntentUri(playUri(item))
        fill(b, api, item)
        item.runTimeTicks?.let { b.setDurationMillis((it / 10_000).toInt()) }
        val position = item.resumePositionMs
        if (type == TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE && position > 0) {
            b.setLastPlaybackPositionMillis(position.toInt())
        }
        return b.build()
    }

    private fun lastEngaged(item: BaseItemDto): Long =
        item.userData?.lastPlayedDate?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli()
            ?: System.currentTimeMillis()

    // ---- The Shieldfin channel ----

    private fun clearChannel(id: Long) {
        context.contentResolver.delete(TvContractCompat.buildPreviewProgramsUriForChannel(id), null, null)
    }

    private fun channelId(): Long? = prefs.getLong(KEY_CHANNEL, -1L).takeIf { it > 0 }

    private fun ensureChannel(): Long {
        val helper = PreviewChannelHelper(context)
        channelId()?.let { id -> if (helper.getPreviewChannel(id) != null) return id }
        val logo = BitmapFactory.decodeResource(context.resources, R.mipmap.ic_launcher)
        val channel = PreviewChannel.Builder()
            .setDisplayName("Shieldfin")
            .setDescription("Continue watching and next up")
            .setAppLinkIntentUri("shieldfin://home".toUri())
            .setLogo(logo)
            .build()
        val id = helper.publishDefaultChannel(channel)
        prefs.edit().putLong(KEY_CHANNEL, id).apply()
        runCatching { ChannelLogoUtils.storeChannelLogo(context, id, logo) }
        return id
    }

    @SuppressLint("RestrictedApi")
    private fun syncChannel(api: ApiClient, items: List<BaseItemDto>) {
        if (items.isEmpty()) {
            channelId()?.let { clearChannel(it) }
            return
        }
        val id = ensureChannel()
        val helper = PreviewChannelHelper(context)
        clearChannel(id)
        items.forEachIndexed { i, item ->
            val b = PreviewProgram.Builder()
                .setChannelId(id)
                .setInternalProviderId(item.id.toString())
                .setIntentUri(playUri(item))
                .setWeight(items.size - i)
            fill(b, api, item)
            item.runTimeTicks?.let { b.setDurationMillis((it / 10_000).toInt()) }
            item.resumePositionMs.takeIf { it > 0 }?.let { b.setLastPlaybackPositionMillis(it.toInt()) }
            helper.publishPreviewProgram(b.build())
        }
    }

    // ---- Shared ----

    @SuppressLint("RestrictedApi")
    private fun fill(b: androidx.tvprovider.media.tv.BasePreviewProgram.Builder<*>, api: ApiClient, item: BaseItemDto) {
        val episode = item.type == BaseItemKind.EPISODE
        b.setType(if (episode) TvContractCompat.PreviewPrograms.TYPE_TV_EPISODE else TvContractCompat.PreviewPrograms.TYPE_MOVIE)
            .setTitle(if (episode) item.seriesName ?: item.name else item.name)
            .setDescription(item.overview?.take(300))
            .setPosterArtAspectRatio(TvContractCompat.PreviewPrograms.ASPECT_RATIO_16_9)
        if (episode) {
            item.name?.let { b.setEpisodeTitle(it) }
            item.indexNumber?.let { b.setEpisodeNumber(it) }
            item.parentIndexNumber?.let { b.setSeasonNumber(it) }
        }
        item.productionYear?.let { b.setReleaseDate(it.toString()) }
        Images.landscape(item)?.let { b.setPosterArtUri(Images.url(api, it, width = 640, height = 360).toUri()) }
    }

    private fun playUri(item: BaseItemDto): Uri = "shieldfin://play/${item.id}".toUri()

    private companion object {
        const val TAG = "ShieldfinHomeRows"
        const val KEY_CHANNEL = "channel_id"
    }
}
