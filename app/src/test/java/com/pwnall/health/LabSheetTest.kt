package com.pwnall.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** Synthetic documents: no patient names or personal reports are checked into the test suite. */
class LabSheetTest {
    private val today = LocalDate.of(2026, 9, 25)

    @Test
    fun convertsResultAndReferenceRangeTogether() {
        val value = scan(row("Glucose", "90", "mg/dL", "70 - 100")).readings.single()
        assertEquals(LabMarker.GLUCOSE, value.marker)
        assertEquals(90 / 18.016, value.value, 1e-6)
        assertEquals(70 / 18.016, value.range.low!!, 1e-6)
        assertEquals(100 / 18.016, value.range.high!!, 1e-6)
        assertEquals("mg/dL", value.printedUnit) // The form shows it on the chip the sheet printed.
    }

    @Test
    fun readsCyrillicNamesAndDecimalCommas() {
        val result = scan(row("Глюкоза", "5,2", "ммоль/л", "3,9 - 6,1"))
        assertEquals(5.2, result.readings.single().value, 1e-6)
    }

    @Test
    fun readsAccentsAndJapaneseNames() {
        assertEquals(LabMarker.HEMOGLOBIN, scan(row("Hämoglobin", "13,9", "g/dL", "12 - 16")).readings.single().marker)
        assertEquals(LabMarker.HEMOGLOBIN, scan(row("ヘモグロビン", "13.9", "g/dL", "12 - 16")).readings.single().marker)
    }

    @Test
    fun convertsPlateletPowersAndThousandsSeparators() {
        val a = scan(row("Platelets", "250", "10^3/uL", "150 - 400")).readings.single()
        val b = scan(row("Platelets", "250,000", "/uL", "150,000 - 400,000")).readings.single()
        assertEquals(250.0, a.value, 1e-6)
        assertEquals(a.value, b.value, 1e-6)
    }

    @Test
    fun convertsAffineHba1cAndItsRange() {
        val reading = scan(row("HbA1c", "42", "mmol/mol", "20 - 42")).readings.single()
        assertEquals(42 * 0.09148 + 2.152, reading.value, 1e-6)
        assertEquals(20 * 0.09148 + 2.152, reading.range.low!!, 1e-6)
        // And it fills the field's mmol/mol chip with the sheet's own 42, not 5.99416%.
        val chip = reading.marker.fieldUnit(reading.printedUnit, imperialUnits = false)
        assertEquals("mmol/mol", reading.printedUnit)
        assertEquals("42", labImportNumber(reading.value, chip))
        assertEquals("20", labImportNumber(reading.range.low, chip))
    }

    @Test
    fun refusesMissingOrIncompatibleUnits() {
        for (unit in listOf("", "bananas", "mg/L")) {
            val result = scan(row("Glucose", "90", unit))
            assertTrue("unit=$unit", result.readings.isEmpty())
            assertEquals(1, result.unread)
        }
    }

    @Test
    fun infersUnitOnlyWhenRangeDistinguishesIt() {
        val reading = scan(row("Glucose", "90", "", "70 - 100")).readings.single()
        assertEquals(90 / 18.016, reading.value, 1e-6)
        assertTrue(scan(row("Hemoglobin", "7.2", "", "7.3 - 9.5")).readings.isEmpty())
    }

    @Test
    fun rejectsOutOfBoundsAndNonNumericValues() {
        for (value in listOf("999999", "-5", "NaN", "Infinity", "positive", "<5")) {
            assertTrue(value, scan(row("Glucose", value, "mmol/L")).readings.isEmpty())
        }
    }

    @Test
    fun neverTreatsReferenceRangeAsResult() {
        assertTrue(scan(row("Glucose", "", "mmol/L", "3.9 - 6.1")).readings.isEmpty())
    }

    @Test
    fun conflictingDuplicateResultsAreOmitted() {
        val result = scan(row("Glucose", "5.2", "mmol/L"), row("Glucose", "6.2", "mmol/L"))
        assertTrue(result.readings.isEmpty())
        assertEquals(1, result.unread)
    }

    @Test
    fun agreeingDuplicatesCollapseToOne() {
        assertEquals(1, scan(row("Glucose", "5.2", "mmol/L"), row("Glucose", "5.2", "mmol/L")).readings.size)
    }

