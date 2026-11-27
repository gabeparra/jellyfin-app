package dev.gabeparra.shieldfin.data

import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

const val TICKS_PER_MS = 10_000L

fun Long.ticksToMs(): Long = this / TICKS_PER_MS
fun Long.msToTicks(): Long = this * TICKS_PER_MS

/** Watched fraction for a progress bar, or null when there's nothing to show. */
val BaseItemDto.progress: Float?
    get() {
        // A guide programme: how far through it is right now.
        if (type == BaseItemKind.PROGRAM) {
            val s = startDate?.atZone(java.time.ZoneId.systemDefault())?.toInstant() ?: return null
            val e = endDate?.atZone(java.time.ZoneId.systemDefault())?.toInstant() ?: return null
            val total = (e.toEpochMilli() - s.toEpochMilli()).coerceAtLeast(1)
            return ((System.currentTimeMillis() - s.toEpochMilli()).toFloat() / total).coerceIn(0f, 1f)
        }
        val data = userData ?: return null
        if (data.played) return null
        val pct = data.playedPercentage ?: return null
        return if (pct > 0.5) (pct / 100.0).toFloat().coerceIn(0f, 1f) else null
    }

val BaseItemDto.resumePositionMs: Long
    get() = userData?.playbackPositionTicks?.ticksToMs() ?: 0L

val BaseItemDto.isPlayed: Boolean get() = userData?.played == true

val BaseItemDto.unplayedCount: Int? get() = userData?.unplayedItemCount?.takeIf { it > 0 }

/** "1h 52m", "47m". */
fun formatDuration(ms: Long): String {
    val totalMinutes = (ms / 60_000.0).roundToInt()
    val h = totalMinutes / 60
    val m = totalMinutes % 60
    return when {
        h > 0 && m > 0 -> "${h}h ${m}m"
        h > 0 -> "${h}h"
        else -> "${m}m"
    }
}

/** "1:02:05" or "42:07", for the player's clock. */
fun formatClock(ms: Long): String {
    val s = (ms.coerceAtLeast(0) / 1000).toInt()
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

val BaseItemDto.runtimeMs: Long? get() = runTimeTicks?.ticksToMs()?.takeIf { it > 0 }

/** "Ends at 10:42 PM" for what's left of the item if started now. */
fun endsAtText(remainingMs: Long): String {
    val end = LocalTime.now().plusSeconds(remainingMs / 1000)
    return "Ends at " + end.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
}

/** "S2 · E5" (or "S2 · E5–6" for a double episode). */
val BaseItemDto.episodeCode: String?
    get() {
        val season = parentIndexNumber ?: return null
        val episode = indexNumber ?: return null
        val end = indexNumberEnd?.let { "–$it" } ?: ""
        return "S$season · E$episode$end"
    }

/** The line under a card: what this is, in a few words. */
val BaseItemDto.cardTitle: String
    get() = when (type) {
        BaseItemKind.EPISODE -> seriesName ?: name.orEmpty()
        else -> name.orEmpty()
    }

val BaseItemDto.cardSubtitle: String?
    get() = when (type) {
        BaseItemKind.PROGRAM -> listOfNotNull(channelName, endDate?.let { end ->
            val left = java.time.Duration.between(java.time.Instant.now(), end.atZone(java.time.ZoneId.systemDefault()).toInstant()).toMinutes()
            if (left > 0) "$left min left" else null
        }).joinToString(" · ")
        BaseItemKind.EPISODE -> listOfNotNull(episodeCode, name).joinToString(" · ")
        BaseItemKind.SERIES -> yearRange
        BaseItemKind.SEASON -> childCount?.let { "$it episodes" }
        else -> productionYear?.toString()
    }

val BaseItemDto.yearRange: String?
    get() {
        val start = productionYear ?: return null
        if (type != BaseItemKind.SERIES) return start.toString()
        val end = endDate?.year
        return when {
            status == "Continuing" -> "$start–"
            end != null && end != start -> "$start–$end"
            else -> start.toString()
        }
    }

/** The metadata line in the hero and on detail pages: "2019 · PG-13 · 2h 12m · ★ 7.8". */
fun BaseItemDto.metaLine(): List<String> = buildList {
    if (type == BaseItemKind.EPISODE) episodeCode?.let(::add)
    yearRange?.let(::add)
    officialRating?.let(::add)
    if (type != BaseItemKind.SERIES) runtimeMs?.let { add(formatDuration(it)) }
    if (type == BaseItemKind.SERIES) childCount?.let { add(if (it == 1) "1 season" else "$it seasons") }
    communityRating?.let { add("★ %.1f".format(it)) }
}
