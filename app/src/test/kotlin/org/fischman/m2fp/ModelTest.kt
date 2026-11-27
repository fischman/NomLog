package org.fischman.m2fp

import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

class ModelTest {
    @Test
    fun upcE() {
        // Examples with known UPC-A equivalents.
        assertEquals("042100005264", expandUpcE("04252614"))
        assertEquals("012345000058", expandUpcE("01234558"))
        assertEquals("012000000133", expandUpcE("01201303"))
        assertEquals("01230000045", expandUpcE("0123453")?.take(11))
        assertEquals("01236000003", expandUpcE("0123634")?.take(11))
        assertEquals("01234000005", expandUpcE("0123454")?.take(11))
        assertNull(expandUpcE("12"))
        assertNull(expandUpcE("2123456"))
    }

    @Test
    fun barcodes() {
        assertEquals(16000275287L, barcodeNumber("016000275287"))
        assertEquals(16000275287L, barcodeNumber("0016000275287"))
        assertEquals(42100005264L, barcodeNumber("04252614", upcE = true))
        assertNull(barcodeNumber("123"))
    }

    @Test
    fun weeks() {
        val thu = LocalDate.of(2026, 11, 26)
        assertEquals(DayOfWeek.THURSDAY, thu.dayOfWeek)
        assertEquals(LocalDate.of(2026, 11, 23), weekOf(thu, DayOfWeek.SUNDAY).first())
        assertEquals(LocalDate.of(2026, 11, 29), weekOf(thu, DayOfWeek.SUNDAY).last())
        assertEquals(LocalDate.of(2026, 11, 26), weekOf(thu, DayOfWeek.THURSDAY).last())
        assertEquals(LocalDate.of(2026, 11, 26), weekOf(thu, DayOfWeek.WEDNESDAY).first())
        assertEquals(7, weekOf(thu, DayOfWeek.MONDAY).size)
    }

    @Test
    fun fts() {
        assertEquals("chob* yog*", ftsQuery("Chob  yog"))
        assertEquals("yoplait* yogurt* 80", ftsQuery("yoplait yogurt 80"))
        assertEquals("peanut* or* butter*", ftsQuery("peanut OR \"butter\""))
        assertNull(ftsQuery("  -* "))
    }

    @Test
    fun goalTargets() {
        val t = Goal(2000.0, 50.0, 30.0, 20.0, 2300.0).targets(500.0)
        assertEquals(2500.0, t.kcal, 1e-9)
        assertEquals(312.5, t.carb, 1e-9)
        assertEquals(2500 * 0.3 / 9, t.fat, 1e-9)
        assertEquals(125.0, t.protein, 1e-9)
        assertEquals(2300.0, t.sodium, 1e-9)
        // Defaults: saturated fat under 10% of calories, cholesterol 300 mg.
        assertEquals(2500 * 0.1 / 9, t.satFat, 1e-9)
        assertEquals(300.0, t.cholesterol, 1e-9)
        assertEquals(2000 * 0.07 / 9, Goal(satFatPct = 7.0).targets().satFat, 1e-9)
    }

    @Test
    fun multipliers() {
        val e = Exercise(date = LocalDate.MIN, name = "Morning Run", kcal = 400.0, source = "com.strava", type = "Running")
        assertEquals(1.0, multiplierFor(e, emptyList()), 0.0)
        val rules = listOf(Multiplier("type", "running", 0.5), Multiplier("source", "com.strava", 0.8))
        assertEquals(0.8, multiplierFor(e, rules), 0.0)
        assertEquals(0.2, multiplierFor(e, rules + Multiplier("name", "Morning Run", 0.2)), 0.0)
    }

    @Test
    fun duplicates() {
        val a = Exercise(id = 1, date = LocalDate.MIN, name = "Run", kcal = 1.0, source = "a", startMs = 1000, endMs = 2000)
        val b = a.copy(id = 2, source = "b", startMs = 1500, endMs = 2500)
        assertTrue(likelyDuplicates(a, b))
        assertFalse(likelyDuplicates(a, b.copy(source = "a")))
        assertFalse(likelyDuplicates(a, b.copy(startMs = 2000, endMs = 3000)))
        assertFalse(likelyDuplicates(a.copy(dupOk = true), b.copy(dupOk = true)))
        assertFalse(likelyDuplicates(a, a))
    }

    @Test
    fun formatting() {
        assertEquals("1", fmt(1.0))
        assertEquals("1.5", fmt(1.5))
        assertEquals("0.3", fmt(0.3333))
        assertEquals("2", fmt(1.96))
        assertEquals(1.5, "1,5".toNumber()!!, 0.0)
        assertNull("abc".toNumber())
    }

    /** A barcode drawn into a grey image with a margin, bars vertical or (turned) horizontal. */
    private fun image(code: String, format: BarcodeFormat, turned: Boolean): Triple<ByteArray, Int, Int> {
        val m = MultiFormatWriter().encode(code, format, 300, 80)
        val (w, h) = if (turned) 200 to 400 else 400 to 200
        val y = ByteArray(w * h) { 200.toByte() }
        for (r in 0 until m.height) for (c in 0 until m.width) if (m.get(c, r)) {
            if (turned) y[(c + 50) * w + (r + 60)] = 20 else y[(r + 60) * w + (c + 50)] = 20
        }
        return Triple(y, w, h)
    }

    @Test
    fun decodesBarcodes() {
        val d = BarcodeDecoder()
        for (turned in listOf(false, true)) {
            image("016000275287", BarcodeFormat.UPC_A, turned).let { (y, w, h) -> assertEquals(16000275287L, d.decode(y, w, h)) }
            image("5449000000996", BarcodeFormat.EAN_13, turned).let { (y, w, h) -> assertEquals(5449000000996L, d.decode(y, w, h)) }
            image("96385074", BarcodeFormat.EAN_8, turned).let { (y, w, h) -> assertEquals(96385074L, d.decode(y, w, h)) }
            // UPC-E 01234565 is UPC-A 012345000065.
            image("01234565", BarcodeFormat.UPC_E, turned).let { (y, w, h) -> assertEquals(12345000065L, d.decode(y, w, h)) }
        }
        assertNull(d.decode(ByteArray(400 * 200) { 128.toByte() }, 400, 200))
    }
}
