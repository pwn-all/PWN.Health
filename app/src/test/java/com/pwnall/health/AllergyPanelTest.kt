package com.pwnall.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Synthetic panels laid out like a Polycheck sheet: code and name, class, IgE in kU/L. */
class AllergyPanelTest {
    @Test
    fun readsCodeNameClassAndFigure() {
        val rows = readAllergyPanel(
            boxes(
                row("Алергени", "Клас", "IgE [kU/l]"),
                row("f02 молоко", "0", "<0 .15"),
                row("f13 apaxic", "1", "0 .36"),
                row("е02/е05 епітелій собаки", "0", "<0.15"),
                row("d02 kлiщ D. farinae", "2", "0,74"),
                row("fx10 f04 / f05 / f06 / f07 - Пшениця, жито, ячмінь"),
            ),
        )
        assertEquals(listOf("f2", "f13", "e2/e5", "d2"), rows.map { it.code })
        val milk = rows[0]
        assertEquals("молоко", milk.name)
        assertTrue(milk.below)
        assertEquals(0.15, milk.kuL, 1e-9)
        assertFalse(milk.positive)
        val peanut = rows[1]
        // Spelt in the letters both alphabets share, on a panel printed in Cyrillic: Cyrillic.
        assertEquals("арахіс", peanut.name)
        assertEquals("кліщ D. farinae", rows[3].name)
        assertEquals(0.36, peanut.kuL, 1e-9)
        assertEquals(1, peanut.igeClass)
        assertTrue(peanut.positive)
        assertEquals(Allergen.PEANUTS, peanut.foodAllergen())
        assertEquals(2, rows[3].igeClass)
        assertNull(rows[3].foodAllergen()) // A mite is not one of the fourteen foods.
    }

    @Test
    fun aMissingClassComesFromTheStandardScale() {
        assertEquals(0, igeClassOf(0.34, below = false))
        assertEquals(1, igeClassOf(0.35, below = false))
        assertEquals(3, igeClassOf(3.5, below = false))
        assertEquals(6, igeClassOf(120.0, below = false))
        assertEquals(0, igeClassOf(0.5, below = true))
        val row = readAllergyPanel(boxes(row("f14 soy", "4.2"))).single()
        assertEquals(3, row.igeClass)
    }

    @Test
    fun onlyAllergenCodesOpenARow() {
        assertNull(allergenCode("B12"))
        assertNull(allergenCode("0"))
        assertNull(allergenCode("Клас"))
        assertEquals("f2", allergenCode("f02"))
        assertEquals("fx10", allergenCode("fx10"))
        assertEquals("e2/e5", allergenCode("е02/е05"))
        // A whole number the class could be is not the figure.
        assertTrue(readAllergyPanel(boxes(row("f13 peanut", "2"))).isEmpty())
    }

    /** A sign read into a box of its own is still the figure's, and a result past the ceiling keeps its own. */
    @Test
    fun aSignInABoxOfItsOwnBelongsToTheFigure() {
        val rows = readAllergyPanel(
            boxes(row("f13 Peanut", "<", "0.35"), row("f14 Soy <", "0.35"), row("f2 Milk", ">100")),
        )
        assertEquals(listOf("<0.35", "<0.35", ">100"), rows.map { it.figureText() })
        assertEquals(listOf(0, 0, 6), rows.map { it.igeClass })
        assertEquals(listOf("Peanut", "Soy", "Milk"), rows.map { it.name })
        assertEquals(rows, decodeAllergenRows(encodeAllergenRows(rows)))
    }

    /**
     * A panel's file can carry the other tests of the same visit, and "T4" or "С3" reads as an allergen
     * code. Their reference ranges run well past the 0.35 an allergen's stops at, and that turns them
     * away; the allergen beside them, with its own range, stays.
     */
    @Test
    fun anOrdinaryTestOnTheSameSheetIsNotReadAsAnAllergen() {
        val rows = readAllergyPanel(
            boxes(
                row("Т4 свободный", "15.2", "пмоль/л", "9.0 - 19.0"),
                row("С3 компонент комплемента", "1,2", "г/л", "0,9-1,8"),
                row("f13 арахис", "0.36", "кЕдА/л", "0 - 0.35"),
            ),
        )
        assertEquals(listOf("f13"), rows.map { it.code })
        assertEquals(0.36, rows.single().kuL, 1e-9)
    }

    @Test
    fun mixesAreNotOfferedAsOneFood() {
        val mix = AllergenResult("fx10", "wheat, rye, barley, oats", 2.0, below = false, igeClass = 2)
        assertNull(mix.foodAllergen())
    }

