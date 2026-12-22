package com.pwnall.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** The medical history's pregnancy and breastfeeding, and the figures and verdicts they change on their own days. */
class PregnancyFiguresTest {
    private val today = LocalDate.of(2026, 9, 24)
    private val woman = UserProfile(sex = "FEMALE", weightKg = 64.0, heightCm = 168, birthDate = "1994-03-01")

    private fun answer(code: String, from: LocalDate, until: LocalDate? = null) = MedicalHistoryRow(
        key = "$code$from",
        kind = HistoryKind.PREGNANCY.name,
        title = code,
        startDay = from.toString(),
        endDay = until?.toString().orEmpty(),
        detail = "",
        updatedAt = 1L,
    )

    private val expecting = cycleBody(listOf(answer("PREGNANT", today.minusDays(60))), today)

    private fun pressure(day: LocalDate, systolic: Int, diastolic: Int) = JournalEntry(
        day = day.toString(),
        occurredAt = day.atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli(),
        kind = "MEASUREMENT",
        title = "Pressure",
        calories = 0.0,
        measurementPayloadJson = """{"schema":1,"systolicMmhg":$systolic,"diastolicMmhg":$diastolic}""",
    )

    @Test
    fun theDaysOfAPregnancyAndOfBreastfeedingAreToldApart() {
        val body = cycleBody(
            listOf(
                answer("PREGNANT", today.minusDays(300), today.minusDays(40)),
                answer("BREASTFEEDING", today.minusDays(39)),
            ),
            today,
        )
        assertFalse(body.pregnantOn(today.minusDays(301)))
        assertTrue(body.pregnantOn(today.minusDays(100)))
        assertFalse(body.pregnantOn(today))
        assertTrue(body.nourishesTwoOn(today))
        assertFalse(CycleBody().nourishesTwoOn(today))
        // One nobody ended is over by itself, while the predictions wait; one of no first day runs to its last.
        val forgotten = cycleBody(listOf(answer("PREGNANT", today.minusWeeks(60))), today)
        assertTrue(forgotten.pregnantOn(today.minusWeeks(20)))
        assertFalse(forgotten.nourishesTwoOn(today))
        assertTrue(forgotten.held)
        val undated = cycleBody(listOf(answer("PREGNANT", today, today).copy(startDay = "")), today)
        assertTrue(undated.pregnantOn(today))
    }

    /** 162 over 95 is above the usual elsewhere, and in a pregnancy a pressure to be seen about today. */
    @Test
    fun aPressureOfAPregnancyIsReadByItsOwnGrades() {
        val rows = listOf(pressure(today.minusDays(90), 162, 95), pressure(today, 162, 95))
        val read = vitalHistory(rows, woman, expecting).getValue(Vital.BLOOD_PRESSURE)

        assertEquals(listOf(false, true), read.map(VitalReading::pregnant))
        assertEquals(listOf(LabStatus.ABOVE, LabStatus.FAR_ABOVE), read.map(VitalReading::status))
    }

    @Test
    fun aWaistABodyFatAndABodyMassIndexHaveNoVerdict() {
        assertNotNull(Vital.WAIST.bandFor("FEMALE", 32))
        assertNull(Vital.WAIST.bandFor("FEMALE", 32, pregnant = true))
        assertNull(Vital.BODY_FAT.bandFor("FEMALE", 32, pregnant = true))
        assertEquals(
            R.string.vitals_no_verdict_pregnancy,
            bmiLabelRes(27.0, woman.birthDate, today, pregnant = true),
        )
    }

    /** The tables' figures for a pregnancy are others, so none is set beside a row and nothing reads "reached". */
    @Test
    fun theVitaminTableSetsNoFigureBesideARow() {
        val meals = (0L until 14L).flatMap { back ->
            List(2) {
                JournalEntry(
                    day = today.minusDays(back).toString(),
                    occurredAt = 0L,
                    kind = "EAT",
                    title = "Orange",
                    calories = 100.0,
                    foodSource = "orange=100.0",
                )
            }
        }
        fun rows(body: CycleBody) = nutrientTable(
            meals,
            emptyList(),
            woman,
            today.minusDays(29),
            today,
            today,
            24 * 60,
            ZoneOffset.UTC,
            includeFood = true,
            includeSupplements = true,
            body = body,
        ).rows
        assertTrue(rows(CycleBody()).any { it.verdict == NutrientVerdict.AT_OR_ABOVE })
        assertTrue(rows(expecting).all { it.reference == null && it.verdict == null })
    }

    /** Nobody is told to lose weight in a pregnancy, while breastfeeding, or at a weight already low. */
    @Test
    fun aLiverEnzymeIsNoReasonToLoseWeightForTwoOrBelowTheBand() {
        val alt = listOf(
            LabReading(
                marker = LabMarker.ALT,
                value = 60.0,
                occurredAt = 1L,
                day = today.toString(),
                fasting = true,
                ageYears = 32,
                status = LabMarker.ALT.status(60.0, "FEMALE", 32, true),
            ),
        )
        val her = woman.copy(weightKg = 95.0)
        assertNotNull(weightLiverAdvice(alt, emptyList(), her, today))
        val since = today.minusDays(60)..today
        assertNull(weightLiverAdvice(alt, emptyList(), her, today, CycleBody(pregnancies = listOf(since))))
        assertNull(weightLiverAdvice(alt, emptyList(), her, today, CycleBody(nursing = listOf(since))))
        val fatty = listOf(
            JournalEntry(
                day = today.toString(),
                occurredAt = 1L,
                kind = KIND_MEASUREMENT,
                title = "Scale",
                calories = 0.0,
                bodyFatPercent = 40.0,
            ),
        )
        assertNull(weightLiverAdvice(alt, fatty, her.copy(weightKg = 45.0), today))
        // 19.1 now, and 17.8 with the seven per cent gone.
        assertNull(weightLiverAdvice(alt, fatty, her.copy(weightKg = 54.0), today))
        assertNotNull(weightLiverAdvice(alt, fatty, her.copy(weightKg = 57.0), today))
    }

    /**
     * A weighing of a pregnancy gets no word whether or not the pregnancy is on the sheet, and one of the year
     * somebody was seventeen gets none after the birthday.
     */
    @Test
    fun theReportGradesAWeighingByTheBodyAndTheAgeOfItsOwnDay() {
        val weighed = today.minusDays(5)
        val scale = JournalEntry(
            day = weighed.toString(),
            occurredAt = weighed.atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli(),
            kind = KIND_MEASUREMENT,
            title = "Weight",
            calories = 0.0,
            measurementWeightKg = 76.0,
        )
        fun word(profile: UserProfile, history: List<MedicalHistoryRow>, parts: Set<ReportPart>) = doctorReport(
            sources = ReportSources(profile, listOf(scale), emptyList(), history = history),
            request = ReportRequest(from = today.minusDays(30), to = today, parts = parts),
            today = today,
            zone = ZoneOffset.UTC,
        ).sections.first { it.part == ReportPart.PERSON }.rows
            .first { it.label == ReportText.Res(R.string.profile_bmi) }.note

        val parts = setOf(ReportPart.PERSON, ReportPart.WEIGHT)
        val pregnancy = listOf(answer("PREGNANT", today.minusDays(60)))
        assertNotNull(word(woman, emptyList(), parts))
        assertNull(word(woman, pregnancy, parts))
        assertNull(word(woman, pregnancy, parts + ReportPart.PREGNANCY))
        assertNull(word(woman.copy(birthDate = today.minusDays(2).minusYears(18).toString()), emptyList(), parts))
    }
}
