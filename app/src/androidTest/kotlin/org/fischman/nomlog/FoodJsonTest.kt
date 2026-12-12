package org.fischman.nomlog

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Google's answers, as the "New food" screen parses them (org.json runs only on Android, hence a device test). */
@RunWith(AndroidJUnit4::class)
class FoodJsonTest {
    /** Google AI Mode's answer to FoodJson.webSearchUrl's query (user, 2026-12-07): some keys with spaces. */
    @Test
    fun parsesGooglesAnswer() {
        val p = FoodJson.parse(
            """
            {
              "name": "Charbroiled organic firm tofu kabob",
              "brand": "Panini Kabob Grill",
              "serving": "1 serving",
              "serving_amount": null,
              "serving_unit": null,
              "calories": 580,
              "carbs_g": 27,
              "fat_g": 46,
              "protein_g": 21,
              "sodium_mg": 480,
              "saturated_fat_g": 3,
              "trans_fat_g": 0,
              "polyunsaturated fat_g": 4,
              "Monounsaturated-Fat_g": null,
              "cholesterol mg": 5,
              "source_url": "https://www.mynetdiary.com/food/calories-in-charbroiled-organic-firm-tofu-kabob-by-panini-kabob-grill-serving-37279833-0.html"
            }
            """.trimIndent(),
        )
        assertEquals("Panini Kabob Grill", p.brand)
        assertNull(p.servingAmount)
        assertEquals(Nutrients(580.0, 27.0, 46.0, 21.0, 480.0, 3.0, 0.0, 4.0, 0.0, 5.0), p.per)
        val url = FoodJson.webSearchUrl(" tofu kabob & rice ")
        assertTrue(url, url.startsWith("https://www.google.com/search?udm=50&q=nutrition+facts+for+tofu+kabob+%26+rice+from+one+source"))
        assertTrue(url, url.endsWith("+%60cholesterol_mg%60%2C+%60source_url%60"))
        assertTrue(FoodJson.webSearchQuery(" tofu ").startsWith("nutrition facts for tofu from one source"))
    }

    @Test
    fun parsesAnAnswerInACodeBlock() {
        val p = FoodJson.parse(
            """
            Here is the JSON:
            ```json
            {
              "name": "Honey Nut Cheerios", "brand": "General Mills", "serving": "1 cup (37g)",
              "serving_amount": 37, "serving_unit": "g", "calories": 140,
              "carbs_g": 30, "fat_g": "2g", "protein_g": 3, "sodium_mg": 210,
              "saturated_fat_g": 0.5, "trans_fat_g": 0, "polyunsaturated_fat_g": null, "monounsaturated_fat_g": null,
              "cholesterol_mg": 0,
              "other": { "sugars": 12, "fiber": 3, "added_sugars": 12, "vitamin_d": 4, "not_a_nutrient": 1 },
              "barcode": "0 16000 12345 6"
            }
            ```
            Let me know if anything looks off.
            """.trimIndent(),
        )
        assertEquals("Honey Nut Cheerios", p.name)
        assertEquals("General Mills", p.brand)
        assertEquals("1 cup (37g)", p.serving)
        assertEquals(37.0, p.servingAmount)
        assertEquals("g", p.servingUnit)
        assertEquals(
            Nutrients(
                140.0, 30.0, 2.0, 3.0, 210.0, 0.5, 0.0, 0.0, 0.0, 0.0,
                mapOf(Nutrient.SUGARS to 12.0, Nutrient.FIBER to 3.0, Nutrient.ADDED_SUGARS to 12.0, Nutrient.VITAMIN_D to 4.0),
            ),
            p.per,
        )
        assertEquals(16000123456L, p.barcode)
    }

    @Test
    fun fillsInWhatIsMissing() {
        val p = FoodJson.parse(
            """{"name": "Soup", "brand": null, "serving": null, "serving_amount": null, "serving_unit": "ml", "calories": 90}""",
        )
        assertEquals("", p.brand)
        assertEquals("1 serving", p.serving)
        assertNull(p.servingAmount)
        assertEquals("ml", p.servingUnit)
        assertEquals(Nutrients(90.0), p.per)
        assertNull(p.barcode)
    }

    @Test
    fun saysWhatIsWrong() {
        fun error(text: String) = assertThrows(IllegalArgumentException::class.java) { FoodJson.parse(text) }.message!!
        assertEquals("No JSON object found", error("I need a clearer photo of the label."))
        assertTrue(error("{\"name\": \"Soup\", }x}").startsWith("Not valid JSON"))
        assertEquals("No \"calories\"", error("{\"name\": \"Soup\"}"))
        assertEquals("No \"name\"", error("{\"calories\": 90}"))
    }

    /**
     * Google Lens's answer to FoodJson.PHOTO_QUERY about a stacked package front and label (emulator, 2026-12-12):
     * "other" keys with their units, which may differ from the nutrient's.
     */
    @Test
    fun parsesLensAnswer() {
        val p = FoodJson.parse(
            """
            {
              "name": "Maple Pecan Oat Clusters", "brand": "HARBORVIEW", "serving": "2/3 cup (55g)",
              "serving_amount": 55, "serving_unit": "g", "calories": 240, "carbs_g": 36, "fat_g": 9, "protein_g": 5,
              "sodium_mg": 115, "saturated_fat_g": 1.5, "trans_fat_g": 0, "polyunsaturated_fat_g": null,
              "monounsaturated_fat_g": null, "cholesterol_mg": 0,
              "other": { "fiber_g": 4, "sugars_g": 12, "added_sugars_g": 11, "iron_mg": 1.6, "potassium_mg": 180,
                "vitamin_d_mg": 0.002, "calcium_iu": 5, "glucose_g": 1 },
              "barcode": null
            }
            """.trimIndent(),
        )
        assertEquals(
            mapOf(
                Nutrient.FIBER to 4.0,
                Nutrient.SUGARS to 12.0,
                Nutrient.ADDED_SUGARS to 11.0,
                Nutrient.IRON to 1.6,
                Nutrient.POTASSIUM to 180.0,
                Nutrient.VITAMIN_D to 2.0,
            ),
            p.per.more.mapValues { (_, v) -> Math.round(v * 1000) / 1000.0 },
        )
        assertNull(p.barcode)
        // The query names every key the parser reads.
        for (k in listOf("name", "brand", "serving_amount", "serving_unit", "calories", "cholesterol_mg", "other", "barcode")) {
            assertTrue(k, FoodJson.PHOTO_QUERY.contains(k))
        }
    }
}
