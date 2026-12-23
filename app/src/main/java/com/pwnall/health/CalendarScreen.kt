package com.pwnall.health

import android.icu.text.CompactDecimalFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToLong

@Composable
fun CalendarScreen(
    modifier: Modifier,
    initialDay: String?,
    profile: UserProfile,
    onEdit: (Long) -> Unit,
    onAdd: (String) -> Unit,
    onOpenVisit: (Long) -> Unit,
) {
    val context = LocalContext.current
    val locale = LocalLocale.current.platformLocale
    val db = remember { StepsDb.get(context) }
    val dao = remember { db.dao() }
    val today = rememberToday()
    val zone = rememberZone()
    // Null until a day or a month is chosen: a page left open overnight then stands on the new day.
    var monthText by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedText by rememberSaveable { mutableStateOf(initialDay) }
    var viewMode by rememberSaveable { mutableIntStateOf(VIEW_DAYS) }
    var wholeMonth by rememberSaveable { mutableStateOf(false) }
    var chartMode by rememberSaveable { mutableIntStateOf(0) }
    var filterName by rememberSaveable { mutableStateOf(CalendarFilter.ALL.name) }
    var choosingFilter by rememberSaveable { mutableStateOf(false) }
    var pickingDay by rememberSaveable { mutableStateOf(false) }
    var posterOpen by rememberSaveable { mutableStateOf(false) }
    // The vital on the field, and the moment every card of the readings stands at; null is the latest.
    var vitalName by rememberSaveable { mutableStateOf<String?>(null) }
    var vitalAt by rememberSaveable { mutableStateOf<Long?>(null) }
    val filter = CalendarFilter.entries.firstOrNull { it.name == filterName } ?: CalendarFilter.ALL
    val selected = (selectedText?.let(LocalDate::parse) ?: today).coerceAtMost(today)
    val thisMonth = YearMonth.from(today)
    val month = (monthText?.let(YearMonth::parse) ?: YearMonth.from(selected)).coerceAtMost(thisMonth)
    fun choose(day: LocalDate, shown: YearMonth) {
        selectedText = day.toString().takeIf { day != today }
        monthText = shown.toString().takeIf { day != today }
    }
    fun moveTo(next: YearMonth) {
        val shown = next.coerceAtMost(thisMonth)
        choose(calendarMovedSelection(selected, shown, today), shown)
        vitalAt = null
    }
    // Every tab but the days asks the by-month/by-year question, so every tab but the days answers
    // it with its range: a vitals card headed with a year and fed one month of readings would be a
    // heading that lies about the numbers under it.
    val yearly = viewMode != VIEW_DAYS && chartMode == 1
    // Both flows are keyed on the range rather than on the month, because the by-year charts want
    // the whole year at once: switching to them has to re-subscribe, not spread thirty days across
    // twelve columns.
    val from = if (yearly) month.withMonth(1).atDay(1) else month.atDay(1)
    val to = (if (yearly) month.withMonth(12).atEndOfMonth() else month.atEndOfMonth()).coerceAtMost(today)
    val days by remember(from, to) { dao.daysBetween(from.toString(), to.toString()) }
        .collectAsStateWithLifecycle(emptyList())
    val stored by remember(from, to) { dao.journalBetween(from.toString(), to.toString()) }
        .collectAsStateWithLifecycle(emptyList())
    // The age gate takes the sexual diary and the answers about desire off this list as it takes
    // them off the cycle page ([behindSexGate]): a row a restored backup brought is not listed, and
    // so not opened in the editor either, for a profile the app does not offer that log to.
    val acts = sexLogOffered(profile.birthDate, today)
    val journal = remember(stored, acts) { stored.shownTo(acts) }
    val scope = rememberCoroutineScope()
    val appointments by remember { dao.appointments() }.collectAsStateWithLifecycle(emptyList())
    var deleteEntries by remember { mutableStateOf(emptyList<JournalEntry>()) }
    var deleteVisit by remember { mutableStateOf<Appointment?>(null) }

    // A day gone by cost what it cost the body of that day, not the one weighed since.
    val bodies by remember {
        combine(dao.profile(), dao.bodyMeasurements(), ::Pair).distinctUntilChanged()
            .map { (kept, measured) -> BodyOverTime(kept ?: profile, measured) }
            .flowOn(Dispatchers.Default)
    }.collectAsStateWithLifecycle(BodyOverTime(profile))

    val byDay = remember(days) { days.associateBy { it.day } }
    val entriesByDay = remember(journal) { journal.groupBy(JournalEntry::day) }
    // Sorted by day once for each change of the records or the filter, rather than filtering every
    // record of the month once for each of its days, and again on every recomposition — which the
    // step count alone brings round.
    val shownByDay = remember(journal, filter) {
        journal.filter { filter == CalendarFilter.ALL || calendarEntryFilter(it) == filter }
            .groupBy(JournalEntry::day)
    }
    val visitsByDay = remember(appointments, filter, zone) {
        if (filter == CalendarFilter.ALL || filter == CalendarFilter.VISITS) {
            appointments.groupBy { Instant.ofEpochMilli(it.atMs).atZone(zone).toLocalDate() }
        } else {
            emptyMap()
        }
    }
    val hourRows by remember(selected, viewMode) {
        if (viewMode == VIEW_DAYS) dao.hoursOn(selected.toString()) else flowOf(emptyList())
    }.collectAsStateWithLifecycle(emptyList())
    val hours = remember(hourRows) { hourlySteps(hourRows) }
    val slots = remember(yearly, month, byDay, entriesByDay, bodies, today, locale) {
        if (yearly) {
            yearSlots(month.year, today, locale, byDay, entriesByDay, bodies)
        } else {
            monthSlots(month, today, locale, byDay, entriesByDay, bodies)
        }
    }
    val slot = if (yearly) month.monthValue - 1 else selected.dayOfMonth - 1
    fun chooseSlot(at: Int) = if (yearly) {
        moveTo(month.withMonth(at + 1))
    } else {
        choose(month.atDay(at + 1).coerceAtMost(today), month)
    }
    // Off the main thread, since a year's journal is gone through once per vital.
    val body = LocalCycleBody.current
    val vitals by produceState<Map<Vital, List<VitalReading>>?>(null, viewMode, journal, profile, body) {
        if (viewMode == VIEW_VITALS) {
            value = withContext(Dispatchers.Default) { vitalHistory(journal, profile, body) }
        }
    }
    val title = if (yearly) month.year.toString() else month.titled(locale)
    val prize = when (viewMode) {
        VIEW_DAYS -> dayPrize(selected, hours, slots, entriesByDay[selected.toString()].orEmpty(), profile)
        VIEW_CHARTS -> rangePrize(title, slots, yearly, days, profile)
        else -> null
    }
    val shared = prize?.takeIf { posterOpen }
    val scroll = rememberScrollState()

    PwnSection(if (viewMode == VIEW_VITALS) PwnGround.BLOOD else LocalPwnGround.current) {
        PwnPageHost(sheet = shared != null, onClose = { posterOpen = false }, modifier = modifier) { base ->
            if (shared != null) {
                PosterPage(shared, { posterOpen = false }, base)
                return@PwnPageHost
            }
            Column(base.fillMaxSize()) {
                val arrows: @Composable () -> Unit = {
                    MonthActions(month, today, yearly, ::moveTo) { pickingDay = true }
                }
                when (viewMode) {
                    VIEW_DAYS -> DaysHero(
                        title, month, selected, today, filter, profile.dailyStepGoal, byDay, shownByDay, visitsByDay,
                        onDay = { day ->
                            if (day.isAfter(today)) {
                                visitsByDay[day]?.firstOrNull()?.let { onOpenVisit(it.id) }
                            } else {
                                choose(day, month)
                                wholeMonth = false
                            }
                        },
                        content = arrows,
                    )

                    VIEW_CHARTS -> ChartsHero(title, slots, slot, yearly, profile.dailyStepGoal, ::chooseSlot, arrows)

                    else -> VitalsHero(title, vitals.orEmpty(), vitalName, vitalAt, profile, { vitalAt = it }, arrows)
                }
                Column(
                    Modifier.fillMaxWidth().weight(1f).panelVerticalScroll(scroll)
                        .padding(horizontal = 20.dp)
                        .padding(bottom = LocalBottomBarInset.current + 16.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    CalendarChoices(
                        viewMode = viewMode,
                        onViewMode = { viewMode = it },
                        second = if (viewMode == VIEW_DAYS) (if (wholeMonth) 1 else 0) else chartMode,
                        onSecond = { if (viewMode == VIEW_DAYS) wholeMonth = it == 1 else chartMode = it },
                        filter = filter,
                        onFilter = { choosingFilter = true },
                        onClearFilter = { filterName = CalendarFilter.ALL.name },
                    )
                    when (viewMode) {
                        VIEW_DAYS -> {
                            if (wholeMonth) {
                                MonthAgenda(month, today, shownByDay, visitsByDay) { entries, visits ->
                                    CalendarAgenda(
                                        entries,
                                        visits,
                                        profile.imperial,
                                        onEdit,
                                        onOpenVisit,
                                        { deleteEntries = it },
                                        { deleteVisit = it },
                                    )
                                }
                            } else {
                                DayHead(selected, hours.takeIf { filter == CalendarFilter.ALL })
                                CalendarAgenda(
                                    shownByDay[selected.toString()].orEmpty(),
                                    visitsByDay[selected].orEmpty(),
                                    profile.imperial,
                                    onEdit,
                                    onOpenVisit,
                                    { deleteEntries = it },
                                    { deleteVisit = it },
                                )
                                PwnWideButton(
                                    Icons.Outlined.Add,
                                    stringResource(R.string.calendar_add_event),
                                    { onAdd(selected.toString()) },
                                    tonal = true,
                                )
                                PwnSectionTitle(stringResource(R.string.calendar_day_summary))
                            }
                        }

                        VIEW_CHARTS -> SlotCharts(slots, slot, yearly, profile.dailyStepGoal, ::chooseSlot)

                        else -> VitalSection(vitals, profile, vitalAt) { vital, at ->
                            vitalName = vital.name
                            vitalAt = at
                        }
                    }
                    prize?.takeUnless { viewMode == VIEW_DAYS && wholeMonth }?.let {
                        AchievementCard(it, if (it.worthShowing) ({ posterOpen = true }) else null)
                    }
                }
            }
        }
    }

    if (choosingFilter) {
        CalendarFilterSheet(filter, { choosingFilter = false }) {
            filterName = it.name
            choosingFilter = false
        }
    }
    if (pickingDay) {
        DayPickerDialog(selected, onDismiss = { pickingDay = false }) { picked ->
            val day = picked.coerceAtMost(today)
            choose(day, YearMonth.from(day))
            pickingDay = false
        }
    }

    deleteVisit?.let { visit ->
        DestructiveDialog(
            title = stringResource(R.string.delete_record_title),
            body = visit.doctor.ifBlank { visit.place },
            onDismiss = { deleteVisit = null },
            onConfirm = {
                // Confirmed is confirmed: a tab switch that cancels this scope must not undo it.
                scope.launch { withContext(NonCancellable) { db.deleteVisit(context, visit) } }
                deleteVisit = null
            },
        )
    }

    deleteEntries.firstOrNull()?.let { entry ->
        AlertDialog(
            onDismissRequest = { deleteEntries = emptyList() },
            title = { Text(stringResource(R.string.delete_record_title)) },
            // A session goes as the one workout it is listed as.
            text = { Text(entry.session ?: entry.shownTitle(LocalResources.current)) },
            confirmButton = {
                TextButton(onClick = {
                    val ids = deleteEntries.map { it.id }
                    // Leaving the screen cancels this scope, and a session cut off halfway would be
                    // half a workout. The next exchange withdraws the rows from Health Connect, and their
                    // tombstones keep it from adopting them back: the mirror publishes the edits still
                    // owed and withdraws nothing.
                    scope.launch {
                        withContext(NonCancellable) {
                            db.deleteJournalEvents(ids)
                            writeLocalHealthIfAvailable(context, db)
                        }
                    }
                    deleteEntries = emptyList()
                }) { Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteEntries = emptyList() }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

/** Leading empty cells for the locale's first weekday. */
internal fun firstDayOfWeekBlanks(firstOfMonth: DayOfWeek, firstDay: DayOfWeek): Int =
    (firstOfMonth.value - firstDay.value + 7) % 7

/**
 * What a day cost in energy.
 *
 * Not a plain sum: a logged walk and the pedometer both saw the same outing, and [movedCalories] is
 * where that overlap is settled.
 */
private fun burnedOn(
    day: LocalDate,
    byDay: Map<String, DaySteps>,
    entriesByDay: Map<String, List<JournalEntry>>,
    bodies: BodyOverTime,
): Double {
    val key = day.toString()
    val steps = byDay[key]?.steps ?: 0
    val walked = if (steps > 0) bodies.on(day).let { stepCalories(steps, it.weightKg, it.heightCm) } else 0.0
    return movedCalories(entriesByDay[key].orEmpty().filter { it.kind == KIND_ACTIVITY }, walked)
}

/** What the day's food came to, which is a plain sum: two meals are two meals. */
private fun eatenOn(day: String, entriesByDay: Map<String, List<JournalEntry>>): Double =
    entriesByDay[day].orEmpty().filter { it.kind == KIND_EAT }.sumOf(JournalEntry::calories)

/**
 * Numbers written short — 20K rather than 20,000 — for a place as narrow as a medal's own name. The
 * locale's own shortening is the only one that is right in every language the app is translated into.
 *
 * ICU's formatter rather than [java.text.NumberFormat]'s: the JDK grew a compact instance in 12,
 * Android's copy of java.text did not, and this is the same shortening every other app on the
 * phone uses.
 */
@Composable
internal fun compactNumbers(): CompactDecimalFormat {
    val locale = LocalLocale.current.platformLocale
    return remember(locale) {
        CompactDecimalFormat.getInstance(locale, CompactDecimalFormat.CompactStyle.SHORT)
            .apply { maximumFractionDigits = 1 }
    }
}

/** The way back to this month where another is open, and a step to either side of the one that is. */
@Composable
private fun MonthActions(
    month: YearMonth,
    today: LocalDate,
    yearly: Boolean,
    onMove: (YearMonth) -> Unit,
    onPickDay: () -> Unit,
) {
    // A window too short for the month on the field has no days to tap, so there a day is picked by its date.
    if (!heroFits()) {
        IconButton(onPickDay) { Icon(Icons.Outlined.CalendarMonth, stringResource(R.string.calendar_title)) }
    }
    if (if (yearly) month.year != today.year else month != YearMonth.from(today)) {
        IconButton({ onMove(YearMonth.from(today)) }) {
            Icon(Icons.Outlined.Today, stringResource(R.string.cal_to_today))
        }
    }
    val step = if (yearly) 12L else 1L
    // Named for the step they take. "Back" is also the name of leaving the screen, and in the
    // by-year charts the step is a year, not a month.
    IconButton({ onMove(month.minusMonths(step)) }) {
        Icon(
            Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
            stringResource(if (yearly) R.string.m3_cal_previous_year else R.string.m3_cal_previous_month),
        )
    }
    IconButton({ onMove(month.plusMonths(step)) }, enabled = calendarCanMoveForward(month, today, yearly)) {
        Icon(
            Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            stringResource(if (yearly) R.string.m3_cal_next_year else R.string.m3_cal_next_month),
        )
    }
}

/** The month on the field, a dot a day: as large as its steps, or as its events of the chosen kind. */
@Composable
private fun DaysHero(
    title: String,
    month: YearMonth,
    selected: LocalDate,
    today: LocalDate,
    filter: CalendarFilter,
    goal: Long,
    byDay: Map<String, DaySteps>,
    shownByDay: Map<String, List<JournalEntry>>,
    visitsByDay: Map<LocalDate, List<Appointment>>,
    onDay: (LocalDate) -> Unit,
    content: @Composable () -> Unit,
) {
    val locale = LocalLocale.current.platformLocale
    val line = monthLine()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val ahead = remember(visitsByDay, today) { visitsByDay.keys.filterTo(HashSet()) { it > today } }
    fun events(day: LocalDate) =
        shownByDay[day.toString()].orEmpty().foldedSessions().size + visitsByDay[day].orEmpty().size
    val dots = remember(month, selected, today, filter, goal, byDay, shownByDay, visitsByDay) {
        val all = (1..month.lengthOfMonth()).map(month::atDay)
        val most = all.maxOf(::events).coerceAtLeast(1)
        all.map { day ->
            val steps = byDay[day.toString()]?.steps ?: 0L
            val count = events(day)
            val size = when {
                filter != CalendarFilter.ALL -> if (count == 0) 0f else mix(SMALL_DOT, 1f, count.toFloat() / most)
                day in ahead -> SMALL_DOT
                else -> stepDot(steps)
            }
            val sun = day == selected || day == today || day in ahead
            val strength = when {
                sun || (filter != CalendarFilter.ALL && count > 0) || steps >= goal -> 1f
                size == 0f -> EMPTY_STRENGTH
                else -> UNDER_GOAL_STRENGTH
            }
            MonthDot(size, strength, sun)
        }
    }
    val scene = remember(month, dots, line, rtl, locale) {
        MonthScene(month, monthBlanks(month, locale), dots, line, rtl)
    }
    val fullDate = remember(locale) { localizedDatePattern(locale, "yMMMMEEEEd", "EEEE d MMMM yyyy") }
    val kind = stringResource(filter.title)
    val visit = stringResource(R.string.visit_title)
    val stepsUnit = stringResource(R.string.steps_unit)
    PwnHero(
        title = title,
        sub = if (filter == CalendarFilter.ALL) {
            stringResource(R.string.cal_dots_legend)
        } else {
            stringResource(R.string.cal_dots_filtered, kind)
        },
        scene = scene,
        share = CALENDAR_SHARE,
        over = {
            MonthDays(
                month = month,
                selected = selected,
                today = today,
                ahead = ahead,
                spoken = { day ->
                    val steps = byDay[day.toString()]?.steps ?: 0L
                    listOfNotNull(
                        day.format(fullDate),
                        "${steps.formatted()} $stepsUnit".takeIf { steps > 0 },
                        visit.takeIf { day in ahead },
                        kind.takeIf { filter != CalendarFilter.ALL && day !in ahead && events(day) > 0 },
                    ).joinToString()
                },
                onDay = onDay,
            )
        },
        actions = content,
    )
}

/** The same slots the charts under it stand on, as stacks of dots, and the one picked in words. */
@Composable
private fun ChartsHero(
    title: String,
    slots: ChartSlots,
    chosen: Int,
    yearly: Boolean,
    goal: Long,
    onChoose: (Int) -> Unit,
    content: @Composable () -> Unit,
) {
    val scene = remember(slots, chosen, yearly, goal) {
        val values = slots.steps.map(Long::toFloat)
        if (yearly) {
            StackScene("calendar/months", values, chosen)
        } else {
            val most = maxOf(values.max(), goal.toFloat())
            StackScene("calendar/${values.size}", values, chosen, most, goal.toFloat())
        }
    }
    val reading = "${slots.names[chosen]} · ${slots.steps[chosen].formatted()} ${stringResource(R.string.steps_unit)}"
    PwnHero(
        title = title,
        sub = reading,
        scene = scene,
        share = CALENDAR_SHARE,
        over = {
            HeroBars(
                count = slots.steps.size,
                selected = chosen,
                labels = slots.fieldNames,
                spoken = reading,
                onSelected = onChoose,
            )
        },
        actions = content,
    )
}

/** One vital over the range as a line of dots, its usual band behind it. */
@Composable
private fun VitalsHero(
    title: String,
    history: Map<Vital, List<VitalReading>>,
    name: String?,
    moment: Long?,
    profile: UserProfile,
    onMoment: (Long) -> Unit,
    content: @Composable () -> Unit,
) {
    val locale = LocalLocale.current.platformLocale
    val dayFormat = remember(locale) { localizedDatePattern(locale, "dMMM", "d MMM") }
    val vital = Vital.entries.firstOrNull { it.name == name && it in history }
        ?: Vital.entries.firstOrNull { it in history }
    val readings = remember(vital, history) { history[vital].orEmpty().thinned(MOST_ON_FIELD) }
    if (vital == null) {
        PwnHero(title = title, actions = content)
        return
    }
    val chosen = readings.nearestTo(moment)
    val reading = readings[chosen]
    val scene = remember(readings, chosen, profile) {
        val band = vital.bandFor(profile.sex, ageOn(readings.last().day, profile.birthDate), readings.last().pregnant)
        val low = band?.low ?: band?.veryLow
        val high = band?.high ?: band?.veryHigh
        val all = readings.map(VitalReading::value) + listOfNotNull(low, high)
        val air = ((all.max() - all.min()) * 0.12).coerceAtLeast(0.5)
        TrailScene(
            vital.name,
            readings.map { it.value.toFloat() },
            (all.min() - air).toFloat(),
            (all.max() + air).toFloat(),
            chosen,
            if (low != null && high != null) low.toFloat()..high.toFloat() else null,
        )
    }
    val figure = readingText(vital, reading.value, reading.secondary, profile.imperial, locale)
    val spoken = "${stringResource(vital.titleRes)} · $figure ${stringResource(vital.displayUnitRes(profile.imperial))}"
    fun day(at: Int) = dayLabel(readings[at].day, dayFormat)
    PwnHero(
        title = title,
        sub = "$spoken · ${day(chosen)}",
        scene = scene,
        share = CALENDAR_SHARE,
        over = {
            if (readings.size > 1) {
                val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp().value }
                HeroBars(
                    count = readings.size,
                    selected = chosen,
                    labels = listOf(0 to day(0), readings.lastIndex to day(readings.lastIndex)),
                    spoken = "$spoken, ${reading.clock(dayFormat)}",
                    onSelected = { onMoment(readings[it].occurredAt) },
                    // The line's ends stand 30 from the sides, and a reading is the middle of its slot.
                    side = 30f - (window - 60f) / (readings.size - 1) / 2f,
                )
            }
        },
        actions = content,
    )
}

/**
 * What the page shows and how much of it: three views, then two ways to look at the one that is open.
 * The second choice keeps its place and its words whatever is picked, and the filter stands beside it
 * where there are events to narrow down.
 */
@Composable
private fun CalendarChoices(
    viewMode: Int,
    onViewMode: (Int) -> Unit,
    second: Int,
    onSecond: (Int) -> Unit,
    filter: CalendarFilter,
    onFilter: () -> Unit,
    onClearFilter: () -> Unit,
) {
    PwnSegmentedControl(
        listOf(R.string.calendar_schedule, R.string.calendar_charts, R.string.calendar_vitals)
            .map { stringResource(it) to null },
        viewMode,
        onViewMode,
    )
    val narrowed = viewMode == VIEW_DAYS && filter != CalendarFilter.ALL
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        val ways = if (viewMode == VIEW_DAYS) {
            listOf(R.string.cal_one_day, R.string.cal_whole_month)
        } else {
            listOf(R.string.calendar_by_month, R.string.calendar_by_year)
        }
        PwnSegmentedControl(ways.map { stringResource(it) to null }, second, onSecond, Modifier.weight(1f))
        if (viewMode == VIEW_DAYS) {
            FilledIconButton(
                onFilter,
                Modifier.size(52.dp),
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = if (narrowed) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    contentColor = if (narrowed) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                ),
            ) { Icon(Icons.Outlined.Tune, stringResource(R.string.events_filter)) }
        }
    }
    if (narrowed) {
        val clear = stringResource(R.string.cal_filter_clear)
        PwnFilterChip(
            selected = true,
            onClick = onClearFilter,
            label = stringResource(filter.title),
            modifier = Modifier.semantics {
                onClick(clear) {
                    onClearFilter()
                    true
                }
            },
            leadingIcon = filter.icon,
            trailingIcon = Icons.Outlined.Close,
        )
    }
}

/** Every day of the month something is filed under, latest first, each with [rows] under its name. */
@Composable
private fun MonthAgenda(
    month: YearMonth,
    today: LocalDate,
    shownByDay: Map<String, List<JournalEntry>>,
    visitsByDay: Map<LocalDate, List<Appointment>>,
    rows: @Composable (List<JournalEntry>, List<Appointment>) -> Unit,
) {
    val locale = LocalLocale.current.platformLocale
    val dates = calendarAgendaDates(shownByDay.keys.toList(), visitsByDay.keys.toList(), month, today)
    if (dates.isEmpty()) Text(stringResource(R.string.events_no_matches), color = PwnMuted)
    dates.forEach { date ->
        key(date) {
            Column {
                PwnSectionTitle(date.titled(locale))
                rows(shownByDay[date.toString()].orEmpty(), visitsByDay[date].orEmpty())
            }
        }
    }
}

/** The day that is open: its name, and the steps of its hours where this phone counted them. */
@Composable
private fun DayHead(day: LocalDate, hours: List<Float>?) {
    val title = day.titled(LocalLocale.current.platformLocale)
    if (hours == null || hours.none { it > 0f }) {
        PwnSectionTitle(title)
        return
    }
    var picked by rememberSaveable(day.toString()) { mutableIntStateOf(-1) }
    val steps = hours.map(Float::roundToLong)
    val hour = if (picked < 0) steps.indexOf(steps.max()) else picked
    // Left to right whatever the language: two clock times and a dash hold no letter to set a direction.
    val span = "\u2066${hourText(hour)}–${hourText(hour + 1)}\u2069"
    BarsChart(
        title = title,
        reading = stringResource(R.string.cal_steps_in_hour, span),
        values = steps,
        chosen = hour,
        labels = hours.indices.map { if (it % 6 == 0) hourText(it) else null },
        spoken = spokenSteps(LocalResources.current, hours.indices.map(::hourText), steps),
        onChoose = { picked = it },
    )
}

/** What the charts stand on: the days of a month or the months of a year, and what each of them came to. */
private class ChartSlots(
    /** Each of them in full, for the line over a chart. */
    val names: List<String>,
    /** As short as it is still plain which one it is, for the whole chart read aloud. */
    val spoken: List<String>,
    /** The ones the axis has room to name, and the ones the field has. */
    val axis: List<String?>,
    val fieldNames: List<Pair<Int, String>>,
    val steps: List<Long>,
    val burned: List<Double>,
    val food: List<Double>,
    /** The days of each that have happened: December over 31 in its middle is an average nobody lived. */
    val lived: List<Int>,
) {
    fun perDay(values: List<Double>) = values.zip(lived) { total, days -> total / days.coerceAtLeast(1) }
}

private fun monthSlots(
    month: YearMonth,
    today: LocalDate,
    locale: Locale,
    byDay: Map<String, DaySteps>,
    entriesByDay: Map<String, List<JournalEntry>>,
    bodies: BodyOverTime,
): ChartSlots {
    val format = localizedDatePattern(locale, "MMMMd", "d MMMM")
    val days = (1..month.lengthOfMonth()).map(month::atDay)
    val named = setOf(1, 8, 15, 22, days.size)
    return ChartSlots(
        names = days.map { it.format(format) },
        spoken = days.map { it.dayOfMonth.toString() },
        // The 1st and every fifth after it: a number under all thirty-one is a grey band, not an axis.
        axis = days.map { it.dayOfMonth }.map { if (it == 1 || it % 5 == 0) it.toString() else null },
        fieldNames = named.map { it - 1 to it.toString() },
        steps = days.map { byDay[it.toString()]?.steps ?: 0L },
        burned = days.map { burnedOn(it, byDay, entriesByDay, bodies) },
        food = days.map { eatenOn(it.toString(), entriesByDay) },
        lived = days.map { if (it.isAfter(today)) 0 else 1 },
    )
}

private fun yearSlots(
    year: Int,
    today: LocalDate,
    locale: Locale,
    byDay: Map<String, DaySteps>,
    entriesByDay: Map<String, List<JournalEntry>>,
    bodies: BodyOverTime,
): ChartSlots {
    val months = (1..MONTHS_IN_YEAR).map { YearMonth.of(year, it) }
    val names = months.map { it.month.getDisplayName(TextStyle.FULL_STANDALONE, locale).capitalised() }
    val short = months.map { it.month.getDisplayName(TextStyle.SHORT_STANDALONE, locale) }
    fun days(month: YearMonth) = (1..month.lengthOfMonth()).map(month::atDay)
    return ChartSlots(
        names = names,
        spoken = names,
        axis = short,
        fieldNames = short.withIndex().filter { it.index % 2 == 0 }.map { it.index to it.value },
        steps = months.map { month -> days(month).sumOf { byDay[it.toString()]?.steps ?: 0L } },
        burned = months.map { month -> days(month).sumOf { burnedOn(it, byDay, entriesByDay, bodies) } },
        food = months.map { month -> days(month).sumOf { eatenOn(it.toString(), entriesByDay) } },
        lived = calendarElapsedDays(months, today),
    )
}

/**
 * Steps, and what was burned against what was eaten, over the same slots and with the same one picked.
 * Over a year steps are totals, because a month's walking is a quantity, and energy is an average a
 * day, because a month of 30 days beside one of 31 is not a comparison anyone means to make.
 */
@Composable
private fun SlotCharts(slots: ChartSlots, chosen: Int, yearly: Boolean, goal: Long, onChoose: (Int) -> Unit) {
    val resources = LocalResources.current
    val span = stringResource(if (yearly) R.string.calendar_by_year else R.string.calendar_by_month)
    val name = slots.names[chosen]
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BarsChart(
            title = stringResource(if (yearly) R.string.calendar_steps_year_chart else R.string.calendar_steps_chart),
            reading = name,
            values = slots.steps,
            chosen = chosen,
            labels = slots.axis,
            spoken = spokenSteps(resources, slots.spoken, slots.steps),
            onChoose = onChoose,
            goal = goal.takeUnless { yearly },
        )
        ChartFoot("$span · ${slots.steps.sum().formatted()} ${stringResource(R.string.calendar_chart_total)}")
    }
    val burned = slots.perDay(slots.burned)
    val food = slots.perDay(slots.food)
    val over = if (yearly) slots.lived.sum().coerceAtLeast(1) else 1
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        EnergyChart(
            title = stringResource(if (yearly) R.string.calendar_avg_kcal else R.string.calendar_calories_title),
            reading = name,
            burned = burned,
            food = food,
            chosen = chosen,
            labels = slots.axis,
            spoken = spokenEnergy(resources, slots.spoken, burned, food),
            onChoose = onChoose,
            last = slots.lived.indexOfLast { it > 0 },
        )
        val sums = listOf(R.string.calendar_burned to slots.burned, R.string.calendar_food to slots.food)
            .map { (label, values) -> stringResource(label) to (values.sum() / over).roundToLong().formatted() }
            .map { (label, sum) -> "$label ${stringResource(R.string.burn_kcal, sum)}" }
        ChartFoot((listOf(span) + sums).joinToString(" · "))
    }
}

