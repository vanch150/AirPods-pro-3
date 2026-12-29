package me.kavishdevar.librepods.pixel

import me.kavishdevar.librepods.core.devices.CaseLid
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaseLidTest {
    private val lid = CaseLid()

    @Test
    fun `putting the buds into an open case does not open it`() {
        lid.onAdvert(lidClosed = false, budInCase = false)
        assertFalse(lid.onAdvert(lidClosed = false, budInCase = true))
        assertFalse(lid.onAdvert(lidClosed = false, budInCase = true))
    }

    @Test
    fun `opening after the lid was closed counts once`() {
        lid.onAdvert(lidClosed = false, budInCase = false)
        lid.onAdvert(lidClosed = false, budInCase = true)
        assertFalse(lid.onAdvert(lidClosed = true, budInCase = true))
        assertTrue(lid.onAdvert(lidClosed = false, budInCase = true))
        assertFalse(lid.onAdvert(lidClosed = false, budInCase = true))
    }

    @Test
    fun `a closed case goes silent`() {
        lid.onAdvert(lidClosed = false, budInCase = true)
        lid.onSilence(budInCase = true)
        assertTrue(lid.onAdvert(lidClosed = false, budInCase = true))
    }

    @Test
    fun `silence while the buds are worn changes nothing`() {
        lid.onAdvert(lidClosed = false, budInCase = false)
        lid.onSilence(budInCase = false)
        assertFalse(lid.onAdvert(lidClosed = false, budInCase = true))
    }
}
