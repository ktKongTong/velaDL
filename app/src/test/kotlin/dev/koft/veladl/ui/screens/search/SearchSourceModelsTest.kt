package dev.koft.veladl.ui.screens.search

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class SearchSourceModelsTest {

    @Test
    fun formatPublishedDateTime_formatsInGivenZone() {
        val zone = ZoneId.of("Asia/Shanghai")
        val epochMs = ZonedDateTime.of(2026, 12, 21, 20, 55, 0, 0, zone).toInstant().toEpochMilli()

        assertEquals("2026-12-21 20:55", formatPublishedDateTime(epochMs, zone))
    }
}