    @Test
    fun ratioAndUnsupportedNeighboursCannotBecomeResults() {
        assertTrue(scan(row("Cholesterol/HDL Ratio", "3.2", "mmol/L")).readings.isEmpty())
        val result = scan(row("Hemoglobin"), row("MCH", "29", "pg"))
        assertTrue(result.readings.isEmpty())
    }

    @Test
    fun urineSectionDoesNotBecomeBloodGlucose() {
        val result = scan(row("Urinalysis"), row("Glucose", "5", "mmol/L"), row("pH", "6.0"))
        assertFalse(result.readings.any { it.marker == LabMarker.GLUCOSE })
        assertEquals(6.0, result.readings.single { it.marker == LabMarker.URINE_PH }.value, 1e-6)
    }

    @Test
    fun aGaugeBesideTheFigureIsNotASecondFigure() {
        // Synlab's rating column, "|  |*|  |", as PP-OCRv6 reads it on a phone: its bars come back as ones.
        val result = scan(
            row("Hemoglobin [HGB]", "163", "*1", "135 - 175", "g/l"),
            row("Moč chemicky"),
            row("Specifická hustota", "1023", "1|1", "1015 - 1025", "kg/m^3"),
            row("pH", "5,5", "*|1", "4,5 - 6,0"),
        )
        assertEquals(163.0, result.readings.single { it.marker == LabMarker.HEMOGLOBIN }.value, 1e-6)
        val gravity = result.readings.single { it.marker == LabMarker.URINE_SG }
        assertEquals(1.023, gravity.value, 1e-9)
        assertEquals(1.015, gravity.range.low!!, 1e-9)
        assertEquals(5.5, result.readings.single { it.marker == LabMarker.URINE_PH }.value, 1e-6)
        assertEquals(0, result.unread)
    }

    @Test
    fun aUkrainianSheetFilesNamesUnderGroupsAndPrintsARangeForEachAge() {
        // Synevo: each urine row under its group, then a blood count with a range for every age.
        val result = scan(
            row("Аналіз сечі загальний"),
            row("Фізико-хімічні властивості: Відносна щільність", "1.027", "г/мл", "1.002 - 1.030"),
            row("Фізико-хімічні властивості: рН", "5", "", "5.0 - 7.0"),
            row("Фізико-хімічні властивості: Гемоглобін", "0.05", "мг/дл", "<0.03"),
            row("Аналіз крові розгорнутий"),
            row("Гемоглобін (HGB)", "141", "г/л", "Діти: <1 року: 100.0 - 140.0"),
            row("", "", "", "1-6 років: 110.0 - 145.0"),
        )
        assertEquals(1.027, result.readings.single { it.marker == LabMarker.URINE_SG }.value, 1e-9)
        assertEquals(5.0, result.readings.single { it.marker == LabMarker.URINE_PH }.value, 1e-9)
        // The urine's haemoglobin is not the blood's, and a baby's range is not this person's.
        val hemoglobin = result.readings.single { it.marker == LabMarker.HEMOGLOBIN }
        assertEquals(141.0, hemoglobin.value, 1e-9)
        assertTrue(hemoglobin.range.empty)
    }

    @Test
    fun aFigureGluedAfterTheNamesAbbreviationIsStillTheFigure() {
        // A phone's OCR joins the name and the result 11 px apart into one cell.
        val reading = scan(row("Aspartate Aminotransferase (AST/SGOT), 17.94", "U/L", "< 32")).readings.single()
        assertEquals(LabMarker.AST, reading.marker)
        assertEquals(17.94, reading.value, 1e-9)
        assertEquals(32.0, reading.range.high!!, 1e-9)
    }

    @Test
    fun aUnitInTheFiguresCellDoesNotTakeTheFiguresLastDigits() {
        // "IU/L" comes back as "1U/L", so a "1" before "U/L" is unit — but not the last digit of a 131.
        assertEquals(131.0, scan(row("ALT", "131 U/L", "0 - 41")).readings.single().value, 1e-9)
        assertEquals(21.0, scan(row("АЛТ", "21 Ед/л", "0 - 41")).readings.single().value, 1e-9)
        assertEquals(41.0, scan(row("AST", "25", "< 41 U/L")).readings.single().range.high!!, 1e-9)
        // Nor are a count's last four digits the multiplier of "×1000/µL".
        assertEquals(251.0, scan(row("Platelets", "251,000 /uL")).readings.single().value, 1e-6)
        // Standing apart from the figure, the same digits are still the unit's.
        assertEquals(25.0, scan(row("ALT", "25 1U/L")).readings.single().value, 1e-9)
        assertEquals(251.0, scan(row("Platelets", "251 1000/uL")).readings.single().value, 1e-6)
    }

