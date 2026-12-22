package com.pwnall.health

import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Mass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

/** A food kept, corrected or found again is the one that was meant: its name, its portion, its energy. */
class FoodKeptWholeTest {
    /** Two lunches of different foods are two dishes; the same foods in other amounts are one, corrected. */
    @Test
    fun aDishOfOtherFoodsTakesANameOfItsOwn() {
        fun items(vararg foods: String) = foods.map { DishItem(TOP_FOODS_BY_ID.getValue(it), 100.0) }
        val soup = items("borscht")
        val saved = listOf(SavedDish(savedDishKey("Lunch"), "Lunch", soup.encodeDish(), 1L))

        assertEquals("Lunch 2", savedDishName("Lunch", items("beef_taco"), saved))
        assertEquals("Lunch", savedDishName("Lunch", soup.map { it.copy(grams = 300.0) }, saved))
        assertEquals("Dinner", savedDishName("Dinner", items("beef_taco"), saved))
    }

    /** A file's own "Lunch 2" keeps its key when its "Lunch" has to move over, whichever of them comes first. */
    @Test
    fun twoDishesOfAFileNeverComeUnderOneName() {
        fun dish(name: String, foods: String) = SavedDish(savedDishKey(name), name, foods, 1L)
        val here = listOf(dish("Lunch", "borscht=300.0"))
        val file = listOf(dish("Lunch", "beef_taco=100.0"), dish("Lunch 2", "beef_taco=200.0"))

        listOf(file, file.reversed()).forEach { rows ->
            val brought = rows.namedBeside(here).associate { it.name to it.items }
            assertEquals(mapOf("Lunch 3" to "beef_taco=100.0", "Lunch 2" to "beef_taco=200.0"), brought)
            val again = rows.namedBeside(here + rows.namedBeside(here)).associate { it.name to it.items }
            assertEquals("brought in twice", brought, again)
        }

        // A later file calls another dish what the first of them was moved to: that one stays where it stands.
        val moved = here + listOf(dish("Lunch", "beef_taco=100.0")).namedBeside(here)
        val later = listOf(dish("Lunch", "beef_taco=100.0"), dish("Lunch 2", "pasta_cooked=200.0")).namedBeside(moved)
        assertEquals(listOf("Lunch 2", "Lunch 2 2"), later.map { it.name })
    }

    /** One heart a food: kept under a name, it is found again once the food is read as its catalogue row. */
    @Test
    fun aHeartIsFoundUnderTheNameOrTheRow() {
        val kefir = TOP_FOODS_BY_ID.getValue("kefir")
        val per100 = kefir.nutrition
        val packet = FavoriteFood(
            key = favoriteKey(null, "Kefir"),
            title = "Kefir",
            servingG = 100.0,
            calories = per100.kcal,
            proteinG = per100.proteinG,
            fatG = per100.fatG,
            carbsG = per100.carbsG,
            createdAt = 1L,
        )
        val own = packet.copy(calories = 90.0, fatG = 6.0)
        val row = packet.copy(key = "kefir")

        assertEquals(packet, listOf(packet).favoriteOf(row))
        assertEquals(packet, listOf(packet).favoriteOf(packet.copy(title = " kefir ")))
        assertEquals("the row kept first, the packet read after", row, listOf(row).favoriteOf(packet))
        assertEquals(null, listOf(row).favoriteOf(own))
        assertEquals(
            "a packet of other figures is not the catalogue's kefir",
            null,
            listOf(own).favoriteOf(row),
        )
        val photographed = packet.copy(
            servingG = 250.0,
            calories = per100.kcal * 2.5,
            proteinG = per100.proteinG * 2.5,
            fatG = per100.fatG * 2.5,
            carbsG = per100.carbsG * 2.5,
            foodSource = "kefir=250.0",
        )
        assertEquals(photographed, listOf(photographed).favoriteOf(row))
        val corrected = own.copy(foodSource = "kefir=250.0")
        assertEquals("its figures were corrected by hand", null, listOf(corrected).favoriteOf(row))
    }

