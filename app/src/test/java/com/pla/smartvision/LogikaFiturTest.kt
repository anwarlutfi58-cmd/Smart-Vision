package com.pla.smartvision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LogikaFiturTest {
    @Test fun warnaBergantianTetapDominan() {
        assertEquals("Merah", LogikaFitur.dominanJendela(listOf("Merah", "Biru", "Merah")))
        assertNull(LogikaFitur.dominanJendela(listOf("Merah")))
        assertNull(LogikaFitur.dominanJendela(emptyList()))
    }

    @Test fun pilihanKameraSesuaiNama() {
        assertEquals(listOf("belakang"), LogikaFitur.urutanKamera("back"))
        assertEquals(listOf("depan"), LogikaFitur.urutanKamera("front"))
        assertEquals(listOf("belakang", "depan"), LogikaFitur.urutanKamera("both"))
        assertEquals(listOf("belakang"), LogikaFitur.urutanKamera("rusak"))
    }

    @Test fun rentangTerbalikTidakGalat() {
        assertEquals(-36f, LogikaFitur.jepitRentang(-100f, 36f, -36f), 0.001f)
        assertEquals(10f, LogikaFitur.jepitRentang(10f, 36f, -36f), 0.001f)
    }
}