    /**
     * The same for every unit a figure is kept in as printed, and every figure whose digits a unit
     * could take — a last 1, a last 10, a 1000 — spaced from its unit or glued on: the figure read is
     * the figure printed, or none. Only a lone "1" before "U/L" may be left unread, since that is how
     * OCR hands back "IU/L" whose figure was lost; two digits or more are always read.
     */
    @Test
    fun aFigureSharingItsCellWithItsUnitIsNeverReadAsAnotherFigure() {
        val cases = listOf(
            Triple("ALT", "U/L", LabMarker.ALT),
            Triple("ALT", "IU/L", LabMarker.ALT),
            Triple("АЛТ", "Ед/л", LabMarker.ALT),
            Triple("Glucose", "mmol/L", LabMarker.GLUCOSE),
            Triple("Creatinine", "µmol/L", LabMarker.CREATININE),
            Triple("Creatinine", "umol/L", LabMarker.CREATININE),
            Triple("Hemoglobin", "g/L", LabMarker.HEMOGLOBIN),
            Triple("TSH", "mIU/L", LabMarker.TSH),
            Triple("Platelets", "10^9/L", LabMarker.PLATELETS),
        )
        val cells = cases.flatMap { (name, unit, marker) ->
            listOf(1, 11, 21, 101, 1000).filter { it.toDouble() in marker.valid }.flatMap { figure ->
                // A count's exponent glued to its figure cannot be told from it: "25110^9/L".
                val glued = listOf("$figure$unit").takeIf { !unit.startsWith("10") }.orEmpty()
                (listOf("$figure $unit") + glued).map { Triple(name, it, figure) }
            }
        }
        cells.forEach { (name, cell, figure) ->
            val read = scan(row(name, cell)).readings.map { it.value }
            if (figure >= 10) {
                assertEquals(cell, listOf(figure.toDouble()), read)
            } else {
                assertTrue("$cell read as $read", read.all { it == figure.toDouble() })
            }
        }
    }

    /**
     * A Russian sheet's units in Cyrillic: insulin's "мкЕд/мл" must not come out as "мкu/ml", no unit,
     * and a count's Cyrillic "х" before "10^9/л" is a letter the count's pattern opens after.
     */
    @Test
    fun aRussianInsulinAndACountWithACyrillicTimesSignAreRead() {
        val insulin = scan(row("Инсулин", "8,5", "мкЕд/мл", "2,6 - 24,9")).readings.single()
        assertEquals(LabMarker.INSULIN, insulin.marker)
        assertEquals(8.5, insulin.value, 1e-9)
        val platelets = scan(row("Тромбоциты", "250", "х10^9/л", "150 - 400")).readings.single()
        assertEquals(250.0, platelets.value, 1e-9)
        assertEquals(400.0, platelets.range.high!!, 1e-9)
    }

    /**
     * An Indian count grouped by lakhs, "2,51,000 /cumm", is 251 thousand. Its commas are not taken for
     * decimal ones, nor the sheet's with them, and the count is read.
     */
    @Test
    fun aCountGroupedByLakhsIsReadWhole() {
        val platelets = scan(row("Platelet Count", "2,51,000", "/cumm", "1,50,000 - 4,10,000")).readings.single()
        assertEquals(251.0, platelets.value, 1e-6)
        assertEquals(150.0, platelets.range.low!!, 1e-6)
        assertEquals(410.0, platelets.range.high!!, 1e-6)
    }

    /**
     * A sheet whose decimals all have three places after the comma: "0,012" is no thousands, so it
     * names the comma as the decimal mark, and the "15,500" under it is fifteen and a half. Read as
     * thousands, neither figure would be one its marker could hold.
     */
    @Test
    fun aZeroBeforeTheCommaMakesItTheDecimalMark() {
        val result = scan(
            row("TSH", "0,012", "mIU/L", "0,270 - 4,200"),
            row("Free T4", "15,500", "pmol/L", "12,000 - 22,000"),
        )
        assertEquals(0.012, result.readings.single { it.marker == LabMarker.TSH }.value, 1e-9)
        val ft4 = result.readings.single { it.marker == LabMarker.FT4 }
        assertEquals(15.5, ft4.value, 1e-9)
        assertEquals(22.0, ft4.range.high!!, 1e-9)
    }

