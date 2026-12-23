package com.pwnall.health

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bloodtype
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MedicalServices
import androidx.compose.material.icons.outlined.Medication
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.Collator
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The medicine cabinet: what to take today, how the fortnight went, the courses behind it, the
 * appointments in the diary, and the pages beside them — the routine examinations that fall due with
 * age, the medical history, the tests.
 *
 * Everything here is something the person typed in — a prescription this app never wrote and cannot
 * check. It keeps the schedule, marks what was taken, and says when an interval has run out. It
 * decides nothing, and the info button in the corner says so.
 *
 * The main page stays a summary: every row that has more to it than a line of text opens its own
 * page — a course, an appointment, an examination — because a screen that carries three forms at
 * once is a screen nobody can find anything on. Those pages are internal state rather than app
 * screens, the same way the profile's sections are: the back gesture returns to the summary before
 * the bottom bar ever sees it.
 *
 * A dose that has been marked is an ordinary journal row, which is why it appears in the day list,
 * the calendar and the backup without any of them being taught about medicine.
 */
@Composable
fun MedicineScreen(
    modifier: Modifier,
    profile: UserProfile,
    openVisitId: Long? = null,
    onVisitOpened: () -> Unit = {},
    /** A visit the symptom chat suggested: the form opens on it, to be dated and saved by the person. */
    bookVisit: VisitDraft? = null,
    onBookOpened: () -> Unit = {},
    /** A course a chat's card opens, by its `createdAt`: its page, as if it had been tapped in the list. */
    openCourseAt: Long? = null,
    onCourseOpened: () -> Unit = {},
    onReport: () -> Unit = {},
    onLabs: () -> Unit = {},
    onPain: () -> Unit = {},
) {
    val context = LocalContext.current
    val db = remember { StepsDb.get(context) }
    val dao = remember { db.dao() }
    val scope = rememberCoroutineScope()
    val today = rememberToday()
    // The clock as well as the date: the late badges and the upcoming/past-due split are drawn from
    // the minute, not from the day.
    var minuteTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L)
            minuteTick++
        }
    }
    // Read again with the minute: kept from the first frame, a time zone changed while the tab stands
    // open would leave the day's doses and visits placed in the old one, with the minute read in the new.
    // And with the day: at midnight the date moves at once, and a minute still 23:59 beside it would read
    // tonight's doses as late and miss the evening's still in their grace, for the rest of that minute.
    val zone = remember(minuteTick, today) { ZoneId.systemDefault() }
    val nowMinute = remember(minuteTick, today) { LocalTime.now().let { it.hour * 60 + it.minute } }
    val nowMs = remember(minuteTick, today) { System.currentTimeMillis() }
    // Every write on this screen goes through here. Two things it settles: a tab switch cancels this
    // composition, and a save the person watched succeed still has to reach the database; and the
    // button that started it only changes once the database flow comes back, which is long enough
    // for a second tap to write a second row — the guard Data.kt's one-tap loggers already carry.
    val tappedAt = remember { mutableMapOf<String, Long>() }
    fun write(key: String, block: suspend () -> Unit) {
        val at = System.currentTimeMillis()
        if (isDuplicateTap(tappedAt[key], at)) return
        tappedAt[key] = at
        scope.launch {
            withContext(NonCancellable) {
                block()
                // Stamped again when the write lands, not only when the tap arrived. The button is
                // drawn from the database flow, so what a second tap has to be measured against is
                // the moment the screen could have answered the first — not the moment it was made.
                // Only while the guard is still this tap's: one an Undo handed back stays handed back.
                if (tappedAt[key] == at) tappedAt[key] = System.currentTimeMillis()
            }
        }
    }

    // Marking a dose is guarded per dose rather than per screen, so unmarking one can hand its own
    // guard back — see onUndo.
    fun takeKey(dose: PlannedDose) = "take${dose.medicationId}/${dose.slot}/${dose.day ?: ""}"
    val medications by remember { dao.medications() }.collectAsStateWithLifecycle(emptyList())
    val appointments by remember { dao.appointments() }.collectAsStateWithLifecycle(emptyList())
    val history by remember { dao.medicalHistory() }.collectAsStateWithLifecycle(emptyList())
    // The chart's window is the only history this screen needs; the courses carry their own dates.
    val journal by remember(today) {
        dao.journalBetween(today.minusDays(MED_CHART_DAYS - 1L).toString(), today.toString())
    }.collectAsStateWithLifecycle(emptyList())

    // `today` is a key on each of these: the rows it reads over are the same ones either side of
    // midnight, so without it the day list would still be yesterday's plan until something changed.
    val wakeMinute = remember(journal, today, zone) { wakeMinuteOf(journal, today, zone) }
    // Past midnight the evening's dose not yet marked is still due until its grace runs out, and the
    // tab its alarm opens onto lists it first, under its own day — as the dose widget does.
    val doses = remember(medications, journal, wakeMinute, today, nowMinute) {
        val yesterday = today.minusDays(1)
        // Marked past midnight, it stays with its Undo until the grace is over, as a dose of today does.
        val midnight = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val lingering = plannedDoses(medications, journal, yesterday, wakeMinuteOf(journal, yesterday, zone))
            .filter { (it.takenAtMs ?: midnight) >= midnight }
            .filter { it.minuteOfDay + MED_GRACE_MINUTES >= nowMinute + MINUTES_IN_A_DAY }
            .map { it.copy(day = yesterday) }
        lingering + plannedDoses(medications, journal, today, wakeMinute)
    }
    // The minute is a key as well: today's bar counts a dose from the moment its time comes, so the
    // evening tablet joins the score at eight rather than lowering it at breakfast.
    val adherence = remember(medications, journal, today, nowMinute) {
        medAdherence(medications, journal, today, nowMinute = nowMinute, zone = zone)
    }
    val statuses = remember(appointments, profile, today, zone) {
        checkupStatuses(
            checkupsFor(profile.sex, ageOn(today.toString(), profile.birthDate)),
            appointments,
            today,
            zone,
        )
    }

    val course = rememberCourseForm(today)
    // Here rather than on the course's page: the page is gone by the time the settings screen answers.
    val askAlarmAccess = rememberAlarmAccessRequest()
    val visit = rememberVisitForm(today)
    val record = rememberHistoryForm()
    var page by rememberSaveable(stateSaver = PAGE_SAVER) { mutableStateOf(MedPage.MAIN) }
    // The course being read, by id for the reason the visit below is.
    var viewingCourseId by rememberSaveable { mutableLongStateOf(0L) }
    // The blood tests beside a saved course whose label says what it holds. The result before a
    // course is often years before it, so the whole record is read — once, off the main thread, and
    // only while that course's page is open, rather than kept in the screen's fourteen-day window.
    val described = medications.firstOrNull { it.id == viewingCourseId }
        ?.takeIf { page == MedPage.COURSE_VIEW && contentsOf(it.contents).isNotEmpty() }
    val bloodTests by produceState(emptyList<SupplementResponse>(), described, medications, profile, today, zone) {
        value = described?.let { found ->
            withContext(Dispatchers.Default) {
                val whole = dao.allJournal()
                supplementResponses(
                    found,
                    ResponseRecord(medications, labHistory(whole, profile), whole, today, zone = zone),
                    withFood = false,
                )
            }
        }.orEmpty()
    }
    var screening by rememberSaveable(stateSaver = CHECKUP_SAVER) {
        mutableStateOf<Checkup?>(null)
    }
    // The appointment being read, by id rather than by value: the list is a database flow, and a
    // copy captured when the row was tapped would go stale the moment the visit is edited.
    var visitFromHistory by rememberSaveable { mutableStateOf(false) }
    var visitFromScreening by rememberSaveable { mutableStateOf(false) }
    var historyFromScreening by rememberSaveable { mutableStateOf(false) }
    var historySpecialty by rememberSaveable { mutableStateOf<String?>(null) }
    var historyDoctor by rememberSaveable { mutableStateOf<String?>(null) }
    var viewingId by rememberSaveable { mutableLongStateOf(0L) }
    // A course opened from its history goes back there, as a visit opened from its history does.
    var courseFromHistory by rememberSaveable { mutableStateOf(false) }
    // The list keeps the courses still running or yet to start; the ones that have ended are its
    // history, behind the clock in the list's corner.
    val (running, ended) = remember(medications, today) { medications.partition { !it.endedBefore(today) } }
    // Whether the phone lets a dose's notification show, read again on every return to the app: it
    // changes in Android's settings, which answer nobody.
    var notificationsOn by remember { mutableStateOf(MedicineAlarmNotification.shows(context)) }
    LifecycleResumeEffect(Unit) {
        notificationsOn = MedicineAlarmNotification.shows(context)
        onPauseOrDispose { }
    }
    val silencedBy = reminderBlock(running.isNotEmpty(), profile.remindersEnabled, notificationsOn)
    // A dose whose time has come is announced as soon as the phone allows it, not at the next check.
    val openNotificationSettings = rememberNotificationSettings {
        scope.launch { MedicineAlarms.refresh(context, db) }
    }

    // Turned on as the Profile page and the chat turn them on: the profile saved, the worker and the
    // alarms started. Then what the alarm itself needs.
    fun turnRemindersOn() = write("remindersOn") {
        dao.profileNow()?.let { dao.saveProfile(it.copy(remindersEnabled = true)) }
        Reminders.apply(context, true)
        askAlarmAccess()
    }
    // Arriving from the calendar's list of the day: the visit that was tapped, opened as if it had
    // been tapped here. Keyed on the id, so coming back with a different one opens that one.
    LaunchedEffect(openVisitId) {
        if (openVisitId != null && openVisitId > 0L) {
            visitFromHistory = false
            visitFromScreening = false
            viewingId = openVisitId
            page = MedPage.VISIT_VIEW
            // Answered once. Left standing, every later return to this tab would walk back into
            // the same visit instead of the tab's own front page.
            onVisitOpened()
        }
    }
    // Arriving from a symptom chat that called for a doctor: a new visit's form, filled with the
    // specialty and one line of the chat. Nothing is saved here — the date is the person's to set,
    // and the form saves when they say so. Answered once, as the visit above is.
    LaunchedEffect(bookVisit) {
        if (bookVisit != null) {
            visit.show(null, bookVisit.specialty, today)
            visit.note = bookVisit.note.take(MED_NOTE_MAX)
            page = MedPage.VISIT
            onBookOpened()
        }
    }
    // Arriving from a chat's card of a course it added: that course's page. Answered once, as above;
    // a course deleted meanwhile opens nothing.
    LaunchedEffect(openCourseAt) {
        if (openCourseAt != null) {
            dao.allMedications().firstOrNull { it.createdAt == openCourseAt }?.let {
                courseFromHistory = false
                viewingCourseId = it.id
                page = MedPage.COURSE_VIEW
            }
            onCourseOpened()
        }
    }
    // Which of the two free-text fields the picker page is filling, and what has been typed into it.
    var pickingPlace by rememberSaveable { mutableStateOf(false) }
    var pickQuery by rememberSaveable { mutableStateOf("") }
    // The place field's location button: the picker opens already asking for the nearest places.
    // Cleared once asked, so turning the phone does not ask a second time.
    var pickNear by rememberSaveable { mutableStateOf(false) }
    // What the bin in a page's top bar has asked to delete. By id
    // rather than by value for the same reason the visit above is, with a second one behind it: a
    // row cannot be carried through a rotation, and the question has to be asked again afterwards
    // rather than answered by a dialog that vanished mid-thought. Nothing has the id zero.
    var deletingCourseId by rememberSaveable { mutableLongStateOf(0L) }
    var deletingVisitId by rememberSaveable { mutableLongStateOf(0L) }
    var deletingHistoryKey by rememberSaveable { mutableStateOf<String?>(null) }
    var showingAbout by rememberSaveable { mutableStateOf(false) }
    // A course added here while reminders are switched off in the profile: nothing will ring for
    // it, and nothing on this tab said so. The question the chat asks at the same moment.
    var askingReminders by rememberSaveable { mutableStateOf(false) }

    fun home() {
        page = MedPage.MAIN
    }

    // Where leaving a page lands. The picker and the reminder list are steps inside the form, so
    // they go back to it rather than all the way out; the form itself returns to the appointment it
    // was opened from, and everything else to the summary.

    /** Where leaving [from] lands, as a plain answer: the panel's backdrop asks it too. */
    fun backFrom(from: MedPage): MedPage = when (from) {
        MedPage.VISIT_VIEW -> when {
            visitFromHistory -> MedPage.VISIT_HISTORY
            visitFromScreening -> MedPage.SCREENING
            else -> MedPage.MAIN
        }

        MedPage.VISIT_HISTORY -> if (historyFromScreening) MedPage.SCREENING else MedPage.MAIN

        MedPage.HISTORY_FORM -> MedPage.HISTORY

        MedPage.VISIT_FIELD, MedPage.VISIT_REMIND -> MedPage.VISIT

        MedPage.COURSE -> if (course.editingId == 0L) MedPage.MAIN else MedPage.COURSE_VIEW

        MedPage.COURSE_VIEW -> if (courseFromHistory) MedPage.COURSE_HISTORY else MedPage.MAIN

        MedPage.SCREENING -> MedPage.CHECKUPS

        MedPage.VISIT -> if (visit.editingId == 0L) MedPage.MAIN else MedPage.VISIT_VIEW

        else -> MedPage.MAIN
    }

    fun back() {
        page = backFrom(page)
    }

    // Pages are this screen's own state, which the app's history knows nothing about, so they answer
    // the back gesture here.
    BackHandler(enabled = page != MedPage.MAIN) { back() }
    val nested = page != MedPage.MAIN
    // The front page's scroll, held here rather than inside it. The front page is composed in two
    // places — as the page itself, and as the backdrop behind whatever is open over it — and each
    // of the two would otherwise start a scroll of its own at the top: a course opened from halfway
    // down would stand over a backdrop showing the top of the tab, and closing it would land there too.
    val mainScroll = rememberScrollState()
    // Everything past the tab's own front page is held open over it as a panel — see [PwnPageHost].
    //
    // The front page and whatever is held open over it are the same `when`, told which of the two
    // to draw. Two call sites rather than one: the panel is handed the open page, and the panel's
    // backdrop is handed the page [back] would land on. Not always the summary — these pages are a
    // stack carried by one panel instance, so the page coming back behind a picker being pulled
    // away is the visit form the picker is a step of.
    val medicinePage: @Composable (Modifier, MedPage) -> Unit = { pageBase, shown ->
        val pageModifier = pageBase.fillMaxSize()

        when (shown) {
            MedPage.MAIN -> MedicineMainPage(
                modifier = pageModifier,
                scroll = mainScroll,
                doses = doses,
                nowMinute = nowMinute,
                nowMs = nowMs,
                zone = zone,
                adherence = adherence,
                medications = medications,
                running = running,
                hasCourseHistory = ended.isNotEmpty(),
                appointments = appointments,
                statuses = statuses,
                allergies = profile.allergyAnswer(),
                history = history,
                sex = profile.sex,
                reminderBlock = silencedBy,
                onLiftReminderBlock = { block ->
                    when (block) {
                        ReminderBlock.REMINDERS_OFF -> turnRemindersOn()
                        ReminderBlock.NOTIFICATIONS_OFF -> openNotificationSettings()
                    }
                },
                onAbout = { showingAbout = true },
                // Marked under the day the screen is showing, which the key above keeps current. Taking
                // the day from the clock instead would file the mark outside the window this screen
                // reads whenever the two disagree, so the dose would never read as taken and the person
                // would tap again — and again.
                // Through the door the widget and the reminder mark by, which writes a dose once
                // whoever taps second ([markDosesTaken]).
                onTake = { dose ->
                    write(takeKey(dose)) {
                        db.markDosesTaken(listOf(medTakenEntry(dose, dose.day ?: today, System.currentTimeMillis())))
                    }
                },
                onUndo = { dose ->
                    // Unmarking releases the mark's own guard. Take, undo, take again is three taps a
                    // person can make in well under the window, and the third is a fresh decision
                    // rather than the bounced second tap the window is there to swallow.
                    tappedAt.remove(takeKey(dose))
                    dose.takenEntryId?.let { id -> write("undo$id") { db.deleteJournalEvent(id) } }
                },
                onAddCourse = {
                    courseFromHistory = false
                    course.show(null, today)
                    page = MedPage.COURSE
                },
                onOpenCourse = {
                    courseFromHistory = false
                    viewingCourseId = it.id
                    page = MedPage.COURSE_VIEW
                },
                onCourseHistory = { page = MedPage.COURSE_HISTORY },
                onAddVisit = {
                    visit.show(null, VISIT_SPECIALTY_UNANSWERED, today)
                    page = MedPage.VISIT
                },
                onVisitHistory = {
                    historyFromScreening = false
                    historySpecialty = null
                    historyDoctor = null
                    page = MedPage.VISIT_HISTORY
                },
                onMedicalHistory = { page = MedPage.HISTORY },
                onReport = onReport,
                onOpenVisit = {
                    visitFromHistory = false
                    visitFromScreening = false
                    viewingId = it.id
                    page = MedPage.VISIT_VIEW
                },
                onCheckups = { page = MedPage.CHECKUPS },
                onLabs = onLabs,
                onPain = onPain,
            )

            MedPage.CHECKUPS -> CheckupsPage(
                modifier = pageModifier,
                statuses = statuses,
                onBack = ::back,
                onOpen = {
                    screening = it
                    page = MedPage.SCREENING
                },
            )

            MedPage.VISIT_HISTORY -> MedicalVisitHistory(
                modifier = pageModifier,
                appointments = appointments,
                specialty = historySpecialty,
                doctor = historyDoctor,
                nowMs = nowMs,
                zone = zone,
                onSpecialty = {
                    historySpecialty = it
                    historyDoctor = null
                },
                onDoctor = { historyDoctor = it },
                onBack = ::back,
                onOpen = {
                    visitFromHistory = true
                    visitFromScreening = false
                    viewingId = it.id
                    page = MedPage.VISIT_VIEW
                },
            )

            MedPage.COURSE_HISTORY -> CourseHistoryPage(
                modifier = pageModifier,
                // The latest to end first: the course just finished is the one looked for.
                courses = remember(ended) { ended.sortedByDescending { it.endDay } },
                onBack = ::back,
                onOpen = {
                    courseFromHistory = true
                    viewingCourseId = it.id
                    page = MedPage.COURSE_VIEW
                },
            )

            MedPage.COURSE_VIEW -> medications.firstOrNull { it.id == viewingCourseId }?.let { medication ->
                // The last week the course ran: up to today while it does, up to its end once it has ended,
                // which the fortnight above does not hold.
                val until = medication.endDay?.toLocalDateOrNull()?.takeIf { it < today } ?: today
                val marks by remember(until) {
                    dao.journalBetween(until.minusDays(COURSE_WEEK - 1L).toString(), until.toString())
                }.collectAsStateWithLifecycle(emptyList())
                CourseViewPage(
                    modifier = pageModifier,
                    medication = medication,
                    week = remember(medication, marks, until, nowMinute) {
                        val asked = if (until == today) nowMinute else MINUTES_IN_A_DAY
                        medAdherence(listOf(medication), marks, until, COURSE_WEEK, asked, zone)
                    },
                    bloodTests = bloodTests,
                    sex = profile.sex,
                    imperial = profile.imperial,
                    onBack = ::back,
                    onEdit = {
                        course.show(medication, today)
                        page = MedPage.COURSE
                    },
                )
            }

            MedPage.COURSE -> CoursePage(
                modifier = pageModifier,
                form = course,
                onBack = ::back,
                // Null while adding: there is nothing to delete until the course exists.
                onDelete = medications.firstOrNull { it.id == course.editingId }
                    ?.let { found -> { deletingCourseId = found.id } },
                onSave = {
                    val before = medications.firstOrNull { it.id == course.editingId }?.photo.orEmpty()
                    val waiting = course.pendingPhoto
                    val adding = course.editingId == 0L
                    // The form as it stood at the tap. Read after the photograph's move it would be
                    // whatever the form held by then: another course, opened while the move ran,
                    // would be saved with this one's picture, and this one's edits lost.
                    val saved = course.toMedication()
                    val opening = course.openings
                    write("course${course.editingId}") {
                        // The waiting shot moves in first and the row names it after, so a row
                        // never names a file that is not there yet; the file it replaced goes last.
                        val (photo, replaced) = withContext(Dispatchers.IO) {
                            savedMedicinePhoto(before, saved.photo, waiting) {
                                keepPendingMedicinePhoto(context, System.currentTimeMillis())
                            }
                        }
                        dao.saveMedication(saved.copy(photo = photo))
                        withContext(Dispatchers.IO) { deleteMedicinePhoto(context, replaced) }
                        MedicineAlarms.refresh(context, db)
                        if (page == MedPage.COURSE && course.openings == opening) page = backFrom(MedPage.COURSE)
                        // With reminders off no dose is announced whatever the alarm may do, so
                        // that is asked first, and what the alarm needs only once they are on.
                        if (adding) {
                            if (profile.remindersEnabled) askAlarmAccess() else askingReminders = true
                        }
                        // The dose widget reads the courses too, and a course is no journal write to
                        // redraw it: it would show the old dose, or none, until its half-hourly redraw.
                        refreshWidgets(context, KIND_MED)
                    }
                },
            )

            MedPage.VISIT -> VisitPage(
                modifier = pageModifier,
                form = visit,
                profile = profile,
                today = today,
                zone = zone,
                onBack = ::back,
                onDelete = appointments.firstOrNull { it.id == visit.editingId }
                    ?.let { found -> { deletingVisitId = found.id } },
                onPickDoctor = {
                    pickingPlace = false
                    pickQuery = visit.doctor
                    page = MedPage.VISIT_FIELD
                },
                onPickPlace = {
                    pickingPlace = true
                    pickQuery = visit.place
                    pickNear = false
                    page = MedPage.VISIT_FIELD
                },
                onPickPlaceNear = {
                    pickingPlace = true
                    pickQuery = visit.place
                    pickNear = true
                    page = MedPage.VISIT_FIELD
                },
                onPickRemind = { page = MedPage.VISIT_REMIND },
                onSave = {
                    val edited = visit.toAppointment(zone)
                    write("visit${visit.editingId}") {
                        // A reminder already in the shade spoke of the visit as it was: moved, or been
                        // to, it is wrong, and one to come is due again for the new time. A note added
                        // leaves it as it stands, for it would not come back.
                        if (db.saveVisit(edited)) withdrawVisitReminder(context, edited.id)
                        // A new appointment lands on the summary; a corrected one goes back to the page
                        // it was opened from, which is where the correction can be read.
                        page = if (visit.editingId == 0L) MedPage.MAIN else MedPage.VISIT_VIEW
                    }
                },
            )

            MedPage.VISIT_VIEW -> appointments.firstOrNull { it.id == viewingId }?.let { appointment ->
                VisitViewPage(
                    modifier = pageModifier,
                    appointment = appointment,
                    zone = zone,
                    onBack = ::back,
                    onEdit = {
                        visit.show(appointment, appointment.specialty, today)
                        page = MedPage.VISIT
                    },
                    // "I have been" is the moment there is something to write down — what was said,
                    // and whatever came home on paper. Stamping the row and walking away would throw
                    // away the only visit where a note was ever going to be written.
                    onDone = {
                        visit.show(appointment, appointment.specialty, today, recording = true)
                        page = MedPage.VISIT
                    },
                    onCancel = { deletingVisitId = appointment.id },
                )
            }

            MedPage.HISTORY -> MedicalHistoryPage(
                modifier = pageModifier,
                rows = history,
                sex = profile.sex,
                onBack = ::back,
                onAdd = { kind ->
                    record.show(kind, null)
                    page = MedPage.HISTORY_FORM
                },
                onOpen = { row ->
                    record.show(row.historyKind() ?: HistoryKind.CONDITION, row)
                    page = MedPage.HISTORY_FORM
                },
            )

            MedPage.HISTORY_FORM -> MedicalHistoryFormPage(
                modifier = pageModifier,
                form = record,
                onBack = ::back,
                // Asked first, as a course and a visit are: the line leaves the doctor's report with it,
                // and its tombstone keeps it from coming back with a backup.
                onDelete = record.editingKey.takeIf(String::isNotBlank)?.let { key -> { deletingHistoryKey = key } },
                onSave = {
                    write("history${record.editingKey}") {
                        dao.saveMedicalHistoryRow(record.toRow(System.currentTimeMillis()))
                        refreshWidgets(context, WIDGETS_OF_HISTORY)
                        page = MedPage.HISTORY
                    }
                },
            )

            MedPage.VISIT_FIELD -> VisitFieldPage(
                modifier = pageModifier,
                place = pickingPlace,
                specialty = visit.specialty,
                imperial = profile.imperial,
                saved = remember(appointments, pickingPlace, visit.place) {
                    typedBefore(appointments, pickingPlace, visit.place)
                },
                query = pickQuery,
                askNearOnOpen = pickNear,
                onNearAsked = { pickNear = false },
                onQuery = { pickQuery = it.take(if (pickingPlace) PLACE_MAX_CHARS else MED_NAME_MAX) },
                onBack = ::back,
                onPick = {
                    if (pickingPlace) visit.place = it else visit.doctor = it
                    page = MedPage.VISIT
                },
            )

            MedPage.VISIT_REMIND -> RemindPage(
                modifier = pageModifier,
                day = visit.day,
                selected = visit.remindDaysBefore,
                onBack = ::back,
                onPick = {
                    visit.remindDaysBefore = it
                    page = MedPage.VISIT
                },
            )

            MedPage.SCREENING -> screening?.let { checkup ->
                ScreeningPage(
                    modifier = pageModifier,
                    status = statuses.firstOrNull { it.checkup == checkup },
                    checkup = checkup,
                    visits = completedVisits(appointments, checkup.name, null, nowMs),
                    zone = zone,
                    onOpenVisit = {
                        visitFromHistory = false
                        visitFromScreening = true
                        viewingId = it.id
                        page = MedPage.VISIT_VIEW
                    },
                    onAllVisits = {
                        historyFromScreening = true
                        historySpecialty = checkup.name
                        historyDoctor = null
                        page = MedPage.VISIT_HISTORY
                    },
                    onBack = ::back,
                    // "I have been" opens the same form the booking does, in the mode that writes a
                    // visit down: a date to say when, a note for what was said, and room for the sheet
                    // that came home with it. Saving a row dated now and walking away would be right
                    // about twice a year and wrong every other time.
                    onMark = {
                        visit.show(null, checkup.name, today, recording = true)
                        page = MedPage.VISIT
                    },
                    onBook = {
                        visit.show(null, checkup.name, today)
                        page = MedPage.VISIT
                    },
                )
            }
        }
    }
    PwnPageHost(
        sheet = nested,
        onClose = ::back,
        modifier = modifier,
    ) { pageBase ->
        // The taking of medicine is blue and the seeing of doctors azure; a day with every dose marked is green.
        val ground = when (page) {
            MedPage.MAIN -> if (doses.isNotEmpty() && doses.all { it.taken }) PwnGround.TEAL else PwnGround.BLUE
            MedPage.COURSE, MedPage.COURSE_VIEW, MedPage.COURSE_HISTORY -> PwnGround.BLUE
            else -> PwnGround.AZURE
        }
        PwnSection(ground) { medicinePage(pageBase, page) }
    }

    if (showingAbout) {
        AlertDialog(
            onDismissRequest = { showingAbout = false },
            icon = { Icon(Icons.Outlined.Info, null, tint = PwnMuted) },
            title = { Text(stringResource(R.string.med_disclaimer_title)) },
            text = { Text(stringResource(R.string.med_disclaimer)) },
            confirmButton = {
                TextButton(onClick = { showingAbout = false }) {
                    Text(stringResource(R.string.common_ok))
                }
            },
        )
    }

    if (askingReminders) {
        AlertDialog(
            onDismissRequest = { askingReminders = false },
            title = { Text(stringResource(R.string.reminders_title)) },
            text = { Text(stringResource(R.string.med_chat_ask_remind_switch)) },
            confirmButton = {
                TextButton(onClick = {
                    askingReminders = false
                    turnRemindersOn()
                }) { Text(stringResource(R.string.med_chat_remind_on)) }
            },
            dismissButton = {
                TextButton(onClick = { askingReminders = false }) {
                    Text(stringResource(R.string.med_chat_remind_leave))
                }
            },
        )
    }

    // A course is a typed-in schedule, so losing one to a mis-tap costs real work. The doses already
    // marked are journal rows and survive either way — which is exactly what the dialog says.
    medications.firstOrNull { it.id == deletingCourseId }?.let { medication ->
        DestructiveDialog(
            title = stringResource(R.string.med_delete_title, medication.name),
            // The photograph is the one thing a deleted course takes with it besides the schedule.
            body = stringResource(
                if (isMedicinePhotoName(medication.photo)) R.string.med_delete_body_photo else R.string.med_delete_body,
            ),
            onDismiss = { deletingCourseId = 0L },
            onConfirm = {
                deletingCourseId = 0L
                // Past the course's own page, which has nothing left to show, to wherever that was opened from.
                page = backFrom(MedPage.COURSE_VIEW)
                write("deletecourse${medication.id}") {
                    db.withTransaction { dao.deleteCourse(medication) }
                    withContext(Dispatchers.IO) { deleteMedicinePhoto(context, medication.photo) }
                    MedicineAlarms.refresh(context, db)
                    refreshWidgets(context, KIND_MED)
                }
            },
        )
    }
    deletingHistoryKey?.let { key ->
        DestructiveDialog(
            title = stringResource(R.string.delete_record_title),
            body = stringResource(R.string.history_delete_body),
            onDismiss = { deletingHistoryKey = null },
            onConfirm = {
                deletingHistoryKey = null
                write("historyDelete$key") {
                    db.deleteMedicalHistory(key)
                    refreshWidgets(context, WIDGETS_OF_HISTORY)
                    page = MedPage.HISTORY
                }
            },
        )
    }
    appointments.firstOrNull { it.id == deletingVisitId }?.let { appointment ->
        DestructiveDialog(
            title = stringResource(R.string.visit_delete_title),
            body = stringResource(R.string.visit_delete_body),
            onDismiss = { deletingVisitId = 0L },
            onConfirm = {
                deletingVisitId = 0L
                home()
                write("deletevisit${appointment.id}") { db.deleteVisit(context, appointment) }
            },
        )
    }
}

