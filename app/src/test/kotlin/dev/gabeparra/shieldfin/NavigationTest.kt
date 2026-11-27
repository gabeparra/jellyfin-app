package dev.gabeparra.shieldfin

import dev.gabeparra.shieldfin.ui.nav.DetailsKey
import dev.gabeparra.shieldfin.ui.nav.MainKey
import dev.gabeparra.shieldfin.ui.nav.PlayerKey
import dev.gabeparra.shieldfin.ui.nav.withoutStalePlayers
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationTest {
    private val now = 42L
    private val before = 7L

    @Test
    fun playerFromThisRunIsKept() {
        val stack = listOf(MainKey, DetailsKey("a"), PlayerKey("a", processId = now))
        assertEquals(stack, withoutStalePlayers(stack, now))
    }

    @Test
    fun restoredPlayerOverItsDetailsPageIsDropped() {
        val stack = listOf(MainKey, DetailsKey("a"), PlayerKey("a", processId = before))
        assertEquals(listOf(MainKey, DetailsKey("a")), withoutStalePlayers(stack, now))
    }

    @Test
    fun restoredPlayerFromHomeBecomesDetailsPage() {
        // Next Up on Home plays directly, so there's no details page under the player.
        val stack = listOf(MainKey, PlayerKey("ep2", startMs = 0, processId = before))
        assertEquals(listOf(MainKey, DetailsKey("ep2")), withoutStalePlayers(stack, now))
    }

    @Test
    fun processIdSurvivesSaving() {
        // If the default weren't written out, a restored key would read back the new
        // run's id and look fresh, and the old episode would start playing again.
        val key = PlayerKey("a", processId = before)
        val json = Json.encodeToString(PlayerKey.serializer(), key)
        assertTrue(json, "processId" in json)
        assertEquals(key, Json.decodeFromString(PlayerKey.serializer(), json))
        val fresh = Json.encodeToString(PlayerKey.serializer(), PlayerKey("b"))
        assertTrue(fresh, "processId" in fresh)
    }
}
