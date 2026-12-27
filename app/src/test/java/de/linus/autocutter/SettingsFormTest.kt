package de.linus.autocutter

import de.linus.autocutter.analysis.DetectionSettings
import de.linus.autocutter.ui.formatNumber
import de.linus.autocutter.ui.parseSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsFormTest {
    @Test fun `defaults are 40 percent without padding and pauses`() =
        assertEquals(DetectionSettings(), parseSettings("40", "0", "0"))

    @Test fun `comma and point both work`() {
        val expected = DetectionSettings(0.55f, 1_500_000, 2_500_000)
        assertEquals(expected, parseSettings("55", "1,5", "2.5"))
    }

    @Test fun `invalid input is rejected`() {
        for (bad in listOf("", "abc", "-1", "101", "1,2,3")) assertNull(bad, parseSettings(bad, "0", "0"))
        assertNull(parseSettings("40", "601", "0"))
    }

    /** Otherwise an unchanged form would count as changed. */
    @Test fun `displayed values parse back to the same settings`() {
        for (percent in 0..100) {
            val settings = parseSettings("$percent", "1,5", "0")!!
            assertEquals("$percent", formatNumber(settings.sensitivity * 100.0))
            assertEquals(settings, parseSettings(formatNumber(settings.sensitivity * 100.0), formatNumber(settings.paddingUs / 1e6), "0"))
        }
    }
}
