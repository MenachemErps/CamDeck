package app.camdeck.ui

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class ParshaArtworkTest {
    private val saturday = LocalDate.of(2026, 12, 26)
    @Test fun requestUsesMeasuredAreaInsteadOfDeviceResolution() {
        val size = ParshaArtworkRequest.measured("Vayechi", saturday, 310, 120, 2f)!!
        assertEquals(155f, size.widthDp, .001f)
        assertEquals(60f, size.heightDp, .001f)
        assertEquals(310.0 / 120, size.aspectRatio, .00001)
        assertTrue(size.prompt().contains("310 by 120 pixels"))
        assertTrue(size.prompt().contains("310:120"))
        assertTrue(size.prompt().contains("transparent background"))
        assertTrue(size.prompt().contains("Orthodox Jewish parsha sefer"))
        val resized = ParshaArtworkRequest.measured("Vayechi", saturday, 180, 90, 2f)!!
        assertNotEquals(size, resized)
        assertEquals(2.0, resized.aspectRatio, .001)
    }

    @Test fun unmeasuredOrInvalidAreasAreNotRequested() {
        assertNull(ParshaArtworkRequest.measured("Vayechi", saturday, 0, 120, 2f))
        assertNull(ParshaArtworkRequest.measured("Vayechi", saturday, 310, 0, 2f))
        assertNull(ParshaArtworkRequest.measured("Vayechi", saturday, 100, 50, Float.NaN))
        assertNull(ParshaArtworkRequest.measured("", saturday, 100, 50, 2f))
    }

    @Test fun obsoleteMeasurementCannotClearNewerSlot() {
        val a = ParshaArtworkRequest.measured("Vayechi", saturday, 310, 120, 2f)!!
        val b = a.copy(widthPx = 300)
        try {
            ParshaArtworkSlot.publish(a)
            assertEquals(a, ParshaArtworkSlot.request.value)
            ParshaArtworkSlot.publish(b)
            ParshaArtworkSlot.clear(a)
            assertEquals(b, ParshaArtworkSlot.request.value)
            ParshaArtworkSlot.clear(b)
            assertNull(ParshaArtworkSlot.request.value)
        } finally {
            ParshaArtworkSlot.publish(null)
        }
    }
}
