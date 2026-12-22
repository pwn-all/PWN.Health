package com.pwnall.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A product named by hand is asked for its allergens in the language it was named in. */
class AllergenWordsTest {
    @Test
    fun theAppsOwnNamesOfAnAllergenAreRead() {
        val named = Regex("""<string name="allergen_([a-z_]+)">(.+)</string>""")
        val read = File("src/main/res").listFiles { dir -> dir.name.startsWith("values") }!!
            .flatMap { dir -> File(dir, "ui.xml").takeIf(File::exists)?.readLines().orEmpty() }
            .mapNotNull(named::find).map { it.destructured }
        assertEquals(16 * Allergen.entries.size, read.size)
        read.forEach { (allergen, name) ->
            assertTrue("$name is no $allergen", Allergen.valueOf(allergen.uppercase()) in FoodAllergens.typed(name))
        }
    }

    @Test
    fun aNameTypedInAnyLanguageIsWarnedAbout() {
        mapOf(
            "Арахисовая паста" to Allergen.PEANUTS,
            "Йогурт с вишней" to Allergen.MILK,
            "Vollmilchschokolade" to Allergen.MILK,
            "Thunfisch in Öl" to Allergen.FISH,
            "شاي بالحليب" to Allergen.MILK,
            "花生酱" to Allergen.PEANUTS,
            "새우볶음밥" to Allergen.CRUSTACEANS,
            "peanut butter" to Allergen.PEANUTS,
            "Amendoins torrados" to Allergen.PEANUTS,
            "Masło orzechowe crunchy" to Allergen.PEANUTS,
            "Şekersiz fıstık ezmesi" to Allergen.PEANUTS,
            "Selai kacang chunky" to Allergen.PEANUTS,
            "Eiernudeln" to Allergen.EGGS,
            "Vajíčka natvrdo" to Allergen.EGGS,
            "Bułka kajzerka" to Allergen.GLUTEN,
            "Pain de campagne" to Allergen.GLUTEN,
            "Pan integral" to Allergen.GLUTEN,
            "Żyto" to Allergen.GLUTEN,
            "Łosoś wędzony" to Allergen.FISH,
            "Salmão grelhado" to Allergen.FISH,
            "İnek sütü" to Allergen.MILK,
            "Lody waniliowe" to Allergen.MILK,
            "Weisswein" to Allergen.SULPHITES,
            "Hühnereier" to Allergen.EGGS,
            "Räucherlachs" to Allergen.FISH,
            "Pesci" to Allergen.FISH,
            "さかな" to Allergen.FISH,
            "Schwarzer Kaviar" to Allergen.FISH,
            "Camarões" to Allergen.CRUSTACEANS,
            "झींगे" to Allergen.CRUSTACEANS,
            "だいず" to Allergen.SOY,
            "胡桃" to Allergen.TREE_NUTS,
            "Köy ekmeği" to Allergen.GLUTEN,
            "Staudensellerie" to Allergen.CELERY,
            "Salsão" to Allergen.CELERY,
            "和辛子" to Allergen.MUSTARD,
            "Ostra fresca" to Allergen.MOLLUSCS,
            "Torradas" to Allergen.GLUTEN,
            "小麥麵包" to Allergen.GLUTEN,
            "Orzeszki ziemne" to Allergen.PEANUTS,
            "Castaña de Brasil" to Allergen.TREE_NUTS,
            "सेलरी" to Allergen.CELERY,
            "カラシ" to Allergen.MUSTARD,
            "تونا" to Allergen.FISH,
            "ブリの照り焼き" to Allergen.FISH,
            "лобстер" to Allergen.CRUSTACEANS,
        ).forEach { (name, allergen) -> assertTrue(name, allergen in FoodAllergens.typed(name)) }
        assertTrue("in the detail", Allergen.PEANUTS in FoodAllergens.typed("My shake", "peanut butter"))
        assertTrue(Allergen.MILK in FoodAllergens.typed("Khachapuri"))
        assertEquals("a detail names no food", emptySet<Allergen>(), FoodAllergens.typed("Гречка", "варёное"))
    }

    /** A word inside another, and a milk that is none, are told apart. */
    @Test
    fun aLookalikeIsNotTheAllergen() {
        mapOf(
            "Сельдерей" to setOf(Allergen.CELERY),
            "Reis" to emptySet(),
            "Schweinebraten" to emptySet(),
            "Сырокопчёная колбаса" to emptySet(),
            "Pan fried duck" to emptySet(),
            "Кокосовое молоко" to emptySet(),
            "Rindfleisch" to emptySet(),
            "Гречка" to emptySet(),
            "スイカ" to emptySet(),
            "Kapusta włoska" to emptySet(),
            "Papryka ostra" to emptySet(),
            "Cumin" to emptySet(),
            "七面鳥" to emptySet(),
            "唐辛子" to emptySet(),
            "Café torrado" to emptySet(),
            "Syrová mrkev" to emptySet(),
            "Míchaný salát" to emptySet(),
            "Rakı" to emptySet(),
            "Lachsschinken" to emptySet(),
            "Schweinelachs" to emptySet(),
            "Buraki" to emptySet(),
            "ブリーチーズ" to setOf(Allergen.MILK),
        ).forEach { (name, allergens) -> assertEquals(name, allergens, FoodAllergens.typed(name)) }
    }

    /**
     * What a food is called in the app's other languages names the allergens its English name does, for the foods
     * that are the allergen itself: a word missing from the table is a warning somebody never sees.
     */
    @Test
    fun theFoodsThatAreAnAllergenAreReadInEveryLanguage() {
        val sought = mapOf(
            Allergen.PEANUTS to listOf("peanuts", "peanut_butter"),
            Allergen.EGGS to listOf("egg_boiled", "egg_scrambled", "omelet"),
            Allergen.FISH to listOf("salmon", "tuna_canned", "cod", "trout", "mackerel", "sardines"),
            Allergen.TREE_NUTS to listOf("hazelnuts", "cashews", "almonds", "walnuts"),
            Allergen.MILK to
                listOf("kefir", "greek_yogurt", "sour_cream", "cottage_cheese", "cheddar", "butter", "ice_cream"),
            Allergen.GLUTEN to listOf("white_bread", "whole_wheat_bread", "pasta_cooked", "oats_dry", "croissant"),
            Allergen.CRUSTACEANS to listOf("shrimp"),
            Allergen.SOY to listOf("tofu_raw_firm"),
        )
        val missed = sought.flatMap { (allergen, ids) ->
            ids.mapNotNull(TOP_FOODS_BY_ID::get).flatMap { food ->
                food.otherNames.filter { allergen !in allergensInOtherWords(it) + FoodAllergens.named(it) }
            }
        }
        assertEquals(emptyList<String>(), missed)
    }
}
