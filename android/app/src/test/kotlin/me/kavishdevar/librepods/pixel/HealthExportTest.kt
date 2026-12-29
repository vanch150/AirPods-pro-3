package me.kavishdevar.librepods.pixel

import java.time.ZoneOffset
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import me.kavishdevar.librepods.core.data.heartrate.HeartRateSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthExportTest {
    private val begin = Instant.fromEpochSeconds(1_800_000_000)

    @Test
    fun `a minute of pulse is one record with every reading inside`() {
        val samples = (0..60).map { HeartRateSample(60 + it, begin + it.seconds) }.shuffled()
        val record = HealthExport.recordOf(samples, ZoneOffset.ofHours(3))
        assertEquals(61, record.samples.size)
        assertEquals(60L, record.samples.first().beatsPerMinute)
        assertEquals(120L, record.samples.last().beatsPerMinute)
        assertTrue(record.samples.none { it.time < record.startTime || it.time > record.endTime })
        assertEquals(ZoneOffset.ofHours(3), record.startZoneOffset)
    }

    @Test
    fun `a single reading is a valid record too`() {
        val record = HealthExport.recordOf(listOf(HeartRateSample(72, begin)))
        assertTrue(record.startTime < record.endTime)
        assertFalse(record.samples.isEmpty())
    }
}