/** What the whole chart comes to. */
@Composable
private fun ChartFoot(text: String) {
    Text(text, color = PwnMuted, style = MaterialTheme.typography.bodyMedium)
}

/** What a day came to. Its picture is its hours, or its place in the month where no hours were counted. */
@Composable
private fun dayPrize(
    day: LocalDate,
    hours: List<Float>,
    slots: ChartSlots,
    entries: List<JournalEntry>,
    profile: UserProfile,
): Prize {
    val locale = LocalLocale.current.platformLocale
    val at = day.dayOfMonth - 1
    val steps = slots.steps[at]
    val percent = (steps * 100 / profile.dailyStepGoal.coerceAtLeast(1)).toInt()
    val kcal = stringResource(R.string.unit_kcal)
    val water = entries.filter { it.kind == KIND_WATER }.sumOf { it.servingG }
    val asleep = remember(entries, day) { nightMinutesByDay(entries)[day] ?: 0 }
    // A session's exercises are one workout.
    val workouts = entries.workoutCount()
    val facts = listOf(
        PrizeFact(
            slots.burned[at].wholeKcal(),
            "${stringResource(R.string.calendar_burned)}, $kcal",
            slots.burned[at] > 0,
        ),
        PrizeFact(
            "${formatVolumeNumber(water, profile.imperial, locale)} ${stringResource(volumeUnitRes(profile.imperial))}",
            stringResource(R.string.water_title),
            water > 0,
        ),
        PrizeFact(formatSleepClock(asleep), stringResource(R.string.sleep), asleep > 0),
        PrizeFact(workouts.toLong().formatted(), stringResource(R.string.home_workouts), workouts > 0),
        PrizeFact(
            slots.food[at].wholeKcal(),
            "${stringResource(R.string.calendar_food)}, $kcal",
            slots.food[at] > 0,
        ),
    )
    val unit = if (percent >= 100) {
        stringResource(R.string.prize_day_done)
    } else {
        stringResource(R.string.prize_day_part, stringResource(R.string.home_percent, percent))
    }
    return remember(day, steps, unit, facts, hours, locale) {
        val scene = if (hours.any { it > 0f }) {
            StackScene("poster", hours, hours.indexOf(hours.max()))
        } else {
            StackScene("poster", slots.steps.map(Long::toFloat), at)
        }
        Prize(day.titled(locale), steps.formatted(), unit, facts, scene, "PWN.Health-$day", steps > 0)
    }
}

