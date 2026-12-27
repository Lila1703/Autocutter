package de.linus.autocutter

import de.linus.autocutter.analysis.DetectionSettings
import de.linus.autocutter.ui.formatNumber
import de.linus.autocutter.ui.parseSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsFormTest {
    @Test fun `Standardwerte sind 40 Prozent ohne Vorlauf und Pausen`() =
        assertEquals(DetectionSettings(), parseSettings("40", "0", "0"))

    @Test fun `Komma und Punkt gehen beide`() {
        val expected = DetectionSettings(0.55f, 1_500_000, 2_500_000)
        assertEquals(expected, parseSettings("55", "1,5", "2.5"))
    }

    @Test fun `ungueltige Eingaben werden abgelehnt`() {
        for (bad in listOf("", "abc", "-1", "101", "1,2,3")) assertNull(bad, parseSettings(bad, "0", "0"))
        assertNull(parseSettings("40", "601", "0"))
    }

    /** Sonst gälte ein unverändertes Formular als geändert. */
    @Test fun `angezeigte Werte ergeben beim Einlesen dieselben Einstellungen`() {
        for (percent in 0..100) {
            val settings = parseSettings("$percent", "1,5", "0")!!
            assertEquals("$percent", formatNumber(settings.sensitivity * 100.0))
            assertEquals(settings, parseSettings(formatNumber(settings.sensitivity * 100.0), formatNumber(settings.paddingUs / 1e6), "0"))
        }
    }
}
