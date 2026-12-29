package me.kavishdevar.librepods.pixel

import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.cbor.Cbor
import kotlinx.serialization.Serializable
import kotlinx.serialization.ExperimentalSerializationApi
import me.kavishdevar.librepods.core.data.heartrate.HeartRateSample
import me.kavishdevar.librepods.core.devices.switchValueToSend
import me.kavishdevar.librepods.presentation.widgets.HeartSummary
import me.kavishdevar.librepods.presentation.widgets.WidgetBattery
import me.kavishdevar.librepods.presentation.widgets.WidgetConnection
import me.kavishdevar.librepods.presentation.widgets.WidgetSnapshot
import me.kavishdevar.librepods.presentation.widgets.withRemembered
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Instant

@OptIn(ExperimentalSerializationApi::class)
class WidgetsAndPresetsTest {

    @Test
    fun savedSwitch_isSentOnlyWhenTheAirPodsDisagree() {
        val on = 0x01.toByte()
        val off = 0x02.toByte()
        assertEquals(on, switchValueToSend(saved = true, reported = off))
        assertEquals(off, switchValueToSend(saved = false, reported = on))
        assertNull(switchValueToSend(saved = true, reported = on))
        assertNull(switchValueToSend(saved = false, reported = off))
        assertNull(switchValueToSend(saved = null, reported = on))
        assertNull(switchValueToSend(saved = true, reported = null))
    }

    @Test
    fun activePreset_followsTheRealStateOfTheAirPods() {
        assertEquals(ListeningPreset.STREET, ListeningPreset.active(4, 30, true, null))
        assertNull("another strength is not the preset", ListeningPreset.active(4, 60, true, "street"))
        assertEquals(ListeningPreset.HOME, ListeningPreset.active(3, 50, false, "transit"))
        assertEquals(ListeningPreset.TALK, ListeningPreset.active(3, 50, true, "talk"))
        assertEquals("it does not care about conversation", ListeningPreset.HOME, ListeningPreset.active(3, 50, true, "home"))
        assertNull(ListeningPreset.active(1, 50, false, "focus"))
    }

    @Test
    fun activePreset_usesTheLastChoiceOnlyBetweenEqualOnes() {
        assertEquals(ListeningPreset.TRANSIT, ListeningPreset.active(2, 50, false, "transit"))
        assertEquals(ListeningPreset.FOCUS, ListeningPreset.active(2, 50, false, "focus"))
        assertEquals(ListeningPreset.TRANSIT, ListeningPreset.active(2, 50, false, null))
    }

    @Test
    fun presets_giveTheUsersOwnConversationSettingBack() {
        fun after(on: Boolean, vararg presets: ListeningPreset): Boolean {
            var isOn = on
            var before: Boolean? = null
            presets.forEach { preset ->
                val (value, remembered) = ListeningPreset.borrow(preset.conversationAwareness, isOn, before, ListeningPreset.conversations)
                value?.let { isOn = it }
                before = remembered
            }
            return isOn
        }
        // Whoever has it on never loses it, whatever presets are tapped
        ListeningPreset.entries.forEach { first ->
            ListeningPreset.entries.forEach { second -> assertTrue("$first, $second", after(true, first, second)) }
        }
        // Whoever has it off gets it only for as long as a preset needs it
        assertTrue(after(false, ListeningPreset.TALK))
        assertTrue(after(false, ListeningPreset.TALK, ListeningPreset.STREET))
        assertFalse(after(false, ListeningPreset.TALK, ListeningPreset.STREET, ListeningPreset.HOME))
        assertFalse(after(false, ListeningPreset.TRANSIT, ListeningPreset.FOCUS))
    }

    @Test
    fun presets_giveTheAdaptiveStrengthBackUnlessTheUserChangedIt() {
        val ofPresets = ListeningPreset.strengths
        val street = ListeningPreset.STREET.adaptiveStrength!!
        assertEquals(street to 100, ListeningPreset.borrow(street, 100, null, ofPresets))
        assertEquals("the next preset", 100 to null, ListeningPreset.borrow(null, street, 100, ofPresets))
        assertEquals("the same preset again", null to 100, ListeningPreset.borrow(street, street, 100, ofPresets))
        assertEquals("changed by hand", null to null, ListeningPreset.borrow(null, 70, 100, ofPresets))
        assertEquals("changed by hand, then the preset", street to 70, ListeningPreset.borrow(street, 70, 100, ofPresets))
    }