/** What the open month or year came to, its best slot in yellow. */
@Composable
private fun rangePrize(
    title: String,
    slots: ChartSlots,
    yearly: Boolean,
    days: List<DaySteps>,
    profile: UserProfile,
): Prize {
    val total = slots.steps.sum()
    val best = if (yearly) slots.steps.max() else days.maxOfOrNull(DaySteps::steps) ?: 0L
    val facts = listOf(
        PrizeFact(
            (total / slots.lived.sum().coerceAtLeast(1)).formatted(),
            stringResource(R.string.prize_average),
        ),
        PrizeFact(
            days.count { it.steps >= profile.dailyStepGoal }.toLong().formatted(),
            stringResource(R.string.prize_goal_days),
        ),
        PrizeFact(
            best.formatted(),
            stringResource(if (yearly) R.string.prize_best_month else R.string.prize_best_day),
        ),
    )
    val unit = stringResource(if (yearly) R.string.prize_year else R.string.prize_month)
    return remember(title, slots, facts, unit) {
        val values = slots.steps.map(Long::toFloat)
        val scene = StackScene("poster", values, values.indexOf(values.max()))
        Prize(title, total.formatted(), unit, facts, scene, "PWN.Health-$title", total > 0)
    }
}

/**
 * The vitals tab: what a cuff, an oximeter, a thermometer or a scale wrote into this range.
 *
 * [VitalCards] draws nothing whatsoever when the range holds no measurement — a section title over
 * nothing is furniture — and a tab that answers a tap with a blank page reads as a screen that broke
 * rather than as a month nobody measured anything in. Nothing is said before [history] is read.
 *
 * The whole profile goes down rather than the sex alone: a band can depend on the birth date as
 * well — the adult ones are withheld from a child — so the cards need both halves of the person.
 */