    /** Figures are compared at one weight: a portion of 250 g and one of 100 g of a food are the same food. */
    @Test
    fun figuresAreComparedWhateverThePortion() {
        val small = FavoriteFood("a", "Kefir", "", 100.0, 53.0, 3.0, 2.5, 4.0, createdAt = 1L)
        val large = FavoriteFood("b", "Kefir", "", 250.0, 132.5, 7.5, 6.25, 10.0, createdAt = 1L)
        assertTrue(small.hasFiguresOf(large))
        assertTrue(large.hasFiguresOf(small))
        assertFalse(large.copy(fatG = 20.0).hasFiguresOf(small))
        assertFalse(small.hasFiguresOf(large.copy(servingG = 0.0)))
    }

    /** A dish counted by one food is not that food: its heart is its own. */
    @Test
    fun aDishOfOneFoodIsNotThatFood() {
        assertTrue(namesDishOf("Yakitori", "chicken_breast_grilled"))
        assertFalse(namesDishOf("Yakitori", "yakitori"))
        assertFalse(namesDishOf("Kefir", "kefir"))
        assertFalse(namesDishOf("Yakitori", null))
    }

    /** Typed in the plural, or without the letters a keyboard lacks, a food is still found. */
    @Test
    fun aFoodIsFoundAsItIsTyped() {
        mapOf(
            "manzanas" to "apple",
            "zanahorias" to "carrot",
            "Ispanak" to "spinach",
            "brokuly" to "broccoli",
            "pechugas de pollo" to "chicken_breast_grilled",
            "pomodori" to "tomato",
            "mele" to "apple",
        ).forEach { (typed, id) -> assertTrue(typed, id in searchTopFoods(typed, limit = 10).map { it.id }) }
    }

    /** Typed per 100 g with no portion weighed, a food is kept as 100 g of it and not as nothing. */
    @Test
    fun aFoodKeptWithoutAPortionIsKeptAsAHundredGrams() {
        val flakes = FoodState(title = "Flakes", protein = "12", fat = "6", carbs = "60")
        val kept = flakes.toFavorite(null, null, 1L)
        assertEquals(100.0 to 12.0, kept.servingG to kept.proteinG)
        assertEquals(macroCalories(12.0, 6.0, 60.0), kept.calories, 0.01)
        assertEquals(40.0, flakes.copy(serving = "40").toFavorite(null, null, 1L).servingG, 0.0)
    }

    /** A record without energy whose protein was corrected: the energy worked out moves, one stated by hand stands. */
    @Test
    fun aCorrectedMacroMovesTheEnergyThatWasWorkedOutOfThem() {
        fun meal(protein: Double, kcal: Double) = JournalEntry(
            day = "2026-09-01",
            occurredAt = 2_000L,
            kind = KIND_EAT,
            title = "Lunch",
            calories = kcal,
            proteinG = protein,
        )
        val record = NutritionRecord(
            startTime = Instant.ofEpochMilli(2_000L),
            startZoneOffset = ZoneOffset.UTC,
            endTime = Instant.ofEpochMilli(2_001L),
            endZoneOffset = ZoneOffset.UTC,
            protein = Mass.grams(30.0),
            metadata = Metadata.manualEntry(),
        )
        val now = meal(protein = 30.0, kcal = 120.0)
        assertEquals(120.0, meal(20.0, 80.0).refreshedFromImport(now, record)!!.calories, 0.01)
        assertEquals(500.0, meal(20.0, 500.0).refreshedFromImport(now, record)!!.calories, 0.01)
    }

    /** Water with sugar typed into it, or a coffee's caffeine, is no longer only water. */
    @Test
    fun waterIsOnlyWaterWhileNothingIsInIt() {
        val glass = JournalEntry(
            day = "2026-09-01",
            occurredAt = 0L,
            kind = KIND_EAT,
            title = "Water",
            calories = 0.0,
            sodiumMg = 10.0,
        )
        assertTrue(glass.isNothingButWater())
        assertFalse(glass.copy(calories = 40.0, carbsG = 10.0).isNothingButWater())
        assertFalse(glass.copy(caffeineMg = 60.0).isNothingButWater())
    }

    /** A row called exactly what was typed comes before one that only lists the word among its others. */
    @Test
    fun aFoodsOwnNameComesFirst() {
        TOP_FOODS.filter { it.name.en in setOf("Latte", "Espresso", "Taco") }.forEach { food ->
            assertEquals(food.id, searchTopFoods(food.name.en, limit = 1).single().id)
        }
    }
}