/**
 * Which page of the tab is showing. Only [MAIN] is a summary; the rest are one thing each.
 *
 * The appointment has four of them because booking one is four decisions — who, when, where, and
 * when to be told — and a single scrolling form makes every one of them look equally urgent.
 * [VISIT_VIEW] is what a row opens: reading an appointment is the common act, editing it the rare
 * one, and a form that opens on arrival invites a stray tap into a change nobody meant. A course has
 * its [COURSE_VIEW] for the same reason.
 */
private enum class MedPage {
    MAIN,
    COURSE,
    COURSE_VIEW,
    COURSE_HISTORY,
    VISIT,
    VISIT_VIEW,
    VISIT_FIELD,
    VISIT_REMIND,
    CHECKUPS,
    SCREENING,
    VISIT_HISTORY,
    HISTORY,
    HISTORY_FORM,
}

/** An enum is not one of the types a Bundle knows, so the open page travels as its name. */
private val PAGE_SAVER: Saver<MedPage, String> =
    Saver(save = { it.name }, restore = { MedPage.valueOf(it) })

/**
 * The same for the examination being read, which most of the time is none at all. Nothing is
 * written for a null rather than an empty name: what comes back from a saved value may not be
 * null, and an absent one is restored as the default instead.
 */
private val CHECKUP_SAVER: Saver<Checkup?, String> =
    Saver(save = { it?.name }, restore = { Checkup.valueOf(it) })

