package com.dailybriefing.app

import com.dailybriefing.app.worker.BriefingSyncWorker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class BriefingSyncWorkerWindowTest {

    private val beijing = ZoneId.of("Asia/Shanghai")

    @Test
    fun expectedEditionIdForWindow_switchesAt1400BeijingTime() {
        val morning = ZonedDateTime.of(2026, 12, 14, 8, 25, 0, 0, beijing)
        val noon = ZonedDateTime.of(2026, 12, 14, 13, 59, 0, 0, beijing)
        val afternoon = ZonedDateTime.of(2026, 12, 14, 14, 0, 0, 0, beijing)
        val evening = ZonedDateTime.of(2026, 12, 14, 18, 35, 0, 0, beijing)

        assertEquals("2026-12-14-morning", BriefingSyncWorker.expectedEditionIdForWindow(morning))
        assertEquals("2026-12-14-morning", BriefingSyncWorker.expectedEditionIdForWindow(noon))
        assertEquals("2026-12-14-evening", BriefingSyncWorker.expectedEditionIdForWindow(afternoon))
        assertEquals("2026-12-14-evening", BriefingSyncWorker.expectedEditionIdForWindow(evening))
    }

    @Test
    fun computeNextWindowDelayMs_targetsNextScheduledEditionWindow() {
        // 08:10 -> 08:20 (10 min = 600,000 ms)
        val beforeMorning = ZonedDateTime.of(2026, 12, 14, 8, 10, 0, 0, beijing)
        val delay1 = BriefingSyncWorker.computeNextWindowDelayMs(beforeMorning)
        assertNotNull(delay1)
        assertEquals(10 * 60_000L, delay1)

        // 08:20 -> skips 08:20 (within 2 min), targets 08:35 (15 min = 900,000 ms)
        val atMorningFirst = ZonedDateTime.of(2026, 12, 14, 8, 20, 0, 0, beijing)
        val delay2 = BriefingSyncWorker.computeNextWindowDelayMs(atMorningFirst)
        assertEquals(15 * 60_000L, delay2)

        // 19:00 -> rolls over to next day 08:20 (13h 20m = 800 min)
        val afterEvening = ZonedDateTime.of(2026, 12, 14, 19, 0, 0, 0, beijing)
        val delay3 = BriefingSyncWorker.computeNextWindowDelayMs(afterEvening)
        assertEquals(800 * 60_000L, delay3)
    }
}
