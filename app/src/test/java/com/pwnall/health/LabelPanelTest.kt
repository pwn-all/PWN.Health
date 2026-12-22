package com.pwnall.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The three rules that read a panel by where its ink is rather than by what order the boxes came
 * back in: which column the figures belong to, which figure is the headline, and where the panel
 * is on the photograph when the whole frame turned out to be unreadable.
 */
class LabelPanelTest {
    @Test
    fun theColumnTheHeaderNamesIsTheOneKept() {
        val page = listOf(
            box(300, 0, 520, 20, "Avg quantity per serving"),
            box(560, 0, 780, 20, "Avg quantity per 100 g"),
            box(0, 40, 120, 60, "Energy"),
            box(320, 40, 400, 60, "593"),
            box(600, 40, 690, 60, "1190"),
            box(0, 80, 120, 100, "Protein"),
            box(320, 80, 380, 100, "3.4"),
            box(600, 80, 660, 100, "6.8"),
        )

        val kept = requireNotNull(page.asPerHundredColumn())

        assertTrue(kept, kept.contains("1190") && !kept.contains("593"))
        assertTrue(kept, kept.contains("6.8") && !kept.contains("3.4"))
        // The header is the parser's evidence for the basis it just chose.
        assertTrue(nutritionLabel(kept).perHundred)
    }

    /** One box that heads both columns: its middle is over neither, and the order it names them in decides. */
    @Test
    fun aHeadingOverBothColumnsGoesByItsOrder() {
        fun kept(heading: String) = requireNotNull(
            listOf(
                box(150, 0, 420, 20, heading),
                box(0, 40, 120, 60, "Protein"),
                box(180, 40, 220, 60, "3.4"),
                box(380, 40, 420, 60, "6.8"),
            ).asPerHundredColumn(),
        )

        assertTrue(kept("Per serving (30 g) Per 100 g").let { "6.8" in it && "3.4" !in it })
        assertTrue(kept("Per 100 g Per serving (30 g)").let { "3.4" in it && "6.8" !in it })
        assertTrue(kept("Wartość w 100 g | w porcji (30 g)").let { "3.4" in it && "6.8" !in it })
        assertTrue(kept("Portionsgröße 30 g | pro 100 g | pro Portion").let { "3.4" in it && "6.8" !in it })
    }

    /** Kilojoules and calories in boxes of their own are one column's energy, not two columns. */
    @Test
    fun anEnergyInBothUnitsIsReadFromTheHundredGramsColumn() {
        listOf("Per serving (50 g) Per 100 g" to 200.0, "Nährwerte je 100 g | je Portion (50 g)" to 100.0)
            .forEach { (heading, kcal) ->
                val page = listOf(
                    box(150, 0, 620, 20, heading),
                    box(0, 40, 120, 60, "Energy"),
                    box(150, 40, 240, 60, "418 kJ"),
                    box(260, 40, 350, 60, "100 kcal"),
                    box(420, 40, 510, 60, "837 kJ"),
                    box(530, 40, 620, 60, "200 kcal"),
                    box(0, 80, 120, 100, "Protein"),
                    box(200, 80, 260, 100, "4 g"),
                    box(480, 80, 540, 100, "8 g"),
                )
                val label = nutritionLabel(requireNotNull(page.asPerHundredColumn()))
                assertEquals(heading, kcal to kcal / 25, label.kcal to label.proteinG)
            }
    }

    /** Four energy boxes are two pairs, with a comma in the thousands or without a unit on any of them. */
    @Test
    fun energyPairsAreReadHoweverTheyArePrinted() {
        fun kcal(vararg energy: String) = nutritionLabel(
            requireNotNull(
                listOf(
                    box(150, 0, 620, 20, "Per 100 g Per serving (50 g)"),
                    box(0, 40, 120, 60, "Energy (kJ/kcal)"),
                    box(150, 40, 240, 60, energy[0]),
                    box(260, 40, 350, 60, energy[1]),
                    box(420, 40, 510, 60, energy[2]),
                    box(530, 40, 620, 60, energy[3]),
                    box(0, 80, 120, 100, "Protein"),
                    box(200, 80, 260, 100, "8 g"),
                    box(480, 80, 540, 100, "4 g"),
                ).asPerHundredColumn(),
            ),
        ).kcal

        assertEquals(400.0, kcal("1,674 kJ", "400 kcal", "837 kJ", "200 kcal")!!, 0.5)
        assertEquals(20.0, kcal("84", "20", "42", "10")!!, 0.5)
    }

    /** "100 g" alone heads a column when a serving's stands beside it. */
    @Test
    fun aBareHundredHeadsItsColumn() {
        val page = listOf(
            box(180, 0, 260, 20, "100 g"),
            box(360, 0, 520, 20, "1 Portion (30 g)"),
            box(0, 40, 120, 60, "Protein"),
            box(190, 40, 240, 60, "6.8 g"),
            box(400, 40, 450, 60, "2.0 g"),
        )
        val kept = requireNotNull(page.asPerHundredColumn())
        assertTrue(kept, "6.8" in kept && "2.0" !in kept)
        assertTrue(kept, nutritionLabel(kept).perHundred)
    }

    /** One column of figures has nothing to disambiguate, and the rule stands aside. */
    @Test
    fun oneColumnIsLeftAlone() {
        val page = listOf(
            box(0, 0, 200, 20, "Nutrition information per 100 g"),
            box(0, 40, 120, 60, "Protein"),
            box(300, 40, 360, 60, "6.8"),
        )

        assertNull(page.asPerHundredColumn())
    }

