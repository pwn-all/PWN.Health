package com.pwnall.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Sheets whose columns, headings and dates are laid out so that a figure can be taken for its neighbour. */
class LabSheetLayoutTest {
    private val today = LocalDate.of(2026, 9, 25)

    /** Two results under the assay's floor, each beside the last visit's figure, say nothing of the ranges' place. */
    @Test
    fun censoredResultsDoNotPutTheRangesFirst() {
        val twice = scan(row("CRP", "<5", "mg/L", "8", "0 - 5"), row("ALT", "<10", "U/L", "28", "0 - 40"))
        assertEquals(emptyList<SheetReading>(), twice.readings)
        // Nor is the figure in the same box the result: the sign stands before it.
        assertTrue(scan(row("CRP", "<5 8", "mg/L")).readings.isEmpty())
        assertEquals(8.0, scan(row("CRP", "8 (<5)", "mg/L")).readings.single().value, 1e-9)
    }

    @Test
    fun aCensoredResultOnACardIsNotTheFigureUnderIt() {
        assertTrue(scan(row("CRP"), row("< 3.0 mg/L"), row("Previous: 8.2 mg/L")).readings.isEmpty())
        val card = scan(row("CRP"), row("Normal range: <5.0 mg/L"), row("8.2 mg/L"))
        assertEquals(8.2, card.readings.single().value, 1e-9)
        val apart = scan(row("CRP"), row("Normal range:", "<5.0 mg/L"), row("8.2 mg/L"))
        assertEquals(8.2, apart.readings.single().value, 1e-9)
        // A result past the assay's edge under the range is still the result, and the figure after it is not.
        val under = arrayOf(row("CRP"), row("Normal range:", "<5.0 mg/L"), row("<3.0 mg/L"))
        assertTrue(scan(*under, row("Previous: 8.2 mg/L")).readings.isEmpty())
        assertTrue(scan(*under, row("8.2 mg/L")).readings.isEmpty())
        // "Normal" alone is the result's flag, and the result is past the assay's edge.
        assertTrue(scan(row("CRP", "Normal", "<5", "mg/L", "8")).readings.isEmpty())
        assertTrue(scan(row("CRP", "<5 Normal", "mg/L", "8")).readings.isEmpty())
        assertEquals(8.0, scan(row("CRP", "Normal <5", "mg/L", "8")).readings.single().value, 1e-9)
    }

    /** A column headed "Previous" is still a column: the figure under it is the last visit's. */
    @Test
    fun aPreviousColumnIsNeverTheResult() {
        val heads = arrayOf(row("Test", "Current", "Previous"), row("", "20.06.2026", "20.03.2026"))
        assertTrue(scan(*heads, row("Glucose", "Pending", "90", "mg/dL")).readings.isEmpty())
        val both = scan(*heads, row("Glucose", "95", "90", "mg/dL"))
        assertEquals(95 / 18.016, both.readings.single().value, 1e-6)
        assertEquals(LocalDate.of(2026, 6, 20), both.day)
        val beside = row("Collected", "20.06.2026", "Previous", "20.03.2026")
        val pending = scan(beside, row("Glucose", "Pending", "", "90", "mg/dL"))
        assertTrue(pending.readings.isEmpty())
        val joined = row("Collected", "20.06.2026", "Previous 20.03.2026")
        assertTrue(scan(joined, row("Glucose", "Pending", "90", "mg/dL")).readings.isEmpty())
        listOf("Current", "Collected", "Aktuell").forEach { word ->
            val labelled = row("Test", "$word 20.06.2026", "Previous 20.03.2026")
            assertTrue(word, scan(labelled, row("Glucose", "Pending", "90", "mg/dL")).readings.isEmpty())
            val two = scan(labelled, row("Glucose", "95", "90", "mg/dL"))
            assertEquals(word, 95 / 18.016, two.readings.single().value, 1e-6)
        }
    }