@Composable
private fun VitalSection(
    history: Map<Vital, List<VitalReading>>?,
    profile: UserProfile,
    moment: Long?,
    onPick: (Vital, Long) -> Unit,
) {
    if (history?.isEmpty() == true) Text(stringResource(R.string.vitals_empty), color = PwnMuted)
    VitalCards(history.orEmpty(), profile, moment, onPick)
}

private fun String.capitalised() = replaceFirstChar(Char::uppercase)

private fun YearMonth.titled(locale: Locale): String =
    format(localizedDatePattern(locale, "yMMMM", "LLLL yyyy")).capitalised()

private fun LocalDate.titled(locale: Locale): String =
    format(localizedDatePattern(locale, "MMMMEEEEd", "EEEE, d MMMM")).capitalised()

private const val VIEW_DAYS = 0
private const val VIEW_CHARTS = 1
private const val VIEW_VITALS = 2
private const val MONTHS_IN_YEAR = 12

/** The room six weeks of dots and their numbers need, and the sheet's first two rows still clear of the bar. */
private const val CALENDAR_SHARE = 0.56f

/** A visit still ahead, or a day with a single event of the chosen kind. */
private const val SMALL_DOT = 0.35f
private const val EMPTY_STRENGTH = 0.4f
private const val UNDER_GOAL_STRENGTH = 0.72f

/** The most readings a line on the field can hold and each still be told from the next. */
private const val MOST_ON_FIELD = 40