    @Test
    fun anMcvRangeOnlyAnAnimalPrintsMarksTheSheetAnimal() {
        assertTrue(scan(row("MCV", "47", "fL", "39-55")).veterinary)
        // A person's MCV beside the haematocrit's range, read into its row, is still a person's.
        assertFalse(scan(row("MCV", "90.91", "fL", "38-48")).veterinary)
    }

    @Test
    fun refusesVeterinaryReports() {
        val result = scan(row("Species: Canine"), row("Glucose", "5.2", "mmol/L"))
        assertTrue(result.veterinary)
        assertTrue(result.readings.isEmpty())
    }

    @Test
    fun unrelatedTextProducesNoResults() {
        assertTrue(scan(row("Reddit community discussion"), row("123 456 789")).readings.isEmpty())
        assertEquals(LabSheetScan(), scan())
    }

    @Test
    fun birthDateAndFutureDateAreNotCollectionDates() {
        val result =
            scan(row("DOB 01/02/1995"), row("Collected 2026-09-20"), row("2027-09-20"), row("Glucose", "5.2", "mmol/L"))
        assertEquals(LocalDate.of(2026, 9, 20), result.day)
        assertNull(scan(row("DOB 01/02/1995"), row("Glucose", "5.2", "mmol/L")).day)
    }

    @Test
    fun aDrawDateWithItsClockWeldedOnStillDatesTheSheet() {
        val boxes = boxes(
            row("Collected: 01/13/20257:30 am"),
            row("Completed: 01/14/2025 9:05"),
            row("Glucose", "5.2", "mmol/L"),
        )
        assertEquals(LocalDate.of(2025, 1, 13), scanLabSheet(boxes, today, true).day)
    }

    @Test
    fun aMonthNamedBetweenSlashesDatesTheSheet() {
        val result =
            scan(row("Date Coll: 16/Sep/2024 12:28", "Date Rec: 17/Sep/2024 02:59"), row("Glucose", "5.2", "mmol/L"))
        assertEquals(LocalDate.of(2024, 9, 16), result.day)
    }

    @Test
    fun aRowOfBareDatesHeadsTheColumnsAndTheNewestIsRead() {
        val result = scan(row("CMP", "10/31/15", "10/26/16"), row("Glucose", "90", "85", "mg/dL", "70 - 99"))
        assertEquals(85 / 18.016, result.readings.single().value, 1e-6)
        assertEquals(LocalDate.of(2016, 10, 26), result.day)
    }

    @Test
    fun ambiguousSlashDatesFollowRequestedRegion() {
        val boxes = boxes(row("Collected 03/04/2026"), row("Glucose", "5.2", "mmol/L"))
        assertEquals(LocalDate.of(2026, 4, 3), scanLabSheet(boxes, today, false).day)
        assertEquals(LocalDate.of(2026, 3, 4), scanLabSheet(boxes, today, true).day)
    }

    /**
     * A dashed date is read as a slashed one is. Read day first on every phone, an American sheet's
     * 03-04-2026 would be the third of April on an American phone, and its 01-13-2026 no date.
     */
    @Test
    fun ambiguousDashDatesFollowRequestedRegion() {
        val boxes = boxes(row("Collected 03-04-2026"), row("Glucose", "5.2", "mmol/L"))
        assertEquals(LocalDate.of(2026, 4, 3), scanLabSheet(boxes, today, false).day)
        assertEquals(LocalDate.of(2026, 3, 4), scanLabSheet(boxes, today, true).day)
        // A dotted date stays day first, whatever the region.
        val dotted = boxes(row("Collected 03.04.2026"), row("Glucose", "5.2", "mmol/L"))
        assertEquals(LocalDate.of(2026, 4, 3), scanLabSheet(dotted, today, true).day)
        assertEquals(LocalDate.of(2026, 4, 3), scanLabSheet(dotted, today, false).day)
        // A date only one order can read is read in that order, on either phone, whichever part it is.
        val january = boxes(row("Collected 01-13-2026"), row("Glucose", "5.2", "mmol/L"))
        assertEquals(LocalDate.of(2026, 1, 13), scanLabSheet(january, today, true).day)
        assertEquals(LocalDate.of(2026, 1, 13), scanLabSheet(january, today, false).day)
        val thirteenth = boxes(row("Collected 13-01-2026"), row("Glucose", "5.2", "mmol/L"))
        assertEquals(LocalDate.of(2026, 1, 13), scanLabSheet(thirteenth, today, true).day)
        assertEquals(LocalDate.of(2026, 1, 13), scanLabSheet(thirteenth, today, false).day)
    }

