package com.pwnall.health

import android.content.res.Resources
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Four months of one made-up person's record, for the screen shots: enough of every kind that each page has
 * something to draw. The same seed every time, so two runs differ only by what changed in the app.
 */
internal object DemoRecord {
    private val zone: ZoneId get() = ZoneId.systemDefault()

    private fun at(day: LocalDate, hour: Int, minute: Int = 0): Long =
        day.atTime(LocalTime.of(hour, minute)).atZone(zone).toInstant().toEpochMilli()

    fun profile(sex: String = "FEMALE") = UserProfile(
        sex = sex,
        weightKg = 67.4,
        heightCm = 171,
        birthDate = "1991-04-12",
        dailyStepGoal = 8_000,
    )

    suspend fun fill(db: StepsDb, strings: Resources, sex: String = "FEMALE", days: Int = 120) {
        val today = LocalDate.now()
        val dao = db.dao()
        withContext(Dispatchers.IO) { db.clearAllTables() }
        val profile = profile(sex)
        dao.saveProfile(profile)
        val dice = Random(7)
        val rows = mutableListOf<JournalEntry>()
        val hours = mutableListOf<HourSteps>()
        repeat(days) { back ->
            val day = today.minusDays(back.toLong())
            val iso = day.toString()
            val shape = listOf(0, 0, 0, 0, 0, 0, 1, 5, 9, 5, 3, 4, 7, 6, 3, 3, 4, 8, 12, 9, 6, 3, 1, 0)
            val level = 70 + dice.nextInt(90)
            val byHour = shape.map { it.toLong() * level * (6 + dice.nextInt(9)) / 10 }
            // Today has gone only as far as the clock.
            val lived = if (back == 0) byHour.take(LocalTime.now().hour + 1) else byHour
            lived.forEachIndexed { hour, steps -> if (steps > 0) hours += HourSteps(iso, hour, steps) }
            dao.put(DaySteps(iso, lived.sum()))
            rows += taken(strings, day, back, dice)
            rows += done(strings, day, back, dice)
        }
        val period = today.minusDays(11)
        repeat(4) { cycle ->
            val from = period.minusDays(cycle * 29L)
            rows += cycleEntry(strings, from.toString())
            rows += cycleEndEntry(strings, from.plusDays(4).toString())
        }
        listOf(20L, 110L, 230L, 350L).forEachIndexed { turn, ago ->
            rows += labs(today.minusDays(ago), turn)
        }
        dao.saveJournalEntries(rows.filter { it.occurredAt <= System.currentTimeMillis() })
        dao.putHours(hours)
        medicine(dao, today)
        routines(dao, today)
        walks(dao, today)
        repeat(9) { dao.recordAppOpen(AppOpenDay(today.minusDays(it.toLong()).toString())) }
    }

    /** What a day is eaten, drunk, slept and measured with. */
    private fun taken(strings: Resources, day: LocalDate, back: Int, dice: Random): List<JournalEntry> {
        val iso = day.toString()
        val rows = mutableListOf<JournalEntry>()
        rows += meals(day, dice)
        repeat(5 + dice.nextInt(3)) { cup ->
            rows += waterEntry(strings, 250, iso).copy(occurredAt = at(day, 8 + cup * 2, 10))
        }
        repeat(1 + dice.nextInt(3)) { cup ->
            rows += cupEntry(
                strings.getString(CaffeineDrink.entries.first().titleRes),
                CaffeineDrink.entries.first(),
                220,
                iso,
                at(day, 9 + cup * 4, 20),
            )
        }
        rows += moodEntry(
            strings::getString,
            Mood.entries[(1 + dice.nextInt(4)).coerceAtMost(Mood.entries.lastIndex)],
            Energy.entries[dice.nextInt(Energy.entries.size)],
            day,
            at(day, 20, 40),
        )
        rows += sleep(day, dice)
        if (back % 3 == 0) rows += measured(day, 67.4 + back * 0.03 + dice.nextDouble() * 0.5, null)
        if (back % 2 == 0) rows += measured(day, null, 58 + dice.nextInt(16))
        if (back % 5 == 1) rows += alcoholEntry(strings, AlcoholDrink.entries[dice.nextInt(3)], day)
        if (back % 4 == 0) rows += smokingEntry(strings, TobaccoProduct.CIGARETTE, day)
        rows += stoolEntry(strings, StoolKind.entries[if (dice.nextInt(5) == 0) 2 else 0], day)
        if (back % 3 == 1) rows += breathingEntry(strings, 24, 240, day).copy(occurredAt = at(day, 22, 5))
        return rows
    }

