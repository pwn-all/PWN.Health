package com.pwnall.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The packets of the app's other languages, and what a panel says besides its figures: basis, unit, column. */
class LabelLanguagesTest {
    private fun NutritionLabel.assertFigures(vararg figures: Double?) = assertEquals(
        figures.toList(),
        listOf(kcal, proteinG, fatG, carbsG, sugarG, fiberG, sodiumMg?.let { Math.round(it).toDouble() }),
    )

    @Test
    fun aFrenchTableIsReadWhole() = nutritionLabel(
        """
        Valeurs nutritionnelles pour 100 g
        Énergie 1674 kJ / 400 kcal
        Matières grasses 12 g
        dont acides gras saturés 5,1 g
        Glucides 55 g
        dont sucres 21 g
        Fibres alimentaires 4 g
        Protéines 10 g
        Sel 1,2 g
        """.trimIndent(),
    ).assertFigures(400.0, 10.0, 12.0, 55.0, 21.0, 4.0, 480.0)

    @Test
    fun aSpanishTableIsReadWhole() = nutritionLabel(
        """
        Información nutricional por 100 g
        Valor energético 1046 kJ / 250 kcal
        Grasas 10 g
        de las cuales saturadas 3 g
        Hidratos de carbono 30 g
        de los cuales azúcares 12 g
        Fibra alimentaria 2 g
        Proteínas 5 g
        Sal 1 g
        """.trimIndent(),
    ).assertFigures(250.0, 5.0, 10.0, 30.0, 12.0, 2.0, 400.0)

    @Test
    fun anItalianAndAPortugueseTableAreReadWhole() {
        nutritionLabel(
            """
            Valori nutrizionali medi per 100 g
            Energia 1500 kJ 359 kcal
            Grassi 2 g
            di cui acidi grassi saturi 0,5 g
            Carboidrati 71 g
            di cui zuccheri 3 g
            Fibre 3 g
            Proteine 12 g
            Sale 0,01 g
            """.trimIndent(),
        ).assertFigures(359.0, 12.0, 2.0, 71.0, 3.0, 3.0, 4.0)
        nutritionLabel(
            """
            Informação nutricional por 100 g
            Valor energético 200 kcal
            Gorduras totais 8 g
            Gorduras saturadas 3 g
            Carboidratos 25 g
            Açúcares 10 g
            Fibra alimentar 1 g
            Proteínas 6 g
            Sódio 90 mg
            """.trimIndent(),
        ).assertFigures(200.0, 6.0, 8.0, 25.0, 10.0, 1.0, 90.0)
    }

    @Test
    fun aTurkishAnIndonesianAndAChineseTableAreReadWhole() {
        nutritionLabel(
            """
            100 g için enerji ve besin öğeleri
            Enerji 520 kcal
            Yağ 30 g
            Doymuş yağ 15 g
            Karbonhidrat 55 g
            Şekerler 50 g
            Lif 2 g
            Protein 6 g
            Tuz 0,2 g
            """.trimIndent(),
        ).assertFigures(520.0, 6.0, 30.0, 55.0, 50.0, 2.0, 80.0)
        nutritionLabel(
            """
            Informasi nilai gizi
            Takaran saji 30 g
            Energi total 140 kkal
            Lemak total 7 g
            Lemak jenuh 3 g
            Protein 2 g
            Karbohidrat total 18 g
            Gula 5 g
            Garam (natrium) 120 mg
            """.trimIndent(),
        ).let {
            assertEquals(30.0, it.perServingG!!, 0.0)
            it.assertFigures(140.0, 2.0, 7.0, 18.0, 5.0, null, 120.0)
        }
        nutritionLabel(
            """
            项目 每100克(g) NRV%
            能量 1823千焦(kJ) 22%
            蛋白质 9.0克(g) 15%
            脂肪 12.7克(g) 21%
            碳水化合物 70.6克(g) 24%
            钠 204毫克(mg) 10%
            """.trimIndent(),
        ).let {
            assertTrue(it.perHundred)
            assertEquals(1823 / 4.184, it.kcal!!, 0.01)
            assertEquals(listOf(9.0, 12.7, 70.6, 204.0), listOf(it.proteinG, it.fatG, it.carbsG, it.sodiumMg))
        }
    }

    /** "je", "na" and "w" name the basis only as words of their own; a serving printed beside it is not its. */
    @Test
    fun aGermanAndAPolishHeadingNameTheBasis() {
        val german = nutritionLabel(
            "Nährwerte je 100 g\n1 Portion (150 g)\nEnergie 65 kcal\nFett 3,5 g\nKohlenhydrate 4,5 g\nEiweiß 4,0 g",
        )
        assertTrue(german.perHundred)
        assertNull(german.perServingG)
        assertTrue(nutritionLabel("Wartość odżywcza w 100 g\nporcja 30 g").perHundred)
        assertFalse(nutritionLabel("w 100% naturalny").perHundred)
        assertFalse(nutritionLabel("how much a nutrient in a 100g of food contributes").perHundred)
    }