    /** And such a date settles the order of the sheet's other dashed dates, as a slashed one does. */
    @Test
    fun aDashedDateOnlyOneOrderReadsSettlesTheSheetsOthers() {
        val sheet = scan(row("Collected 02-03-2026"), row("Reported 02-14-2026"), row("Glucose", "5.2", "mmol/L"))
        assertEquals(LocalDate.of(2026, 2, 3), sheet.day)
        // A sample number shaped like a date says nothing: the year has to be a year.
        val numbered = scan(row("Sample 02-14-0042"), row("Collected 02-03-2026"), row("Glucose", "5.2", "mmol/L"))
        assertEquals(LocalDate.of(2026, 3, 2), numbered.day)
        // Nor does a telephone number: a part over 31 is no day.
        val telephone = scan(row("Tel 12-34-56"), row("Collected 02-03-2026"), row("Glucose", "5.2", "mmol/L"))
        assertEquals(LocalDate.of(2026, 3, 2), telephone.day)
    }

    /**
     * A sheet out of an archive is dated as printed, back to the first day the form's date picker
     * offers and the results page reads, and no further. A reader taking any day since 1990 while the
     * other two stop ten years back would save a 2014 sheet where the results page never shows it, or,
     * with the import refusing such a day, under today's date.
     */
    @Test
    fun anArchivedSheetIsDatedAsFarBackAsTheFormAndTheResultsPageGo() {
        fun dated(day: String) = scan(row("Collected $day"), row("Glucose", "5.2", "mmol/L")).day
        assertEquals(LocalDate.of(2014, 3, 12), dated("12.03.2014"))
        val first = LocalDate.of(today.year - LAB_HISTORY_YEARS, 1, 1)
        assertEquals(first.toString(), labWindowStart(today))
        assertEquals(first, dated("01.01.${first.year}"))
        assertNull(dated("31.12.${first.year - 1}"))
    }

    @Test
    fun formConversionPreservesPrintedPrecision() {
        val reading = scan(row("Glucose", "99.95", "mg/dL", "70 - 100")).readings.single()
        val unit = reading.marker.fieldUnit(reading.printedUnit, true)
        assertEquals("99.95", labImportNumber(reading.value, unit))
        assertEquals(
            reading.value,
            reading.marker.storedIn(labImportNumber(reading.value, unit).toDouble(), unit),
            1e-6,
        )
        assertEquals("0.01", labImportNumber(0.1, LabMarker.CRP.otherUnit))
    }

    /** A bilirubin read off a mg/dL sheet fills its field in mg/dL, on that chip, whatever the profile reads. */
    @Test
    fun aBilirubinKeepsTheUnitItsSheetPrinted() {
        val reading = scan(row("Total Bilirubin", "2.5", "mg/dL", "0.2 - 1.2")).readings.single()
        assertEquals(LabMarker.BILIRUBIN, reading.marker)
        assertEquals(2.5 / 0.0585, reading.value, 1e-6)
        assertEquals("mg/dL", reading.printedUnit)
        assertEquals("2.5", labImportNumber(reading.value, reading.marker.fieldUnit(reading.printedUnit, false)))
    }

    /**
     * A figure a pattern cut out is parsed with toDoubleOrNull, never toDouble. On the phone `\d` is
     * ICU's and takes every script's digits — the East Slavic recogniser's dictionary holds a
     * Devanagari zero — while toDouble takes ASCII alone and throws, which would fail the whole file. No
     * sheet typed here can show that, since java.util.regex reads `\d` as ASCII, so this reads the
     * source instead, as [IcuRegexTest] does. The reader's patterns name their digits `[0-9]` for the
     * same reason: written with the class, each would be one pattern here and another on the phone.
     */
    @Test
    fun aFigureAPatternCutOutIsNeverParsedByACallThatThrows() {
        val source = File("src/main/java/com/pwnall/health/LabSheet.kt").readLines()
        assertTrue(source.size > 500)
        assertEquals(emptyList<String>(), source.filter { "].toDouble()" in it })
        assertEquals(emptyList<String>(), source.filter { "\\d" in it })
    }