    /** The settings of alpha.12, with the options that are gone now. */
    @Serializable
    private data class OldConfig(
        val qsPanelTileOpensSheet: Boolean = true,
        val panelTileAction: PanelTileAction? = null,
        val shadeNotificationEnabled: Boolean = true,
        val shadeNotificationToggles: Boolean = true,
        val lowBatteryThreshold: Int = 27
    )

    @Test
    fun settingsFromOlderVersions_areReadAndTheNotificationGoesAway() {
        val cbor = Cbor {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
        val config = cbor.decodeFromByteArray<PixelConfig>(cbor.encodeToByteArray(OldConfig()))
        assertEquals(27, config.lowBatteryThreshold)
        assertEquals(PanelTileAction.CYCLE, config.effectivePanelTileAction)
        assertFalse(config.notificationPanel)

        val chosen = cbor.encodeToByteArray(OldConfig(panelTileAction = PanelTileAction.PANEL))
        assertEquals(PanelTileAction.PANEL, cbor.decodeFromByteArray<PixelConfig>(chosen).effectivePanelTileAction)
    }

    private val connected = WidgetSnapshot(
        mac = "AA",
        connection = WidgetConnection.CONNECTED,
        left = WidgetBattery(80, charging = true),
        right = WidgetBattery(60),
        mode = 2,
        conversation = true
    )

    @Test
    fun widget_keepsTheLastDataAfterADisconnect() {
        val shown = WidgetSnapshot(mac = "AA").withRemembered(connected, controlsReported = false)
        assertEquals(WidgetBattery(80, charging = false, stale = true), shown.left)
        assertEquals(WidgetBattery(60, stale = true), shown.right)
        assertNull(shown.case)
        assertEquals(2, shown.mode)
        assertTrue(shown.conversation)
        assertFalse(shown.isConnected)
        assertEquals(60, shown.lowestBud?.level)
    }

    @Test
    fun widget_prefersWhatTheAirPodsReportNow() {
        val shown = WidgetSnapshot(mac = "AA", connection = WidgetConnection.CONNECTED, left = WidgetBattery(75), mode = 3)
            .withRemembered(connected, controlsReported = true)
        assertEquals(WidgetBattery(75), shown.left)
        assertEquals(3, shown.mode)
        assertFalse(shown.conversation)
    }

    @Test
    fun widget_neverMixesTwoPairsOfAirPods() {
        val other = WidgetSnapshot(mac = "BB")
        assertEquals(other, other.withRemembered(connected, controlsReported = false))
    }

    private fun sample(second: Long, bpm: Int) = HeartRateSample(bpm, Instant.fromEpochSeconds(1_766_000_000L + second))

    @Test
    fun heartSummary_coversTheLastHourAndBreaksTheLineAtPauses() {
        val samples = (0L..60L).map { sample(it, 70) } +          // more than an hour before the last one
            (4_000L..4_300L step 10).map { sample(it, 100) } +
            (6_000L..6_300L step 10).map { sample(it, 120) }
        val heart = HeartSummary.of(samples) { "t" }!!
        assertEquals(120, heart.last)
        assertEquals(100, heart.min)
        assertEquals(110, heart.average)
        assertEquals(120, heart.max)
        assertEquals(2, heart.lines.size)
        assertEquals(1f, heart.lines.last().last().at, 0.02f)
        assertTrue(heart.lines.flatten().zipWithNext().all { (a, b) -> a.at < b.at })
    }

    @Test
    fun heartSummary_ignoresReadingsWithoutContact() {
        assertNull(HeartSummary.of(listOf(sample(0, 0))) { "t" })
        assertEquals(66, HeartSummary.of(listOf(sample(0, 66), sample(1, 0))) { "t" }?.last)
    }
}