    /** A tray's serving really holds this much, and a bare 1 200 on it is no kilojoule figure. */
    @Test
    fun aWholeTraysServingIsNotCutToWhatAHundredGramsHold() {
        nutritionLabel(
            "Serving size 1 tray (400 g)\nCalories 1200\nTotal Fat 40 g\nTotal Carbohydrate 150 g\nProtein 60 g",
        ).let {
            assertEquals(400.0, it.perServingG!!, 0.0)
            assertEquals(listOf(1200.0, 60.0, 40.0, 150.0), listOf(it.kcal, it.proteinG, it.fatG, it.carbsG))
            assertFalse(it.approximate)
        }
        // Per 100 g a lone bare figure of that size is still kilojoules, and 150 g of anything a misreading.
        nutritionLabel("на 100 г\nЭнергетическая ценность 1200\nУглеводы 150 г").let {
            assertEquals(1200 / 4.184, it.kcal!!, 0.01)
            assertNull(it.carbsG)
        }
        // The "g" read as a 9 is shed first, however much the serving could hold.
        assertEquals(12.0, nutritionLabel("Serving size 150 g\nTotal Carbohydrate 129").carbsG!!, 0.0)
    }

    @Test
    fun aCountedThingIsNotGrams() {
        assertEquals(40.0, nutritionLabel("Serving size 1 granola bar (40 g)").perServingG!!, 0.0)
        assertNull(nutritionLabel("Serving size 1 granola bar").perServingG)
        assertEquals(30.0, nutritionLabel("Serving size 30 g Servings per container 8").perServingG!!, 0.0)
        assertEquals(28.0, nutritionLabel("Serving size 28 grams").perServingG!!, 0.0)
    }

    @Test
    fun aUnitPrintedBeforeTheFigureIsItsUnit() {
        assertEquals(400.0, nutritionLabel("Sodium (g) 0.4").sodiumMg!!, 0.01)
        assertEquals(8.0, nutritionLabel("Salt (mg) 20").sodiumMg!!, 0.01)
        assertEquals(850 / 4.184, nutritionLabel("Energy (kJ) 850").kcal!!, 0.01)
        assertEquals(250.0, nutritionLabel("Energy (kJ/kcal) 1046 / 250").kcal!!, 0.01)
        assertEquals(270.0, nutritionLabel("Энергетическая ценность 270 / 1130").kcal!!, 0.01)
        // An additive's number is not a weight.
        assertEquals(400.0, nutritionLabel("sodium benzoate (E211)\nSalt 1 g").sodiumMg!!, 0.01)
    }

    @Test
    fun aSodiumRowBrokenOverTwoLinesIsPutTogether() {
        assertEquals(250.0, nutritionLabel("Sodium\n250 mg").sodiumMg!!, 0.0)
        assertNull(nutritionLabel("Not a significant source of sodium\n2,000 calories a day").sodiumMg)
    }

    /** Whole rows read as one box: the serving's column first, then the 100 g one the header names second. */
    @Test
    fun theSecondOfTwoColumnsInOneLineIsRead() {
        val label = nutritionLabel(
            """
            Per serving (30 g) Per 100 g
            Energy 502 kJ/120 kcal 1674 kJ/400 kcal
            Fat 3 g 10 g
            Protein 3 g 10 g
            Carbohydrate 20 g of which sugars 5 g
            """.trimIndent(),
        )
        assertTrue(label.perHundred)
        assertEquals(listOf(400.0, 10.0, 10.0), listOf(label.kcal, label.proteinG, label.fatG))
        assertEquals("one column with its sub-row", listOf(20.0, 5.0), listOf(label.carbsG, label.sugarG))
    }

    /** A table told as running text: what follows a sub-row on its line is a nutrient of its own again. */
    @Test
    fun aRunningTextIsReadPastItsSubRows() {
        fun NutritionLabel.macros() = listOf(kcal, fatG, carbsG, proteinG, sugarG)
        val english = nutritionLabel(
            """
            Nutrition information per 100 g: Energy 2252 kJ / 540 kcal,
            Fat 31 g, of which saturates 18 g, Carbohydrate 58 g,
            of which sugars 56 g, Protein 6.3 g, Salt 0.24 g
            """.trimIndent(),
        )
        assertEquals(listOf(540.0, 31.0, 58.0, 6.3, 56.0), english.macros())
        val german = nutritionLabel(
            """
            Nährwerte pro 100 g: Energie 2252 kJ / 540 kcal, Fett 31 g, davon gesättigte
            Fettsäuren 18 g, Kohlenhydrate 58 g, davon Zucker 56 g, Eiweiß 6,3 g, Salz 0,24 g
            """.trimIndent(),
        )
        assertEquals(listOf(540.0, 31.0, 58.0, 6.3, 56.0), german.macros())
        val american = nutritionLabel(
            "Calories 90, Total Fat 0.5g (1% DV), Sat. Fat 0g (0% DV), Trans Fat 0g, Sodium 10mg (0% DV), " +
                "Total Carb. 19g (7% DV), Total Sugars 12g, Protein 1g",
        )
        assertEquals(listOf(90.0, 0.5, 19.0, 1.0, 12.0), american.macros())
        // The second figure of a sub-row is the next column's, and no fat.
        assertNull(nutritionLabel("Fett, davon gesättigte Fettsäuren 6,5 g 1,1 g").fatG)
        assertEquals(12.0, nutritionLabel("Lípidos 12 g").fatG!!, 0.0)
    }

