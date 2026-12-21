package com.scalemind.core.ai

import com.scalemind.core.ai.proactive.AppCluster
import com.scalemind.core.ai.proactive.ClusterEventPolicy
import com.scalemind.core.ai.proactive.ProactiveEvent
import com.scalemind.core.ai.proactive.ThermalLevel
import com.scalemind.core.ai.snapshot.SnapshotMetadataCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClusterEventPolicyTest {

    @Test
    fun pricePredictionIsStrictlyIsolatedToCommerce() {
        val placed = ProactiveEvent.ObjectPlaced(
            weightGrams = 250f,
            tempCelsius = 26f,
            priceMatches = emptyList(),
            containerContext = null,
        )
        assertTrue(ClusterEventPolicy.isEventAllowed(AppCluster.COMMERCE, placed))
        assertFalse(ClusterEventPolicy.isEventAllowed(AppCluster.COCKPIT, placed))
        assertFalse(ClusterEventPolicy.isEventAllowed(AppCluster.LIBRARY, placed))
        assertFalse(ClusterEventPolicy.isEventAllowed(AppCluster.ASSISTANT, placed))

        assertTrue(ClusterEventPolicy.isCardAllowed(AppCluster.COMMERCE, "PRICE", isCritical = false))
        assertTrue(ClusterEventPolicy.isCardAllowed(AppCluster.COMMERCE, "UNKNOWN_ITEM", isCritical = false))
        assertFalse(ClusterEventPolicy.isCardAllowed(AppCluster.COCKPIT, "PRICE", isCritical = false))
        assertFalse(ClusterEventPolicy.isCardAllowed(AppCluster.LIBRARY, "PRICE", isCritical = false))
        assertFalse(ClusterEventPolicy.isCardAllowed(AppCluster.ASSISTANT, "PRICE", isCritical = false))
        assertFalse(ClusterEventPolicy.isCardAllowed(AppCluster.ASSISTANT, "UNKNOWN_ITEM", isCritical = false))
    }

    @Test
    fun criticalThermalAlertAlwaysCrossesEveryCluster() {
        val critical = ProactiveEvent.ThermalChange(
            tempCelsius = 78f,
            thresholdC = 60f,
            level = ThermalLevel.CRITICAL,
            rateCs = 1.2f,
        )
        AppCluster.entries.forEach { cluster ->
            assertTrue(
                "Critical thermal must be allowed on $cluster",
                ClusterEventPolicy.isEventAllowed(cluster, critical),
            )
            assertTrue(
                "Critical card must be allowed on $cluster",
                ClusterEventPolicy.isCardAllowed(cluster, "THERMAL", isCritical = true),
            )
        }
    }

    @Test
    fun driftAndRecipeAndLibraryRespectClusterBoundaries() {
        val drift = ProactiveEvent.ZeroDriftWarning(1.2f)
        assertTrue(ClusterEventPolicy.isEventAllowed(AppCluster.COCKPIT, drift))
        assertTrue(ClusterEventPolicy.isEventAllowed(AppCluster.ASSISTANT, drift))
        assertFalse(ClusterEventPolicy.isEventAllowed(AppCluster.COMMERCE, drift))
        assertFalse(ClusterEventPolicy.isEventAllowed(AppCluster.LIBRARY, drift))

        val recipe = ProactiveEvent.RecipeHint(title = "Bloom", body = "Pour 45g")
        assertTrue(ClusterEventPolicy.isEventAllowed(AppCluster.ASSISTANT, recipe))
        assertFalse(ClusterEventPolicy.isEventAllowed(AppCluster.COCKPIT, recipe))
        assertFalse(ClusterEventPolicy.isEventAllowed(AppCluster.COMMERCE, recipe))
        assertFalse(ClusterEventPolicy.isEventAllowed(AppCluster.LIBRARY, recipe))

        // Library blocks non-critical telemetry beeps and popups
        assertFalse(ClusterEventPolicy.shouldPlayTelemetryBeep(AppCluster.LIBRARY))
        assertTrue(ClusterEventPolicy.shouldPlayTelemetryBeep(AppCluster.COCKPIT))
        assertTrue(ClusterEventPolicy.shouldPlayTelemetryBeep(AppCluster.COMMERCE))
        assertTrue(ClusterEventPolicy.shouldPlayTelemetryBeep(AppCluster.ASSISTANT))
    }

    @Test
    fun snapshotMetadataCodecRoundTripsAndHandlesLegacyNotesSafely() {
        assertEquals("01:23.4", SnapshotMetadataCodec.formatTimer(83_400L))
        assertEquals("01:02:03", SnapshotMetadataCodec.formatTimer(3_723_000L))

        val encoded = SnapshotMetadataCodec.encode(
            timerMs = 83_400L,
            flowRateGs = 1.85f,
            unitSymbol = "g",
            vesselName = "Server V60",
            plainNote = "Bloom Gayo",
        )
        val decoded = SnapshotMetadataCodec.decode(encoded)
        assertEquals(83_400L, decoded.timerMs)
        assertEquals("01:23.4", decoded.timerFormatted)
        assertEquals(1.85f, decoded.flowRateGs!!, 0.001f)
        assertEquals("g", decoded.unitSymbol)
        assertEquals("Server V60", decoded.vesselName)
        assertEquals("Bloom Gayo", decoded.plainNote)

        // Legacy plain text note remains intact
        val legacy = SnapshotMetadataCodec.decode("Manual measurement")
        assertNull(legacy.timerMs)
        assertNull(legacy.timerFormatted)
        assertNull(legacy.flowRateGs)
        assertEquals("Manual measurement", legacy.plainNote)

        // Empty note
        val empty = SnapshotMetadataCodec.decode("")
        assertNull(empty.timerFormatted)
        assertEquals("", empty.plainNote)
    }
}