    /** One column with its kilojoules and calories boxed apart is one energy, and both boxes stay. */
    @Test
    fun anEnergyBoxedApartInOneColumnIsNotTwoColumns() {
        fun kcal(name: String, first: String, second: String) = LabelReader.readingsOf(
            listOf(
                box(280, 0, 480, 20, "per 100 g"),
                box(0, 40, 160, 60, name),
                box(300, 40, 360, 60, first),
                box(380, 40, 440, 60, second),
                box(0, 80, 160, 100, "Protein"),
                box(300, 80, 360, 100, "3.4 g"),
            ),
        ).first().kcal

        assertEquals(372.0, kcal("Energy", "1569 kJ", "372 kcal")!!, 0.0)
        assertEquals(59.0, kcal("Energy (kJ/kcal)", "250", "59")!!, 0.0)
    }

    /** Both units in one cell are a figure like any other, and the serving's cell goes with its column. */
    @Test
    fun anEnergyInOneCellIsAFigureOfItsColumn() {
        val page = listOf(
            box(280, 0, 400, 20, "Per bar (45g)"),
            box(480, 0, 600, 20, "Per 100g"),
            box(0, 40, 160, 60, "Energy"),
            box(270, 40, 410, 60, "909kJ/217kcal"),
            box(470, 40, 610, 60, "2020kJ/483kcal"),
            box(0, 80, 160, 100, "Protein"),
            box(310, 80, 370, 100, "3.4 g"),
            box(510, 80, 570, 100, "7.6 g"),
        )
        val label = LabelReader.readingsOf(page).first()
        assertEquals(listOf(483.0, 7.6), listOf(label.kcal, label.proteinG))
    }

    /**
     * A tuna tin photographed at arm's length: "110" survives at twice the height of everything
     * else and the word beside it does not. The largest type on a nutrition panel is always the
     * calories, which is how a person reads one across a shop aisle.
     */
    @Test
    fun theLoudestFigureOnAPanelIsItsCalories() {
        val panel = listOf(
            box(0, 0, 180, 30, "Nutrition Facts"),
            box(0, 40, 100, 115, "110"),
            box(120, 50, 200, 80, "Total Fat"),
            box(220, 50, 260, 80, "5.0g"),
            box(120, 90, 200, 120, "Sodium"),
            box(220, 90, 280, 120, "860mg"),
            box(120, 130, 200, 160, "Protein"),
            box(220, 130, 260, 160, "18g"),
        )

        assertEquals(110.0, requireNotNull(panel.headlineFigure()), 0.01)
    }

    /** Nothing about a page of ingredients says its biggest number is a calorie count. */
    @Test
    fun aPageThatIsNotAPanelHasNoHeadline() {
        val page = (0..9).map { box(0, it * 40, 300, it * 40 + 30, "Ingredients: water, sugar $it") } +
            box(0, 400, 200, 500, "250")

        assertNull(page.headlineFigure())
    }

    /** The panel is the crowd of words and figures; a frame that is all panel is not worth cutting. */
    @Test
    fun thePanelIsCutOutOnlyWhenItIsPartOfTheFrame() {
        val corner = (0..9).map { box(700 + it, 700 + it * 20, 900, 720 + it * 20, "Protein 7g") }
        assertNotNull(corner.panelBounds(2000, 2000))

        val everywhere = (0..9).map { box(0, it * 200, 2000, it * 200 + 150, "Calories 250") }
        assertNull(everywhere.panelBounds(2000, 2000))
    }

    /** A crop is the same pixels, and a stretch keeps the size while pulling the ends apart. */
    @Test
    fun theRasterCropsAndStretches() {
        val flat = Raster(64, 64, IntArray(64 * 64) { 0xFF808080.toInt() })
        val cut = requireNotNull(flat.cropped(Box(0, 0, 200, 200)))
        assertEquals(64, cut.width)
        // Below a crop worth reading, nothing is returned rather than a strip of pixels.
        assertNull(flat.cropped(Box(0, 0, 8, 8)))

        val dim = Raster(8, 8, IntArray(64) { index -> if (index < 32) 0xFF404040.toInt() else 0xFF808080.toInt() })
        val stretched = dim.stretched()
        assertEquals(dim.width, stretched.width)
        assertTrue(stretched.argb.max() >= dim.argb.max())
    }

    private fun box(x0: Int, y0: Int, x1: Int, y1: Int, text: String) = TextBox(Box(x0, y0, x1, y1), text)

    /**
     * The ladder keeps the first rich parse it meets, and the box-by-box assembly of a two-column
     * panel is rich too — with the serving column's figures, which stand nearest each nutrient's
     * name. The column the header names has to be offered first, or an Australian tin reads its
     * "per serving" numbers and files them as per 100 g.
     */
    @Test
    fun theNamedColumnIsOfferedBeforeTheBoxes() {
        val page = listOf(
            box(300, 0, 520, 20, "Avg quantity per serving"),
            box(560, 0, 780, 20, "Avg quantity per 100 g"),
            box(0, 40, 120, 60, "Energy"),
            box(320, 40, 400, 60, "593 kJ"),
            box(600, 40, 690, 60, "1190 kJ"),
            box(0, 80, 120, 100, "Protein"),
            box(320, 80, 380, 100, "3.4 g"),
            box(600, 80, 660, 100, "6.8 g"),
            box(0, 120, 120, 140, "Fat"),
            box(320, 120, 380, 140, "0.5 g"),
            box(600, 120, 660, 140, "1.0 g"),
            box(0, 160, 160, 180, "Carbohydrate"),
            box(320, 160, 380, 180, "15 g"),
            box(600, 160, 660, 180, "30 g"),
        )

        val first = LabelReader.readingsOf(page).first()

        assertEquals(6.8, first.proteinG!!, 0.01)
        assertEquals(30.0, first.carbsG!!, 0.01)
        assertEquals(1_190 / 4.184, first.kcal!!, 1.0)
        assertTrue(first.perHundred)
    }
}
