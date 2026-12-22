package com.pwnall.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt

/**
 * What a vitals card says beside its figure, where that is decided outside the composable: the
 * notes behind the question mark, and whose device a reading is put down to. [VitalsTest] holds the
 * model the card draws.
 */
class VitalsCardTest {
    private val profile = UserProfile(sex = "MALE", weightKg = 70.0, heightCm = 175, birthDate = "1990-01-01")

    private fun row(payload: String? = null, bodyFatPercent: Double? = null, source: String? = null, at: Long = 0L) =
        JournalEntry(
            day = "2026-09-04",
            occurredAt = at,
            kind = "MEASUREMENT",
            title = "measurement",
            calories = 0.0,
            measurementSource = source,
            measurementPayloadJson = payload,
            bodyFatPercent = bodyFatPercent,
        )

    private fun pressure(systolic: Int, diastolic: Int) =
        """{"schema":1,"systolicMmhg":$systolic,"diastolicMmhg":$diastolic}"""

    /**
     * The band is the ESH's for a measurement at a clinic, and nearly every reading here was taken
     * at home, where the same guideline draws its line at 135/85. The grades stay the office ones —
     * 137/87 is still inside the band — and the card says whose band that is. Only where a band is
     * applied at all: over a child's readings, graded by nothing, there is no band to explain.
     */
    @Test
    fun aGradedPressureSaysItsBandIsAClinics() {
        val note = R.string.vitals_note_pressure_office

        assertTrue(note in vitalExplanations(Vital.BLOOD_PRESSURE, graded = true))
        assertFalse(note in vitalExplanations(Vital.BLOOD_PRESSURE, graded = false))
        Vital.entries.filter { it != Vital.BLOOD_PRESSURE }.forEach { vital ->
            assertFalse(vital.name, note in vitalExplanations(vital, graded = true))
        }

        val atHome = vitalSeries(listOf(row(pressure(137, 87))), Vital.BLOOD_PRESSURE, profile).single()
        assertEquals(LabStatus.NORMAL, atHome.status)
    }

    /**
     * The pressure's low edge is the NHS's "90 or lower", so 90 is low and the printed range starts
     * at 91, the first reading the card colours as inside it. Printed from 90 it would read
     * "90 – 139/89" over a 90 it colours as low. An edge that is not itself low is printed as it
     * stands: oxygen's "from 95".
     */
    @Test
    fun theBottomOfAPrintedRangeIsInsideTheBand() {
        fun status(systolic: Int) =
            vitalSeries(listOf(row(pressure(systolic, 70))), Vital.BLOOD_PRESSURE, profile).single().status

        assertEquals(91.0, Vital.BLOOD_PRESSURE.insideBottom(90.0, Vital.BLOOD_PRESSURE.band), 1e-9)
        assertEquals(LabStatus.NORMAL, status(91))
        assertEquals(LabStatus.BELOW, status(90))
        assertEquals(95.0, Vital.OXYGEN_SATURATION.insideBottom(95.0, Vital.OXYGEN_SATURATION.band), 1e-9)
    }

    /**
     * A pressure typed in for 08:00 sharp and a weight imported for the same instant. Looked up by the
     * instant among every row of the journal, the source would be whichever row came last, and its name
     * would stand under the pressure.
     */
    @Test
    fun aReadingIsPutDownToTheRowItCameFrom() {
        val cuff = row(pressure(128, 84), source = "BLUETOOTH_BPS", at = 500L)
        val scale = row(bodyFatPercent = 21.0, source = "HEALTH_CONNECT", at = 500L)

        listOf(listOf(cuff, scale), listOf(scale, cuff)).forEach { entries ->
            val stats = requireNotNull(vitalStats(vitalSeries(entries, Vital.BLOOD_PRESSURE, profile)))
            assertEquals("BLUETOOTH_BPS", stats.latest.source)
        }
    }

    /**
     * The card prints a reading in the reader's decimal mark, as the rest of the app prints its
     * figures: "36,6" in Russian, not "36.6". The doctor's sheet passes no locale
     * and keeps the point every figure on it is printed with.
     */
    @Test
    fun aReadingIsPrintedInTheReadersDecimalMarkAndTheSheetKeepsThePoint() {
        val russian = Locale.forLanguageTag("ru")

        assertEquals("36,6", readingText(Vital.BODY_TEMPERATURE, 36.6, null, imperial = false, locale = russian))
        assertEquals("36,6", Vital.BODY_TEMPERATURE.printed(36.6, null, imperial = false, locale = russian))
        assertEquals("36.6", readingText(Vital.BODY_TEMPERATURE, 36.6, null, imperial = false))
        assertEquals("128/84", readingText(Vital.BLOOD_PRESSURE, 128.0, 84.0, imperial = false, locale = russian))
    }

    /** A tape set to whole inches reads back whole, a centimetre between them keeps its tenth, a band likewise. */
    @Test
    fun anInchTapeReadsBackAsItWasSet() {
        fun inches(cm: Double) = readingText(Vital.WAIST, cm, null, imperial = true)

        (20..60).forEach { assertEquals("$it", inches((it * 2.54).roundToInt().toDouble())) }
        assertEquals("31.5", inches(80.0))
        // 102 cm, where the far band begins, and the 40 inches that are 102 cm.
        assertEquals("40", Vital.WAIST.printed(102.0, null, imperial = true))
    }