    /** A figure the sheet itself calls the last visit's is not this one's, in one box or two. */
    @Test
    fun aFigureCalledPreviousIsNotTheResult() {
        assertTrue(scan(row("CRP"), row("Previous: 8.2 mg/L")).readings.isEmpty())
        assertTrue(scan(row("CRP", "Previous", "8.2", "mg/L")).readings.isEmpty())
        assertEquals(4.1, scan(row("CRP", "4.1", "mg/L", "Previous 8.2")).readings.single().value, 1e-9)
        // With its date in the box, and with the word at the end of this visit's own.
        assertTrue(scan(row("CRP"), row("Previous (20.03.2026):", "8.2 mg/L")).readings.isEmpty())
        assertTrue(scan(row("CRP", "Pending", "Previous 20.03.2026", "8.2", "mg/L")).readings.isEmpty())
        assertTrue(scan(row("CRP", "Pending", "Previous", "20.03.2026", "8.2", "mg/L")).readings.isEmpty())
        assertEquals(4.1, scan(row("CRP", "4.1 mg/L Previous:", "8.2 mg/L")).readings.single().value, 1e-9)
        assertTrue(scan(row("CRP", "Pending", "8.2 mg/L (previous)")).readings.isEmpty())
        assertTrue(scan(row("CRP", "4.1 mg/L Previous", "8.2 mg/L")).readings.isEmpty())
        // The words of a name are not a label: the figure is the last three months', and this visit's.
        assertEquals(5.6, scan(row("HbA1c (last 3 months)", "5.6", "%")).readings.single().value, 1e-9)
    }

    @Test
    fun aRowWithoutItsFigureTakesNoneFromAbove() {
        val above = row("ALB", "42", "g/L", "35 - 50")
        assertTrue(scan(above, row("Hemoglobin Pending")).readings.isEmpty())
        assertTrue(scan(above, row("Hemoglobin", "-", "g/L", "120 - 160")).readings.isEmpty())
    }

    @Test
    fun aNameInTwoBoxesIsOneNameAcrossAWiderGapAndAfterAFlag() {
        for (head in listOf("Non-HDL", "H Non-HDL")) {
            val sheet = listOf(
                TextBox(Box(0, 0, 100, 18), head),
                TextBox(Box(130, 0, 240, 18), "Cholesterol"),
                TextBox(Box(400, 0, 460, 18), "145"),
                TextBox(Box(500, 0, 560, 18), "mg/dL"),
            )
            assertTrue(head, scanLabSheet(sheet, today, false).readings.isEmpty())
        }
    }

    @Test
    fun aGroupOfThousandsIsNoVoteForItsOwnDecimalMark() {
        val result = scan(row("Glucose", "5,2", "mmol/L"), row("Ferritin", "1.200", "ng/mL"))
        assertEquals(1200.0, result.readings.single { it.marker == LabMarker.FERRITIN }.value, 1e-6)
        assertEquals(1.02, scan(row("Urinalysis"), row("Specific gravity", "1.020")).readings.single().value, 1e-9)
    }

    @Test
    fun onlyTheRowTheFigureCameOffSaysFasting() {
        val result = scan(row("Fasting glucose", "Pending"), row("Glucose random", "7.5", "mmol/L"))
        assertEquals(7.5, result.readings.single().value, 1e-9)
        assertFalse(result.fasting)
    }

    @Test
    fun thePreviousCollectionIsNotTheDraw() {
        val glucose = row("Glucose", "5.2", "mmol/L")
        val day = LocalDate.of(2026, 6, 20)
        assertEquals(day, scan(row("Collected 20.06.2026"), row("Previous collection 20.03.2026"), glucose).day)
        assertEquals(day, scan(row("Previous collection 20.03.2026", "Collected 20.06.2026"), glucose).day)
    }