    @Test
    fun thePanelTravelsInTheLabRowsPayload() {
        val rows = listOf(
            AllergenResult("f13", "арахіс", 0.36, below = false, igeClass = 1),
            AllergenResult("f2", "молоко", 0.15, below = true, igeClass = 0),
        )
        val entry = allergyPanelEntry("Allergy panel", "content://doc/1", LocalDate.of(2026, 10, 1), "note", rows)
        assertEquals(KIND_LABS, entry.kind)
        assertEquals(rows, entry.allergyPanel())
        assertEquals(1, medicalAttachments(entry.labAttachments()).size)
        val document = labDocumentEntry(AttachmentKind.OTHER, "x", "f", LocalDate.of(2026, 10, 1), "")
        assertTrue(document.allergyPanel().isEmpty())
    }

    @Test
    fun theDoctorsSheetPrintsThePanelBesideWhatThePersonSaid() {
        val panel = allergyPanelEntry(
            "Allergy panel",
            "content://doc/1",
            LocalDate.of(2026, 10, 1),
            "",
            listOf(
                AllergenResult("f13", "арахіс", 0.36, below = false, igeClass = 1),
                AllergenResult("d2", "кліщ D. farinae", 0.74, below = false, igeClass = 2),
                AllergenResult("f2", "молоко", 0.15, below = true, igeClass = 0),
            ),
        )
        val section = printedAllergies(panel)
        assertEquals(SectionPresence.PRESENT, section.presence)
        assertEquals(R.string.report_caveat_allergy_panel, section.caveatRes)
        // "None that I know of", the panel's count, and its two positives — the negative stays out.
        assertEquals(4, section.rows.size)
        assertEquals(ReportText.Res(R.string.allergy_none_known), section.rows[0].label)
        assertEquals(ReportText.Plain("f13 арахіс"), section.rows[2].label)
        assertEquals(ReportText.Plain("d2 кліщ D. farinae"), section.rows[3].label)
    }

    /** Foods and pollens come as two files of one visit, and neither may keep the other off the sheet. */
    @Test
    fun everyPanelOnFileIsPrintedAndAnAllergenTestedAgainOnce() {
        val visit = LocalDate.of(2026, 10, 1)
        val before = visit.minusMonths(7)
        val nut = AllergenResult("f13", "peanut", 5.0, below = false, igeClass = 3)
        val mite = AllergenResult("d2", "mite", 0.74, below = false, igeClass = 2)
        val birch = AllergenResult("t3", "birch", 1.0, below = false, igeClass = 2)
        fun panel(day: LocalDate, vararg rows: AllergenResult) = allergyPanelEntry("", "f", day, "", rows.toList())

        val section = printedAllergies(
            panel(before, nut.copy(kuL = 0.4, igeClass = 1), birch),
            panel(visit, nut),
            panel(visit, mite),
        )

        fun names(vararg rows: AllergenResult) = rows.map { "${it.code} ${it.name}" }.toSet()
        fun heading(day: LocalDate) = section.rows.indexOfFirst {
            it.label == ReportText.Res(R.string.report_allergy_panel, listOf(ReportText.Day(day)))
        }
        fun printed(from: Int, to: Int) = section.rows.subList(from + 1, to).map { (it.label as ReportText.Plain).text }
        assertEquals(names(nut, mite), printed(heading(visit), heading(before)).toSet())
        assertEquals(names(birch), printed(heading(before), section.rows.size).toSet())
    }

    private fun printedAllergies(vararg panels: JournalEntry): ReportSection {
        val today = LocalDate.of(2026, 10, 17)
        val profile =
            UserProfile(sex = "FEMALE", weightKg = 60.0, heightCm = 165, birthDate = "1990-01-01", allergies = "NONE")
        return doctorReport(
            sources = ReportSources(profile, panels.toList(), emptyList()),
            request = ReportRequest(from = today.minusMonths(3), to = today),
            today = today,
            zone = java.time.ZoneOffset.UTC,
        ).sections.first { it.part == ReportPart.ALLERGIES }
    }

    @Test
    fun theRicherPassWins() {
        val latin = AllergyPanelScan(listOf(AllergenResult("f2", "- :", 0.15, below = true, igeClass = 0)))
        val cyrillic = AllergyPanelScan(listOf(AllergenResult("f2", "молоко", 0.15, below = true, igeClass = 0)))
        assertEquals(cyrillic, bestAllergyPanel(listOf(latin, cyrillic)))
    }

    /**
     * On a screen the figure takes the decimal mark of the language it is read in, as every other
     * figure there does; the doctor's sheet asks with no locale and keeps the sheet's point.
     */
    @Test
    fun theFigureTakesTheDecimalMarkOfTheLanguageOnScreen() {
        val mite = AllergenResult("d2", "mite", 0.74, below = false, igeClass = 2)
        val milk = AllergenResult("f2", "milk", 0.15, below = true, igeClass = 0)
        val hundred = AllergenResult("f13", "peanut", 100.0, below = false, igeClass = 6)

        assertEquals("0.74", mite.figureText())
        assertEquals("0,74", mite.figureText(java.util.Locale.forLanguageTag("ru")))
        assertEquals("<0,15", milk.figureText(java.util.Locale.GERMAN))
        assertEquals("100", hundred.figureText(java.util.Locale.GERMAN))
    }