    /** An average goes to the nearest figure, a reading down to the one it was graded at. */
    @Test
    fun anAverageIsRoundedAndAReadingIsNot() {
        assertEquals("71", averageText(Vital.HEART_RATE, 70.5, null, imperial = false))
        assertEquals("70", readingText(Vital.HEART_RATE, 70.5, null, imperial = false))
        // Rounded once, in the unit read: 36.65 °C is 97.97 °F, and by way of 36.7 °C it would be 98.1.
        assertEquals("98", averageText(Vital.BODY_TEMPERATURE, 36.65, null, imperial = true))
        assertEquals("120/80", averageText(Vital.BLOOD_PRESSURE, 119.5, 79.5, imperial = false))
        assertEquals("120/80", averageText(Vital.BLOOD_PRESSURE, 119.6, 79.5, imperial = false))
        // A girth in inches is read off the tape, alone and in a mean alike.
        listOf(Vital.WAIST to 80.0, Vital.HIP to 102.0).forEach { (vital, cm) ->
            val reading = readingText(vital, cm, null, imperial = true)
            assertEquals(reading, averageText(vital, cm, null, imperial = true))
        }
    }

    /** A thermometer's 102.0 °F is kept in Celsius and read out as 102.0, not as the 101.8 of a floored tenth. */
    @Test
    fun aTemperatureIsReadOutInFahrenheitAsItWasTaken() {
        fun shown(fahrenheit: Double) =
            readingText(Vital.BODY_TEMPERATURE, (fahrenheit - 32) / 1.8, null, imperial = true, java.util.Locale.ROOT)
        assertEquals("102", shown(102.0).removeSuffix(".0"))
        assertEquals("98.6", shown(98.6))
        assertEquals("99.7", shown(99.7))
    }

    /** What cannot wait is said of the last days' reading alone, and in a pregnancy with its own address. */
    @Test
    fun aReadingThatCannotWaitSaysWhatToDo() {
        val day = LocalDate.of(2026, 8, 1)
        fun action(
            vital: Vital,
            value: Double,
            second: Double?,
            ago: Long = 0,
            pregnant: Boolean = false,
            age: Int = 36,
        ) =
            vitalActionRes(
                VitalReading(
                    vital = vital,
                    value = value,
                    secondary = second,
                    occurredAt = 0L,
                    day = day.minusDays(ago).toString(),
                    site = null,
                    siteName = null,
                    status = vital.status(value, second, "FEMALE", age, pregnant = pregnant),
                    pregnant = pregnant,
                ),
                day,
            )

        assertEquals(R.string.vitals_act_pressure, action(Vital.BLOOD_PRESSURE, 190.0, 100.0))
        assertEquals(R.string.vitals_act_pressure, action(Vital.BLOOD_PRESSURE, 190.0, 100.0, ago = 7))
        assertNull("last month's", action(Vital.BLOOD_PRESSURE, 190.0, 100.0, ago = 8))
        assertNull("raised is not that high", action(Vital.BLOOD_PRESSURE, 150.0, 85.0))
        assertEquals(
            R.string.vitals_act_pressure_pregnancy,
            action(Vital.BLOOD_PRESSURE, 165.0, 100.0, pregnant = true),
        )
        // Under eighteen no grade is given, and the address is all the same.
        listOf(165.0 to 100.0, 150.0 to 110.0).forEach { (systolic, diastolic) ->
            assertEquals(
                R.string.vitals_act_pressure_pregnancy,
                action(Vital.BLOOD_PRESSURE, systolic, diastolic, pregnant = true, age = 16),
            )
        }
        assertNull(action(Vital.BLOOD_PRESSURE, 150.0, 95.0, pregnant = true, age = 16))
        assertEquals(R.string.vitals_act_oxygen, action(Vital.OXYGEN_SATURATION, 85.0, null))
        assertNull(action(Vital.OXYGEN_SATURATION, 97.0, null))
    }

    /** In Fahrenheit the band's top is the last tenth that still grades inside it. */
    @Test
    fun theTopOfTheTemperatureBandIsTheLastTenthInsideIt() {
        val edge = Vital.BODY_TEMPERATURE.bandFor("MALE", 36)!!.high!!
        assertEquals("100.3", Vital.BODY_TEMPERATURE.printedTop(edge, null, imperial = true))
        assertEquals("37.9", Vital.BODY_TEMPERATURE.printedTop(edge, null, imperial = false))
    }

    /** A variability of 41.6 beside a usual 41.2 is 0.4 above it, and not "about as usual". */
    @Test
    fun aVariabilityKeepsItsTenthBesideItsOwnMedian() {
        val rows = (0L..20L).map { back ->
            val day = LocalDate.of(2026, 9, 4).minusDays(back)
            row("""{"schema":1,"hrvRmssdMs":${if (back == 0L) 41.6 else 41.2}}""", at = day.toEpochDay())
                .copy(day = day.toString())
        }
        val usual = vitalBaseline(vitalSeries(rows, Vital.HRV, profile))!!
        assertEquals(41.2, usual.median, 1e-9)
        assertEquals(0.4, usual.delta, 1e-9)
    }
}