    /** A result under the assay's floor is no figure, and the last visit's beside it is not this one's. */
    @Test
    fun aResultPastTheAssaysEdgeIsNeverAFigure() {
        for (cells in listOf(
            row("CRP <", "1", "mg/L"),
            row("CRP", "<", "1", "mg/L"),
            row("CRP", "<5", "mg/L", "8"),
            row("CRP", "<5", "mg/L", "8", "0 - 5"),
            row("Ferritin", "> 1 500", "ug/L"),
        )) {
            val result = scan(cells)
            assertEquals("$cells", emptyList<SheetReading>(), result.readings)
            assertEquals("$cells", 1, result.unread)
        }
        val under = scan(row("CRP", "< 3.0", "mg/L"), row("", "7"))
        assertEquals(emptyList<SheetReading>(), under.readings)
    }

    /** A German sheet prints its ranges first, line after line, and there "<5" is the range. */
    @Test
    fun aSheetWhoseRangesComeFirstIsStillRead() {
        val result = scan(
            row("CRP", "<5", "mg/l", "8,2"),
            row("ALT", "<50", "U/l", "22"),
            row("AST", "<50", "U/l", "31"),
        )
        assertEquals(8.2, result.readings.single { it.marker == LabMarker.CRP }.value, 1e-9)
        assertEquals(22.0, result.readings.single { it.marker == LabMarker.ALT }.value, 1e-9)
    }

    @Test
    fun thousandsAreReadInEitherConvention() {
        val german = scan(row("Glucose", "5,2", "mmol/L"), row("Hb", "13,9", "g/dl"), row("Ferritin", "1.200", "ng/ml"))
        assertEquals(1200.0, german.readings.single { it.marker == LabMarker.FERRITIN }.value, 1e-9)
        val english = scan(row("Glucose", "5.2", "mmol/L"), row("Ferritin", "1,250.5", "ng/ml"))
        assertEquals(1250.5, english.readings.single { it.marker == LabMarker.FERRITIN }.value, 1e-9)
    }

    /** A name the detector split in two is one name, and the rest of the row is that name's. */
    @Test
    fun aNameInTwoBoxesIsOneName() {
        fun split(head: String, next: String): List<TextBox> = listOf(
            TextBox(Box(0, 0, 70, 18), head),
            TextBox(Box(90, 0, 200, 18), next),
            TextBox(Box(260, 0, 320, 18), "145"),
            TextBox(Box(410, 0, 470, 18), "mg/dL"),
        )
        assertEquals(emptyList<SheetReading>(), scanLabSheet(split("Non-HDL", "Cholesterol"), today, false).readings)
        assertEquals(LabMarker.LDL, scanLabSheet(split("LDL", "Cholesterol"), today, false).readings.single().marker)
    }

    /** A share of a figure, and a name that only begins like one the app keeps, are not that figure. */
    @Test
    fun aFractionOrANeighbouringNameIsNotTheTotal() {
        for (cells in listOf(
            row("Bilirubin, conjugated", "0.4", "mg/dL"),
            row("Bilirubin, unconjugated", "0.4", "mg/dL"),
            row("Билирубин непрямой", "8", "мкмоль/л"),
            row("Білірубін зв'язаний", "3", "мкмоль/л"),
            row("Холестерин не-ЛПВП", "3.2", "ммоль/л"),
            row("Холестерин ЛПОНП", "0.6", "ммоль/л"),
            row("Glucose-6-Phosphate Dehydrogenase", "12.5", "U/g Hb", "7.0 - 20.5"),
            row("Vitamin A", "50", "ug/L", "30 - 80"),
        )) {
            assertEquals("$cells", emptyList<SheetReading>(), scan(cells).readings)
        }
        val both = scan(row("Билирубин общий", "12", "мкмоль/л"), row("Билирубин непрямой", "9", "мкмоль/л"))
        assertEquals(12.0, both.readings.single().value, 1e-9)
    }

    /** "25-OH D3" is the total on most sheets, and one of two shares where the D2 stands beside it. */
    @Test
    fun vitaminD3IsTheTotalOnlyWithoutItsOtherShare() {
        val alone = scan(row("25-OH D3", "30", "ng/mL"))
        assertEquals(75.0, alone.readings.single().value, 1e-9)
        val shares = scan(row("25-OH D3", "18", "ng/mL"), row("25-OH D2", "12", "ng/mL"))
        assertEquals(emptyList<SheetReading>(), shares.readings)
        val total = scan(
            row("Vitamin D total", "30", "ng/mL"),
            row("25-OH D3", "18", "ng/mL"),
            row("25-OH D2", "12", "ng/mL"),
        )
        assertEquals(75.0, total.readings.single().value, 1e-9)
    }