/**
 * The front page: a capsule that fills with the day's doses, the doses themselves, and under them
 * what the tab keeps — how the fortnight went, the courses, the diary, and the pages behind the tiles.
 */
@Composable
@Suppress("LongParameterList")
private fun MedicineMainPage(
    modifier: Modifier,
    scroll: ScrollState,
    doses: List<PlannedDose>,
    nowMinute: Int,
    nowMs: Long,
    zone: ZoneId,
    adherence: List<MedDay>,
    medications: List<Medication>,
    running: List<Medication>,
    hasCourseHistory: Boolean,
    appointments: List<Appointment>,
    statuses: List<CheckupStatus>,
    allergies: AllergyAnswer,
    history: List<MedicalHistoryRow>,
    sex: String,
    reminderBlock: ReminderBlock?,
    onLiftReminderBlock: (ReminderBlock) -> Unit,
    onAbout: () -> Unit,
    onTake: (PlannedDose) -> Unit,
    onUndo: (PlannedDose) -> Unit,
    onAddCourse: () -> Unit,
    onOpenCourse: (Medication) -> Unit,
    onCourseHistory: () -> Unit,
    onAddVisit: () -> Unit,
    onOpenVisit: (Appointment) -> Unit,
    onCheckups: () -> Unit,
    onVisitHistory: () -> Unit,
    onMedicalHistory: () -> Unit,
    onLabs: () -> Unit,
    onPain: () -> Unit,
    onReport: () -> Unit,
) {
    val left = doses.count { !it.taken }
    MedFrame(
        modifier,
        scroll = scroll,
        hero = {
            val taken = if (doses.isEmpty()) 0f else (doses.size - left) / doses.size.toFloat()
            PwnHero(
                title = stringResource(R.string.med_title),
                sub = when {
                    medications.isEmpty() -> stringResource(R.string.med_empty_title)
                    doses.isEmpty() -> stringResource(R.string.med_today_none)
                    left == 0 -> stringResource(R.string.med_today_all_done)
                    else -> pluralStringResource(R.plurals.med_today_left, left, left)
                },
                scene = remember(taken) { CapsuleScene(taken) },
                share = MED_MAIN_SHARE,
            ) {
                IconButton(onClick = onAbout) {
                    Icon(Icons.Outlined.Info, stringResource(R.string.med_disclaimer_title))
                }
            }
        },
    ) {
        // No courses at all: one invitation instead of three empty sections in a row. The diary and the
        // examinations stay below — they are worth keeping even for someone who takes nothing.
        if (medications.isEmpty()) {
            Text(
                stringResource(R.string.med_empty_body),
                Modifier.padding(vertical = 8.dp),
                color = PwnMuted,
                style = MaterialTheme.typography.bodyLarge,
            )
            MedAddButton(stringResource(R.string.med_add), onAddCourse)
        } else {
            // Above the day's doses, which are what will not be announced.
            reminderBlock?.let { block -> ReminderBlockCard(block) { onLiftReminderBlock(block) } }
            val photos = remember(medications) { medications.associate { it.id to it.photo } }
            Column {
                doses.forEachIndexed { index, dose ->
                    val photo = photos[dose.medicationId].orEmpty()
                    DoseRow(dose, photo, nowMinute, rule = index != doses.lastIndex) {
                        if (dose.taken) onUndo(dose) else onTake(dose)
                    }
                }
            }
            AdherenceSection(adherence)
            MedSection(
                stringResource(R.string.med_list_title),
                // Only where there is one: an icon that opens an empty page is a promise it cannot keep.
                end = { if (hasCourseHistory) HistoryIcon(stringResource(R.string.med_history), onCourseHistory) },
            ) {
                if (running.isEmpty()) Text(stringResource(R.string.med_empty_title), color = PwnMuted)
                running.forEachIndexed { index, course ->
                    CourseRow(course, rule = index != running.lastIndex) { onOpenCourse(course) }
                }
                MedAddButton(stringResource(R.string.med_add), onAddCourse)
            }
        }

        VisitsSection(appointments, nowMs, zone, onAddVisit, onOpenVisit, onVisitHistory)
        Spacer(Modifier.height(6.dp))
        MedTiles(statuses, history, sex, onCheckups, onMedicalHistory, onLabs, onPain)
        // What a visit is for: the record on paper, for whoever the person sits across a desk from.
        PwnRow(
            stringResource(R.string.report_menu),
            sub = stringResource(R.string.report_menu_body),
            icon = Icons.Outlined.Description,
            rule = false,
            onClick = onReport,
        )
        AllergyTestNote(allergies)
    }
}

/**
 * One page of the tab: [hero] on the ground, and the sheet's own scroll under it, down to the bar
 * the app keeps at the foot.
 */
@Composable
internal fun MedFrame(
    modifier: Modifier,
    hero: @Composable () -> Unit,
    scroll: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxSize()) {
        hero()
        Column(
            Modifier.weight(1f).fillMaxWidth()
                .panelVerticalScroll(scroll)
                .padding(horizontal = 20.dp)
                .padding(bottom = LocalBottomBarInset.current + 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

/**
 * A section of a page: its name, what stands at the name's [end], and its rows straight on the sheet.
 * The [first] one needs no air over its name: the sheet's rounded edge is that already.
 */
@Composable
internal fun MedSection(
    title: String,
    end: (@Composable () -> Unit)? = null,
    first: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(top = if (first) 0.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // A heading, so a screen reader can skim the page by its sections.
            Text(
                title,
                Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
            end?.invoke()
        }
        content()
    }
}

/** The clock beside a list's name, which opens what has left the list. */
@Composable
private fun HistoryIcon(description: String, onClick: () -> Unit) {
    IconButton(onClick) { Icon(Icons.Outlined.History, description, tint = MaterialTheme.colorScheme.primary) }
}

/** The pages behind the tab, each with the one thing worth knowing before it is opened. */
@Composable
private fun MedTiles(
    statuses: List<CheckupStatus>,
    history: List<MedicalHistoryRow>,
    sex: String,
    onCheckups: () -> Unit,
    onMedicalHistory: () -> Unit,
    onLabs: () -> Unit,
    onPain: () -> Unit,
) {
    val first = remember(statuses) { statuses.mostPressing() }
    val kinds = remember(sex) { historyKindsFor(sex) }
    val written = history.count { it.historyKind() in kinds }
    val tiles = listOf(
        MedTile(R.drawable.ic_art_labs, stringResource(R.string.labs_title), null, onLabs),
        MedTile(R.drawable.ic_art_pain, stringResource(R.string.pain_title), null, onPain),
        MedTile(
            R.drawable.ic_art_doctor,
            stringResource(R.string.checkup_title),
            first?.let { "${stringResource(it.checkup.titleRes)} · ${nextDueText(it)}" },
            onCheckups,
        ),
        MedTile(
            R.drawable.ic_art_history,
            stringResource(R.string.history_title),
            if (written == 0) {
                stringResource(R.string.history_none)
            } else {
                pluralStringResource(R.plurals.backup_records, written, written)
            },
            onMedicalHistory,
        ),
    )
    // Two by two: a grid that fits three to a row would leave the fourth alone on the next.
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        tiles.chunked(2).forEach { pair ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { tile ->
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        PwnTile(tile.art, tile.title, tile.detail, onClick = tile.onClick)
                    }
                }
            }
        }
    }
}

private class MedTile(val art: Int, val title: String, val detail: String?, val onClick: () -> Unit)

/** The examination to speak of first: the one longest past its date, else the next to fall due. */
internal fun List<CheckupStatus>.mostPressing(): CheckupStatus? =
    filter { it.daysLeft != null }.minByOrNull { it.daysLeft ?: 0L } ?: firstOrNull()

/** How much of the window the front page's capsule takes. */
private const val MED_MAIN_SHARE = 0.45f

/** What adds one more line to the list above it. */
@Composable
private fun MedAddButton(label: String, onAdd: () -> Unit) {
    PwnOutlinedButton(
        onClick = onAdd,
        modifier = Modifier.fillMaxWidth().heightIn(min = PwnDimensions.minimumTarget),
    ) {
        Icon(Icons.Outlined.Add, null, Modifier.size(18.dp))
        Spacer(Modifier.size(8.dp))
        Text(label)
    }
}

/** Why no dose will be announced ([ReminderBlock]), and the one button that lifts it. */
@Composable
private fun ReminderBlockCard(block: ReminderBlock, onLift: () -> Unit) {
    PwnCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Outlined.NotificationsNone, null, tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(block.bodyRes), style = MaterialTheme.typography.bodyMedium)
            }
            Button(onClick = onLift, modifier = Modifier.fillMaxWidth()) { Text(stringResource(block.actionRes)) }
        }
    }
}

/**
 * One dose of the day, and the whole of it is the button: a capsule that is filled once the dose is
 * marked, or the course's photograph where it has one, then the name and the instruction, and at the end
 * the hour it is for and what became of it.
 */