    /** "Calories" states its unit: the footnote's 9 is not the calories to its kilojoules. */
    @Test
    fun aFootnotesFiguresArePairedWithNoCalories() {
        val label = nutritionLabel("Calories 45\nCalories per gram: Fat 9 Carbohydrate 4 Protein 4")
        assertEquals(45.0, label.kcal!!, 0.0)
        val line = nutritionLabel("Calories 45 Total Fat 0 g Calories per gram: Fat 9 Carbohydrate 4 Protein 4")
        assertEquals(45.0, line.kcal!!, 0.0)
        assertEquals(250.0, nutritionLabel("Calories 250 Fat Cal. 60").kcal!!, 0.0)
    }

    /** What the box-by-box reading could not pair is taken from the one that read the row whole. */
    @Test
    fun theFirstGoodReadingKeepsTheSodiumOfAnother() {
        fun box(x: Int, y: Int, text: String) = TextBox(Box(x, y, x + 100, y + 20), text)
        val page = listOf(
            box(0, 0, "Nutrition per 100 g"),
            box(0, 30, "Energy 250 kcal"),
            box(0, 60, "Fat 10 g"),
            box(0, 90, "Protein 5 g"),
            box(0, 120, "Carbohydrate 35 g"),
            box(300, 149, "250 mg"),
            box(0, 150, "Sodium"),
        )
        assertEquals(250.0, LabelReader.readingsOf(page).first { it.proteinG != null }.sodiumMg!!, 0.0)
    }

    /** The table's own title says "per 100 g" too, across both columns; the narrow heading decides. */
    @Test
    fun theColumnIsTheOneUnderItsOwnHeading() {
        fun box(x0: Int, x1: Int, y: Int, text: String) = TextBox(Box(x0, y, x1, y + 20), text)
        val page = listOf(
            box(0, 300, 0, "Nutrition information per 100 g"),
            box(200, 300, 30, "Per serving"),
            box(400, 500, 30, "Per 100 g"),
            box(0, 100, 60, "Fat"),
            box(220, 280, 60, "3 g"),
            box(420, 480, 60, "10 g"),
        )
        assertTrue("Fat 10 g" in page.asPerHundredColumn()!!)
    }

    /** A title over the whole table is no column's heading, whichever column its middle falls on. */
    @Test
    fun aTitleOverEveryColumnHeadsNone() {
        fun box(x0: Int, x1: Int, y: Int, text: String) = TextBox(Box(x0, y, x1, y + 20), text)
        val page = listOf(
            box(0, 500, 0, "Nutrition information per 100 g"),
            box(200, 300, 30, "Per serving"),
            box(380, 500, 30, "Per 100 g"),
            box(0, 100, 60, "Fat"),
            box(220, 280, 60, "3 g"),
            box(420, 480, 60, "10 g"),
        )
        assertTrue("Fat 10 g" in page.asPerHundredColumn()!!)
    }

    /** "Sodium (mg) 1,200" is twelve hundred, with the unit in the row's name as beside the figure. */
    @Test
    fun aThousandsGroupKeepsItsUnitWhereverItIsPrinted() {
        assertEquals(1200.0, nutritionLabel("Sodium (mg) 1,200").sodiumMg!!, 0.01)
        assertEquals(480.0, nutritionLabel("Salt (mg) 1,200").sodiumMg!!, 0.01)
        assertEquals(400.1, nutritionLabel("Energy (kJ) 1.674").kcal!!, 0.1)
        assertEquals("grams keep their decimals", 125.0, nutritionLabel("Sodium (g) 0.125").sodiumMg!!, 0.01)
    }

    @Test
    fun aTurkishTableInCapitalsIsRead() {
        val label = nutritionLabel(
            "100 G İÇİN\n1 Porsiyon (30 g)\nENERJİ 520 kcal\nYAĞ 30 g\nKARBONHİDRAT 55 g\nPROTEİN 6 g\nLİF 2 g",
        )
        assertTrue(label.perHundred)
        assertNull(label.perServingG)
        assertEquals(
            listOf(520.0, 30.0, 55.0, 6.0, 2.0),
            listOf(label.kcal, label.fatG, label.carbsG, label.proteinG, label.fiberG),
        )
    }

