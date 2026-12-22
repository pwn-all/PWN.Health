package com.pwnall.health

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LabResaveTest {
    /**
     * A sheet read a second time writes only what the day's panels do not hold: the same figure again
     * is the same result, a different one is a second draw, and a meter's glucose is not a panel.
     */
    @Test
    fun aSheetSavedTwiceKeepsOnlyWhatTheDayDoesNotHold() {
        fun row(kind: String, values: Map<LabMarker, Double>) = JournalEntry(
            day = "2026-10-01",
            occurredAt = 0L,
            kind = kind,
            title = "",
            calories = 0.0,
            measurementPayloadJson = labsPayload(values, fasting = true),
        )
        val saved = listOf(
            row(KIND_LABS, mapOf(LabMarker.GLUCOSE to 5.2, LabMarker.HDL to 1.4)),
            row("MEASUREMENT", mapOf(LabMarker.CHOLESTEROL to 4.8)),
        )

        val again = mapOf(LabMarker.GLUCOSE to 5.2, LabMarker.HDL to 1.5, LabMarker.CHOLESTEROL to 4.8)
        assertEquals(
            mapOf(LabMarker.HDL to 1.5, LabMarker.CHOLESTEROL to 4.8),
            unsavedLabValues(again, saved),
        )
        assertTrue(unsavedLabValues(mapOf(LabMarker.GLUCOSE to 5.2), saved).isEmpty())
        assertEquals(again, unsavedLabValues(again, emptyList()))
    }

    /**
     * Figures typed by hand, then the laboratory's PDF read to keep the original beside them. Every
     * figure is held already, so no figure is written — but the file, the laboratory's name and its
     * printed range do not go nowhere, under a page that says "already saved". They go to the panel
     * that holds the figures, and fill only what it lacks.
     */
    @Test
    fun aSheetSavedAgainLeavesItsFileWithThePanelThatHoldsItsFigures() {
        fun row(id: Long, payload: String, kind: String = KIND_LABS) = JournalEntry(
            id = id,
            day = "2026-10-01",
            occurredAt = 0L,
            kind = kind,
            title = "",
            calories = 0.0,
            measurementPayloadJson = payload,
        )
        val typed = mapOf(LabMarker.GLUCOSE to 5.2, LabMarker.HDL to 1.4)
        val saved = listOf(
            row(1, labsPayload(mapOf(LabMarker.ALT to 20.0), fasting = true)),
            row(2, labsPayload(typed, fasting = true, method = "Typed by hand")),
            row(3, labsPayload(typed, fasting = true), kind = "MEASUREMENT"),
        )
        val sheet = labsPayload(
            typed,
            fasting = true,
            attachments = "content://sheet.pdf",
            method = "City laboratory",
            reportedRanges = mapOf(LabMarker.GLUCOSE to ReportedRange(3.9, 6.1)),
        )

        val kept = panelWithSheet(typed, saved, sheet)!!
        assertEquals(2L, kept.id)
        assertEquals(listOf("content://sheet.pdf"), attachmentUris(kept.labAttachments()))
        val payload = JSONObject(kept.measurementPayloadJson!!)
        assertEquals(mapOf(LabMarker.GLUCOSE to ReportedRange(3.9, 6.1)), payload.reportedRanges())
        // What was saved stays as it was saved.
        assertEquals("Typed by hand", payload.getString(METHOD_KEY))
        assertEquals(5.2, payload.getDouble(LabMarker.GLUCOSE.key), 0.0)

        // The page after the save says which it was: the file reached the panel, nothing was left to
        // do, or figures were written. A laboratory's name filled in alone is not a file attached.
        assertEquals(LabSaveOutcome.ATTACHED, labSaveOutcome(emptyMap(), saved, kept))
        assertEquals(LabSaveOutcome.ALREADY, labSaveOutcome(emptyMap(), saved, null))
        assertEquals(LabSaveOutcome.ADDED, labSaveOutcome(typed, saved, null))
        val unnamed = listOf(row(4, labsPayload(typed, fasting = true, attachments = "content://sheet.pdf")))
        val named = panelWithSheet(typed, unnamed, sheet)!!
        assertEquals("City laboratory", JSONObject(named.measurementPayloadJson!!).getString(METHOD_KEY))
        assertEquals(LabSaveOutcome.ALREADY, labSaveOutcome(emptyMap(), unnamed, named))

        // Saved a third time it brings nothing the panel lacks, and nothing is written.
        assertNull(panelWithSheet(typed, saved.map { if (it.id == 2L) kept else it }, sheet))
        // Nor is anything where no panel of the day holds one of its figures.
        assertNull(panelWithSheet(mapOf(LabMarker.LDL to 3.0), saved, sheet))
        assertNull(panelWithSheet(typed, emptyList(), sheet))
    }

    /**
     * What a Save writes, as the page decides it: a panel all new is written whole; a panel the day
     * half holds writes the other half with that half's ranges and units alone; and a panel the day
     * holds whole writes no row, and its file goes to the panel that holds the figures, not nowhere.
     */
    @Test
    fun aSaveWritesOnlyTheNewFiguresWithTheirOwnRangesAndKeepsAHeldSheetsFile() {
        val held = listOf(
            JournalEntry(
                id = 7,
                day = "2026-10-01",
                occurredAt = 0L,
                kind = KIND_LABS,
                title = "",
                calories = 0.0,
                measurementPayloadJson = labsPayload(mapOf(LabMarker.GLUCOSE to 5.2), fasting = true),
            ),
        )
        val values = mapOf(LabMarker.GLUCOSE to 5.2, LabMarker.HDL to 1.4)
        val ranges = mapOf(LabMarker.GLUCOSE to ReportedRange(3.9, 6.1), LabMarker.HDL to ReportedRange(1.0, null))
        val units = mapOf(LabMarker.GLUCOSE to "mmol/L", LabMarker.HDL to "mg/dL")
        val sheet = labsPayload(values, fasting = true, attachments = "content://sheet.pdf", reportedRanges = ranges)

        val fresh = labPanelWrite(values, emptyList(), ranges, units, sheet)
        assertEquals(values, fresh.kept)
        assertEquals(ranges, fresh.ranges)
        assertEquals(units, fresh.units)
        assertNull(fresh.merged)

        val half = labPanelWrite(values, held, ranges, units, sheet)
        assertEquals(mapOf(LabMarker.HDL to 1.4), half.kept)
        assertEquals(mapOf(LabMarker.HDL to ReportedRange(1.0, null)), half.ranges)
        assertEquals(mapOf(LabMarker.HDL to "mg/dL"), half.units)
        // The range of the figure held already goes to its panel, and the sheet stays with the new one.
        val ranged = JSONObject(half.merged!!.measurementPayloadJson!!)
        assertEquals(7L, half.merged.id)
        assertEquals(mapOf(LabMarker.GLUCOSE to ReportedRange(3.9, 6.1)), ranged.reportedRanges())
        assertEquals("", half.merged.labAttachments())

        val whole = labPanelWrite(mapOf(LabMarker.GLUCOSE to 5.2), held, ranges, units, sheet)
        assertTrue(whole.kept.isEmpty())
        val merged = whole.merged!!
        assertEquals(7L, merged.id)
        assertEquals(listOf("content://sheet.pdf"), attachmentUris(merged.labAttachments()))
        assertEquals(LabSaveOutcome.ATTACHED, labSaveOutcome(whole.kept, held, merged))
    }

    /** A field whose text is no figure its marker can hold is named, so Save opens it and writes nothing. */
    @Test
    fun aRefusedFieldIsNamedBeforeTheRestIsSaved() {
        val typed = mapOf(LabMarker.GLUCOSE to "90", LabMarker.ALT to "22", LabMarker.URINE_PH to ".")
        val values = labFormValues(LabSample.BLOOD, typed) { null }
        assertEquals(mapOf(LabMarker.ALT to 22.0), values)
        assertEquals(LabMarker.GLUCOSE, refusedLabField(LabSample.BLOOD, typed, values))
        assertNull(refusedLabField(LabSample.BLOOD, typed - LabMarker.GLUCOSE, values))
        assertEquals(LabMarker.URINE_PH, refusedLabField(LabSample.URINE, typed, emptyMap()))
    }

    /**
     * A glucose saved as 54 and typed again as 5.4 is asked about, and put right in the panel that holds
     * it: one row, its other figures, its file and its laboratory as they were.
     */
    @Test
    fun aFigureTypedWrongIsPutRightInItsOwnPanel() {
        val payload = labsPayload(
            mapOf(LabMarker.GLUCOSE to 54.0, LabMarker.HDL to 1.4),
            fasting = false,
            attachments = "content://sheet",
            method = "Laboratory",
            reportedRanges = mapOf(LabMarker.GLUCOSE to ReportedRange(39.0, 61.0), LabMarker.HDL to ReportedRange(1.0)),
        )
        val saved = listOf(panel(7, payload), panel(8, labsPayload(mapOf(LabMarker.ALT to 20.0), fasting = false)))
        val again = mapOf(LabMarker.GLUCOSE to 5.4, LabMarker.HDL to 1.4)
        assertEquals(mapOf(LabMarker.GLUCOSE to 54.0), heldOtherwise(again, saved, fasting = false))

        val row = correctedPanels(
            mapOf(LabMarker.GLUCOSE to 5.4),
            saved,
            fasting = true,
            ranges = mapOf(LabMarker.GLUCOSE to ReportedRange(3.9, 6.1)),
            units = mapOf(LabMarker.GLUCOSE to "mmol/L"),
        ) { figures -> figures.entries.joinToString { (marker, value) -> "$marker $value" } }.single()

        assertEquals(7L, row.id)
        assertEquals("GLUCOSE 5.4, HDL 1.4", row.note)
        val stored = JSONObject(row.measurementPayloadJson!!)
        assertEquals(5.4, stored.getDouble(LabMarker.GLUCOSE.key), 0.0)
        assertTrue(stored.getBoolean(FASTING_KEY))
        assertEquals("content://sheet", row.labAttachments())
        assertEquals("Laboratory", stored.getString(METHOD_KEY))
        assertEquals(ReportedRange(3.9, 6.1), stored.reportedRanges()[LabMarker.GLUCOSE])
        assertEquals(ReportedRange(1.0), stored.reportedRanges()[LabMarker.HDL])
        assertEquals("mmol/L", stored.typedUnits()[LabMarker.GLUCOSE])
        assertTrue(heldOtherwise(again, listOf(row, saved[1]), fasting = true).isEmpty())
    }

    /** The same glucose, now said to be a fasting one, is another reading of it and not "already saved". */
    @Test
    fun theFastingAnswerIsPartOfWhatADayHolds() {
        val saved =
            listOf(panel(1, labsPayload(mapOf(LabMarker.GLUCOSE to 6.5, LabMarker.ALT to 20.0), fasting = false)))
        val again = mapOf(LabMarker.GLUCOSE to 6.5, LabMarker.ALT to 20.0)
        assertEquals(mapOf(LabMarker.GLUCOSE to 6.5), heldOtherwise(again, saved, fasting = true))
        // The switch is off until somebody turns it on, so off says nothing against a fasting panel.
        assertTrue(heldOtherwise(again, saved, fasting = false).isEmpty())
    }

    /** Two draws of a day: the correction goes to the later one, however the rows are handed over. */
    @Test
    fun aCorrectionIsTheLastDrawsUnlessAnotherHoldsTheFigure() {
        val morning = panel(1, labsPayload(mapOf(LabMarker.GLUCOSE to 5.2), fasting = true))
        val evening = panel(2, labsPayload(mapOf(LabMarker.GLUCOSE to 7.1), fasting = false))
        val rows = listOf(evening, morning) // As the day is read: newest first.
        val typed = mapOf(LabMarker.GLUCOSE to 7.2)
        assertEquals(mapOf(LabMarker.GLUCOSE to 7.1), heldOtherwise(typed, rows, fasting = false))
        assertEquals(2L, correctedPanels(typed, rows, false, emptyMap(), emptyMap()) { "" }.single().id)
        // The morning's own figure, with its range put right, is the morning's.
        val same = mapOf(LabMarker.GLUCOSE to 5.2)
        assertEquals(1L, correctedPanels(same, rows, false, emptyMap(), emptyMap()) { "" }.single().id)
    }

    /** The figure put right is the draw's the rest of the sheet came from, not the later one's. */
    @Test
    fun aCorrectionGoesToTheDrawTheRestOfTheSheetIsFrom() {
        fun draw(id: Long, glucose: Double, fasting: Boolean) =
            panel(id, labsPayload(mapOf(LabMarker.GLUCOSE to glucose, LabMarker.ALT to 22.0), fasting))
        val rows = listOf(draw(1, 5.2, true), draw(2, 6.5, false))
        val sheet = mapOf(LabMarker.GLUCOSE to 5.2, LabMarker.ALT to 23.0)
        val changed = heldOtherwise(sheet, rows, fasting = true)
        assertEquals(mapOf(LabMarker.ALT to 22.0), changed)
        val alt = sheet.filterKeys(changed::containsKey)
        assertEquals(1L, correctedPanels(alt, rows, true, emptyMap(), emptyMap(), sheet) { "" }.single().id)
        // With nothing but the answer to tell them apart, it does.
        assertEquals(1L, correctedPanels(alt, rows, true, emptyMap(), emptyMap()) { "" }.single().id)
        assertEquals(2L, correctedPanels(alt, rows, null, emptyMap(), emptyMap()) { "" }.single().id)
    }

    /** One value in a fed and a fasting draw: the fasting sheet's file and range are the fasting draw's. */
    @Test
    fun aSheetReadAgainGoesToTheDrawOfItsOwnFastingAnswer() {
        val glucose = mapOf(LabMarker.GLUCOSE to 6.5)
        val rows = listOf(panel(1, labsPayload(glucose, false)), panel(2, labsPayload(glucose, true)))
        val range = mapOf(LabMarker.GLUCOSE to ReportedRange(3.9, 5.5))
        val file = storeMedicalAttachments(listOf(MedicalAttachment("content://a", AttachmentKind.UNKNOWN, "", "")))
        val sheet = labsPayload(glucose, fasting = true, attachments = file, reportedRanges = range)
        val write = labPanelWrite(glucose, rows, range, emptyMap(), sheet, fasting = true)
        assertEquals(2L, write.merged?.id)
        assertEquals(1L, labPanelWrite(glucose, rows, range, emptyMap(), sheet).merged?.id)
    }

    /** Both draws came out at one figure: the fasting one's range put right is the fasting draw's. */
    @Test
    fun oneFigureInTwoDrawsIsToldApartByTheFastingAnswer() {
        val glucose = mapOf(LabMarker.GLUCOSE to 6.5)
        fun ranges(high: Double) = mapOf(LabMarker.GLUCOSE to ReportedRange(3.9, high))
        val morning = panel(1, labsPayload(glucose, fasting = true, reportedRanges = ranges(5.5)))
        val rows = listOf(morning, panel(2, labsPayload(glucose, fasting = false)))
        assertEquals(glucose, heldOtherwise(glucose, rows, true, ranges(5.6)))
        val row = correctedPanels(glucose, rows, true, ranges(5.6), emptyMap()) { "" }.single()
        assertEquals(1L, row.id)
        assertEquals(ReportedRange(3.9, 5.6), JSONObject(row.measurementPayloadJson!!).reportedRanges().values.single())
    }

    /** The answer to the fasting switch is the draw's, whichever of its figures was put right with it. */
    @Test
    fun aFastingAnswerGivenWithAnotherFigureIsThePanels() {
        val payload = labsPayload(mapOf(LabMarker.GLUCOSE to 6.5, LabMarker.ALT to 22.0), fasting = false)
        val alt = mapOf(LabMarker.ALT to 23.0)
        val row = correctedPanels(alt, listOf(panel(1, payload)), true, emptyMap(), emptyMap()) { "" }.single()
        assertTrue(row.labFasting())
    }

    /** The same PDF attached again with its description written keeps the description, and overwrites none. */
    @Test
    fun aFileAttachedAgainBringsWhatWasWrittenOfIt() {
        fun file(description: String, day: String = "") =
            storeMedicalAttachments(listOf(MedicalAttachment("content://a", AttachmentKind.UNKNOWN, description, day)))
        val glucose = mapOf(LabMarker.GLUCOSE to 5.0)
        fun payload(file: String) = labsPayload(glucose, fasting = false, attachments = file)
        val saved = listOf(panel(1, payload(file(""))))
        val described = checkNotNull(panelWithSheet(glucose, saved, payload(file("Biochemistry", "2026-09-30"))))
        val held = medicalAttachments(described.labAttachments()).single()
        assertEquals("Biochemistry" to "2026-09-30", held.description to held.studyDay)
        assertNull(panelWithSheet(glucose, listOf(described), payload(file("Other"))))
    }

    /** A triglyceride put right through a form with its switch left off leaves the panel a fasting one. */
    @Test
    fun aCorrectionLeavesTheFastingAnswerNobodyGave() {
        val payload = labsPayload(mapOf(LabMarker.GLUCOSE to 6.5, LabMarker.TRIGLYCERIDES to 1.8), fasting = true)
        val row = correctedPanels(
            mapOf(LabMarker.TRIGLYCERIDES to 1.9),
            listOf(panel(1, payload)),
            fasting = null,
            ranges = emptyMap(),
            units = emptyMap(),
        ) { "" }.single()
        assertTrue(row.labFasting())
    }

    /** The same figure beside another range is asked about; the same range restated in the other unit is not. */
    @Test
    fun aRangePutRightIsNotAlreadySaved() {
        val glucose = mapOf(LabMarker.GLUCOSE to 5.0)
        fun ranges(low: Double, high: Double) = mapOf(LabMarker.GLUCOSE to ReportedRange(low, high))
        val saved = listOf(panel(1, labsPayload(glucose, fasting = false, reportedRanges = ranges(3.9, 11.0))))
        assertEquals(glucose, heldOtherwise(glucose, saved, false, ranges(3.9, 5.5)))
        assertTrue(
            heldOtherwise(glucose, saved, false, ranges(3.885, 11.05), mapOf(LabMarker.GLUCOSE to "mg/dL")).isEmpty(),
        )
        assertEquals(glucose, heldOtherwise(glucose, saved, false, ranges(3.9, 11.1)))
        // Two units' rounding is no correction, unless it puts the figure on the other side of the edge.
        val hb = mapOf(LabMarker.HEMOGLOBIN to 130.0)
        fun hbRange(low: Double) = mapOf(LabMarker.HEMOGLOBIN to ReportedRange(low, 170.0))
        val held = listOf(panel(1, labsPayload(hb, false, reportedRanges = hbRange(130.0))))
        assertEquals(hb, heldOtherwise(hb, held, false, hbRange(132.0), mapOf(LabMarker.HEMOGLOBIN to "g/dL")))
        assertTrue(heldOtherwise(hb, held, false, hbRange(129.0), mapOf(LabMarker.HEMOGLOBIN to "g/dL")).isEmpty())
        assertTrue(heldOtherwise(glucose, saved, false).isEmpty())
        val row = correctedPanels(glucose, saved, false, ranges(3.9, 5.5), emptyMap()) { "" }.single()
        assertEquals(ReportedRange(3.9, 5.5), JSONObject(row.measurementPayloadJson!!).reportedRanges().values.single())
    }

    @Test
    fun aRangeThatIsNoneIsRefused() {
        fun refused(low: String?, high: String?) = refusedRange(LabMarker.GLUCOSE, low, high, null)
        assertFalse(refused("3.9", "5.5"))
        assertFalse(refused("", "5.5"))
        assertFalse(refused(null, null))
        assertTrue(refused(".", "5.5"))
        assertTrue(refused("6.1", "3.9"))
        assertTrue(refused("70", "99")) // A mg/dL range left under mmol/L.
    }

    private fun panel(id: Long, payload: String) = JournalEntry(
        id = id,
        day = "2026-10-01",
        occurredAt = 0L,
        kind = KIND_LABS,
        title = "",
        calories = 0.0,
        measurementPayloadJson = payload,
    )

    /** A switch turned off by hand takes a fasting answer back; one nobody touched leaves it. */
    @Test
    fun aFastingAnswerIsTakenBack() {
        val values = mapOf(LabMarker.TRIGLYCERIDES to 1.8)
        val saved = listOf(panel(1, labsPayload(values, fasting = true)))
        assertTrue(heldOtherwise(values, saved, fasting = null).isEmpty())
        assertEquals(values, heldOtherwise(values, saved, fasting = false))
        val row = correctedPanels(values, saved, false, emptyMap(), emptyMap()) { "" }.single()
        assertFalse(row.labFasting())
    }
}