    /** One HbA1c in its two units, each rounded in its own, is one result; two different ones are none. */
    @Test
    fun aResultInTwoUnitsIsOneResult() {
        val result = scan(row("HbA1c", "6.5", "%"), row("HbA1c IFCC", "48", "mmol/mol"))
        assertEquals(6.5, result.readings.single().value, 1e-9)
        assertEquals("%", result.readings.single().printedUnit)
        assertTrue(scan(row("HbA1c", "6.5", "%"), row("HbA1c IFCC", "58", "mmol/mol")).readings.isEmpty())
    }

    /** Two copies held against two ranges keep neither, on one page as across two. */
    @Test
    fun copiesWithDifferentRangesKeepNeither() {
        val result = scan(row("Glucose", "5.2", "mmol/L", "3.9 - 5.6"), row("Glucose", "5.2", "mmol/L", "3.9 - 6.1"))
        assertTrue(result.readings.single().range.empty)
    }

    /** One range of several is not known to be this person's: each for a sex, or the steps of a scale. */
    @Test
    fun oneOfSeveralRangesIsNotShown() {
        for (cells in listOf(
            row("Hemoglobin", "125", "g/L", "Male 130-170", "Female 120-150"),
            row("Hemoglobin", "125", "g/L", "M: 130-170 F: 120-150"),
            row("Hemoglobin", "125", "g/L", "120 - 160", "115 - 150"),
        )) {
            val reading = scan(cells).readings.single()
            assertEquals("$cells", 125.0, reading.value, 1e-9)
            assertTrue("$cells", reading.range.empty)
        }
    }

    /** A range that lost its second edge does not take one off the next marker's line. */
    @Test
    fun aBrokenRangeTakesNothingFromTheNextMarker() {
        val result = scan(row("Glucose", "5.2", "mmol/L", "3.9 -"), row("HbA1c", "5.4", "%", "4 - 6"))
        // The lone "3.9" is then a second figure on glucose's line, which is left for the person to type.
        assertEquals(listOf(LabMarker.HBA1C), result.readings.map { it.marker })
        assertEquals(6.0, result.readings.single().range.high!!, 1e-9)
        val wrapped = scan(row("Creatinine", "0.8", "mg/dL", "0.44 -"), row("", "", "", "1.00"))
        assertEquals(1.0 * 88.4, wrapped.readings.single().range.high!!, 0.5)
    }

    /** A line that says why it has no figure does not take one from the code printed above it. */
    @Test
    fun aPendingResultTakesNoFigureFromAbove() {
        assertTrue(scan(row("ALB", "42", "g/L"), row("Hemoglobin", "Pending")).readings.isEmpty())
    }

    @Test
    fun aUrineHeadingWithItsDateIsStillAHeading() {
        val result = scan(row("Urinalysis 2026-03-01"), row("Glucose", "5", "mmol/L"))
        assertFalse(result.readings.any { it.marker == LabMarker.GLUCOSE })
        assertFalse(scan(row("소변검사"), row("Glucose", "5", "mmol/L")).readings.any { it.marker == LabMarker.GLUCOSE })
    }

    @Test
    fun unitsWithDotsAndSpacesAreRead() {
        assertEquals(21.0, scan(row("АЛТ", "21", "Ед./л")).readings.single().value, 1e-9)
        assertEquals(21.0, scan(row("АЛТ", "21", "Од/л")).readings.single().value, 1e-9)
        assertEquals(5.2, scan(row("Глюкоза", "5.2", "ммоль / л")).readings.single().value, 1e-9)
        assertEquals(250.0, scan(row("Тромбоциты", "250", "тыс./мкл")).readings.single().value, 1e-9)
        assertEquals(2.1, scan(row("ТТГ", "2.1", "мМО/л")).readings.single().value, 1e-9)
    }

    /** The last visit's date beside its figure, a licence's and the next visit's are not the draw's. */
    @Test
    fun theDrawIsDatedByWhatTheSheetCallsTheDraw() {
        val previous = scan(
            row("Collected 20.03.2026"),
            row("Glucose", "5.2", "mmol/L", "5.0 04.11.2025"),
        )
        assertEquals(LocalDate.of(2026, 3, 20), previous.day)
        val licence =
            scan(row("Лицензия № ЛО-77-01-012345 от 12.12.2025"), row("Дата 20.03.2026"), row("ТТГ", "2", "мМЕ/л"))
        assertEquals(LocalDate.of(2026, 3, 20), licence.day)
        val last = scan(row("Previous 2026-03-01"), row("Collected 2026-06-01"), row("Glucose", "5.2", "mmol/L"))
        assertEquals(LocalDate.of(2026, 6, 1), last.day)
        // A next visit in a month that has not come is not turned round into one that has.
        val next = scan(row("Date 05/06/2026"), row("Control 03/10/2026"), row("Glucose", "5.2", "mmol/L"))
        assertEquals(LocalDate.of(2026, 6, 5), next.day)
    }

