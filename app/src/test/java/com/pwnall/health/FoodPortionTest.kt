package com.pwnall.health

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime
import java.util.Locale

/** A food brought back into the form, its portion changed, and what a picked drink carries with it. */
class FoodPortionTest {
    private val language: Locale = Locale.getDefault()

    @After
    fun restoreLanguage() = Locale.setDefault(language)

    @Test
    fun halfOfARepeatedMealIsHalfItsEnergy() {
        val meal = JournalEntry(
            kind = KIND_EAT, title = "Porridge", day = "2026-10-03", occurredAt = 1L,
            servingG = 300.0, calories = 306.0, proteinG = 11.4, fatG = 9.0, carbsG = 46.5, sodiumMg = 150.0,
        )
        val repeated = FoodState().withMeal(meal)
        assertEquals(306.0, repeated.portionCalories, 0.1)
        val half = repeated.copy(serving = "150")
        assertEquals(153.0, half.portionCalories, 0.1)
        assertEquals(5.7, half.portionProtein, 0.05)
        assertEquals(75.0, half.portionExtra(ExtraNutrient.SODIUM)!!, 0.05)
    }

    @Test
    fun aGlassOfWaterCanBeRepeated() {
        val water = JournalEntry(
            kind = KIND_EAT,
            title = "Water",
            day = "2026-10-03",
            occurredAt = 1L,
            servingG = 250.0,
            calories = 0.0,
        )
        assertTrue(mealSaveable(FoodState().withMeal(water)))
    }

    @Test
    fun everyDrinkTheCaffeineTableNamesIsInTheCatalogue() {
        assertEquals(emptySet<String>(), CATALOG_CAFFEINE_MG.keys - TOP_FOODS_BY_ID.keys)
        val espresso = DishItem(TOP_FOODS_BY_ID.getValue("coffee_espresso"), 30.0)
        assertEquals(63.6, espresso.caffeineMg()!!, 0.01)
        assertNull(DishItem(TOP_FOODS_BY_ID.getValue("apple"), 100.0).caffeineMg())
        val breakfast = listOf(DishItem(TOP_FOODS_BY_ID.getValue("white_bread"), 50.0), espresso)
        assertEquals(63.6, FoodState().withPhotoDish("x", "y", breakfast).portionExtra(ExtraNutrient.CAFFEINE)!!, 0.05)
    }

    @Test
    fun onlyPlainWaterAloneIsWater() {
        val glass = listOf(DishItem(TOP_FOODS_BY_ID.getValue("water_nfs"), 250.0)).encodeDish()
        assertEquals(330, plainWaterMl(glass, 330.0))
        assertNull(plainWaterMl(glass, 0.0))
        assertNull(plainWaterMl(listOf(DishItem(TOP_FOODS_BY_ID.getValue("cola"), 250.0)).encodeDish(), 250.0))
        assertNull(plainWaterMl(null, 250.0))
    }

    /** Midday for every glass of yesterday would make the second one the first one's tap bouncing. */
    @Test
    fun aDrinkOfAnEarlierDayKeepsTheClockAndItsOwnDate() {
        val now = ZonedDateTime.parse("2026-12-22T18:45:10+03:00[Europe/Moscow]")
        val yesterday = dayClockInstant("2026-12-21", now)
        assertEquals(now.minusDays(1).toInstant().toEpochMilli(), yesterday)
        assertEquals(60_000L, dayClockInstant("2026-12-21", now.plusMinutes(1)) - yesterday)
        assertEquals(now.toInstant().toEpochMilli(), dayClockInstant("2026-12-22", now))
    }

    /** EFSA's 3 mg per kilogram for children and adolescents, 400 mg for an adult. */
    @Test
    fun caffeinesDailyFigureFollowsAge() {
        assertEquals(150, caffeineDailyMg(16, 50.0))
        assertEquals(400, caffeineDailyMg(30, 50.0))
        assertEquals(400, caffeineDailyMg(17, 180.0))
        assertEquals("no birth date", 400, caffeineDailyMg(0, 50.0))
        assertEquals("in a pregnancy and while breastfeeding", 200, caffeineDailyMg(30, 60.0, forTwo = true))
        assertEquals(150, caffeineDailyMg(16, 50.0, forTwo = true))
    }

    @Test
    fun aBoxDrawnOnThePacketFollowsATurnedScreen() {
        assertEquals(
            Rect(20f, 10f, 40f, 30f),
            Rect(10f, 20f, 20f, 60f).scaled(IntSize(100, 200), IntSize(200, 100)),
        )
        assertNull(Rect(10f, 20f, 20f, 60f).scaled(IntSize.Zero, IntSize(200, 100)))
    }

    @Test
    fun aFoodIsFoundByItsNameOnThisScreensLanguage() {
        Locale.setDefault(Locale.forLanguageTag("es"))
        assertEquals("apple", searchTopFoods("manzana").first().id)
        assertEquals("milk_whole", searchTopFoods("leche").first().id)
        assertEquals("chicken_breast_grilled", searchTopFoods("pechuga de pollo").first().id)
        assertEquals("cottage_cheese", searchTopFoods("queso cottage").first().id)
        Locale.setDefault(Locale.ITALIAN)
        assertEquals("milk_whole", searchTopFoods("latte").first().id)
        Locale.setDefault(Locale.ENGLISH)
        assertEquals("the French grape comes after the raisins", "raisins", searchTopFoods("raisin").first().id)
        assertFalse("plums_raw" == searchTopFoods("prune").first().id)
        assertTrue("apple" in searchTopFoods("Apfel").take(3).map { it.id })
    }

    /** "bread" is bread before it is breaded chicken. */
    @Test
    fun theWordItselfComesBeforeOneItOnlyBegins() {
        val rows = searchTopFoods("bread", limit = TOP_FOODS.size).map { it.id }
        assertTrue(rows.indexOf("rye_bread") < rows.indexOf("kfc_crispy_chicken_strips"))
    }

    @Test
    fun everyForeignNameBelongsToARow() {
        val ids = catalogResource("/food_search_words.csv").lineSequence().drop(1)
            .filter(String::isNotBlank).map { it.substringBefore(';') }.toList()
        assertEquals(ids.distinct(), ids)
        assertEquals(emptyList<String>(), ids.filterNot(TOP_FOODS_BY_ID::containsKey))
    }

    /** Without its vowel signs a Hindi word is another word: pistachio was spelled as pasta. */
    @Test
    fun aHindiNameKeepsItsVowels() {
        Locale.setDefault(Locale.forLanguageTag("hi"))
        assertEquals("pistachio_nuts_nfs", searchTopFoods("पिस्ता").first().id)
        assertEquals("pasta_cooked", searchTopFoods("पास्ता").first().id)
        Locale.setDefault(Locale.FRENCH)
        assertEquals("oats_dry", searchTopFoods("flocons d'avoine").first().id)
    }

    /** 0.4 g of 30 is 1.33 g of a hundred, and 0.4 again on the way back, not the 0.3 of a rounded 1.3. */
    @Test
    fun aBasisTurnedThereAndBackLeavesTheFiguresAsTyped() {
        val typed = FoodState(
            serving = "30",
            protein = "0.4",
            fat = "",
            reportedEnergy = "41",
            extra = mapOf(ExtraNutrient.SUGAR to "0"),
            basis = MealBasis.PER_PORTION,
        )
        val turned = typed.withBasis(MealBasis.PER_100G)
        assertEquals("1.33", turned.protein)
        assertEquals("0", turned.extra[ExtraNutrient.SUGAR])
        assertEquals(typed, turned.withBasis(MealBasis.PER_PORTION))
    }
}