    /** The day's work, workout and pain. */
    private fun done(strings: Resources, day: LocalDate, back: Int, dice: Random): List<JournalEntry> {
        val rows = mutableListOf<JournalEntry>()
        if (day.dayOfWeek.value < 6) {
            val from = at(day, 9, 30)
            workEntry(
                listOf(
                    WorkSegment(from, from + 3 * HOUR + dice.nextInt(40) * MINUTE),
                    WorkSegment(from + 5 * HOUR, from + 8 * HOUR + dice.nextInt(50) * MINUTE),
                ),
                strings.getString(R.string.work_title),
                zone,
            )?.let { rows += it }
        }
        if (back % 2 == 0) rows += workout(day, back, dice)
        if (back % 6 == 2) {
            rows += JournalEntry(
                day = day.toString(),
                occurredAt = at(day, 18, 30),
                kind = KIND_PAIN,
                title = strings.getString(R.string.pain_title),
                calories = 0.0,
                measurementPayloadJson = encodePainPayload(
                    PainReport(
                        regions = listOfNotNull(RegionSide.parse("LOWER_BACK:C"), RegionSide.parse("KNEE:R")),
                        types = listOf(PainType.ACHING, PainType.STIFF),
                        nrs = 2 + dice.nextInt(5),
                    ),
                ),
            )
        }
        return rows
    }

    private fun meals(day: LocalDate, dice: Random): List<JournalEntry> {
        fun meal(hour: Int, title: String, kcal: Double, protein: Double, fat: Double, carbs: Double, grams: Double) =
            JournalEntry(
                day = day.toString(),
                occurredAt = at(day, hour, 15),
                kind = KIND_EAT,
                title = title,
                calories = kcal * (0.85 + dice.nextDouble() * 0.3),
                proteinG = protein,
                fatG = fat,
                carbsG = carbs,
                servingG = grams,
                fiberG = 4.0,
            )
        return listOf(
            meal(8, "Овсянка с ягодами", 380.0, 13.0, 9.0, 58.0, 320.0),
            meal(13, "Курица с рисом", 610.0, 44.0, 16.0, 68.0, 420.0),
            meal(19, "Салат и тунец", 430.0, 34.0, 21.0, 22.0, 360.0),
        )
    }

    private fun sleep(day: LocalDate, dice: Random): JournalEntry {
        val from = at(day.minusDays(1), 23, dice.nextInt(50))
        val to = at(day, 6, 30 + dice.nextInt(29)) + dice.nextInt(60) * MINUTE
        return JournalEntry(
            day = day.toString(),
            occurredAt = to,
            kind = KIND_MEASUREMENT,
            title = "Сон",
            calories = 0.0,
            durationMinutes = (to - from) / 60_000.0,
            sleepStartAt = from,
            sleepEndAt = to,
        )
    }

    private fun measured(day: LocalDate, weight: Double?, pulse: Int?) = JournalEntry(
        day = day.toString(),
        occurredAt = at(day, 7, if (weight != null) 40 else 50),
        kind = KIND_MEASUREMENT,
        title = if (weight != null) "Вес" else "Пульс",
        calories = 0.0,
        measurementWeightKg = weight,
        measurementHeartRateBpm = pulse,
    )

    private fun workout(day: LocalDate, back: Int, dice: Random): JournalEntry {
        val codes = listOf("BENCH_PRESS", "SQUATS", "PULLUPS")
        val code = codes[back / 2 % codes.size]
        val best = 80.0 - back * 0.2
        return JournalEntry(
            day = day.toString(),
            occurredAt = at(day, 18, 10),
            kind = KIND_ACTIVITY,
            title = code,
            calories = 210.0,
            activityCode = code,
            durationMinutes = 42.0,
            measurementPayloadJson = List(4) {
                PlannedSet(
                    reps = "${6 + dice.nextInt(4)}",
                    load = if (code == "PULLUPS") "" else "${best + it * 2.5}",
                    completed = true,
                    actualSeconds = 34,
                    actualRestSeconds = 100,
                )
            }.encodeToJson(),
        )
    }