    /** "Collected" and "Reported" in boxes of their own, beside their dates or over them, head no columns. */
    @Test
    fun labelledDatesAreNotColumns() {
        val beside = scan(
            row("Collected", "2026-05-01", "Reported", "2026-05-02"),
            row("Glucose", "5.2", "mmol/L", "3.9 - 5.6"),
        )
        assertEquals(LocalDate.of(2026, 5, 1), beside.day)
        assertEquals(5.2, beside.readings.single().value, 1e-9)
        val over = scan(
            row("", "Collected", "Received", "Reported"),
            row("", "2026-05-01", "2026-05-02", "2026-05-03"),
            row("Glucose", "5.2", "mmol/L", "3.9 - 5.6"),
        )
        assertEquals(LocalDate.of(2026, 5, 1), over.day)
        assertEquals(5.2, over.readings.single().value, 1e-9)
    }

    /** A sheet read the phone's way round into days that have not come is read the other way. */
    @Test
    fun aSheetThatOnlyTheOtherOrderCanDateIsReadInIt() {
        val sheet = boxes(row("Collected 09/10/2026"), row("Glucose", "5.2", "mmol/L"))
        assertEquals(LocalDate.of(2026, 9, 10), scanLabSheet(sheet, today, false).day)
    }

    @Test
    fun theCzechJulyIsNotJune() {
        fun dated(day: String) = scan(row("Datum $day"), row("Glucose", "5.2", "mmol/L")).day
        assertEquals(LocalDate.of(2026, 7, 5), dated("5 července 2026"))
        assertEquals(LocalDate.of(2026, 6, 5), dated("5 června 2026"))
        assertEquals(LocalDate.of(2026, 5, 5), dated("5 травня 2026"))
    }

    @Test
    fun aFastingGlucoseSaysSo() {
        assertTrue(scan(row("Fasting plasma glucose", "7.2", "mmol/L")).fasting)
        assertTrue(scan(row("Глюкоза натощак", "7.2", "ммоль/л")).fasting)
        assertFalse(scan(row("Glucose", "7.2", "mmol/L")).fasting)
    }

    /**
     * A sheet photographed a degree and a half askew: the right end of each line stands a row higher than
     * its name. The boxes are put back level before rows are made of them, and each figure is its own
     * marker's.
     */
    @Test
    fun aTiltedPhotographGivesNoMarkerItsNeighboursFigure() {
        val sheet = listOf(
            row("ALT", "25", "U/L"),
            row("AST", "31", "U/L"),
            row("GGT", "45", "U/L"),
            row("ALP", "70", "U/L"),
        )
        for (degrees in listOf(-4.0, -1.5, 0.0, 1.5, 4.0)) {
            val angle = Math.toRadians(degrees)
            val regions = sheet.flatMapIndexed { y, cells ->
                cells.mapIndexed { x, _ ->
                    val cx = 100.0 + x * 700
                    val cy = 200.0 + y * 30
                    Region(
                        cx = cx * Math.cos(angle) - cy * Math.sin(angle),
                        cy = cx * Math.sin(angle) + cy * Math.cos(angle),
                        ux = Math.cos(angle) * 50,
                        uy = Math.sin(angle) * 50,
                        vx = -Math.sin(angle) * 9,
                        vy = Math.cos(angle) * 9,
                    )
                }
            }
            val boxes = regions.levelBounds().zip(sheet.flatten()).map { (box, text) -> TextBox(box, text) }
                .sortedWith(compareBy({ (it.box.y0 + it.box.y1) / 2 }, { it.box.x0 }))
            val read = scanLabSheet(boxes, today, false).readings.associate { it.marker to it.value }
            assertEquals(
                "$degrees",
                mapOf(LabMarker.ALT to 25.0, LabMarker.AST to 31.0, LabMarker.GGT to 45.0, LabMarker.ALP to 70.0),
                read,
            )
        }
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
