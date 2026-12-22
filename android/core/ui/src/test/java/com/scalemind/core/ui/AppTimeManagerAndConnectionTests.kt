package com.scalemind.core.ui

import com.scalemind.core.ui.connection.ConnectionAlertKind
import com.scalemind.core.ui.connection.ConnectionAlertTracker
import com.scalemind.core.ui.connection.ConnectionSnapshot
import com.scalemind.core.ui.connection.ConnectionSnapshotStatus
import com.scalemind.core.ui.time.AppTimeConfig
import com.scalemind.core.ui.time.AppTimeManager
import com.scalemind.core.ui.time.HeaderClockMode
import com.scalemind.core.ui.time.TimeZoneMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class AppTimeManagerAndConnectionTests {

    @Test
    fun resolveTimeZone_honorsAutoWibWitaWitUtcAndManualOffset() {
        val sampleUtcMs = 1797903900000L // 2026-12-22 01:45:00 UTC

        assertEquals(1, AppTimeManager.hourOfDay(sampleUtcMs, AppTimeConfig(TimeZoneMode.UTC)))
        assertEquals(8, AppTimeManager.hourOfDay(sampleUtcMs, AppTimeConfig(TimeZoneMode.WIB)))
        assertEquals(9, AppTimeManager.hourOfDay(sampleUtcMs, AppTimeConfig(TimeZoneMode.WITA)))
        assertEquals(10, AppTimeManager.hourOfDay(sampleUtcMs, AppTimeConfig(TimeZoneMode.WIT)))
        assertEquals(
            4,
            AppTimeManager.hourOfDay(
                sampleUtcMs,
                AppTimeConfig(timeZoneMode = TimeZoneMode.MANUAL_OFFSET, manualOffsetMinutes = 180),
            ),
        )
        assertEquals(
            "UTC+07:00",
            AppTimeManager.formatOffsetLabel(AppTimeManager.resolveTimeZone(TimeZoneMode.WIB), sampleUtcMs),
        )
        assertEquals(
            "UTC-05:00",
            AppTimeManager.formatOffsetLabel(
                AppTimeManager.resolveTimeZone(TimeZoneMode.MANUAL_OFFSET, -300),
                sampleUtcMs,
            ),
        )
    }

    @Test
    fun formatHeaderClock_supportsOffTimeOnlyDateTimeAnd12h24h() {
        val sampleUtcMs = 1797903937000L // 2026-12-22 01:45:37 UTC -> 08:45:37 WIB

        assertEquals(
            "",
            AppTimeManager.formatHeaderClock(
                sampleUtcMs,
                Locale.US,
                AppTimeConfig(TimeZoneMode.WIB, headerClockMode = HeaderClockMode.OFF),
            ),
        )
        assertEquals(
            "08:45",
            AppTimeManager.formatHeaderClock(
                sampleUtcMs,
                Locale.US,
                AppTimeConfig(TimeZoneMode.WIB, use24Hour = true, showSeconds = false, headerClockMode = HeaderClockMode.TIME_ONLY),
            ),
        )
        assertEquals(
            "08:45:37",
            AppTimeManager.formatHeaderClock(
                sampleUtcMs,
                Locale.US,
                AppTimeConfig(TimeZoneMode.WIB, use24Hour = true, showSeconds = true, headerClockMode = HeaderClockMode.TIME_ONLY),
            ),
        )
        val dt = AppTimeManager.formatHeaderClock(
            sampleUtcMs,
            Locale.US,
            AppTimeConfig(TimeZoneMode.WIB, use24Hour = false, showSeconds = false, headerClockMode = HeaderClockMode.DATE_TIME),
        )
        assertTrue(dt.contains("22"))
        assertTrue(dt.contains("08:45"))
        assertTrue(dt.contains("AM"))
    }

    @Test
    fun formatAiTimeAnchor_includesZoneAbbreviationAndUtcOffset() {
        val sampleUtcMs = 1797903900000L // 2026-12-22 08:45 WIB
        val anchor = AppTimeManager.formatAiTimeAnchor(
            sampleUtcMs,
            Locale.US,
            AppTimeConfig(timeZoneMode = TimeZoneMode.WIB, use24Hour = true),
        )
        assertTrue(anchor.contains("08:45"))
        assertTrue(anchor.contains("WIB"))
        assertTrue(anchor.contains("UTC+07:00"))
    }

    @Test
    fun connectionAlertTracker_emitsConnectedAndAutoDismisses() {
        val tracker = ConnectionAlertTracker()
        assertNull(tracker.onSnapshot(ConnectionSnapshot(ConnectionSnapshotStatus.DISCONNECTED), 1_000L))

        val conn = tracker.onSnapshot(
            ConnectionSnapshot(
                status = ConnectionSnapshotStatus.CONNECTED,
                deviceName = "SmartScale-Pro",
                modeLabel = "SPP",
            ),
            2_000L,
        )
        assertNotNull(conn)
        assertEquals(ConnectionAlertKind.CONNECTED, conn!!.kind)
        assertTrue(conn.shouldBeepConnected)
        assertEquals(ConnectionAlertTracker.CONNECTED_AUTO_DISMISS_MS, conn.autoDismissMs)
    }

    @Test
    fun connectionAlertTracker_emitsLinkLostOnUnexpectedDropWithCooldown() {
        val tracker = ConnectionAlertTracker()
        tracker.onSnapshot(ConnectionSnapshot(ConnectionSnapshotStatus.DISCONNECTED), 0L)
        tracker.onSnapshot(
            ConnectionSnapshot(ConnectionSnapshotStatus.CONNECTED, deviceName = "SmartScale-Pro"),
            1_000L,
        )

        val dropped = tracker.onSnapshot(ConnectionSnapshot(ConnectionSnapshotStatus.DISCONNECTED), 2_000L)
        assertNotNull(dropped)
        assertEquals(ConnectionAlertKind.LINK_LOST, dropped!!.kind)
        assertTrue(dropped.shouldBeepLinkLost)

        // Rapid second drop within cooldown suppresses duplicate beep
        tracker.onSnapshot(
            ConnectionSnapshot(ConnectionSnapshotStatus.CONNECTED, deviceName = "SmartScale-Pro"),
            2_500L,
        )
        val droppedAgain = tracker.onSnapshot(ConnectionSnapshot(ConnectionSnapshotStatus.DISCONNECTED), 3_000L)
        assertNotNull(droppedAgain)
        assertFalse(droppedAgain!!.shouldBeepLinkLost)
    }

    @Test
    fun connectionAlertTracker_detectsStreamStaleAndRecoversSilently() {
        val tracker = ConnectionAlertTracker()
        tracker.onSnapshot(ConnectionSnapshot(ConnectionSnapshotStatus.DISCONNECTED), 0L)
        tracker.onSnapshot(
            ConnectionSnapshot(ConnectionSnapshotStatus.CONNECTED, deviceName = "SmartScale-Pro"),
            1_000L,
        )

        val stale = tracker.onSnapshot(
            ConnectionSnapshot(ConnectionSnapshotStatus.CONNECTED, deviceName = "SmartScale-Pro", isStreamStale = true),
            5_000L,
        )
        assertNotNull(stale)
        assertEquals(ConnectionAlertKind.STREAM_STALE, stale!!.kind)
        assertTrue(stale.shouldBeepStale)

        val recovered = tracker.onSnapshot(
            ConnectionSnapshot(ConnectionSnapshotStatus.CONNECTED, deviceName = "SmartScale-Pro", isStreamStale = false),
            7_000L,
        )
        assertNotNull(recovered)
        assertEquals(ConnectionAlertKind.NONE, recovered!!.kind)
    }

    @Test
    fun connectionAlertTracker_handlesBtDisabledAndManualDisconnect() {
        val tracker = ConnectionAlertTracker()
        tracker.onSnapshot(ConnectionSnapshot(ConnectionSnapshotStatus.DISCONNECTED), 0L)
        tracker.onSnapshot(
            ConnectionSnapshot(ConnectionSnapshotStatus.CONNECTED, deviceName = "SmartScale-Pro"),
            1_000L,
        )

        tracker.markManualDisconnect()
        val manual = tracker.onSnapshot(ConnectionSnapshot(ConnectionSnapshotStatus.DISCONNECTED), 2_000L)
        assertNotNull(manual)
        assertEquals(ConnectionAlertKind.NONE, manual!!.kind)

        val btOff = tracker.onSnapshot(
            ConnectionSnapshot(ConnectionSnapshotStatus.ERROR, errorCode = "BT_DISABLED"),
            4_000L,
        )
        assertNotNull(btOff)
        assertEquals(ConnectionAlertKind.ERROR_BT_OFF, btOff!!.kind)
    }
}