    private fun labs(day: LocalDate, turn: Int) = JournalEntry(
        day = day.toString(),
        occurredAt = at(day, 8, 30),
        kind = KIND_LABS,
        title = "Анализ крови",
        calories = 0.0,
        measurementPayloadJson = labsPayload(
            mapOf(
                LabMarker.GLUCOSE to 5.2 + turn * 0.2,
                LabMarker.HBA1C to 5.3 + turn * 0.1,
                LabMarker.CHOLESTEROL to 5.6 - turn * 0.2,
                LabMarker.LDL to 3.4 - turn * 0.1,
                LabMarker.HDL to 1.5,
                LabMarker.TRIGLYCERIDES to 1.2,
                LabMarker.CREATININE to 74.0,
            ),
            fasting = true,
        ),
    )

    private suspend fun medicine(dao: StepsDao, today: LocalDate) {
        val made = at(today.minusDays(40), 12)
        dao.insertMedication(
            Medication(
                name = "Витамин D3",
                dose = "2000 МЕ",
                times = "540",
                startDay = today.minusDays(40).toString(),
                createdAt = made,
            ),
        )
        dao.insertMedication(
            Medication(
                name = "Магний",
                dose = "400 мг",
                times = "1290",
                startDay = today.minusDays(20).toString(),
                endDay = today.plusDays(10).toString(),
                createdAt = made + 1,
            ),
        )
        dao.insertMedication(
            Medication(
                name = "Железо",
                dose = "1 капсула",
                times = "480,840,1200",
                startDay = today.minusDays(6).toString(),
                endDay = today.plusDays(24).toString(),
                createdAt = made + 2,
            ),
        )
        dao.insertAppointment(
            Appointment(
                specialty = "Терапевт",
                doctor = "Иванова А. С.",
                place = "Клиника на Садовой",
                atMs = at(today.plusDays(4), 11, 30),
            ),
        )
        dao.insertAppointment(
            Appointment(
                specialty = "Стоматолог",
                atMs = at(today.minusDays(60), 15),
                doneAt = at(today.minusDays(60), 16),
            ),
        )
    }

    private suspend fun routines(dao: StepsDao, today: LocalDate) {
        val id = dao.insertRoutine(
            Routine(name = "Верх тела", createdAt = at(today.minusDays(50), 10), days = 0b0010101),
        )
        listOf("BENCH_PRESS", "PULLUPS", "SQUATS").forEachIndexed { index, code ->
            dao.insertRoutineExercise(
                RoutineExercise(
                    routineId = id,
                    position = index,
                    activityCode = code,
                    durationMinutes = 12.0,
                    sets = 4,
                    reps = 8,
                    loadKg = if (code == "PULLUPS") null else 70.0,
                    restSeconds = 90,
                ),
            )
        }
    }

    private suspend fun walks(dao: StepsDao, today: LocalDate) = repeat(3) { walk ->
        val start = at(today.minusDays(walk * 3L + 1), 17, 20)
        val count = 240
        val points = List(count) { step ->
            val turn = step / count.toDouble() * 2 * PI
            TrackPointEntity(
                trackId = 0,
                timestamp = start + step * 12_000L,
                lat = 55.7520 + 0.008 * sin(turn) + 0.0018 * sin(turn * 5),
                lon = 37.6175 + 0.014 * cos(turn) + 0.0022 * cos(turn * 3),
                altitudeM = 140 + 22 * sin(turn * 2),
                accuracyM = 6f,
                speedMps = (1.35 + 0.35 * sin(turn * 7)).toFloat(),
                movementType = RouteMovement.WALKING.name,
                provider = "gps",
                accepted = true,
            )
        }
        val id = dao.insertTrack(
            TrackEntity(
                startedAt = start,
                endedAt = start + count * 12_000L,
                distanceMeters = 4_320.0 - walk * 700,
                points = count,
                walkingDistanceMeters = 4_320.0 - walk * 700,
                elevationGainM = 44.0,
                elevationLossM = 44.0,
                maxSpeedMps = 1.8,
                name = if (walk == 0) "Вдоль набережной" else "",
            ),
        )
        dao.insertPoints(points.map { it.copy(trackId = id) })
    }

    private const val MINUTE = 60_000L
    private const val HOUR = 60 * MINUTE
}