    private fun row(vararg cells: String): List<String> = cells.toList()

    private fun boxes(vararg rows: List<String>): List<TextBox> = rows.flatMapIndexed { y, cells ->
        cells.mapIndexed { x, text ->
            val start = if (x == 0) 0 else 400 + (x - 1) * 120
            TextBox(Box(start, y * 40, start + if (x == 0) 360 else 90, y * 40 + 18), text)
        }
    }

    /** The unit in the figure's own box, and a reference after a figure that would not read. */
    @Test
    fun theReferenceIsNotTheResult() {
        listOf("f13 Peanut 2.40 kU/L", "f13 Peanut 2,40").forEach { box ->
            val joined = readAllergyPanel(boxes(row(box, "<0.35 kU/L"))).single()
            assertEquals("Peanut" to 2.4, joined.name to joined.kuL)
        }
        // A result that would not read leaves the row out rather than taking the reference for it.
        listOf(">100*", ">10O", "2.4O").forEach { box ->
            assertTrue(readAllergyPanel(boxes(row("f13 Peanut", box, "<0.35"))).isEmpty())
        }
        assertEquals(2.0, readAllergyPanel(boxes(row("f13 Peanut", "2 kU/L", "<0.35"))).single().kuL, 0.0)
        // A component's number is its name's: Ara h 2.
        assertEquals("Ara h 2", readAllergyPanel(boxes(row("f423 Ara h 2", "0.50"))).single().name)
        val row = readAllergyPanel(boxes(row("f13 Peanut", "2.40 kU/L", "<0.35"))).single()
        assertEquals(2.4, row.kuL, 1e-9)
        assertFalse(row.below)
        assertEquals(2, row.igeClass)
        assertEquals(0.74, readAllergyPanel(boxes(row("d2 mite", "0,74 кЕ/л"))).single().kuL, 1e-9)
        assertTrue(readAllergyPanel(boxes(row("f13 Peanut", "2.4O*", "<0.35"))).isEmpty())
        // The same with the code in a box of its own, and with the unread figure in the name's.
        val apart = readAllergyPanel(boxes(row("f13", "Peanut 2.40 kU/L", "<0.35 kU/L"))).single()
        assertEquals("Peanut" to 2.4, apart.name to apart.kuL)
        listOf("f13 Peanut 2.40*", "f13 Peanut 2.4O kU/L", "f13 Peanut >100*", "f13 Peanut 0.50 2.4O").forEach { box ->
            assertTrue(box, readAllergyPanel(boxes(row(box, "<0.35 kU/L"))).isEmpty())
        }
        assertTrue(readAllergyPanel(boxes(row("f13", "Peanut", "O.86", "<0.35"))).isEmpty())
        // Read into a box of its own as well, and then it is neither the result nor its class.
        val apartNumber = readAllergyPanel(boxes(row("f423 Ara h", "2", "<0.10", "0"))).single()
        assertEquals(listOf("Ara h 2", 0.1, true, 0), apartNumber.run { listOf(name, kuL, below, igeClass) })
        assertEquals("Bet v 1", readAllergyPanel(boxes(row("t215 Bet v", "1", "4.2"))).single().name)
        val recombinant = readAllergyPanel(boxes(row("f423 rAra h", "2", "<0.10"))).single()
        assertEquals(listOf("rAra h 2", 0.1, true), recombinant.run { listOf(name, kuL, below) })
        assertEquals("rAra h 2.0201", readAllergyPanel(boxes(row("f423 rAra h 2.0201", "0.50"))).single().name)
    }

    /** With the unit in the heading a whole result stands bare, and the "<0.35" after it is its reference. */
    @Test
    fun aBareWholeResultIsNotAClass() {
        val row = readAllergyPanel(boxes(row("f13 Peanut", "2", "<0.35"))).single()
        assertEquals(2.0, row.kuL, 0.0)
        assertFalse(row.below)
        assertEquals(2, row.igeClass)
        // A class after it that is not a two's says the "<0.10" is the result, and the first digit no figure at all.
        val none = readAllergyPanel(boxes(row("f13 Peanut", "2", "<0.10", "0"))).single()
        assertEquals(listOf(0.1, true, 0), none.run { listOf(kuL, below, igeClass) })
        // Beside a result of its own the digit is the class, and a class of nought goes with a "<0.35".
        assertEquals(0.74, readAllergyPanel(boxes(row("f13 Peanut", "2", "0.74"))).single().kuL, 0.0)
        val negative = readAllergyPanel(boxes(row("f13 Peanut", "0", "<0.35"))).single()
        assertTrue(negative.below)
        assertEquals(0, negative.igeClass)
    }
}