    /** Whoever stands on the line of dates, and whatever clock follows each, the words over them name them. */
    @Test
    fun datesUnderTheirLabelsAreNamedPastOtherWords() {
        val glucose = row("Glucose", "5.2", "mmol/L", "3.9 - 5.6")
        val named = scan(row("Patient", "Collected", "Reported"), row("Jane Doe", "15/01/2025", "17/01/2025"), glucose)
        assertEquals(LocalDate.of(2025, 1, 15), named.day)
        assertEquals(5.2, named.readings.single().value, 1e-9)
        val timed = scan(
            row("", "Collected", "Received", "Reported"),
            row("", "15/01/2025 08:30 AM", "16/01/2025 09:15 AM", "17/01/2025 02:00 PM"),
            glucose,
        )
        assertEquals(LocalDate.of(2025, 1, 15), timed.day)
        assertEquals(5.2, timed.readings.single().value, 1e-9)
    }

    /** Two days of one visit side by side, whatever the laboratory calls the second, are no two visits' columns. */
    @Test
    fun aVisitsTwoDaysHeadNoColumns() {
        val glucose = row("Glucose", "5.2", "mmol/L", "3.9 - 5.6")
        listOf(
            "Collected" to "Resulted",
            "Sample date" to "Registered",
            "Дата взятия" to "Дата выполнения",
            "Entnahme" to "Befunddatum",
        ).forEach { (drawn, handled) ->
            val sheet = scan(row(drawn, handled), row("15/01/2025", "17/01/2025"), glucose)
            assertEquals(handled, LocalDate.of(2025, 1, 15), sheet.day)
            assertEquals(handled, 5.2, sheet.readings.single().value, 1e-9)
        }
    }

    /** "Date:" in a box over the first name is a label, not the beginning of the name. */
    @Test
    fun aLabelOverTheFirstNameLeavesTheDateItsOwn() {
        val result = scan(
            row("Date:", "15/01/2025"),
            row("Glucose", "5.2", "mmol/L", "3.9 - 5.6"),
            row("Printed: 17/01/2025"),
        )
        assertEquals(LocalDate.of(2025, 1, 15), result.day)
        assertEquals(5.2, result.readings.single().value, 1e-9)
    }

    /** "İ" lowercased is two characters, and the date after it is still cut out where it stands. */
    @Test
    fun aTurkishCapitalMovesNoDate() {
        val result = scan(row("İstem Tarihi 01.05.2026"), row("Glukoz", "5,2", "mmol/L"))
        assertEquals(LocalDate.of(2026, 5, 1), result.day)
        assertEquals(5.2, result.readings.single().value, 1e-9)
    }

    @Test
    fun aThirdCopyInAnotherUnitSettlesNoConflict() {
        val twice = arrayOf(row("Glucose", "5.2", "mmol/L"), row("Glucose", "5.3", "mmol/L"))
        assertTrue(scan(*twice, row("Glucose", "95", "mg/dL")).readings.isEmpty())
    }

    /** An old sheet's date is not turned round for being old: only one the region's order cannot read is. */
    @Test
    fun anArchivedDateKeepsTheRegionsOrder() {
        val sheet = boxes(row("Collected 01/02/2025"), row("Glucose", "5.2", "mmol/L"))
        assertEquals(LocalDate.of(2025, 1, 2), scanLabSheet(sheet, LocalDate.of(2026, 1, 15), true).day)
    }

    @Test
    fun aTotalNamingBothSharesIsTheTotal() {
        val result = scan(
            row("Vitamin D, total (D2+D3)", "30", "ng/mL"),
            row("25-OH D2", "12", "ng/mL"),
            row("25-OH D3", "18", "ng/mL"),
        )
        assertEquals(75.0, result.readings.single().value, 1.0)
    }

    private fun row(vararg cells: String): List<String> = cells.toList()

    private fun boxes(vararg rows: List<String>): List<TextBox> = rows.flatMapIndexed { y, cells ->
        cells.mapIndexed { x, text ->
            val start = if (x == 0) 0 else 260 + (x - 1) * 150
            TextBox(Box(start, y * 40, start + if (x == 0) 220 else 120, y * 40 + 18), text)
        }
    }

    private fun scan(vararg rows: List<String>): LabSheetScan = scanLabSheet(boxes(*rows), today, false)
}
