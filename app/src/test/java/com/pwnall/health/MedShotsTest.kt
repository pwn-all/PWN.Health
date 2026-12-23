package com.pwnall.health

import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.work.Configuration
import androidx.work.WorkManager
import com.pwnall.health.ScreenShots.Themed
import com.pwnall.health.ScreenShots.shoot
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * The pages behind the medicine tab, each reached by the taps a person makes. Runs only with -Pscreens.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "ru-w411dp-h880dp-xhdpi", application = android.app.Application::class)
class MedShotsTest {
    private val compose = createComposeRule()

    @get:Rule val rules: TestRule = ScreenShots.hosted(compose)

    private val today: LocalDate = LocalDate.now()

    /** The rows come off the database's own threads, and an endless scene never lets the page be idle. */
    private fun settle(ms: Int = 2_500) = repeat(ms / 50) {
        Thread.sleep(8)
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(50)
    }

    /** A tap on what is called [name]: the first of its name on the page, or the [last]. */
    private fun tap(name: String, last: Boolean = false) {
        val named = compose.onAllNodes(
            (hasText(name, substring = true) or hasContentDescription(name, substring = true)) and hasClickAction(),
        )
        val button = if (last) named.onLast() else named.onFirst()
        val _ = button.performSemanticsAction(SemanticsActions.OnClick)
        settle()
    }

    /** The lower part of a long page. */
    private fun down() {
        compose.onAllNodes(hasScrollAction()).onFirst().performTouchInput {
            swipeUp(startY = bottom * 0.6f, endY = top + (bottom - top) * 0.15f, durationMillis = 600)
        }
        settle(1_500)
    }

    private fun at(day: LocalDate, hour: Int) =
        day.atTime(hour, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private suspend fun fill(app: android.app.Application) {
        val db = StepsDb.get(app)
        DemoRecord.fill(db, app.resources, "FEMALE")
        val dao = db.dao()
        val made = at(today.minusDays(400), 9)
        dao.insertMedication(
            Medication(
                name = "Амоксициллин",
                dose = "500 мг",
                times = "480,1200",
                foodRelation = MedFood.AFTER.name,
                startDay = today.minusDays(60).toString(),
                endDay = today.minusDays(50).toString(),
                note = "Допить до конца",
                contents = "VITAMIN_D=50",
                createdAt = made,
            ),
        )
        val iron = dao.allMedications().first { it.name == "Железо" }
        (0L..5L).forEach { back ->
            val day = today.minusDays(back)
            db.markDosesTaken(
                plannedDoses(listOf(iron), emptyList(), day).take(if (back == 2L) 1 else 2)
                    .map { medTakenEntry(it, day, at(day, 8)) },
            )
        }
        listOf("GP" to 200L, "DENTIST" to 90L, "GYNECOLOGIST" to 380L).forEach { (kind, days) ->
            val day = today.minusDays(days)
            dao.insertAppointment(
                Appointment(
                    specialty = kind,
                    doctor = "Анна Сергеевна",
                    place = "Поликлиника № 4",
                    note = "Спросить про ферритин и короткий сон",
                    atMs = at(day, 9),
                    doneAt = at(day, 10),
                ),
            )
        }
        listOf(
            Triple(HistoryKind.CONDITION, "Железодефицитная анемия", 90L),
            Triple(HistoryKind.PROCEDURE, "Аппендэктомия", 5000L),
            Triple(HistoryKind.IMMUNISATION, "Грипп", 70L),
        ).forEachIndexed { index, (kind, title, days) ->
            dao.saveMedicalHistoryRow(
                MedicalHistoryRow(
                    key = "shot$index",
                    kind = kind.name,
                    title = title,
                    detail = "Терапевт, поликлиника № 4",
                    startDay = today.minusDays(days).toString(),
                    updatedAt = made,
                    answeredAt = made,
                ),
            )
        }
    }

    private fun open(dark: Boolean, filled: Boolean = true): File {
        val dir = ScreenShots.shotsDir()
        val app = RuntimeEnvironment.getApplication()
        WorkManager.initialize(app, Configuration.Builder().build())
        if (filled) runBlocking { fill(app) }
        val profile = DemoRecord.profile("FEMALE")
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Themed(dark = dark) {
                if (alarm) {
                    PwnWindow(PwnGround.NIGHT) {
                        MedicineAlarmPage("18:30", "Пора принять лекарство.", {}, {}, {})
                    }
                } else {
                    MainNavigation(
                        profile = profile,
                        baseProfile = profile,
                        route = null,
                        onRouteHandled = {},
                        start = AppScreen.MEDICINE,
                        startKind = "",
                    )
                }
            }
        }
        settle(4_000)
        return dir
    }

    private var alarm by mutableStateOf(false)

    private fun shots(dark: Boolean, prefix: String) {
        val dir = open(dark)
        fun shot(name: String) = compose.shoot(dir, "$prefix-$name")
        shot("main")
        down()
        shot("main2")
        down()
        shot("main3")
        tap("Железо", last = true)
        shot("course")
        tap("Изменить")
        shot("courseedit")
        down()
        shot("courseedit2")
        tap("Назад")
        tap("Назад")
        tap("Добавить лекарство")
        shot("courseadd")
        tap("Назад")
        tap("Завершённые")
        shot("courses")
        tap("Амоксициллин")
        shot("courseold")
        tap("Назад")
        tap("Назад")
        tap("Иванова")
        shot("visit")
        tap("Изменить")
        shot("visitedit")
        down()
        shot("visitedit2")
        tap("Место")
        shot("place")
        tap("Назад")
        tap("Напомнить")
        shot("remind")
        tap("Назад")
        tap("Назад")
        tap("Назад")
        tap("История визитов")
        shot("visits")
        tap("Фильтр")
        shot("visitsfilter")
        tap("Закрыть")
        tap("Назад")
        tap("Плановые")
        shot("checkups")
        tap("Гинеколог")
        shot("screening")
        tap("Назад")
        tap("Назад")
        tap("История болезни")
        shot("history")
        tap("Железодефицитная")
        shot("historyform")
        alarm = true
        settle()
        shot("alarm")
    }

    @Test fun light() = shots(dark = false, prefix = "med-light")

    @Test fun dark() = shots(dark = true, prefix = "med-dark")

    @Test
    @Config(qualifiers = "ru-w360dp-h640dp-xhdpi")
    fun small() = shots(dark = false, prefix = "med-small")

    @Test
    @Config(qualifiers = "ar-w411dp-h880dp-xhdpi")
    fun arabic() {
        val dir = open(dark = false)
        compose.shoot(dir, "med-ar-main")
    }

    /** The first day: nothing written down yet. */
    @Test
    @Config(qualifiers = "ru-w360dp-h700dp-xhdpi")
    fun empty() {
        val dir = open(dark = false, filled = false)
        compose.shoot(dir, "med-empty-main")
        down()
        compose.shoot(dir, "med-empty-main2")
        tap("История болезни")
        compose.shoot(dir, "med-empty-history")
        tap("Назад")
        tap("История визитов")
        compose.shoot(dir, "med-empty-visits")
        tap("Назад")
        tap("Плановые")
        compose.shoot(dir, "med-empty-checkups")
    }

    @Test
    fun large() {
        RuntimeEnvironment.setFontScale(2f)
        shots(dark = false, prefix = "med-large")
    }
}
