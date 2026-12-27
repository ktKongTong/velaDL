package dev.koft.veladl.ui.screens.search

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val DATE_TIME_FULL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

fun formatPublishedDateTime(
    epochMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): String = Instant.ofEpochMilli(epochMs).atZone(zoneId).format(DATE_TIME_FULL)