    /** The unit written out, in the languages whose word for a gram is longer than the English one. */
    @Test
    fun aServingInWrittenOutGramsKeepsItsWeight() {
        for (serving in listOf("Porción: 30 gramos", "Porção: 30 gramas", "Porzione: 30 grammi")) {
            assertEquals(serving, 30.0, nutritionLabel("$serving\nKcal 140").perServingG!!, 0.01)
        }
    }

    /** The bar is named for its protein; its 60 g are the serving. */
    @Test
    fun aServingNamedForANutrientIsStillTheServing() {
        val label = nutritionLabel(
            "Serving size 1 protein bar (60 g)\nCalories 220\nTotal Fat 8 g\nTotal Carbohydrate 22 g\nProtein 20 g",
        )
        assertEquals(60.0, label.perServingG!!, 0.0)
        assertEquals(20.0, label.proteinG!!, 0.0)
    }

    /** The serving in the heading of its column, and a unit left on the line its figure wrapped from. */
    @Test
    fun aServingInAHeadingAndAUnitBeforeAWrappedFigureAreRead() {
        assertEquals(30.0, nutritionLabel("Per serving (30 g)\nCalories 120\nProtein 5 g").perServingG!!, 0.0)
        val about = nutritionLabel("Serving size 1 protein bar (about 60 g)\nCalories 220\nTotal Fat 8 g\nProtein 20 g")
        assertEquals(60.0 to 20.0, about.perServingG to about.proteinG)
        val bar = nutritionLabel("Serving size 1 protein bar (approximately 60 g)\nCalories 220\nProtein 20 g")
        assertEquals(60.0 to 20.0, bar.perServingG to bar.proteinG)
        assertEquals(8.0, nutritionLabel("Per 100 g\nEnergy 120 kcal\nSalt (mg)\n20").sodiumMg!!, 0.01)
    }

    /** A weight printed ahead of the bracket is the serving's; what stands in the bracket is a count of it. */
    @Test
    fun aServingsOwnWeightIsKeptBeforeABracket() {
        val servings = mapOf(
            "30 g (about 12 crackers)" to 30.0,
            "28 g (1 oz)" to 28.0,
            "240 ml (8 fl oz)" to 240.0,
            "30 g (15 g dry)" to 30.0,
            "1 granola bar (40 g)" to 40.0,
            "2/3 cup (55 g)" to 55.0,
        )
        servings.forEach { (serving, grams) ->
            val label = nutritionLabel("Serving size $serving\nCalories 150\nTotal Fat 10 g")
            assertEquals(serving, grams, label.perServingG ?: 0.0, 0.0)
        }
    }

    /** A wrapped energy row keeps its first figure: alone, in a pair told apart by its ratio, or beside its kJ. */
    @Test
    fun aWrappedEnergyFigureIsReadWithNoUnitBesideIt() {
        assertEquals(200.0, nutritionLabel("Energy (kcal/kJ)\n200 / 837\nFat 8 g").kcal!!, 0.0)
        assertEquals(250.0, nutritionLabel("Serving size 1 cup (240 g)\nCalories\n250\nFat 8 g").kcal!!, 0.0)
        assertEquals(400.0, nutritionLabel("Energy (kJ)\n1.674 / 400 kcal").kcal!!, 0.0)
    }

    /** The Turkish heading that puts the serving first; the figures wanted are those of the 100 g beside it. */
    @Test
    fun aTurkishServingColumnIsNotThe100Grams() {
        val label = nutritionLabel("1 Porsiyon (30 g) | 100 G İÇİN\nEnerji 120 kcal 400 kcal\nYağ 3 g 10 g")
        assertEquals(listOf(400.0, 10.0, null), listOf(label.kcal, label.fatG, label.perServingG))
    }

    /** The recogniser opens a word in the middle: "serv ing" heads the serving's column all the same. */
    @Test
    fun aHeadingBrokenInsideAWordStillNamesItsColumn() {
        val label =
            nutritionLabel("Per serv ing (30 g) Per 100 g\nEnergy 120 kcal 400 kcal\nFat 3 g 10 g\nProtein 3 g 10 g")
        assertEquals(Triple(400.0, 10.0, 10.0), Triple(label.kcal, label.fatG, label.proteinG))
    }

    @Test
    fun aPolishSaltRowIsRead() {
        val label = nutritionLabel("W 100 g\nEnergia 250 kcal\nBiałko 5 g\nSól 1,2 g")
        assertEquals(480.0, label.sodiumMg!!, 10.0)
    }
}
