package org.fischman.nomlog

import org.fischman.nomlog.ui.nutrientRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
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
        // Eight digits read as EAN-8 may be a UPC-E: 00757492 is UPC-A 007574000092.
        assertEquals(listOf(757492L, 7574000092L), barcodeNumbers("00757492"))
        assertEquals(listOf(7574000092L), barcodeNumbers("00757492", upcE = true))
        assertEquals(listOf(16000275287L), barcodeNumbers("016000275287"))
        assertEquals(emptyList<Long>(), barcodeNumbers("123"))
    }

    @Test
    fun nutrientRowsOrder() {
        val n = Nutrients(
            sodium = 190.0,
            satFat = 0.5,
            cholesterol = 0.0,
            more = mapOf(Nutrient.IRON to 12.6, Nutrient.SUGARS to 2.0, Nutrient.FIBER to 4.0, Nutrient.VITAMIN_D to 4.0),
        )
        assertEquals(
            listOf(
                "Saturated fat" to "0.5g", "Trans fat" to "0g", "Poly fat" to "0g", "Mono fat" to "0g", "Cholesterol" to "0mg",
                "Sodium" to "190mg", "Fiber" to "4g", "Sugars" to "2g", "Iron" to "12.6mg", "Vitamin D" to "4µg",
            ),
            nutrientRows(n, fatDetail = true),
        )
        assertEquals("Sodium" to "190mg", nutrientRows(n, fatDetail = false).first())
    }

    @Test
    fun contributionsMostFirst() {
        val day = LocalDate.of(2026, 1, 1)
        fun entry(id: Long, sodium: Double, servings: Double) =
            Entry(id, day, 0, Food(id = id, name = "f$id", servingDesc = "1", per = Nutrients(sodium = sodium)), servings)
        val entries = listOf(entry(1, 100.0, 1.0), entry(2, 0.0, 3.0), entry(3, 150.0, 2.0), entry(4, 200.0, 1.0))
        assertEquals(
            listOf(3L to 300.0, 4L to 200.0, 1L to 100.0),
            contributions(entries) { it.sodium }.map { it.first.id to it.second },
        )
    }

    @Test
    fun storeItemBarcodes() {
        // Trader Joe's salmon, item 69340, $10.89; another package of it, $12.34.
        val salmon = storeItemBarcodes(269340110897L)!!
        assertEquals(269340000000L, salmon.first)
        assertEquals(269340999999L, salmon.last)
        assertTrue(269340112349L in salmon)
        assertTrue(269341110897L !in salmon)
        assertEquals(2912345000000L until 2912346000000L, storeItemBarcodes(2912345012342L)) // EAN-13, 29
        assertNull(storeItemBarcodes(16000275287L)) // a UPC-A starting with 0
        assertNull(storeItemBarcodes(3017620422003L)) // an EAN-13 starting with 30
    }

    @Test
    fun embeddedBarcodes() {
        assertEquals('6', gtinCheckDigit("01111070456"))
        assertEquals('7', gtinCheckDigit("01600027528"))
        // A markdown sticker, GS1-128 (92)000111107045600450: UPC 01111070456 without its check digit, then the price.
        val sticker = embeddedBarcodes("92000111107045600450")
        assertTrue(11110704566L in sticker)
        assertTrue(sticker.all { it < 100_000_000_000_000L })
        // A run that is a valid barcode is tried as is; numbers barcodeNumbers gives are not repeated.
        assertTrue(16000275287L in embeddedBarcodes("99016000275287"))
        assertTrue(16000275287L !in embeddedBarcodes("016000275287"))
        assertEquals(emptyList<Long>(), embeddedBarcodes("1234567"))
    }

    @Test
    fun scanLookups() {
        assertEquals("00011110704566", digitalLinkGtin("https://id.gs1.org/01/00011110704566"))
        assertEquals("00011110704566", digitalLinkGtin("https://example.com/shop/01/00011110704566/10/ABC?17=261231"))
        assertNull(digitalLinkGtin("https://example.com/track/0123456789012345"))
        assertNull(digitalLinkGtin("https://example.com/01/123"))
        assertEquals(ScanLookup(listOf(11110704566L), emptyList()), scanLookup("https://id.gs1.org/01/00011110704566", linear = false))
        // Other 2D text: digits only are a barcode; nothing else is searched.
        assertEquals(ScanLookup(listOf(16000275287L), emptyList()), scanLookup("016000275287", linear = false))
        assertEquals(ScanLookup(emptyList(), emptyList()), scanLookup("https://example.com/track/92000111107045600450", linear = false))
        // A linear code: the sticker is searched for its embedded UPC.
        val sticker = scanLookup("92000111107045600450", linear = true)
        assertEquals(emptyList<Long>(), sticker.exact)
        assertTrue(11110704566L in sticker.embedded)
        assertEquals(listOf(42100005264L), scanLookup("04252614", linear = true, upcE = true).exact)
    }

    @Test
    fun typedBarcodes() {
        assertEquals(listOf(73390000165L), typedBarcode(" 073390000165 "))
        assertEquals(listOf(757492L, 7574000092L), typedBarcode("00757492"))
        assertEquals(listOf(99999999999999L), typedBarcode("99999999999999"))
        // Shorter numbers are calorie figures (F15); words, and digits mixed with them, are a text search.
        assertEquals(emptyList<Long>(), typedBarcode("1234567"))
        assertEquals(emptyList<Long>(), typedBarcode("123456789012345"))
        assertEquals(emptyList<Long>(), typedBarcode("cheerios 140"))
        assertEquals(emptyList<Long>(), typedBarcode("0733 9000 0165"))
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
        val serving = ServingSearch("\uE000", 3, setOf("cup", "can"))
        val m = serving.mark
        // One word must match the name or brand: on its own it never matches the serving.
        assertEquals("chob*", ftsQuery("Chob", serving))
        assertEquals("80", ftsQuery(" 80 ", serving))
        assertEquals("(chob* OR yogurt*) AND (chob* OR ${m}chob) AND (yogurt* OR ${m}yogurt)", ftsQuery("Chob  yogurt", serving))
        // A number or a word under 3 characters never matches the serving, so another word need not match the name.
        assertEquals("(yoplait* OR ${m}yoplait) AND 80", ftsQuery("yoplait 80", serving))
        assertEquals("(medium* OR ${m}medium) AND ca*", ftsQuery("medium ca", serving))
        assertEquals("ch* AND br*", ftsQuery("ch br", serving))
        assertEquals("(cola* OR ${m}cola) AND can*", ftsQuery("cola can", serving))
        // Typed FTS operators and quotes are words or nothing.
        assertEquals("(peanut* OR ${m}peanut) AND or*", ftsQuery("peanut OR \"*\"", serving))
        assertNull(ftsQuery("  -* ", serving))
        assertNull(ftsQuery(m, serving))
    }

    @Test
    fun databaseServingLabels() {
        assertEquals("1 pouch (74 g)", databaseServingLabel("1 POUCH", 74.0, "g"))
        assertEquals("2 Tbsp (16 g)", databaseServingLabel("2 Tbsp", 16.0, "g"))
        assertEquals("1 Each (159.6 g)", databaseServingLabel(" 1 Each ", 159.6, "g"))
        assertEquals("2 oz", databaseServingLabel("2 ONZ", 57.0, "g"))
        assertEquals("1 portion (2 oz)", databaseServingLabel("1 portion (2 oz)", 56.7, "g"))
        assertEquals("1 croissant (85 g)", databaseServingLabel("1 croissant (85 g)", 85.0, "g"))
        assertEquals("8 fl oz", databaseServingLabel("8 FL OZ", 240.0, "ml"))
        assertEquals("1 can (355 ml)", databaseServingLabel("1 can", 355.0, "ml"))
        assertEquals("1 bar", databaseServingLabel("1 bar", null, "g"))
        assertEquals("100 g/ml", databaseServingLabel(PER_100_ANY, 100.0, "g"))
        // Words that only contain onz, or a unit's letters, are left as they are.
        assertEquals("1 bonze (30 g)", databaseServingLabel("1 bonze", 30.0, "g"))
        val f = Food(name = "Oats", servingDesc = "1 PACKET", servingAmount = 40.0, per = Nutrients(150.0))
        assertEquals("1 packet (40 g)", f.servingLabel)
        assertEquals("1 PACKET", f.copy(custom = true).servingLabel) // the user's own text
    }

    @Test
    fun userFoodSearch() {
        val named = "carrots  41"
        val serving = ServingSearch("\uE000", 3, setOf("cup", "can"))
        assertTrue(userFoodMatches(listOf("medium", "carrot"), named, "1 Medium carrot (78 g)", serving))
        assertTrue(userFoodMatches(listOf("rots", "41"), named, "", serving))
        assertFalse(userFoodMatches(listOf("medium"), named, "1 medium carrot (78 g)", serving))
        assertFalse(userFoodMatches(listOf("medi", "carrot"), named, "1 medium carrot (78 g)", serving))
        assertFalse(userFoodMatches(listOf("carrot", "78"), named, "1 medium carrot (78 g)", serving))
        assertFalse(userFoodMatches(listOf("carrot", "oz"), named, "1 oz", serving))
        assertFalse(userFoodMatches(listOf("carrot", "cup"), named, "1 cup", serving))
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

    @Test
    fun unpacksFoodDatabaseNutrients() {
        // Nutrients 0, 2 and 3 of four are given: mask 0b1101, then 359.0 kcal (scale 10), 3.6 g, 4.82 µg (scale 100).
        val keys = listOf("kcal", "protein", "sugars", "vitamin_b12")
        val n = unpackNutrients(byteArrayOf(0x0d, 0x86.toByte(), 0x1c, 36, 0xe2.toByte(), 0x03), keys, intArrayOf(10, 10, 10, 100))
        assertEquals(359.0, n.kcal, 1e-9)
        assertEquals(0.0, n.protein, 0.0)
        assertEquals(mapOf(Nutrient.SUGARS to 3.6, Nutrient.VITAMIN_B12 to 4.82), n.more)
        // A nutrient this version does not know is skipped.
        assertEquals(Nutrients(kcal = 1.0), unpackNutrients(byteArrayOf(0x03, 10, 5), listOf("kcal", "unobtainium"), intArrayOf(10, 1)))
    }

    @Test
    fun otherNutrients() {
        val a = Nutrients(kcal = 100.0, more = mapOf(Nutrient.SUGARS to 3.0, Nutrient.IRON to 1.5))
        val b = Nutrients(kcal = 50.0, more = mapOf(Nutrient.SUGARS to 1.0, Nutrient.FIBER to 2.0))
        assertEquals(mapOf(Nutrient.SUGARS to 4.0, Nutrient.IRON to 1.5, Nutrient.FIBER to 2.0), (a + b).more)
        assertEquals(mapOf(Nutrient.SUGARS to 6.0, Nutrient.IRON to 3.0), (a * 2.0).more)
        assertEquals("sugars=3.0;iron=1.5", a.moreText)
        assertEquals(a.more, parseMore(a.moreText))
        assertEquals(mapOf(Nutrient.FIBER to 2.0), parseMore("unobtainium=1;fiber=2;;junk"))
        assertEquals(emptyMap<Nutrient, Double>(), parseMore(""))
        assertEquals("0.58", fmtSmall(0.58))
        assertEquals("3", fmtSmall(3.0))
        assertEquals("12.3", fmtSmall(12.34))
    }

    @Test
    fun namesInCapitalsBecomeTitleCase() {
        assertEquals("Tuna Salad, Tuna", properCase("TUNA SALAD, TUNA"))
        assertEquals("Trader Joe's", properCase("TRADER JOE'S"))
        assertEquals("100% Real Ice Cream, Strawberry", properCase("100% REAL ICE CREAM, STRAWBERRY"))
        assertEquals("Chopped in Natural Juices Pork and Pork Skin", properCase("CHOPPED IN NATURAL JUICES PORK AND PORK SKIN"))
        assertEquals("The Bar 12oz (Mint/Lime)", properCase("THE BAR 12OZ (MINT/LIME)"))
        // Some abbreviations keep their capitals; units after a number are lower-case.
        assertEquals("BBQ Sauce, KC's BBQ's Best", properCase("BBQ SAUCE, KC'S BBQ'S BEST"))
        assertEquals("PB&J XL, USDA II", properCase("PB&J XL, USDA II"))
        assertEquals("Cola 12 fl oz Can, 8.5 oz, 6 ct, 1-lb", properCase("COLA 12 FL OZ CAN, 8.5 OZ, 6 CT, 1-LB"))
        assertEquals("Oz the Great, 3. G Fuel, Fl Oranges", properCase("OZ THE GREAT, 3. G FUEL, FL ORANGES"))
        // Anything with a lower-case letter is left alone, as is text without letters.
        assertEquals("Cheerios Cereal", properCase("Cheerios Cereal"))
        assertEquals("iPhone CASE", properCase("iPhone CASE"))
        assertEquals("100%", properCase("100%"))
        assertEquals("", properCase(""))
    }

    @Test
    fun measuresComeFromTheServingText() {
        fun units(desc: String, amount: Double? = null, unit: String = "g") =
            Food(name = "x", servingDesc = desc, servingAmount = amount, servingUnit = unit, per = Nutrients()).measures
                .joinToString { "${fmtQty(it.perServing)} ${it.unit}" }
        assertEquals("1 servings, 240 g, 8.466 oz, 1.5 cups", units("1.5 cups", 240.0))
        assertEquals("1 servings, 40 g, 1.411 oz, 0.5 cup", units("1/2 cup (40 g)", 40.0))
        assertEquals("1 servings, 1.5 cup, 40 g, 1.411 oz", units("1 1/2 cup (40g)"))
        assertEquals("1 servings, 240 ml, 8 fl oz", units("240 ml (8 fl oz)", 240.0, "ml"))
        assertEquals("1 servings, 355 ml, 12.004 fl oz", units("1 can", 355.0, "ml"))
        assertEquals("1 servings, 30 g, 1.058 oz, 12 chips", units("12 chips | about (30 g)", 30.0))
        assertEquals("1 servings, 0,5 l".replace(",5 l", ".5 l"), units("0,5 l"))
        // A unit that is one serving, and text without a number, add nothing.
        assertEquals("1 servings, 28 g", units("1 oz. (28 g)", 28.0))
        // g and oz convert, and ml and fl oz: oz for a weight in g, g for one in oz only; an oz with a volume is not a weight.
        assertEquals("1 servings, 3 oz, 85.049 g", units("3 oz"))
        assertEquals("1 servings, 28.35 g", units("1 ounce"))
        assertEquals("1 servings, 30 ml, 1.014 fl oz, 2 tbsp", units("2 tbsp (1 oz)", 30.0, "ml"))
        assertEquals("1 servings, 8 Fl. Oz, 236.588 ml", units("8 Fl. Oz"))
        assertEquals("1 servings, 29.574 ml", units("1 fl oz"))
        assertEquals("1 servings", units("about 10 chips"))
        assertEquals("1 servings", units("1 serving"))
        // A food without a serving size: in its unit and the US one, or in g/ml alone when its unit is not known.
        fun per100(desc: String, unit: String = "g") =
            Food(name = "x", servingDesc = desc, servingAmount = 100.0, servingUnit = unit, per = Nutrients(), per100 = true)
                .measures.joinToString { "${fmtQty(it.perServing)} ${it.unit}" }
        assertEquals("100 g/ml", per100(PER_100_ANY))
        assertEquals("100 g, 3.527 oz", per100("100 g"))
        assertEquals("100 ml, 3.381 fl oz", per100("100 ml", "ml"))

        // The code of a unit does not depend on which other parts parse, and an unknown code means servings.
        val f = Food(name = "x", servingDesc = "1.5 cups (8 fl oz)", per = Nutrients(kcal = 150.0))
        assertEquals(listOf(0, 2, 3, 1), f.measures.map { it.code })
        val e = Entry(date = java.time.LocalDate.MIN, meal = 0, food = f, servings = 0.85 / 1.5, unit = 2)
        assertEquals("0.85 cups", e.quantityText)
        assertEquals("4.533 fl oz", e.copy(unit = 3).quantityText)
        assertEquals("0.567 × 1.5 cups (8 fl oz)", e.copy(unit = 0).quantityText)
        assertEquals("134.067 ml", e.copy(unit = 1).quantityText)
        assertEquals("0.567 × 1.5 cups (8 fl oz)", e.copy(unit = 5).quantityText)
        assertEquals(85.0, e.nutrients.kcal, 1e-9)

        val g = Food(name = "x", servingDesc = "1 piece", servingAmount = 56.69904625, per = Nutrients(kcal = 100.0))
        assertEquals("3 oz", Entry(date = java.time.LocalDate.MIN, meal = 0, food = g, servings = 1.5, unit = IN_OZ).quantityText)
        val ml = g.copy(servingAmount = 59.147059125, servingUnit = "ml")
        assertEquals("3 fl oz", Entry(date = java.time.LocalDate.MIN, meal = 0, food = ml, servings = 1.5, unit = IN_FL_OZ).quantityText)
    }

    @Test
    fun aWholePackage() {
        val potatoes =
            Food(name = "Mashed potatoes", servingDesc = "0.5 cup", servingAmount = 124.0, packageAmount = 680.0, per = Nutrients(150.0))
        val pkg = potatoes.measures.single { it.code == IN_PACKAGE }
        assertEquals("package", pkg.unit)
        assertEquals(124.0 / 680, pkg.perServing, 1e-9)
        assertEquals(listOf(IN_SERVINGS, IN_WEIGHT, IN_OZ, 2, IN_PACKAGE), potatoes.measures.map { it.code }) // 2: cups
        // One package of 680 g is 680 / 124 servings.
        val e = Entry(date = java.time.LocalDate.MIN, meal = 0, food = potatoes, servings = 680.0 / 124, unit = IN_PACKAGE)
        assertEquals("1 package", e.quantityText)
        assertEquals(150.0 * 680 / 124, e.nutrients.kcal, 1e-9)
        // A food without a serving size: its package in its per-100 unit.
        val per100 =
            Food(
                name = "Oil",
                servingDesc = "100 ml",
                servingAmount = 100.0,
                servingUnit = "ml",
                per100 = true,
                packageAmount = 500.0,
                per = Nutrients(800.0),
            )
        assertEquals(0.2, per100.measure(IN_PACKAGE).perServing, 1e-9)
        // No package unit for a package of one serving, or for one of unknown size.
        assertTrue(potatoes.copy(packageAmount = 124.0).measures.none { it.code == IN_PACKAGE })
        assertTrue(potatoes.copy(packageAmount = null).measures.none { it.code == IN_PACKAGE })
    }

    @Test
    fun genericFoodIsLoggedInKcal() {
        val inKcal = GENERIC.measures.single { it.unit == "kcal" }
        val e = Entry(date = LocalDate.of(2026, 12, 3), meal = 1, food = GENERIC, servings = 250 / inKcal.perServing, unit = inKcal.code)
        assertEquals("250 kcal", e.quantityText)
        assertEquals(Nutrients(kcal = 250.0), e.nutrients)
    }

    @Test
    fun recipeIsItsIngredientsPerServing() {
        val day = LocalDate.of(2026, 12, 3)
        val rice = Food(name = "Rice", servingDesc = "1 cup (180 g)", servingAmount = 180.0, per = Nutrients(200.0, 45.0, 0.5, 4.0, 2.0))
        val beans =
            Food(
                name = "Beans",
                servingDesc = "100 g/ml",
                servingAmount = 100.0,
                per = Nutrients(130.0, 23.0, 0.5, 9.0, 1.0),
                per100 = true,
            )
        val items = listOf(
            Entry(date = day, meal = 0, food = rice, servings = 2.0),
            Entry(date = day, meal = 0, food = beans, servings = 3.0, unit = IN_WEIGHT),
        )
        val base = Food(id = 7, name = "Rice and beans", servingDesc = "", per = Nutrients())
        val r = recipeFood(base, 4.0, items)
        assertEquals(7L, r.id)
        assertEquals("1 serving", r.servingDesc)
        assertEquals((400.0 + 390.0) / 4, r.per.kcal, 1e-9)
        assertEquals((90.0 + 69.0) / 4, r.per.carb, 1e-9)
        assertTrue(r.custom)
        assertFalse(r.per100)
        // 360 g of rice and 300 g of beans, in 4 servings.
        assertEquals(165.0, r.servingAmount!!, 1e-9)
        assertEquals(listOf("servings", "g", "oz"), r.measures.map { it.unit })
        // An ingredient of unknown weight, or one in ml among ones in g, leaves the serving's weight unknown.
        assertNull(recipeFood(base, 4.0, items + Entry(date = day, meal = 0, food = GENERIC, servings = 1.0)).servingAmount)
        assertNull(
            recipeFood(base, 4.0, items + Entry(date = day, meal = 0, food = rice.copy(servingUnit = "ml"), servings = 1.0)).servingAmount,
        )
    }

    @Test
    fun stepsCalories() {
        assertEquals(26.25, stepsKcalPerThousand(70.0, 0.75), 1e-9)
        assertEquals(150.0, stepsKcal(8000, 30.0, 3000), 1e-9)
        assertEquals(0.0, stepsKcal(2000, 30.0, 3000), 1e-9)
    }

    @Test
    fun gapsLeaveOutBusyTimes() {
        fun t(h: Long) = Instant.ofEpochSecond(h * 3600)
        assertEquals(listOf(t(0) to t(24)), gaps(t(0), t(24), emptyList()))
        // Out of order, overlapping, and running past the end.
        assertEquals(
            listOf(t(0) to t(8), t(11) to t(20)),
            gaps(t(0), t(24), listOf(t(9) to t(10), t(20) to t(30), t(8) to t(11))),
        )
        // Starting before the start.
        assertEquals(listOf(t(2) to t(24)), gaps(t(0), t(24), listOf(t(-5) to t(2))))
        assertEquals(emptyList<Pair<Instant, Instant>>(), gaps(t(0), t(24), listOf(t(-1) to t(25))))
    }

    @Test
    fun searchOrder() {
        val items = listOf(
            SearchItem("stew", "f1", "Beef stew", lastUsed = 30),
            SearchItem("meal", "m1", "Stew lunch", lastUsed = 50),
            SearchItem("db1", "d0", "Beef stew", "Brand", per100 = false, dbOrder = 0),
            SearchItem("db100", "d1", "Stew", per100 = true, dbOrder = 1),
            SearchItem("custom", "f2", "Stew"),
            SearchItem("db2", "d2", "Stew", dbOrder = 2),
            SearchItem("old", "f3", "Stew", lastUsed = 10),
        )
        // Nothing typed: what was logged, most recent first.
        assertEquals(listOf("meal", "stew", "old"), searchOrder(items, typed = false).map { it.value })
        // Typed: what was logged, most recent first; then a serving first, then shorter name plus brand, then name,
        // then the database's order.
        assertEquals(
            listOf("meal", "stew", "old", "custom", "db2", "db1", "db100"),
            searchOrder(items, typed = true).map { it.value },
        )
    }

    @Test
    fun rankedPer100() {
        val f = Food(name = "X", servingDesc = "1 cup (240 ml)", servingAmount = 240.0, servingUnit = "ml", per = Nutrients())
        assertFalse(rankedPer100(f))
        assertTrue(rankedPer100(f.copy(servingDesc = "100 g", servingAmount = 100.0, servingUnit = "g")))
        assertTrue(rankedPer100(f.copy(servingDesc = "100ml", servingAmount = 100.0)))
        assertFalse(rankedPer100(f.copy(servingDesc = "1 bar (100 g)", servingAmount = 100.0)))
        assertTrue(rankedPer100(f.copy(per100 = true)))
    }

    /** The app's Compendium table (exercisedb/build.py), its search, and calories from a MET value (X22). */
    @Test
    fun compendium() {
        val all = Compendium.parse(java.io.File("src/main/assets/${Compendium.FILE}").readText())
        assertEquals(1111, all.size)
        assertEquals(all.size, all.map { it.code }.toSet().size)
        fun codes(q: String) = Compendium.search(all, q).map { it.code }
        // Every word, anywhere in the description or heading, as for the user's own foods.
        assertEquals(listOf("01030", "01065", "01066"), codes("cycling 12 mph"))
        assertEquals(listOf("15200", "15203"), codes("fencing"))
        assertEquals(listOf("15711"), codes("volley comp gym"))
        assertEquals(emptyList<String>(), codes("fencing practice"))
        assertTrue("12050" in codes("running 6 mph"))
        assertEquals(emptyList<String>(), codes(" "))
        // 6 METs for 70 kg: 5 above resting, 350 kcal an hour.
        assertEquals(350.0 / 60, activityKcalPerMinute(6.0, 70.0), 1e-9)
        assertEquals(0.0, activityKcalPerMinute(0.9, 70.0), 0.0)
    }
}