@Composable
private fun DoseRow(dose: PlannedDose, photo: String, nowMinute: Int, rule: Boolean, onTap: () -> Unit) {
    // The evening before's dose, still listed past midnight, is late whatever the clock says now — and
    // says so: tonight's dose of the course has the same name and time.
    val yesterday = if (dose.day != null) stringResource(R.string.pain_onset_yesterday) else null
    val late = !dose.taken && (dose.day != null || nowMinute > dose.minuteOfDay)
    val hour = clockText(dose.minuteOfDay).takeIf { !dose.onWaking }
    PwnRow(
        title = dose.name,
        // Said as a tick that is on or off, with the dose's own words: every row of the day is one.
        modifier = Modifier.toggleable(value = dose.taken, role = Role.Checkbox) { onTap() },
        sub = listOfNotNull(
            stringResource(R.string.med_dose_on_waking).takeIf { dose.onWaking },
            dose.dose.takeIf { it.isNotBlank() },
            stringResource(dose.food.titleRes).takeIf { dose.food != MedFood.ANY },
        ).joinToString(" · "),
        lead = {
            Box {
                // The row's tap marks the dose; the photograph opens from the course's own page.
                MedicineGlyph(photo, dose.name, DOSE_GLYPH, openable = false) { DoseCapsule(dose.taken) }
                if (dose.taken && isMedicinePhotoName(photo)) {
                    Box(Modifier.align(Alignment.BottomEnd)) { SelectedTick() }
                }
            }
        },
        rule = rule,
    ) {
        Column(Modifier.widthIn(max = rowEndWidth()), horizontalAlignment = Alignment.End) {
            // The hour it is for stays beside what became of it: two doses of one course read the same otherwise.
            listOfNotNull(yesterday, hour).takeIf { it.isNotEmpty() }?.let {
                Text(it.joinToString(" "), style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.End)
            }
            val said = dose.takenAtMs?.let { takenAt ->
                val at = Instant.ofEpochMilli(takenAt).atZone(ZoneId.systemDefault())
                stringResource(R.string.med_dose_taken_at, clockText(at.hour * 60 + at.minute))
            } ?: stringResource(R.string.med_dose_late).takeIf { late }
            said?.let {
                Text(
                    it,
                    color = if (dose.taken) MaterialTheme.colorScheme.primary else PwnWarn,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

/** A dose as a capsule: an outline while it waits, filled once it is marked. */
@Composable
private fun DoseCapsule(taken: Boolean) {
    val accent = MaterialTheme.colorScheme.primary
    val seam = MaterialTheme.colorScheme.background
    val edge = PwnMuted
    val full by animateFloatAsState(if (taken) 1f else 0f, PwnMotion.effects(), label = "dose")
    Canvas(Modifier.size(DOSE_GLYPH, DOSE_GLYPH * 0.56f)) {
        val line = 2.dp.toPx()
        val round = CornerRadius(size.height / 2)
        drawRoundRect(accent.copy(alpha = full), cornerRadius = round)
        drawRoundRect(
            lerp(edge, accent, full),
            topLeft = Offset(line / 2, line / 2),
            size = Size(size.width - line, size.height - line),
            cornerRadius = round,
            style = Stroke(line),
        )
        drawLine(lerp(edge, seam, full), Offset(center.x, 0f), Offset(center.x, size.height), line)
    }
}

private val DOSE_GLYPH = 46.dp

/**
 * As much of a row as the words at its end may take: at a large font they wrap rather than push the name
 * out, and have a quarter more room to do it in, so that a word is not broken in the middle.
 */
@Composable
private fun rowEndWidth(): Dp = 116.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.25f)

/** Room for a whole label on a button that only has half a screen to say it in. */
internal val HALF_BUTTON_PADDING = PaddingValues(horizontal = 8.dp, vertical = 8.dp)

/**
 * A fortnight of doses as one row of columns: how much of each day's schedule was marked.
 *
 * Columns rather than a line, because the quantity is a share of a small whole number — three doses
 * out of four is a column three quarters full, and a curve smoothed between such points would invent a
 * precision the record does not have.
 */
@Composable
private fun AdherenceSection(days: List<MedDay>) {
    val planned = days.sumOf(MedDay::planned)
    val title = stringResource(R.string.med_chart_title)
    // How to read the columns sits behind the question mark. With no chart drawn there is nothing to explain.
    MedSection(
        title,
        end = { if (planned > 0) HelpDot(title) { Text(stringResource(R.string.med_chart_legend)) } },
    ) {
        if (planned == 0) {
            Text(stringResource(R.string.med_chart_empty), color = PwnMuted)
            return@MedSection
        }
        val percent = (days.sumOf(MedDay::taken) * 100.0 / planned).roundToInt()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.med_chart_percent, percent),
                Modifier.alignByBaseline(),
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                pluralStringResource(R.plurals.med_chart_of, planned, planned),
                Modifier.alignByBaseline(),
                color = PwnMuted,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        // A row of columns publishes nothing on its own. What the drawing adds to the figures above it is
        // the shape of the fortnight: the days carried through, half kept, and gone by untouched.
        val spoken = stringResource(
            R.string.med_chart_description,
            days.count { it.planned > 0 && it.taken >= it.planned },
            days.count { it.taken > 0 && it.taken < it.planned },
            days.count { it.planned > 0 && it.taken == 0 },
        )
        val track = MaterialTheme.colorScheme.surfaceContainerHighest
        val accent = MaterialTheme.colorScheme.primary
        val foot = lerp(accent, MaterialTheme.colorScheme.background, 0.55f)
        Canvas(Modifier.fillMaxWidth().height(76.dp).semantics { contentDescription = spoken }) {
            val slot = size.width / days.size
            val bar = (slot - 4.dp.toPx()).coerceAtLeast(2f)
            val round = CornerRadius(7.dp.toPx())
            val fill = Brush.verticalGradient(0f to accent, 0.45f to accent, 1f to foot)
            // Oldest to today along the reading direction, as the caption under them runs: that row mirrors
            // in a right-to-left language, and a canvas does not.
            val rtl = layoutDirection == LayoutDirection.Rtl
            days.forEachIndexed { index, day ->
                val left = (if (rtl) days.lastIndex - index else index) * slot + (slot - bar) / 2f
                drawRoundRect(track, Offset(left, 0f), Size(bar, size.height), round)
                if (day.planned > 0 && day.taken > 0) {
                    val height = (day.share * size.height).toFloat().coerceAtLeast(bar)
                    drawRoundRect(fill, Offset(left, size.height - height), Size(bar, height), round)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                pluralStringResource(R.plurals.med_chart_days_ago, MED_CHART_DAYS - 1, MED_CHART_DAYS - 1),
                color = PwnMuted,
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                stringResource(R.string.med_today_title),
                color = PwnMuted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** The courses that have ended, the latest first, each opening its page as a running one does. */
@Composable
private fun CourseHistoryPage(
    modifier: Modifier,
    courses: List<Medication>,
    onBack: () -> Unit,
    onOpen: (Medication) -> Unit,
) {
    MedFrame(
        modifier,
        hero = {
            PwnTopBar(
                stringResource(R.string.med_history),
                onBack,
                scene = remember { CapsuleScene(1f) },
                share = 0.36f,
            )
        },
    ) {
        // Emptied by a delete made here; the page is left standing rather than pulled away.
        if (courses.isEmpty()) Text(stringResource(R.string.med_history_empty), color = PwnMuted)
        courses.forEachIndexed { index, course ->
            CourseRow(course, rule = index != courses.lastIndex) { onOpen(course) }
        }
    }
}

/** One course in a list: its photograph, name, schedule and end. The row opens its page. */
@Composable
private fun CourseRow(medication: Medication, rule: Boolean, onOpen: () -> Unit) {
    PwnRow(
        title = medication.name,
        sub = listOfNotNull(
            courseSummary(medication).takeIf { it.isNotEmpty() },
            contentsSummary(medication),
            medication.endDay?.let { stringResource(R.string.med_course_until, it.asShownDay()) }
                ?: stringResource(R.string.med_end_open),
        ).joinToString("\n"),
        lead = {
            MedicineGlyph(medication.photo, medication.name, 44.dp, openable = false) {
                PwnDisc(Icons.Outlined.Medication)
            }
        },
        rule = rule,
        onClick = onOpen,
    )
}

/**
 * A stored day as a person reads it. One a hand-edited backup left unparseable still shows as it stands
 * rather than taking the row down.
 */
@Composable
private fun String.asShownDay(): String = toLocalDateOrNull()?.formatLongDay() ?: this

/** "1 таблетка · 08:00, 20:00 · После еды", with the empty parts left out. */
@Composable
private fun courseSummary(medication: Medication): String {
    val food = medication.foodRelation()
    return listOfNotNull(
        medication.dose.takeIf { it.isNotBlank() },
        if (medication.scheduleKind() == MedSchedule.WAKE) {
            stringResource(R.string.med_dose_on_waking)
        } else {
            medication.timesText(stringResource(R.string.list_comma)).takeIf { it.isNotBlank() }
        },
        stringResource(food.titleRes).takeIf { food != MedFood.ANY },
    ).joinToString(" · ")
}

/**
 * "Vitamin D 50 µg · Magnesium 200 mg": what one dose holds, or null for a course nobody described
 * that way — which is not a course that holds nothing.
 */
@Composable
private fun contentsSummary(medication: Medication): String? {
    val locale = LocalLocale.current.platformLocale
    return contentsOf(medication.contents).entries
        .sortedBy { it.key.ordinal }
        .map { (nutrient, amount) ->
            stringResource(
                R.string.report_value_unit,
                stringResource(nutrient.titleRes),
                stringResource(
                    R.string.report_value_unit,
                    doseAmountText(amount, locale),
                    stringResource(ownUnitRes(nutrient)),
                ),
            )
        }
        .joinToString(" · ")
        .takeIf { it.isNotEmpty() }
}

/** The diary: what is booked, what has passed with nobody saying how it went, and one more to book. */
@Composable
private fun VisitsSection(
    appointments: List<Appointment>,
    nowMs: Long,
    zone: ZoneId,
    onAdd: () -> Unit,
    onOpen: (Appointment) -> Unit,
    onHistory: () -> Unit,
) {
    val upcoming = remember(appointments, nowMs) { upcomingAppointments(appointments, nowMs) }
    val pastDue = remember(appointments, nowMs) { pastDueAppointments(appointments, nowMs) }
    MedSection(
        stringResource(R.string.visit_title),
        end = { HistoryIcon(stringResource(R.string.visit_history), onHistory) },
    ) {
        if (upcoming.isEmpty() && pastDue.isEmpty()) Text(stringResource(R.string.visit_empty), color = PwnMuted)
        upcoming.forEachIndexed { index, visit -> VisitRow(visit, zone, rule = index != upcoming.lastIndex, onOpen) }
        // A date that has passed with nothing marked is the one thing this list must not hide:
        // the visit either happened, in which case it winds a screening clock, or it was missed.
        if (pastDue.isNotEmpty()) {
            Text(
                stringResource(R.string.visit_past_title),
                color = PwnWarn,
                style = MaterialTheme.typography.labelLarge,
            )
            pastDue.forEachIndexed { index, visit -> VisitRow(visit, zone, rule = index != pastDue.lastIndex, onOpen) }
        }
        MedAddButton(stringResource(R.string.visit_add), onAdd)
    }
}

/** One appointment in a list: whom it is with, when, and where. */
@Composable
internal fun VisitRow(appointment: Appointment, zone: ZoneId, rule: Boolean = true, onOpen: (Appointment) -> Unit) {
    PwnRow(
        title = specialtyLabel(appointment.specialty),
        sub = listOf(appointment.whenText(zone), appointment.doctor, appointment.place)
            .filter(String::isNotBlank).joinToString(" · "),
        lead = { SpecialtyGlyph(appointment.specialty) },
        rule = rule,
        onClick = { onOpen(appointment) },
    )
}

/** The picture of a kind of doctor, on a disc the size of the line icons' own. */
@Composable
private fun SpecialtyGlyph(specialty: String) =
    PwnGlyph(specialtyArt(specialty), Icons.Outlined.MedicalServices, null, Modifier.size(44.dp))

/** "15 September 2026, Tue at 10:30". */
@Composable
private fun Appointment.whenText(zone: ZoneId): String {
    val at = Instant.ofEpochMilli(atMs).atZone(zone)
    return stringResource(R.string.visit_at, at.toLocalDate().formatLongDay(), clockText(at.hour * 60 + at.minute))
}

/**
 * The examinations that apply at this age and sex, and how far the most pressing of them has got: a
 * dial that is full once its interval has run out. Each row opens that examination's own page, with
 * its last visit and the two things that can be done about it.
 */
@Composable
private fun CheckupsPage(
    modifier: Modifier,
    statuses: List<CheckupStatus>,
    onBack: () -> Unit,
    onOpen: (Checkup) -> Unit,
) {
    val first = remember(statuses) { statuses.mostPressing() }
    val title = stringResource(R.string.checkup_title)
    MedFrame(
        modifier,
        hero = {
            CheckupHero(
                title,
                first?.let { "${stringResource(it.checkup.titleRes)}: ${intervalText(it.checkup)}" },
                first,
                onBack,
            )
        },
    ) {
        Column {
            statuses.forEachIndexed { index, status ->
                PwnRow(
                    title = stringResource(status.checkup.titleRes),
                    sub = listOfNotNull(
                        intervalText(status.checkup),
                        status.dueOn?.let { stringResource(R.string.checkup_next, it.formatLongDay()) },
                    ).joinToString(" · "),
                    lead = { SpecialtyGlyph(status.checkup.name) },
                    rule = index != statuses.lastIndex,
                    onClick = { onOpen(status.checkup) },
                    trailing = {
                        // Amber is for a date that has passed. With no visit on record nobody is behind on anything.
                        Text(
                            checkupStatusText(status),
                            Modifier.widthIn(max = rowEndWidth()),
                            color = if (status.overdue) PwnWarn else PwnMuted,
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.End,
                        )
                    },
                )
            }
        }
    }
}

/** The dial of one examination: how much of its interval has gone, and when it is due. */
@Composable
private fun CheckupHero(title: String, sub: String?, status: CheckupStatus?, onBack: () -> Unit) {
    val gone = status?.elapsedShare?.toFloat() ?: 0f
    PwnTopBar(
        title,
        onBack,
        sub = sub,
        scene = remember(gone) { DialScene("checkup", gone) },
        share = 0.46f,
        over = {
            status?.let {
                val due = it.dueOn?.takeIf { _ -> !it.due }
                // Kept inside the ring, whose size follows the field's height: a small window's is narrow.
                Column(
                    Modifier.align(Alignment.Center).fillMaxHeight(DIAL_INSIDE).aspectRatio(1f),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        due?.shortDay() ?: stringResource(R.string.checkup_due_now),
                        Modifier.onField(),
                        style = MaterialTheme.typography.displaySmall,
                        maxLines = 1,
                    )
                    Text(
                        if (it.lastDay == null) stringResource(R.string.checkup_never) else checkupStatusText(it),
                        Modifier.onField(),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        },
        // What these are, and that none of it is a diagnosis.
        content = {
            HelpDot(stringResource(R.string.checkup_screen_title)) { Text(stringResource(R.string.checkup_body)) }
        },
    )
}

/** The side of the square that stands inside the dial, as a share of the field's height. */
private const val DIAL_INSIDE = 0.54f

/** A day as a figure large enough for the field: the day and the month, in the order the language has them. */
@Composable
private fun LocalDate.shortDay(): String {
    val locale = LocalLocale.current.platformLocale
    return format(remember(locale) { localizedDatePattern(locale, "ddMM", "dd.MM") })
}

/** [text] drawn on the field, in the face the app's headings have. */
@Composable
private fun rememberLetters(text: String): DotScene {
    val resources = LocalResources.current
    return remember(text, resources) { LettersScene(text, typeface = resources.getFont(R.font.geologica)) }
}

/**
 * The one line here that is not a screening, and is careful to say so.
 *
 * It appears only for somebody who answered that they have never been tested, and it names the test
 * there is. What it deliberately does not do is put a clock on it: no body recommends testing a
 * population with no symptoms for allergy — sensitisation is not allergy, and a positive in somebody
 * with no reaction is a result that has to be explained away rather than acted on. So this carries
 * no interval, never says "due", and never turns the colour an overdue screening turns. It says
 * what the test is and whose question it answers, and leaves the asking to the person.
 *
 * A literal reading of "show the recommended test" would put a clock there; it is left off for the
 * reason that keeps every other figure in this app attributable: the app does not issue medical
 * advice nobody published.
 */
@Composable
private fun AllergyTestNote(answer: AllergyAnswer) {
    if (answer != AllergyAnswer.NotTested) return
    val title = stringResource(R.string.allergy_test_title)
    PwnRow(
        title,
        sub = stringResource(R.string.allergy_test_body),
        lead = { PwnGlyph(R.drawable.ic_art_labs, Icons.Outlined.MedicalServices, null, Modifier.size(44.dp)) },
        rule = false,
    ) {
        // What the guidelines say about testing without symptoms: read once, behind the question mark.
        HelpDot(title) { Text(stringResource(R.string.allergy_test_note)) }
    }
}

// --- the course page ----------------------------------------------------------------------------

/**
 * "On waking" is timed by the night's sleep record where there is one ([wakeMinuteOf]), and by 08:00
 * until there is. The estimate from the phone's use is one such record — worked out when the app is
 * opened, never in the background — so choosing "on waking" turns that estimate on: through the
 * Usage access screen first where it is not granted, and the choice is made only once the access
 * comes back.
 */
@Composable
private fun rememberWakeScheduleGate(onChosen: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val chosen by rememberUpdatedState(onChosen)
    val choose: () -> Unit = {
        chosen()
        scope.launch { enableSleepEstimate(context) }
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (hasUsageStatsAccess(context)) choose()
    }
    return { if (hasUsageStatsAccess(context)) choose() else request.openUsageAccess(context) }
}

/**
 * One course, read: its last week on the field, a dot a dose, then when it is taken and for how long, what a
 * dose holds, and the blood results beside it. The pencil opens the form.
 *
 * [week] is the last seven days the course ran, today last while it is running. A finger along the
 * columns picks the day the line under the heading speaks of.
 */
@Composable
@Suppress("LongParameterList")
private fun CourseViewPage(
    modifier: Modifier,
    medication: Medication,
    week: List<MedDay>,
    bloodTests: List<SupplementResponse>,
    sex: String,
    imperial: Boolean,
    onBack: () -> Unit,
    onEdit: () -> Unit,
) {
    val locale = LocalLocale.current.platformLocale
    val food = medication.foodRelation()
    val foodText = stringResource(food.titleRes).takeIf { food != MedFood.ANY }
    val times = if (medication.scheduleKind() == MedSchedule.WAKE) {
        stringResource(R.string.med_dose_on_waking)
    } else {
        medication.timesText(stringResource(R.string.list_comma))
    }
    var picked by rememberSaveable(medication.id) { mutableIntStateOf(week.lastIndex) }
    val chosen = picked.coerceIn(0, week.lastIndex)
    val taken = remember(week) { week.map(MedDay::taken) }
    val dayText = "${week[chosen].day.formatLongDay()}: ${markedText(week[chosen].taken, week[chosen].planned)}"
    MedFrame(
        modifier,
        hero = {
            PwnTopBar(
                title = medication.name,
                onBack = onBack,
                sub = listOfNotNull(medication.dose.takeIf(String::isNotBlank), foodText).joinToString(" · "),
                scene = remember(taken, chosen) { TallyScene("course", taken, chosen) },
                share = 0.44f,
                over = {
                    HeroBars(
                        count = week.size,
                        selected = chosen,
                        labels = week.mapIndexed { index, day ->
                            index to day.day.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, locale)
                        },
                        spoken = dayText,
                        onSelected = { picked = it },
                        side = 36f,
                    )
                },
            ) {
                IconButton(onClick = onEdit) {
                    Icon(Icons.Outlined.Edit, stringResource(R.string.med_a11y_edit_course, medication.name))
                }
            }
        },
    ) {
        MedSection(stringResource(R.string.mood_week_title), first = true) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    markedText(week.sumOf(MedDay::taken), week.sumOf(MedDay::planned)),
                    style = MaterialTheme.typography.titleMedium,
                )
                // The columns say this to a screen reader themselves.
                Text(
                    dayText,
                    Modifier.clearAndSetSemantics {},
                    color = PwnMuted,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        if (isMedicinePhotoName(medication.photo)) {
            MedicineGlyph(medication.photo, medication.name, 120.dp) {}
        }
        Column {
            PwnRow(
                stringResource(R.string.med_schedule),
                sub = listOfNotNull(times.takeIf(String::isNotEmpty), foodText).joinToString(" · "),
                icon = Icons.Outlined.Schedule,
            )
            val from = medication.startDay.asShownDay()
            val until = medication.endDay?.asShownDay()
            PwnRow(
                stringResource(R.string.med_step_dates),
                sub = if (until != null) {
                    stringResource(R.string.history_between, from, until)
                } else {
                    "${stringResource(R.string.history_since, from)} · ${stringResource(R.string.med_end_open)}"
                },
                icon = Icons.Outlined.CalendarMonth,
            )
            contentsSummary(medication)?.let {
                PwnRow(stringResource(R.string.med_contents_title), sub = it, icon = Icons.Outlined.Medication)
            }
            medication.note.takeIf(String::isNotBlank)?.let {
                PwnRow(stringResource(R.string.visit_note), sub = it, icon = Icons.AutoMirrored.Outlined.Notes)
            }
        }
        // When the reminder comes, which is not always the hour on the row above.
        if (food != MedFood.ANY) {
            Text(stringResource(food.hintRes), color = PwnMuted, style = MaterialTheme.typography.bodyMedium)
        }
        CourseBloodTests(bloodTests, sex, imperial)
        AttachmentList(medication.attachments)
    }
}

/** The days a course's own page looks back over. */
private const val COURSE_WEEK = 7

/** "12 of 14 doses marked". */
@Composable
private fun markedText(taken: Int, planned: Int): String = stringResource(
    R.string.report_lab_context_marked,
    taken,
    pluralStringResource(R.plurals.report_lab_context_doses, planned, planned),
)

/**
 * Adding a medicine, or correcting one. Its own page rather than a card in the list: there are ten
 * fields here, and a form that unfolds inside a summary pushes everything else out of reach. The hours
 * chosen stand on the clock above it.
 */
@Composable
private fun CoursePage(
    modifier: Modifier,
    form: CourseFormState,
    onBack: () -> Unit,
    onDelete: (() -> Unit)?,
    onSave: () -> Unit,
) {
    var addingTime by rememberSaveable { mutableStateOf(false) }
    var pickingStart by rememberSaveable { mutableStateOf(false) }
    var pickingEnd by rememberSaveable { mutableStateOf(false) }
    // A picture being made smaller; Save waits it out ([MedicineNameWithPhoto]). The page's own: a
    // shrink left under a page that has gone answers to that page, not to the next one opened.
    var photoShrinking by remember { mutableStateOf(false) }
    val chooseWake = rememberWakeScheduleGate { form.schedule = MedSchedule.WAKE }
    MedFrame(
        modifier,
        hero = {
            val onWaking = form.schedule == MedSchedule.WAKE
            val minutes = if (onWaking) listOf(MED_DEFAULT_WAKE_MINUTE) else form.times.sorted()
            PwnTopBar(
                title = stringResource(if (form.editingId == 0L) R.string.med_add else R.string.med_course_edit_title),
                onBack = onBack,
                scene = remember(minutes) { ClockScene("course", minutes.map { it / 60f }) },
                share = 0.42f,
                over = {
                    HeroFigure(
                        minutes.size.toDouble().shown(),
                        if (onWaking) {
                            stringResource(R.string.med_dose_on_waking)
                        } else {
                            pluralStringResource(R.plurals.med_times_a_day, minutes.size)
                        },
                    )
                },
                content = medDeleteAction(onDelete),
            )
        },
    ) {
        val context = LocalContext.current
        Spacer(Modifier.height(4.dp))
        MedicineNameWithPhoto(
            name = form.name,
            shown = when {
                form.pendingPhoto -> pendingMedicinePhoto(context)
                isMedicinePhotoName(form.photo) -> File(medicinePhotoDir(context), form.photo)
                else -> null
            },
            version = form.photoVersion,
            onTaken = form::photoTaken,
            onRemove = form::removePhoto,
            onShrinking = { photoShrinking = it },
        ) {
            CountedField(
                value = form.name,
                onValue = { form.name = it.take(MED_NAME_MAX) },
                label = stringResource(R.string.med_name),
                max = MED_NAME_MAX,
            )
        }
        CountedField(
            value = form.dose,
            onValue = { form.dose = it.take(MED_NAME_MAX) },
            label = stringResource(R.string.med_dose_label),
            max = MED_NAME_MAX,
        )
        DoseContentsField(form)
        MedSection(stringResource(R.string.med_schedule)) {
            PwnSegmentedControl(
                options = listOf(
                    stringResource(R.string.med_schedule_clock) to null,
                    stringResource(R.string.med_schedule_wake) to null,
                ),
                selected = if (form.schedule == MedSchedule.CLOCK) 0 else 1,
                onSelected = { if (it == 0) form.schedule = MedSchedule.CLOCK else chooseWake() },
            )
            if (form.schedule == MedSchedule.CLOCK) {
                if (form.times.isEmpty()) {
                    Text(
                        stringResource(R.string.med_times_empty),
                        color = PwnMuted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    form.times.sorted().forEach { minute -> ChosenPill(clockText(minute)) { form.times -= minute } }
                    AddTextButton(stringResource(R.string.med_add_time)) { addingTime = true }
                }
            } else {
                // What "on waking" is timed by, said where it is chosen. Without a record of
                // the night it is a reminder at eight — and the estimate from the phone's use
                // is a record only once the app has been opened that morning, so for someone
                // who does not open it, eight is the time every day.
                Text(
                    stringResource(R.string.med_schedule_wake_hint, clockText(MED_DEFAULT_WAKE_MINUTE)),
                    color = PwnMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            // Four options, and "В любое время" in a quarter of the screen is two broken lines.
            // The hints move into the list with them: they are what the choice is made on.
            PwnChoiceField(
                label = stringResource(R.string.med_food),
                options = MedFood.entries.map { stringResource(it.titleRes) },
                details = MedFood.entries.map { stringResource(it.hintRes) },
                selected = MedFood.entries.indexOf(form.food),
                onSelected = { form.food = MedFood.entries[it] },
            )
        }
        MedSection(stringResource(R.string.med_step_dates)) {
            Column {
                FieldButton(
                    label = stringResource(R.string.med_start_label),
                    value = form.start.formatLongDay(),
                    icon = Icons.Outlined.CalendarMonth,
                    onClick = { pickingStart = true },
                )
                FieldButton(
                    label = stringResource(R.string.med_end_label),
                    value = form.end?.formatLongDay() ?: stringResource(R.string.med_end_open),
                    icon = Icons.Outlined.CalendarMonth,
                    onClick = { pickingEnd = true },
                )
            }
            if (form.end != null) {
                ClearTextButton(stringResource(R.string.med_end_clear)) { form.end = null }
            }
        }
        val noteTitle = stringResource(R.string.med_note_label)
        MedSection(noteTitle) {
            CountedField(
                value = form.note,
                onValue = { form.note = it.take(MED_NOTE_MAX) },
                label = null,
                max = MED_NOTE_MAX,
                singleLine = false,
                description = noteTitle,
            )
        }
        MedSection(stringResource(R.string.attachments_title)) {
            AttachmentsField(form.attachments, showTitle = false) { form.attachments = it }
        }
        SaveButton(enabled = form.valid && !photoShrinking, onSave)
    }
    if (addingTime) {
        ClockTimePickerDialog(
            // The dialog's own title is "Choose %s", so the label has to be the noun the wheel
            // holds. The button that opens it says "Add a time"; pasted in here that would read
            // "Choose Add a time".
            label = stringResource(R.string.visit_time),
            initialMinuteOfDay = MED_NEW_TIME_MINUTE,
            onDismiss = { addingTime = false },
            onConfirm = {
                form.times = form.times + it
                addingTime = false
            },
        )
    }
    // The two dates are one range, so each pick carries the other with it rather than leaving a
    // course that ends before it starts — which is a course that never asks for anything.
    if (pickingStart) {
        DayPickerDialog(form.start, onDismiss = { pickingStart = false }) { picked ->
            form.start = picked
            form.end = form.end?.let { maxOf(it, picked) }
            pickingStart = false
        }
    }
    if (pickingEnd) {
        DayPickerDialog(form.end ?: form.start, onDismiss = { pickingEnd = false }) {
            form.end = maxOf(it, form.start)
            pickingEnd = false
        }
    }
}

/** The end of a form: what is on it is kept. */
@Composable
internal fun SaveButton(enabled: Boolean, onSave: () -> Unit) {
    Button(
        onClick = onSave,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = PwnDimensions.mediumButtonHeight),
        shape = CircleShape,
    ) { Text(stringResource(R.string.common_save)) }
}

/**
 * The blood results on file beside a saved course whose label says what it holds, read-only: each
 * marker a nutrient on the label is read against, with the result before the course and the one
 * after it, or the wait for one — the lines the doctor's report prints ([responseLines]).
 *
 * It informs and asks for nothing. A result not yet drawn is said to be missing and when one would
 * reflect a steady dose, with no reminder and no notification behind it; nor does any line say
 * whether the course did anything.
 */
@Composable
private fun CourseBloodTests(responses: List<SupplementResponse>, sex: String, imperial: Boolean) {
    if (responses.isEmpty()) return
    val resources = LocalResources.current
    val title = stringResource(R.string.labs_title)
    // What these results are and are not — no verdict on the course — beside the heading.
    MedSection(title, end = { HelpDot(title) { Text(stringResource(R.string.med_course_blood_tests_body)) } }) {
        Column {
            responses.forEachIndexed { index, response ->
                PwnRow(
                    stringResource(response.pairing.marker.titleRes),
                    sub = response.responseLines(sex, imperial).joinToString(" ") { it.resolve(resources) },
                    icon = Icons.Outlined.Bloodtype,
                    rule = index != responses.lastIndex,
                )
            }
        }
    }
}

/**
 * What one dose holds, for the course whose label lists it: folded into a row until wanted, the
 * way a note is, because most courses are a prescription whose dose is the box's business and this
 * is the section only a supplement fills.
 *
 * Inline rather than a dialog or a page of its own: it is part of the course and scrolls with it.
 * The figures are typed at the right margin of each line, as the food editor's nutrient lines are,
 * and a line for vitamin D, A or E carries the label's other units as chips. A figure typed in one
 * of those is converted as it is typed and only the nutrient's own unit is stored, so the line says
 * underneath what will be saved — the conversion can be checked rather than believed.
 */
@Composable
private fun DoseContentsField(form: CourseFormState) {
    if (!form.contentsOpen) {
        PwnRow(
            stringResource(R.string.med_contents_title),
            icon = Icons.Outlined.Medication,
            rule = false,
            onClick = { form.contentsOpen = true },
        )
        return
    }
    var adding by rememberSaveable { mutableStateOf(false) }
    MedSection(stringResource(R.string.med_contents_title)) {
        Text(
            stringResource(R.string.med_contents_presets_hint),
            color = PwnMuted,
            style = MaterialTheme.typography.bodySmall,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SupplementPreset.entries.forEach { preset ->
                val title = stringResource(preset.titleRes)
                PwnFilterChip(selected = false, onClick = { form.addPreset(preset, title) }, label = title)
            }
        }
        form.contents.forEach { line ->
            // Keyed by nutrient: a line removed above would otherwise hand its field's cursor and
            // selection to the line that slides up into its place.
            key(line.nutrient) {
                DoseContentRow(
                    line = line,
                    onLine = { changed ->
                        form.contents = form.contents.map { if (it.nutrient == line.nutrient) changed else it }
                    },
                    onRemove = { form.contents = form.contents.filterNot { it.nutrient == line.nutrient } },
                )
            }
        }
        AddTextButton(stringResource(R.string.med_contents_add_nutrient)) { adding = !adding }
        if (adding) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Nutrient.entries
                    .filterNot { nutrient -> form.contents.any { it.nutrient == nutrient } }
                    .forEach { nutrient ->
                        PwnFilterChip(
                            selected = false,
                            onClick = {
                                form.contents = form.contents + ContentLine(nutrient)
                                adding = false
                            },
                            label = stringResource(nutrient.titleRes),
                        )
                    }
            }
        }
        Text(
            stringResource(R.string.med_contents_minerals_hint),
            color = PwnMuted,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/**
 * One nutrient of a dose: its name, the figure typed in place at the right margin, the unit, and
 * the cross that takes the line away. Built from the food editor's nutrient line, whose own
 * composable is private to that screen and bound to its five nutrients.
 */
@Composable
private fun DoseContentRow(line: ContentLine, onLine: (ContentLine) -> Unit, onRemove: () -> Unit) {
    val label = stringResource(line.nutrient.titleRes)
    val ownUnit = stringResource(ownUnitRes(line.nutrient))
    val labelUnits = LabelUnit.entries.filter { it.nutrient == line.nutrient }
    val locale = LocalLocale.current.platformLocale
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            val text = rememberSyncedText(line.typed, { onLine(line.copy(typed = it.decimalInput())) })
            BasicTextField(
                state = text.state,
                inputTransformation = text.handOff,
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                // The food editor's lines draw the locale's separator over the stored dot, and so do these.
                outputTransformation = rememberDecimalSeparator(),
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.End,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .width(DOSE_VALUE_WIDTH)
                    .heightIn(min = 48.dp)
                    .semantics { contentDescription = label },
                decorator = TextFieldDecorator { field ->
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                        // A dash rather than a blank, as on the food editor's lines: an empty right
                        // margin on a line that asks for a number looks like it failed to load.
                        if (line.typed.isEmpty()) {
                            Text(
                                stringResource(R.string.editor_extra_blank),
                                style = MaterialTheme.typography.bodyLarge,
                                color = PwnMuted,
                            )
                        }
                        field()
                    }
                },
            )
            Text(
                if (line.unit == null) ownUnit else stringResource(R.string.nutrient_unit_iu),
                style = MaterialTheme.typography.bodyMedium,
                color = PwnMuted,
            )
            IconButton(onClick = onRemove, colors = IconButtonDefaults.iconButtonColors(contentColor = PwnMuted)) {
                Icon(
                    Icons.Outlined.Close,
                    stringResource(R.string.med_contents_remove, label),
                    Modifier.size(18.dp),
                )
            }
        }
        // Which unit the figure is typed in decides what is stored, and it is one short answer out
        // of two or three — the segmented control's job, by the rule [PwnChoiceField] states: one
        // answer marked by a filled pill and said to a screen reader as the one chosen of a set,
        // where a row of chips reads as separate toggles.
        if (labelUnits.isNotEmpty()) {
            PwnSegmentedControl(
                options = listOf(ownUnit to null) + labelUnits.map { stringResource(it.labelRes) to null },
                selected = line.unit?.let { labelUnits.indexOf(it) + 1 } ?: 0,
                onSelected = { index -> onLine(line.inUnit(labelUnits.getOrNull(index - 1))) },
            )
        }
        val stored = line.amount
        if (line.unit != null && stored != null) {
            Text(
                stringResource(
                    R.string.med_contents_saved_as,
                    stringResource(R.string.report_value_unit, doseAmountText(stored, locale), ownUnit),
                ),
                color = PwnMuted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        val hint = when {
            line.unit == LabelUnit.VITAMIN_A_IU -> R.string.med_contents_retinol_hint

            // US labels print "667 µg DFE (400 µg folic acid)": the first is the equivalents, which
            // would count the tablet 1.7 times over here.
            line.nutrient == Nutrient.FOLIC_ACID -> R.string.med_contents_folic_hint

            else -> null
        }
        hint?.let {
            Text(stringResource(it), color = PwnMuted, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Wider than the food editor's line, whose widest figure is a four-digit sodium: IU run to five. */
private val DOSE_VALUE_WIDTH = 88.dp

/**
 * The unit a nutrient is stored in, as a label prints it. Vitamin A's micrograms are of retinol
 * activity equivalents, and a label that says "µg RAE" should be matched by a line that says so.
 */
private fun ownUnitRes(nutrient: Nutrient): Int =
    if (nutrient == Nutrient.VITAMIN_A) R.string.med_contents_unit_rae else nutrient.unit.labelRes

/** An amount as this screen prints it: the locale's digits and separator, up to three decimals. */
private fun doseAmountText(amount: Double, locale: Locale): String =
    NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 3 }.format(amount)

// --- the appointment pages ----------------------------------------------------------------------

/**
 * One appointment, read rather than edited: its day on the field, who and where, and what was decided
 * about being told. Nothing on it is a field.
 *
 * A diary entry is opened to check it far more often than to change it: the correction is the pencil in
 * the corner, and the cancellation a button at the end, where a stray tap while scrolling cannot
 * reach it. "I have been" stands above it because it is the one action with a consequence
 * elsewhere: it is what winds the clock on the matching routine examination.
 */
@Composable
private fun VisitViewPage(
    modifier: Modifier,
    appointment: Appointment,
    zone: ZoneId,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onDone: () -> Unit,
    onCancel: () -> Unit,
) {
    val unset = stringResource(R.string.visit_not_set)
    val rows = listOf(
        Triple(stringResource(R.string.visit_place), appointment.place, Icons.Outlined.Place),
        Triple(stringResource(R.string.visit_doctor), appointment.doctor, Icons.Outlined.PersonOutline),
        Triple(
            stringResource(R.string.visit_remind),
            remindText(appointment.remindDaysBefore),
            Icons.Outlined.NotificationsNone,
        ),
        Triple(stringResource(R.string.visit_note), appointment.note, Icons.AutoMirrored.Outlined.Notes),
    )
    MedFrame(
        modifier,
        hero = {
            val day = Instant.ofEpochMilli(appointment.atMs).atZone(zone).toLocalDate()
            PwnTopBar(
                specialtyLabel(appointment.specialty),
                onBack,
                sub = appointment.whenText(zone),
                scene = rememberLetters(day.shortDay()),
                share = VISIT_SHARE,
            ) {
                IconButton(onClick = onEdit) {
                    Icon(Icons.Outlined.Edit, stringResource(R.string.med_edit))
                }
            }
        },
    ) {
        Column {
            rows.forEachIndexed { index, (label, value, icon) ->
                // In full, however many lines it takes: this page is where an appointment is read, and a
                // note cut at its second line could not be read anywhere else short of editing it.
                PwnRow(label, sub = value.ifBlank { unset }, icon = icon, rule = index != rows.lastIndex)
            }
        }
        AttachmentList(appointment.attachments)
        // Not for a visit still ahead: marked done, it would leave every list until its day came,
        // and wind its screening's clock on from a day that has not happened.
        if (appointment.doneAt == null && appointment.atMs <= System.currentTimeMillis()) {
            Button(
                onClick = onDone,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    .heightIn(min = PwnDimensions.mediumButtonHeight),
                shape = CircleShape,
            ) { Text(stringResource(R.string.visit_done)) }
        }
        TextButton(
            onClick = onCancel,
            modifier = Modifier.fillMaxWidth().heightIn(min = PwnDimensions.minimumTarget),
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) {
            Icon(Icons.Outlined.DeleteOutline, null, Modifier.size(18.dp))
            Spacer(Modifier.size(8.dp))
            Text(stringResource(R.string.visit_cancel), textAlign = TextAlign.Center)
        }
    }
}

/** How much of the window the day of a visit takes. */
private const val VISIT_SHARE = 0.36f

/**
 * Booking one, or correcting one: where and who, when, when to be told, then anything to remember to
 * bring, in the order the decisions get made. The day chosen stands on the field.
 *
 * The place and the doctor are rows rather than text fields, because the answer is usually one
 * already given: both open a page that lists what has been typed before, with room to type a new
 * one. Nobody should spell out a clinic address twice. The place's own location button opens that
 * page already asking for the nearest places, [onPickPlaceNear], and is offered whether or not the
 * list of places can be read: read here only to decide that, the list would be on the heap from the
 * moment the form opened, and the Place page shows its magnifier and asks nothing when it cannot. A
 * booking asks for the place first, then the kind of doctor, then the doctor, all three required,
 * and Save says which is still missing ([visitMissing]).
 */
@Composable
private fun VisitPage(
    modifier: Modifier,
    form: VisitFormState,
    profile: UserProfile,
    today: LocalDate,
    zone: ZoneId,
    onBack: () -> Unit,
    onDelete: (() -> Unit)?,
    onPickDoctor: () -> Unit,
    onPickPlace: () -> Unit,
    onPickPlaceNear: () -> Unit,
    onPickRemind: () -> Unit,
    onSave: () -> Unit,
) {
    var pickingDay by rememberSaveable { mutableStateOf(false) }
    var pickingTime by rememberSaveable { mutableStateOf(false) }
    // The examinations that apply first, in their own order, then every kind of doctor in the
    // order of the words the person reads, then the catch-all.
    val resources = LocalResources.current
    val locale = LocalLocale.current.platformLocale
    val specialties = remember(profile, today, form.specialty, resources, locale) {
        visitChoices(
            applicable = checkupsFor(profile.sex, ageOn(today.toString(), profile.birthDate)),
            current = form.specialty,
            label = { resources.getString(specialtyTitleRes(it)) },
            order = Collator.getInstance(locale),
        )
    }
    val searchAlso = remember(specialties, resources) {
        specialties.map { visitKindOf(it)?.searchRes?.let(resources::getString).orEmpty() }
    }
    // The location button checks the permission and the switch before the Place page opens, and
    // says which one is missing rather than opening it to a grey line.
    val pickNear = rememberLocationGate(onReady = onPickPlaceNear)
    MedFrame(
        modifier,
        hero = {
            PwnTopBar(
                title = stringResource(
                    when {
                        // Writing one down is not booking one, and the page says which it is doing.
                        form.recording && form.editingId == 0L -> R.string.checkup_mark

                        form.editingId == 0L -> R.string.visit_add

                        else -> R.string.visit_edit_title
                    },
                ),
                onBack = onBack,
                sub = form.specialty.takeIf(String::isNotBlank)?.let { specialtyLabel(it) },
                scene = rememberLetters(form.day.shortDay()),
                share = VISIT_SHARE,
                content = medDeleteAction(onDelete),
            )
        },
    ) {
        // Confirming a booking rather than making one: everything already agreed is shown as
        // it stands and cannot be re-typed here. Correcting it is what Edit is for.
        val settled = form.recording && form.editingId != 0L
        // Asked for only where they can be given: a booking being confirmed shows them
        // read-only, so one saved without them can still be marked as done.
        val missing = if (settled) null else visitMissing(form.place, form.specialty, form.doctor, form.recording)
        if (settled) {
            SettledVisit(form, zone)
        } else {
            // The place first, then who at it: a doctor is booked at a place, and the place is
            // what the suggestions for the doctor are drawn from. The kind of doctor opens
            // unanswered on a new booking; once chosen it narrows the place suggestions too.
            PickField(
                label = stringResource(R.string.visit_place),
                value = form.place,
                icon = Icons.Outlined.Place,
                onClear = { form.place = "" },
                onClick = onPickPlace,
                onNearMe = pickNear,
            )
            val chosen = specialties.indexOf(form.specialty)
            PwnChoiceField(
                label = stringResource(R.string.visit_kind_field),
                options = specialties.map { specialtyLabel(it) },
                // A word from a newer build reads as another doctor, as everywhere else.
                selected = when {
                    chosen >= 0 -> chosen
                    form.specialty.isBlank() -> -1
                    else -> specialties.indexOf(VISIT_SPECIALTY_OTHER)
                },
                onSelected = { form.specialty = specialties[it] },
                searchLabel = stringResource(R.string.visit_kind_search),
                searchAlso = searchAlso,
                placeholder = stringResource(R.string.visit_not_set),
            )
            PickField(
                label = stringResource(R.string.visit_doctor),
                value = form.doctor,
                icon = Icons.Outlined.PersonOutline,
                onClear = { form.doctor = "" },
                onClick = onPickDoctor,
            )
            MedSection(stringResource(R.string.visit_when)) {
                Column {
                    FieldButton(
                        label = stringResource(R.string.visit_date_label),
                        value = form.day.formatLongDay(),
                        icon = Icons.Outlined.CalendarMonth,
                        onClick = { pickingDay = true },
                    )
                    FieldButton(
                        label = stringResource(R.string.visit_time),
                        value = clockText(form.minute),
                        icon = Icons.Outlined.Schedule,
                        onClick = { pickingTime = true },
                    )
                    if (!form.recording) {
                        val on = form.day.minusDays(form.remindDaysBefore.toLong()).formatLongDay()
                        val reminder = stringResource(R.string.visit_remind_on, on)
                        FieldButton(
                            label = stringResource(R.string.visit_remind),
                            value = "${remindText(form.remindDaysBefore)} · $reminder",
                            icon = Icons.Outlined.NotificationsNone,
                            onClick = onPickRemind,
                        )
                    }
                }
            }
        }
        // Booking one, the note is a reminder to oneself; writing one down afterwards, it is
        // what was said.
        val noteTitle = stringResource(if (form.recording) R.string.visit_note_title else R.string.med_note_label)
        MedSection(noteTitle) {
            CountedField(
                value = form.note,
                onValue = { form.note = it.take(MED_NOTE_MAX) },
                label = null,
                max = MED_NOTE_MAX,
                singleLine = false,
                description = noteTitle,
            )
        }
        MedSection(stringResource(R.string.attachments_title)) {
            AttachmentsField(form.attachments, showTitle = false) { form.attachments = it }
        }
        // A past date on a booking is usually a slip, and worth saying so. On a visit being
        // written down it is the whole point, so the line stays out of the way.
        if (!form.recording && form.toAppointment(zone).atMs < System.currentTimeMillis()) {
            Text(
                stringResource(R.string.visit_past),
                color = PwnWarn,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        SaveButton(enabled = missing == null, onSave)
        // Save off says why, in one line, as the pain page's does: a grey button alone reads
        // as one that does nothing.
        missing?.let {
            Text(
                stringResource(
                    when (it) {
                        VisitMissing.PLACE -> R.string.visit_save_needs_place
                        VisitMissing.KIND -> R.string.visit_save_needs_kind
                        VisitMissing.DOCTOR -> R.string.visit_save_needs_doctor
                    },
                ),
                Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
    if (pickingDay) {
        val onPick: (LocalDate) -> Unit = {
            form.day = it
            form.keepPast()
            pickingDay = false
        }
        // A visit that has been is a day of the past, as far back as a screening's ten years: the
        // booking picker's two years back would not reach it, and its days ahead have not happened.
        if (form.recording) {
            HistoryDayDialog(form.day, allowed = {
                historyDayAllowed(it, today)
            }, onDismiss = { pickingDay = false }, onPick = onPick)
        } else {
            DayPickerDialog(form.day, onDismiss = { pickingDay = false }, onPick = onPick)
        }
    }
    if (pickingTime) {
        ClockTimePickerDialog(
            label = stringResource(R.string.visit_time),
            initialMinuteOfDay = form.minute,
            onDismiss = { pickingTime = false },
            onConfirm = {
                form.minute = it
                form.keepPast()
                pickingTime = false
            },
        )
    }
}

/**
 * A row whose value is chosen on another page: what it says now, a way to empty it, an arrow.
 *
 * The cross names the field it empties. The doctor and the place sit one above the other, and two
 * buttons both called "Delete" on one page would leave a screen reader guessing which was which.
 *
 * [onNearMe], when given, puts the location button in the arrow's place: a second way into the
 * same page, which opens it already asking for the nearest places. It says on its own that the
 * row opens something, so the arrow makes way for it.
 */
@Composable
private fun PickField(
    label: String,
    value: String,
    icon: ImageVector,
    onClear: () -> Unit,
    onClick: () -> Unit,
    onNearMe: (() -> Unit)? = null,
) {
    PwnRow(label, sub = value.ifBlank { stringResource(R.string.visit_not_set) }, icon = icon, onClick = onClick) {
        val ink = IconButtonDefaults.iconButtonColors(contentColor = PwnMuted)
        if (value.isNotBlank()) {
            IconButton(onClick = onClear, colors = ink) {
                Icon(
                    Icons.Outlined.Close,
                    stringResource(R.string.med_contents_remove, label),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        if (onNearMe != null) {
            IconButton(onClick = onNearMe, colors = ink) {
                Icon(Icons.Outlined.MyLocation, stringResource(R.string.facility_near_me), Modifier.size(20.dp))
            }
        } else {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = PwnMuted)
        }
    }
}

/**
 * Choosing a doctor or a place: what has been typed before, and room to type something new.
 *
 * There is no directory of doctors to search — this app has never asked the network for anything,
 * and the registers of places name no doctors — so for a doctor the list is the person's own
 * history, with the doctors already seen at the visit's place first ([saved] is the two lists from
 * [typedBefore]). That is also the list that matters: the second visit to a clinic should not cost
 * the same typing as the first. A place has a directory as well, shipped inside the app:
 * [FacilityFinder] adds the places of care from official registers under the person's own, and the
 * location button at the end of the field lists the nearest ones that see a [specialty] doctor.
 * [askNearOnOpen] is the form's own location button: the page opens already asking, once, and
 * [onNearAsked] says the asking has been done so a rotation does not ask again.
 */
@Composable
private fun VisitFieldPage(
    modifier: Modifier,
    place: Boolean,
    specialty: String,
    imperial: Boolean,
    saved: Pair<List<String>, List<String>>,
    query: String,
    askNearOnOpen: Boolean,
    onNearAsked: () -> Unit,
    onQuery: (String) -> Unit,
    onBack: () -> Unit,
    onPick: (String) -> Unit,
) {
    val typed = query.trim()
    val (here, elsewhere) = remember(saved, typed) {
        fun List<String>.matching() = filter { typed.isEmpty() || it.contains(typed, ignoreCase = true) }
        saved.first.matching() to saved.second.matching()
    }
    val facilities = if (place) rememberFacilities() else null
    val near = rememberNearMe()
    // Waits for the list: asked while it is still being read, the answer could not be known, and
    // asked when it could not be read at all, the position would sort nothing.
    LaunchedEffect(facilities == null) {
        if (place && askNearOnOpen && facilities != null) {
            onNearAsked()
            if (facilities.isNotEmpty()) near.ask(typed)
        }
    }
    MedFrame(
        modifier,
        hero = {
            PwnTopBar(
                stringResource(if (place) R.string.visit_place else R.string.visit_doctor),
                onBack,
                scene = remember(place) {
                    IconScene(if (place) Icons.Outlined.Place else Icons.Outlined.PersonOutline)
                },
                share = 0.3f,
                content = if (place) {
                    { FacilityHelpDot() }
                } else {
                    null
                },
            )
        },
    ) {
        // The keyboard's own key finishes the page, as Done under the list does: a name typed
        // on a hardware keyboard, or with the button hidden under the soft one, is one key
        // from being used. Names are capitalised by word, an address as a sentence.
        TextField(
            value = query,
            onValueChange = onQuery,
            label = { Text(stringResource(R.string.visit_pick_search)) },
            trailingIcon = {
                if (place) {
                    NearMeIcon(near, facilities, typed)
                } else {
                    Icon(Icons.Outlined.Search, null, tint = PwnMuted)
                }
            },
            singleLine = true,
            shape = SheetFieldShape,
            colors = sheetFieldColors(),
            keyboardOptions = KeyboardOptions(
                capitalization = if (place) KeyboardCapitalization.Sentences else KeyboardCapitalization.Words,
                imeAction = ImeAction.Done,
            ),
            // With nothing typed the key only puts the keyboard away, its default: an action
            // handed to the field replaces that default, so it is called for here.
            keyboardActions = KeyboardActions(
                onDone = { if (typed.isNotEmpty()) onPick(typed) else defaultKeyboardAction(ImeAction.Done) },
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        if (place) {
            // The person's own places stay first; the register's go under them.
            FacilityFinder(facilities, near, query, specialty, imperial, onPick) {
                SavedChoices(elsewhere, typed, place = true, title = null, onPick = onPick)
            }
        } else {
            SavedChoices(
                here,
                typed,
                place = false,
                title = stringResource(R.string.visit_doctors_here),
                onPick = onPick,
            )
            SavedChoices(elsewhere, typed, place = false, title = null, onPick = onPick)
        }
        Button(
            onClick = { onPick(typed) },
            enabled = typed.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().heightIn(min = PwnDimensions.mediumButtonHeight),
            shape = CircleShape,
        ) { Text(stringResource(R.string.common_done)) }
    }
}

/**
 * What has been typed into appointments before, the answer most often wanted, with the one already
 * in the field ticked, under [title] when the list is one part of what the page offers.
 */
@Composable
private fun SavedChoices(
    matches: List<String>,
    typed: String,
    place: Boolean,
    title: String?,
    onPick: (String) -> Unit,
) {
    if (matches.isEmpty()) return
    // One of these is the answer, and the tick marks it; selectable says so to a
    // screen reader, which hears the tick alone as nothing at all.
    Column(Modifier.selectableGroup()) {
        title?.let { FieldLabel(it, Modifier.padding(top = 12.dp)) }
        matches.forEachIndexed { index, name ->
            PwnRow(
                name,
                Modifier.selectable(selected = name == typed, role = Role.RadioButton) { onPick(name) },
                icon = if (place) Icons.Outlined.Place else Icons.Outlined.PersonOutline,
                rule = index != matches.lastIndex,
            ) { if (name == typed) SelectedTick() }
        }
    }
}

/**
 * When to be told, as three dated choices rather than three fragments of a sentence.
 *
 * Each line says which day the reminder falls on, because "3 days before" and "the 21st" are the
 * same fact and only one of them can be checked against a calendar.
 */
@Composable
private fun RemindPage(
    modifier: Modifier,
    day: LocalDate,
    selected: Int,
    onBack: () -> Unit,
    onPick: (Int) -> Unit,
) {
    MedFrame(
        modifier,
        hero = {
            PwnTopBar(
                stringResource(R.string.visit_remind),
                onBack,
                scene = rememberLetters(day.minusDays(selected.toLong()).shortDay()),
                share = VISIT_SHARE,
            )
        },
    ) {
        // Three answers to one question: a group of radio buttons to a screen reader, with
        // the chosen one said to be chosen rather than only ticked.
        Column(Modifier.selectableGroup()) {
            VISIT_REMIND_CHOICES.forEach { days ->
                PwnRow(
                    remindText(days),
                    Modifier.selectable(selected = days == selected, role = Role.RadioButton) { onPick(days) },
                    sub = stringResource(R.string.visit_remind_on, day.minusDays(days.toLong()).formatLongDay()),
                    icon = Icons.Outlined.NotificationsNone,
                    rule = days != VISIT_REMIND_CHOICES.last(),
                ) { if (days == selected) SelectedTick() }
            }
        }
    }
}

/** The filled tick that marks the chosen row of a list of choices. */
@Composable
internal fun SelectedTick() {
    Surface(Modifier.size(24.dp), shape = CircleShape, color = MaterialTheme.colorScheme.primary) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                Icons.Outlined.Check,
                null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** "on the day" or "1 day before", the same phrase the reminder itself was chosen by. */
@Composable
private fun remindText(days: Int): String = if (days == 0) {
    stringResource(R.string.visit_remind_same_day)
} else {
    pluralStringResource(R.plurals.visit_remind_days, days, days)
}

/**
 * The drawn set has a picture for every specialty the app screens for, so the row keeps the thing
 * that tells a dentist from an optician and gains the rest of the app's hand. Of the other kinds of
 * doctor, those the set already draws an organ or a subject for take it; the rest share the
 * doctor's own picture rather than one drawn for somebody else.
 */
internal fun specialtyArt(specialty: String): Int = SPECIALTY_ART[specialty] ?: R.drawable.ic_art_doctor

private val SPECIALTY_ART: Map<String, Int> = mapOf(
    Checkup.GP.name to R.drawable.ic_art_doctor,
    Checkup.DENTIST.name to R.drawable.ic_art_dentist,
    Checkup.EYES.name to R.drawable.ic_art_eye,
    Checkup.GYNECOLOGIST.name to R.drawable.ic_art_gyn,
    Checkup.CERVICAL.name to R.drawable.ic_art_cytology,
    Checkup.MAMMOGRAPHY.name to R.drawable.ic_art_mammography,
    Checkup.UROLOGIST.name to R.drawable.ic_art_urology,
    Checkup.BOWEL.name to R.drawable.ic_art_colonoscopy,
    VisitKind.CARDIOLOGIST.stored to R.drawable.ic_art_pulse,
    VisitKind.PULMONOLOGIST.stored to R.drawable.ic_art_lungs,
    VisitKind.LABORATORY.stored to R.drawable.ic_art_labs,
    VisitKind.SOMNOLOGIST.stored to R.drawable.ic_art_sleep,
    VisitKind.PSYCHIATRIST.stored to R.drawable.ic_art_mood,
    VisitKind.PSYCHOLOGIST.stored to R.drawable.ic_art_mood,
    VisitKind.DIETITIAN.stored to R.drawable.ic_art_food,
    VisitKind.SPORTS.stored to R.drawable.ic_art_sport,
)

// --- the examination page -----------------------------------------------------------------------

/**
 * One routine examination: the interval its guidance names, where today stands in it, and the two
 * things that can be done about it.
 *
 * The dial is the interval, not a score: full means it has run out. "How much of the year has gone" is
 * the question, and a date on its own does not answer that at a glance.
 */
@Composable
private fun ScreeningPage(
    modifier: Modifier,
    status: CheckupStatus?,
    checkup: Checkup,
    visits: List<Appointment>,
    zone: ZoneId,
    onOpenVisit: (Appointment) -> Unit,
    onAllVisits: () -> Unit,
    onBack: () -> Unit,
    onMark: () -> Unit,
    onBook: () -> Unit,
) {
    MedFrame(
        modifier,
        hero = { CheckupHero(stringResource(checkup.titleRes), intervalText(checkup), status, onBack) },
    ) {
        Column {
            PwnRow(
                status?.lastDay?.let { stringResource(R.string.checkup_last, it.formatLongDay()) }
                    ?: stringResource(R.string.checkup_never),
                icon = Icons.Outlined.History,
                rule = status?.dueOn != null,
            )
            status?.dueOn?.let {
                PwnRow(
                    stringResource(R.string.checkup_next, it.formatLongDay())
                        .replaceFirstChar { first -> first.titlecase(LocalLocale.current.platformLocale) },
                    // Said here as well as on the dial, which a short window has no room to draw.
                    sub = checkupStatusText(status),
                    icon = Icons.Outlined.CalendarMonth,
                    rule = false,
                )
            }
        }
        // Both at the Medium button's height, as floors: at a large font scale the label wants more
        // room than a fixed height would leave, so the buttons grow together instead of cutting it.
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val half = Modifier.weight(1f).fillMaxHeight().heightIn(min = PwnDimensions.mediumButtonHeight)
            PwnOutlinedButton(onClick = onMark, modifier = half, contentPadding = HALF_BUTTON_PADDING) {
                Text(stringResource(R.string.checkup_mark), textAlign = TextAlign.Center)
            }
            Button(onClick = onBook, modifier = half, contentPadding = HALF_BUTTON_PADDING) {
                Text(stringResource(R.string.checkup_book), textAlign = TextAlign.Center)
            }
        }
        MedSection(
            stringResource(R.string.visit_recent),
            end = { HistoryIcon(stringResource(R.string.visit_show_all), onAllVisits) },
        ) {
            if (visits.isEmpty()) Text(stringResource(R.string.visit_history_empty), color = PwnMuted)
            val recent = visits.take(3)
            Column {
                recent.forEachIndexed { index, visit ->
                    VisitRow(visit, zone, rule = index != recent.lastIndex, onOpenVisit)
                }
            }
        }
    }
}

// --- shared pieces ------------------------------------------------------------------------------

/**
 * What an existing row puts at the right of its [PwnTopBar]: the one destructive action it
 * carries, and nothing on a row still being written. The bin wears no error red: the ground gives every
 * icon on it one ink, and the confirmation behind it is where the warning colour works.
 */
internal fun medDeleteAction(onDelete: (() -> Unit)?): (@Composable () -> Unit)? {
    if (onDelete == null) return null
    return {
        IconButton(onClick = onDelete) {
            Icon(Icons.Outlined.DeleteOutline, stringResource(R.string.common_delete))
        }
    }
}

@Composable
private fun FieldLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.labelLarge, color = PwnMuted)
}

/**
 * "Add a time", "Add a nutrient": the plus is a drawn glyph a screen reader passes over, not a
 * typed character it reads out as "plus" in front of the words.
 */
@Composable
internal fun AddTextButton(label: String, onClick: () -> Unit) {
    // Level with the rows above it rather than set in by a button's own margin.
    TextButton(onClick = onClick, contentPadding = PaddingValues(end = 12.dp)) {
        Icon(Icons.Outlined.Add, null, Modifier.size(18.dp))
        Spacer(Modifier.size(8.dp))
        Text(label)
    }
}

/** "Remove the end date": what empties the row above it. */
@Composable
internal fun ClearTextButton(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(end = 12.dp)) { Text(label) }
}

/**
 * A text field that shows how much of its room is left, the way the meal note does.
 *
 * [label] is null where the section's own heading already says what the field is — a floating "Note"
 * under "Note (optional)" is the same word twice. The heading is a node of its own,
 * though, so a field without a label is handed that heading as [description]: otherwise a screen
 * reader landing on it says only the counter and "edit box".
 *
 * A one-line field's keyboard key moves on to the next field, so a form can be filled in without
 * reaching for the screen between fields; a note keeps its return key for new lines.
 */
@Composable
internal fun CountedField(
    value: String,
    onValue: (String) -> Unit,
    label: String?,
    max: Int,
    singleLine: Boolean = true,
    description: String? = null,
) {
    TextField(
        value = value,
        onValueChange = onValue,
        label = label?.let { text -> { Text(text) } },
        suffix = {
            Text(
                stringResource(R.string.note_counter, value.length, max),
                style = MaterialTheme.typography.bodySmall,
                color = PwnMuted,
            )
        },
        keyboardOptions = KeyboardOptions(imeAction = if (singleLine) ImeAction.Next else ImeAction.Default),
        singleLine = singleLine,
        minLines = if (singleLine) 1 else 2,
        shape = SheetFieldShape,
        colors = sheetFieldColors(),
        modifier = Modifier.fillMaxWidth().then(
            if (description == null) Modifier else Modifier.semantics { contentDescription = description },
        ),
    )
}

/** A field on the sheet is a tinted block with no line under it, as the tiles are. */
internal val SheetFieldShape = RoundedCornerShape(PwnCorners.largeIncreased)

@Composable
internal fun sheetFieldColors(): TextFieldColors {
    val tint = MaterialTheme.colorScheme.surfaceContainerHigh
    return TextFieldDefaults.colors(
        focusedContainerColor = tint,
        unfocusedContainerColor = tint,
        disabledContainerColor = tint,
        errorContainerColor = MaterialTheme.colorScheme.errorContainer,
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
        disabledIndicatorColor = Color.Transparent,
        errorIndicatorColor = Color.Transparent,
    )
}

/**
 * A row that holds a date or a time until it is tapped: the name of it, and what it is set to. Said to a
 * screen reader as one thing that names the field it sets rather than as a bare date.
 */
@Composable
internal fun FieldButton(label: String, value: String, icon: ImageVector, onClick: () -> Unit) {
    PwnRow(
        label,
        Modifier.clearAndSetSemantics {
            role = Role.Button
            contentDescription = "$label, $value"
            this.onClick {
                onClick()
                true
            }
        },
        sub = value,
        icon = icon,
        onClick = onClick,
    )
}

/**
 * Deleting something a person typed: what goes, what stays, and the red button last. The mark above
 * the question stays an outline glyph on purpose. It is the one thing here that can be tinted, so
 * it holds the same error red as the button underneath it, and that shared red is what tells the
 * two apart from the cancel beside them; a drawn bin would break the pair and, sitting a finger's
 * width above the word "Delete", say the same thing twice.
 */
@Composable
internal fun DestructiveDialog(
    title: String,
    body: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                Icons.Outlined.DeleteOutline,
                null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

/**
 * "раз в год" for the commonest interval there is, "раз в 2 года" for the rest of the whole years,
 * and months where the interval does not divide into them.
 *
 * A year has its own string rather than a plural with the figure in it, because every language has
 * a shorter way to say "once a year" than "once every 1 year" — and a plural whose `one` form omits
 * the number is exactly what Lint's ImpliedQuantity forbids.
 */
@Composable
private fun intervalText(checkup: Checkup): String {
    val months = checkup.everyMonths
    val years = months / 12
    return when {
        months == 12 -> stringResource(R.string.checkup_every_year)
        months % 12 == 0 -> pluralStringResource(R.plurals.checkup_every_years, years, years)
        else -> pluralStringResource(R.plurals.checkup_every_months, months, months)
    }
}

/** The one line the summary has room for: when the next one is due, or that it already is. */
@Composable
private fun nextDueText(status: CheckupStatus): String = status.dueOn
    ?.takeIf { !status.due }
    ?.let { stringResource(R.string.checkup_next, it.formatLongDay()) }
    ?: checkupStatusText(status)

@Composable
private fun checkupStatusText(status: CheckupStatus): String {
    val left = status.daysLeft
    return when {
        // Nothing on record, or the day itself: "overdue by 0 days" is a quantity of nothing.
        left == null || left == 0L -> stringResource(R.string.checkup_due_now)

        left < 0 -> pluralStringResource(R.plurals.checkup_overdue, (-left).toInt(), (-left).toInt())

        else -> pluralStringResource(R.plurals.checkup_due_in, left.toInt(), left.toInt())
    }
}

@Composable
internal fun specialtyLabel(specialty: String): String = stringResource(specialtyTitleRes(specialty))

/**
 * "17 сентября 2026, чт" — the date as a person reads it, in the order the language on screen writes
 * one: "Thu, September 17, 2026" in American English, the year first in Japanese.
 */
@Composable
internal fun LocalDate.formatLongDay(): String {
    val locale = LocalLocale.current.platformLocale
    return format(remember(locale) { localizedDatePattern(locale, "yMMMMEEEd", "d MMMM yyyy, EEE") })
}

/**
 * A day in the past or the future, from [earliest] on where one is given: a course can have started last week and
 * end next month.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DayPickerDialog(
    initial: LocalDate,
    onDismiss: () -> Unit,
    earliest: LocalDate? = null,
    onPick: (LocalDate) -> Unit,
) {
    val today = rememberToday()
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.toPickerMillis(),
        // Two years back and five ahead covers any course being planned, but the day this opens on
        // has to be inside the range whatever it is: given an initial date outside it the picker
        // shows nothing and OK never lights, and a long-term prescription started three years ago
        // is exactly the row someone comes back to correct.
        yearRange = minOf(initial.year, today.year - 2)..maxOf(initial.year, today.year + 5),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) =
                earliest == null || utcTimeMillis >= earliest.toPickerMillis()
        },
    )
    LocalDateDialog(state, onDismiss, onPick)
}

/**
 * Where the "add a time" wheel opens: nine in the morning, the commonest first dose there is — the chat's one-a-day
 * proposal too.
 */
internal const val MED_NEW_TIME_MINUTE = 9 * 60

/** Where a new appointment's time starts: ten in the morning, a surgery hour almost anywhere. */
private const val VISIT_DEFAULT_MINUTE = 10 * 60

/** The three answers to "when should I be told": on the day, the day before, three days before. */
private val VISIT_REMIND_CHOICES = listOf(0, 1, 3)

/**
 * The course form's fields, held together so the pages can open, prefill and read them back.
 *
 * A holder rather than a dozen loose `var`s: the form is opened from two places (the add button and
 * a course row), and the round trip to a [Medication] is the part worth having in one place rather
 * than spread across a save handler.
 *
 * The [Saver] is what lets a half-typed course survive the rotation that comes of turning the
 * phone to read the small print on a box — ten fields is real work to lose.
 */
internal class CourseFormState(today: LocalDate) {
    var editingId by mutableLongStateOf(0L)
    var name by mutableStateOf("")
    var dose by mutableStateOf("")
    var schedule by mutableStateOf(MedSchedule.CLOCK)
    var times by mutableStateOf(emptyList<Int>())
    var food by mutableStateOf(MedFood.ANY)
    var start by mutableStateOf(today)
    var end by mutableStateOf<LocalDate?>(null)
    var note by mutableStateOf("")
    var attachments by mutableStateOf("")
    var contents by mutableStateOf(emptyList<ContentLine>())

    /** Whatever the stored contents named that this build cannot, written back as it came. */
    private var unnamedContents = ""

    /** Whether "what one dose holds" is unfolded: from the start on a course that already says. */
    var contentsOpen by mutableStateOf(false)
    private var createdAt = 0L

    /** The kept photograph the course will go on carrying, or empty for none. */
    var photo by mutableStateOf("")

    /** A fresh shot is waiting in the cache ([pendingMedicinePhoto]) and takes [photo]'s place on save. */
    var pendingPhoto by mutableStateOf(false)

    /** Counts the shots, so one taken over another under the same cache name is drawn again. */
    var photoVersion by mutableIntStateOf(0)

    fun photoTaken() {
        pendingPhoto = true
        photoVersion += 1
    }

    fun removePhoto() {
        photo = ""
        pendingPhoto = false
    }

    // A course that ends before it starts covers no day at all: it would sit in the list and never
    // ask for a dose, on Today or in the chart, with nothing on screen to say why.
    val valid: Boolean
        get() = name.isNotBlank() &&
            (schedule == MedSchedule.WAKE || times.isNotEmpty()) &&
            end.let { it == null || it >= start }

    /**
     * How many times the form has been opened ([show]). A save that lands after the photograph's
     * move closes the page only while the form is still the opening it was tapped in: by then
     * another course, or a new one, may be open on it, and closing that one would throw its edits away.
     * Not saved across a rotation: the composition the save was tapped in is gone by then anyway.
     */
    var openings = 0
        private set

    fun show(medication: Medication?, today: LocalDate) {
        openings += 1
        editingId = medication?.id ?: 0L
        name = medication?.name.orEmpty()
        dose = medication?.dose.orEmpty()
        schedule = medication?.scheduleKind() ?: MedSchedule.CLOCK
        times = medication?.doseMinutes().orEmpty()
        food = medication?.foodRelation() ?: MedFood.ANY
        start = medication?.startDay?.let { it.toLocalDateOrNull() } ?: today
        end = medication?.endDay?.let { it.toLocalDateOrNull() }
        note = medication?.note.orEmpty()
        attachments = medication?.attachments.orEmpty()
        contents = contentLinesOf(medication?.contents.orEmpty())
        unnamedContents = unnamedContentsOf(medication?.contents.orEmpty())
        contentsOpen = contents.isNotEmpty()
        createdAt = medication?.createdAt ?: 0L
        photo = medication?.photo.orEmpty()
        // A shot left waiting by a form that was never saved belongs to nobody; this one starts
        // from what the course itself carries.
        pendingPhoto = false
    }

    /** A preset's lines added below the ones typed, and its name given to a course that has none yet. */
    fun addPreset(preset: SupplementPreset, title: String) {
        contents = contents.withPreset(preset)
        if (name.isBlank()) name = title.take(MED_NAME_MAX)
    }

    /** The row the form describes, with the picture it is showing; a save gives it the name it settles on. */
    fun toMedication() = medicationOf(
        CoursePlan(name, dose, schedule, times, food, start, end, note),
        createdAt = createdAt.takeIf { it > 0 } ?: System.currentTimeMillis(),
        id = editingId,
        photo = photo,
        attachments = attachments,
        contents = contentsOfLines(contents, unnamedContents),
    )

    companion object {
        /**
         * The ten fields the page shows, the row being edited and the stamp behind it, as values a
         * Bundle will take: the dates as the ISO text the row itself is stored in, the times as the
         * same comma-separated line, and an end date left open written as no text at all. The
         * contents go as the lines being typed, unit and all — see [savedContentLines] — with the
         * entries this build could not name and whether the section was unfolded. The photograph
         * goes as the kept name and whether a shot is waiting in the cache, which outlives the
         * rotation the same way the form does.
         */
        val Saver: Saver<CourseFormState, Any> = listSaver(
            save = {
                listOf<Any>(
                    it.editingId,
                    it.name,
                    it.dose,
                    it.schedule.name,
                    it.times.joinToString(","),
                    it.food.name,
                    it.start.toString(),
                    it.end?.toString().orEmpty(),
                    it.note,
                    it.attachments,
                    it.createdAt,
                    savedContentLines(it.contents),
                    it.unnamedContents,
                    it.contentsOpen,
                    it.photo,
                    it.pendingPhoto,
                )
            },
            restore = { saved ->
                CourseFormState(LocalDate.parse(saved[6] as String)).apply {
                    editingId = saved[0] as Long
                    name = saved[1] as String
                    dose = saved[2] as String
                    schedule = MedSchedule.valueOf(saved[3] as String)
                    times = (saved[4] as String).split(",").mapNotNull(String::toIntOrNull)
                    food = MedFood.valueOf(saved[5] as String)
                    end = (saved[7] as String).takeIf(String::isNotEmpty)
                        ?.let { day -> LocalDate.parse(day) }
                    note = saved[8] as String
                    attachments = saved[9] as String
                    createdAt = saved[10] as Long
                    contents = restoredContentLines(saved[11] as String)
                    unnamedContents = saved[12] as String
                    contentsOpen = saved[13] as Boolean
                    photo = saved[14] as String
                    pendingPhoto = saved[15] as Boolean
                }
            },
        )
    }
}

@Composable
private fun rememberCourseForm(today: LocalDate) =
    rememberSaveable(saver = CourseFormState.Saver) { CourseFormState(today) }

/**
 * The same for an appointment. [specialty] is what [Appointment.specialty] stores — a [VisitKind]'s
 * word, a [Checkup] name or [VISIT_SPECIALTY_OTHER] — or [VISIT_SPECIALTY_UNANSWERED] on a new
 * booking whose kind has not been chosen yet.
 */
private class VisitFormState(today: LocalDate) {
    var editingId by mutableLongStateOf(0L)
    var specialty by mutableStateOf(VISIT_SPECIALTY_UNANSWERED)
    var doctor by mutableStateOf("")
    var place by mutableStateOf("")
    var day by mutableStateOf(today)
    var minute by mutableIntStateOf(VISIT_DEFAULT_MINUTE)
    var remindDaysBefore by mutableIntStateOf(1)
    var note by mutableStateOf("")
    var attachments by mutableStateOf("")

    /**
     * True when the form was opened to write down a visit that already happened rather than to
     * book one. The same fields either way — a date, a note, whatever came home with it — but a
     * past visit needs no reminder, and its note is what the doctor said rather than what to
     * remember to ask.
     */
    var recording by mutableStateOf(false)

    /**
     * When the visit being corrected was marked done, which a correction keeps. The reminder's mark
     * is not kept here: it is read from the row at the save ([visitSavedOver]).
     */
    private var markedDoneAt: Long? = null

    fun show(appointment: Appointment?, specialty: String, today: LocalDate, recording: Boolean = false) {
        markedDoneAt = appointment?.doneAt
        editingId = appointment?.id ?: 0L
        this.recording = recording || appointment?.doneAt != null
        this.specialty = specialty
        doctor = appointment?.doctor.orEmpty()
        place = appointment?.place.orEmpty()
        // Outside the `let` the last appointment opened would still be the date a new one defaults
        // to, and a form filled in without looking at it books the visit on the old day.
        val at = appointment?.atMs?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()) }
        day = at?.toLocalDate() ?: today
        // A visit being written down after the fact has happened by now: its default time is not later
        // than the minute it is written down at.
        val nowMinute = java.time.LocalTime.now().let { it.hour * 60 + it.minute }
        minute = at?.let { it.hour * 60 + it.minute }
            ?: if (this.recording) minOf(VISIT_DEFAULT_MINUTE, nowMinute) else VISIT_DEFAULT_MINUTE
        remindDaysBefore = appointment?.remindDaysBefore ?: 1
        note = appointment?.note.orEmpty()
        attachments = appointment?.attachments.orEmpty()
    }

    /** A visit written down as having happened today keeps a time that has come: the form shows what is saved. */
    fun keepPast() {
        val now = java.time.LocalDateTime.now()
        if (recording && markedDoneAt == null &&
            day == now.toLocalDate()
        ) {
            minute = minOf(minute, now.hour * 60 + now.minute)
        }
    }

    fun toAppointment(zone: ZoneId): Appointment {
        // The wall time that was picked, not midnight plus a span of minutes: on the two days a
        // year the clocks move, the two are an hour apart.
        val picked = day.atTime(minute / 60, minute % 60).atZone(zone).toInstant().toEpochMilli()
        // One written down as having happened cannot have happened later than now.
        val atMs = if (recording && markedDoneAt == null) minOf(picked, System.currentTimeMillis()) else picked
        return Appointment(
            id = editingId,
            specialty = specialty,
            doctor = doctor.trim(),
            place = place.trim(),
            atMs = atMs,
            note = note.trim(),
            remindDaysBefore = remindDaysBefore,
            // A visit being written down after the fact is done by definition: it is marked at
            // the moment it says it happened, not at the moment it was typed.
            doneAt = markedDoneAt ?: atMs.takeIf { recording },
            attachments = attachments,
        )
    }

    companion object {
        /**
         * The form as a row of values a Bundle will take. Zero stands for a visit never marked
         * done, which no reading of a millisecond clock has ever been.
         */
        val Saver: Saver<VisitFormState, Any> = listSaver(
            save = {
                listOf<Any>(
                    it.editingId,
                    it.specialty,
                    it.doctor,
                    it.place,
                    it.day.toString(),
                    it.minute,
                    it.remindDaysBefore,
                    it.note,
                    it.attachments,
                    it.recording,
                    it.markedDoneAt ?: 0L,
                )
            },
            restore = { saved ->
                VisitFormState(LocalDate.parse(saved[4] as String)).apply {
                    editingId = saved[0] as Long
                    specialty = saved[1] as String
                    doctor = saved[2] as String
                    place = saved[3] as String
                    minute = saved[5] as Int
                    remindDaysBefore = saved[6] as Int
                    note = saved[7] as String
                    attachments = saved[8] as String
                    recording = saved[9] as Boolean
                    markedDoneAt = (saved[10] as Long).takeIf { at -> at > 0L }
                }
            },
        )
    }
}

/**
 * [edited] as it is saved over [stored], the row as it stands at the save. A rescheduled
 * appointment has not been announced yet: keeping the old mark would swallow the reminder for the
 * new date. An edit that moves neither the date nor the notice keeps it, so correcting a place does
 * not announce the same visit a second time — and keeps it as the row holds it at the save. The
 * form's copy of the row is the one it was opened on, and a reminder that went out while it stood
 * open would be undone by the save and come a second time.
 */
internal fun visitSavedOver(edited: Appointment, stored: Appointment?): Appointment = edited.copy(
    remindedAt = stored
        ?.takeIf { it.atMs == edited.atMs && it.remindDaysBefore == edited.remindDaysBefore }
        ?.remindedAt,
)

@Composable
private fun rememberVisitForm(today: LocalDate) =
    rememberSaveable(saver = VisitFormState.Saver) { VisitFormState(today) }

/**
 * What was agreed when the visit was booked, as it stands.
 *
 * Read-only on purpose. Saying "I have been" is not the moment to move the appointment — the visit
 * happened at the time it was booked for, and the page's Edit is where a booking that was wrong
 * gets corrected.
 */
@Composable
private fun SettledVisit(form: VisitFormState, zone: ZoneId) {
    val at = Instant.ofEpochMilli(form.toAppointment(zone).atMs).atZone(zone)
    val rows = listOfNotNull(
        Triple(
            stringResource(R.string.visit_specialty),
            specialtyLabel(form.specialty),
            Icons.Outlined.MedicalServices,
        ),
        form.place.takeIf(String::isNotBlank)
            ?.let { Triple(stringResource(R.string.visit_place), it, Icons.Outlined.Place) },
        form.doctor.takeIf(String::isNotBlank)
            ?.let { Triple(stringResource(R.string.visit_doctor), it, Icons.Outlined.PersonOutline) },
        Triple(
            stringResource(R.string.visit_when),
            stringResource(R.string.visit_at, at.toLocalDate().formatLongDay(), clockText(form.minute)),
            Icons.Outlined.CalendarMonth,
        ),
    )
    Column {
        rows.forEachIndexed { index, (label, value, icon) ->
            PwnRow(label, sub = value, icon = icon, rule = index != rows.lastIndex)
        }
    }
}
