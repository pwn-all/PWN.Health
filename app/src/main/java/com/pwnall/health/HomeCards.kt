package com.pwnall.health

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * The three things the home screen leads with, one of them drawn at a time.
 *
 * The navigation saves the open one by name rather than as the enum itself, the way it saves its
 * trail of screens: a build that drops one of these must not crash on state written by the build
 * before it.
 */
enum class HomeMetric { STEPS, FOOD, BURN }

/** Where the hour axis puts a number: morning, midday, evening. */
private val AXIS_HOURS = listOf(6, 12, 18)

/** A day has twenty-four of them, and every chart on these cards is one bar per hour. */
private const val HOURS_IN_DAY = 24

/**
 * One figure of the day: what it counts, what it is aiming at, and the shape of its hours.
 *
 * The home screen and the page it opens onto are both drawn from this, so the two can never
 * disagree about the number.
 */
internal data class MetricFace(
    val metric: HomeMetric,
    val icon: ImageVector,
    val title: String,
    /** Today's figure, already formatted: "7,432", "1,320". */
    val value: String,
    /** The number [value] writes out. */
    val count: Double,
    /** The same for the goal — the card writes the slash itself. */
    val goal: String,
    val progress: Float,
    /** The line under the goal: the walk's distance, the meal's macros. */
    val detail: String,
    /** Twenty-four buckets, midnight to midnight. */
    val hours: List<Float>,
    /** What the chart of those buckets is called: they are not all activity. */
    val chartTitle: String,
    /** What one of those buckets is counted in, for the label over the fullest of them. */
    val unit: String,
    /**
     * True where the buckets cannot add up to the figure on the card, so the chart says so.
     *
     * `hourly_steps` is filled by this phone's pedometer alone — Health Connect and a Bluetooth
     * band both report a day as one total with no time inside it, and the card's own figure is the
     * largest of the three. Without this the chart draws a quiet morning under a headline of
     * fourteen thousand steps and looks broken rather than partial.
     */
    val hoursPartial: Boolean,
    /**
     * A figure and the word for it, set along the foot of the card. The card shows the first two; the
     * page it opens has the width for all three.
     */
    val stats: List<Pair<String, String>>,
)

/**
 * The day as the home screen reads it: the three cards, and the energy budget under them.
 *
 * The budget travels with the cards rather than being computed again on the page a card opens,
 * because it is the same day either way and two readings of it that disagree would be a bug
 * nobody could see until the numbers were compared side by side.
 */
internal data class HomeToday(
    val faces: List<MetricFace>,
    /** Today's rows, handed on so the screen around the cards does not open a second collector. */
    val journal: List<JournalEntry>,
    val budget: EnergyBudget,
    val eatenKcal: Double,
    val movedKcal: Double,
    val standbyKcal: Double,
    val restingForecast: Double,
    val walkingKcal: Double,
    val proteinG: Double,
    val fatG: Double,
    val carbsG: Double,
    val motion: StepsMotion,
    val nutritionAdvice: List<Advice>,
)

/**
 * The day, read once and cut three ways.
 *
 * The home screen and the page it opens both call this, so both are collecting the same queries
 * out of the same database — Room hands two collectors of one query the same rows, and the two
 * screens stay in step without either passing the other anything.
 */
@Composable
internal fun rememberHomeToday(profile: UserProfile): HomeToday {
    val context = LocalContext.current
    val resources = LocalResources.current
    val dao = remember { StepsDb.get(context).dao() }
    val todayDate = rememberToday()
    val today = remember(todayDate) { todayDate.toString() }
    // Resting burn accrues with the clock, not with the journal. Without a tick of its own the
    // "at rest" figure freezes at whatever time the screen was opened and stays there. It ticks only
    // while the screen can be seen: the step service keeps the process, and a stopped page with it.
    // Each start ticks at once: otherwise, back from the background, the figures would stand still
    // since the stop and go on showing that for another minute.
    var minuteTick by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                minuteTick++
                delay(60_000L)
            }
        }
    }
    val day by remember(today) { dao.day(today) }.collectAsStateWithLifecycle(null)
    val journal by remember(today) { dao.journalOn(today) }.collectAsStateWithLifecycle(emptyList())
    val hourly by remember(today) { dao.hoursOn(today) }.collectAsStateWithLifecycle(emptyList())

    val tracks by remember { dao.tracks() }.collectAsStateWithLifecycle(emptyList())

    val steps = day?.steps ?: 0
    val activities = journal.filter { it.kind == KIND_ACTIVITY }
    val food = journal.filter { it.kind == KIND_EAT }
    val eatenKcal = food.sumOf { it.calories }
    val budget = remember(profile, todayDate) { energyBudget(profile, todayDate) }
    val burn = remember(profile, eatenKcal, budget) { burnGoal(profile, eatenKcal, budget.targetKcal) }
    val walkKcal = stepCalories(steps, profile.weightKg, profile.heightCm)
    // Not a plain sum: a logged walk and the pedometer both saw the same outing.
    val movedKcal = movedCalories(activities, walkKcal)
    val walkedKcal = walkingShareOfMoved(activities, walkKcal)
    // todayDate is a key as well, or the card holds yesterday's near-full standby burn for up to a
    // minute after midnight while every other number on it has already turned over.
    val standbyKcal = remember(profile, minuteTick, todayDate) {
        standbyCaloriesSoFar(profile, ZonedDateTime.now())
    }
    val motion = remember(steps, hourly, tracks, journal, profile.heightCm, todayDate, minuteTick) {
        dayStepsMotion(steps, hourly, tracks, journal, profile.heightCm, todayDate, System.currentTimeMillis())
    }
    val walkingClock = (if (motion.estimated) "≈ " else "") +
        formatActivityClock(resources, (motion.seconds / 60.0).roundToInt())
    val activityMinutes = activities.sumOf { it.durationMinutes ?: 0.0 }

    val stepHours = remember(hourly) { hourlySteps(hourly) }
    // Walking energy has no hourly table of its own, so it is the step curve priced by the formula
    // the day's total uses. These bars are the shape of the day, not a second claim about it.
    val burnHours = remember(stepHours, profile) {
        stepHours.map { stepCalories(it.roundToInt().toLong(), profile.weightKg, profile.heightCm).toFloat() }
    }
    val zone = rememberZone()
    val foodHours = remember(food, zone) { hourlyKcal(food, zone) }

    val body = LocalCycleBody.current
    val goalLabel = stringResource(R.string.home_stat_goal)
    // Logged workouts, and named for that: a strength set carries no minutes and a walk carries
    // none either, so this is the time somebody wrote down rather than the time they moved.
    val workoutLabel = stringResource(R.string.home_stat_workouts)
    val activityChart = stringResource(R.string.home_hourly)
    // Health Connect and a band report a day as one number; only this phone's pedometer fills the
    // hours. Where the day's figure is one of theirs the bars cannot reach it, and the chart says so.
    val phoneHours = stepHours.sum()
    val stepsPartial = phoneHours + 1f < steps
    val burnPartial = stepsPartial || activities.isNotEmpty()
    val walked = formatDistance(resources, motion.meters, profile.imperial)
    val activityClock = formatActivityClock(resources, activityMinutes.roundToInt())
    val stepShare = share(steps.toDouble(), profile.dailyStepGoal.toDouble())
    val totalBurnGoal = restingCaloriesPerDay(profile, todayDate) + burn.totalKcal
    val burnShare = share(movedKcal + standbyKcal, totalBurnGoal)
    val foodTarget = dailyFoodTarget(budget.targetKcal, movedKcal)
    val foodShare = share(eatenKcal, foodTarget)
    val faces = listOf(
        MetricFace(
            metric = HomeMetric.STEPS,
            icon = WalkIcon,
            count = steps.toDouble(),
            title = stringResource(R.string.steps),
            value = steps.formatted(),
            goal = profile.dailyStepGoal.formatted(),
            progress = stepShare,
            detail = walked,
            hours = stepHours,
            chartTitle = activityChart,
            unit = stringResource(R.string.steps_unit),
            hoursPartial = stepsPartial,
            stats = listOf(
                walkingClock to
                    stringResource(R.string.home_stat_walks),
                percent(stepShare) to goalLabel,
                walked to stringResource(R.string.home_stat_distance),
            ),
        ),
        MetricFace(
            metric = HomeMetric.FOOD,
            icon = FoodIcon,
            count = eatenKcal,
            title = stringResource(R.string.home_card_food),
            value = eatenKcal.wholeKcal(),
            goal = foodTarget.wholeKcal(),
            progress = foodShare,
            // The macro summary sits under the same activity-adjusted target as the budget panel.
            detail = stringResource(
                R.string.entry_food_details,
                food.sumOf { it.proteinG }.shown(),
                food.sumOf { it.fatG }.shown(),
                food.sumOf { it.carbsG }.shown(),
            ),
            hours = foodHours,
            // Not "activity by hour": these bars are what was eaten, bucketed by the clock on each
            // row. They are also the one series here that does add up to the figure above it.
            chartTitle = stringResource(R.string.home_hourly_food),
            unit = stringResource(R.string.unit_kcal),
            hoursPartial = false,
            // Two, not three: the other cards' third figure is one the budget panel further down
            // states properly, and a summary that disagrees with the working under it is worse
            // than no summary. Protein is bare — the macro bar down there carries unit and target.
            stats = listOf(
                food.sumOf { it.proteinG }.shown() to stringResource(R.string.home_stat_protein),
                percent(foodShare) to goalLabel,
            ),
        ),
        MetricFace(
            metric = HomeMetric.BURN,
            icon = Icons.Outlined.LocalFireDepartment,
            count = movedKcal + standbyKcal,
            title = stringResource(R.string.home_card_calories),
            value = (movedKcal + standbyKcal).wholeKcal(),
            goal = totalBurnGoal.wholeKcal(),
            progress = burnShare,
            detail = stringResource(R.string.home_from_steps, walkedKcal.wholeKcal()),
            hours = burnHours,
            chartTitle = activityChart,
            unit = stringResource(R.string.unit_kcal),
            // The bars price this phone's steps; a swim and a press are in the figure above them
            // and were never in an hour of the pedometer's.
            hoursPartial = burnPartial,
            stats = listOf(
                standbyKcal.wholeKcal() to stringResource(R.string.home_stat_rest),
                movedKcal.wholeKcal() to stringResource(R.string.burn_active),
                activityClock to workoutLabel,
            ),
        ),
    )
    return HomeToday(
        faces = faces,
        journal = journal,
        budget = budget,
        eatenKcal = eatenKcal,
        movedKcal = movedKcal,
        standbyKcal = standbyKcal,
        restingForecast = restingCaloriesPerDay(profile, todayDate),
        walkingKcal = walkedKcal,
        proteinG = food.sumOf { it.proteinG },
        fatG = food.sumOf { it.fatG },
        carbsG = food.sumOf { it.carbsG },
        motion = motion,
        nutritionAdvice = remember(journal, profile, todayDate, minuteTick, movedKcal, body) {
            dailyNutritionAdvice(journal, profile, LocalDateTime.now(), movedKcal, body)
        },
    )
}

/**
 * Each figure of the day on a page of its own, one of the three at a time: the hours of the steps, the
 * budget of the food, and what the burn is made of. The three are picked between under the title.
 */
@Composable
internal fun MetricDetailScreen(
    modifier: Modifier,
    profile: UserProfile,
    metric: HomeMetric,
    onClose: () -> Unit,
    onEdit: (Long) -> Unit,
) {
    val today = rememberHomeToday(profile)
    var name by rememberSaveable(metric) { mutableStateOf(metric.name) }
    val shown = HomeMetric.entries.firstOrNull { it.name == name } ?: metric
    val face = today.faces.first { it.metric == shown }
    PwnSection(shown.ground()) {
        Column(modifier.fillMaxSize()) {
            MetricHero(today, face, onClose) { name = it.name }
            Column(
                Modifier.weight(1f).fillMaxWidth()
                    .panelVerticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(if (shown == HomeMetric.STEPS) 10.dp else 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                when (shown) {
                    HomeMetric.STEPS -> StepsDetailContent(face, profile.imperial, today.motion)

                    HomeMetric.BURN -> BurnBreakdown(today)

                    HomeMetric.FOOD -> {
                        DayBudgetPanel(
                            budget = today.budget,
                            eatenKcal = today.eatenKcal,
                            movedKcal = today.movedKcal,
                            proteinG = today.proteinG,
                            fatG = today.fatG,
                            carbsG = today.carbsG,
                        )
                        DailyNutritionCards(today.nutritionAdvice)
                        FoodHistory(today.journal.filter { it.kind == KIND_EAT }, onEdit)
                    }
                }
            }
        }
    }
}

/** What the field shows of [face]: bars of its hours, the ring of its budget, or a flame that fills. */
@Composable
private fun MetricHero(today: HomeToday, face: MetricFace, onClose: () -> Unit, onShow: (HomeMetric) -> Unit) {
    val fullest = face.hours.indexOf(face.hours.maxOrNull() ?: 0f).coerceAtLeast(0)
    var hour by rememberSaveable { mutableIntStateOf(-1) }
    val chosen = if (hour < 0) fullest else hour
    val range = "\u2066${hourText(chosen)}\u2013${hourText(chosen + 1)}\u2069"
    val reading = "$range \u00b7 " +
        stringResource(R.string.home_peak_hour, face.hours[chosen].toDouble().wholeKcal(), face.unit)
    val scene = remember(face, today.budget, chosen) {
        when (face.metric) {
            HomeMetric.STEPS -> StackScene("hours", face.hours, chosen)

            HomeMetric.BURN -> VesselScene(Vessel.FLAME, face.progress)

            HomeMetric.FOOD -> BudgetScene(
                "day",
                listOf(
                    macroCalories(today.proteinG, 0.0, 0.0).toFloat() to DotTone.SKY,
                    macroCalories(0.0, today.fatG, 0.0).toFloat() to DotTone.SUN,
                    macroCalories(0.0, 0.0, today.carbsG).toFloat() to DotTone.WHITE,
                ),
                dailyFoodTarget(today.budget.targetKcal, today.movedKcal).toFloat(),
            )
        }
    }
    PwnHero(
        title = face.title,
        onBack = onClose,
        sub = if (face.metric == HomeMetric.STEPS) reading else "${face.value} / ${face.goal} ${face.unit}",
        scene = scene,
        share = METRIC_SHARE,
        below = {
            HeroTabs(today.faces.map { it.title }, today.faces.indexOf(face), { onShow(today.faces[it].metric) })
        },
        over = {
            when (face.metric) {
                HomeMetric.STEPS -> HeroBars(
                    count = HOURS_IN_DAY,
                    selected = chosen,
                    labels = AXIS_HOURS.map { it to "$it:00" },
                    spoken = "${face.chartTitle}. $reading",
                    onSelected = { hour = it },
                )

                HomeMetric.BURN -> Unit

                HomeMetric.FOOD -> {
                    val left = remainingKcal(today.budget.targetKcal, today.eatenKcal, today.movedKcal)
                    HeroFigure(
                        kotlin.math.abs(left).wholeKcal(),
                        stringResource(if (left < 0) R.string.budget_over else R.string.budget_left),
                    )
                }
            }
        },
    )
}

/** How much of the window a figure's drawing takes on its own page. */
private const val METRIC_SHARE = 0.52f

@Composable
private fun DailyNutritionCards(advice: List<Advice>) {
    val context = LocalContext.current
    var hidden by remember { mutableStateOf(AdviceLog.hidden(context)) }
    advice.filterNot { it.topic.name in hidden }.forEach { item ->
        AdviceCard(item) { hidden = AdviceLog.hidden(context) }
    }
}

/** A row of figures, hairlined apart. */
@Composable
internal fun StatRow(stats: List<Pair<String, String>>) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
        stats.forEachIndexed { index, stat ->
            if (index > 0) VerticalDivider(Modifier.padding(vertical = 4.dp), color = PwnBorder)
            Column(
                Modifier.weight(1f).padding(horizontal = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // One line, shrunk to fit: in a column a quarter of the screen wide "≈ 3 ч 21 мин"
                // would break after the hour and read as two figures.
                Text(
                    stat.first,
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 16.sp, stepSize = 1.sp),
                )
                Text(
                    stat.second,
                    style = MaterialTheme.typography.bodySmall,
                    color = PwnMuted,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * The day's energy budget: what is left of it, what has been eaten and moved, and the macros.
 *
 * Shown only on the food page. Active expenditure increases the food allowance; resting
 * expenditure is already part of the target and is itemised on the calorie page.
 */
@Composable
internal fun DayBudgetPanel(
    budget: EnergyBudget,
    eatenKcal: Double,
    movedKcal: Double,
    proteinG: Double,
    fatG: Double,
    carbsG: Double,
) {
    val remaining = remainingKcal(budget.targetKcal, eatenKcal, movedKcal)
    // The limit the pair below prints is the one the card, the ring above it and the figure on the
    // right of this very row are all already counting against — the day's target with what was
    // moved added on. Printing the bare target instead would put two different limits on one page
    // and leave "1,050 / 2,200" standing beside "1,470 left", which is arithmetic nobody can follow.
    val limit = dailyFoodTarget(budget.targetKcal, movedKcal)
    // Nothing in the resources says "so much moved" on its own — the one string that says it is the
    // three-number breakdown, which this panel does not print — so the movement line is the app's own
    // kilocalorie format beside the word it labels an activity figure with everywhere else.
    val moved = stringResource(R.string.burn_kcal, movedKcal.wholeKcal())
    val movedLabel = stringResource(R.string.steps_activity_label)
    // That breakdown is exactly what the panel means, and it is what the pair below is read
    // out as: spoken aloud, a figure followed by "/ 2,520" is two numbers with a slash between them.
    val spoken = stringResource(
        R.string.budget_breakdown,
        limit.wholeKcal(),
        eatenKcal.wholeKcal(),
        movedKcal.wholeKcal(),
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.budget_title), style = MaterialTheme.typography.titleMedium)
                // What has been eaten is the figure this panel is opened for, and in one muted line
                // of three it would carry no more weight than the target standing beside it. So it
                // is bold against a muted limit, and the two share a baseline so they read as one
                // figure rather than as a number with a caption after it.
                Row(
                    Modifier.clearAndSetSemantics { contentDescription = spoken },
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        eatenKcal.wholeKcal(),
                        Modifier.alignByBaseline(),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(R.string.home_of_goal, limit.wholeKcal()),
                        Modifier.alignByBaseline(),
                        style = MaterialTheme.typography.titleMedium,
                        color = PwnMuted,
                        maxLines = 1,
                        // An ellipsis rather than the default clip: at a large font scale this pair
                        // runs out of room, and a limit cut to "2,5" is a wrong number rather than
                        // a shortened one.
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                // The movement stays, because it is why the figure on the right of this row is not
                // simply the limit less what was eaten. Dropping it would leave a day that allowed
                // three hundred kilocalories more than the limit says with nothing to explain it.
                Text("$moved · $movedLabel", color = PwnMuted, style = MaterialTheme.typography.bodySmall)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    remaining.wholeKcal(),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (remaining < 0) PwnWarn else PwnIndigo,
                )
                Text(
                    stringResource(if (remaining < 0) R.string.budget_over else R.string.budget_left),
                    color = PwnMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        MacroBar(stringResource(R.string.editor_protein), proteinG, budget.proteinG, PwnIndigo)
        MacroBar(stringResource(R.string.editor_fat), fatG, budget.fatG, PwnOrange)
        // The blue at text weight rather than the pale fill blue, which all but vanishes into the
        // card: a bar's filled share has to stand out from the track it is read against.
        MacroBar(stringResource(R.string.editor_carbs), carbsG, budget.carbsG, PwnBlueInk)
    }
}

@Composable
private fun MacroBar(label: String, eatenG: Double, targetG: Double, color: Color) {
    val share = if (targetG <= 0.0) 0f else (eatenG / targetG).coerceIn(0.0, 1.0).toFloat()
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        // The same treatment the kilocalorie pair above these bars gets, for the same reason: what
        // has been eaten is the figure being read, and in one muted line it would weigh no more than
        // the target it is being read against.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            // Split in two to be read, joined again to be heard: spoken aloud "12.2 g / 112 g" is
            // a unit said twice, and the one-line form is the sentence.
            val spoken = stringResource(R.string.budget_macro_value, eatenG.shown(), targetG.shown())
            Row(
                Modifier.clearAndSetSemantics { contentDescription = spoken },
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    stringResource(R.string.dish_build_grams, eatenG.shown()),
                    Modifier.alignByBaseline(),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    stringResource(R.string.home_of_goal, stringResource(R.string.dish_build_grams, targetG.shown())),
                    Modifier.alignByBaseline(),
                    style = MaterialTheme.typography.bodySmall,
                    color = PwnMuted,
                )
            }
        }
        // Material's stop dot is kept: the track is nearly the card's own colour, and the dot at its
        // end is what shows how far the whole runs, so a part-filled bar reads as a share of it.
        LinearProgressIndicator(
            progress = { share },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
            color = color,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
            gapSize = 0.dp,
        )
    }
}

/** Steps by hour, with the hours the phone counted nothing in kept as zeroes rather than absent. */
internal fun hourlySteps(rows: List<HourSteps>): List<Float> {
    val buckets = FloatArray(HOURS_IN_DAY)
    rows.forEach { row -> if (row.hour in 0 until HOURS_IN_DAY) buckets[row.hour] += row.steps.toFloat() }
    return buckets.toList()
}

/** Energy by the hour it was eaten in, on the clock of the place it was eaten in ([clockZone]). */
private fun hourlyKcal(rows: List<JournalEntry>, zone: ZoneId): List<Float> {
    val buckets = FloatArray(HOURS_IN_DAY)
    rows.forEach { row ->
        val hour = Instant.ofEpochMilli(row.occurredAt).atZone(row.clockZone(zone)).hour
        if (hour in 0 until HOURS_IN_DAY) buckets[hour] += row.calories.toFloat()
    }
    return buckets.toList()
}

/**
 * A figure against its target as a fraction, with a target of nothing reading as nothing done.
 *
 * Uncapped: a day that doubled its goal is a different day from one that just met it, and the
 * percentage under the card says so. The ring and the border line clamp it themselves — a line
 * that ran round twice would say less than one that finished.
 */
private fun share(value: Double, target: Double): Float =
    if (target <= 0.0) 0f else (value / target).toFloat()

/** Hours and minutes: "2h 18m", and "45m" for anything short of the hour. */
internal fun formatActivityClock(resources: Resources, totalMinutes: Int): String {
    val minutes = totalMinutes.coerceAtLeast(0)
    return if (minutes < 60) {
        resources.getString(R.string.home_duration_m, minutes)
    } else {
        resources.getString(R.string.home_duration_hm, minutes / 60, minutes % 60)
    }
}

@Composable
private fun percent(fraction: Float): String = stringResource(R.string.home_percent, (fraction * 100).roundToInt())

/**
 * A kilocalorie figure as a card prints it: whole, and grouped the way the step count beside it is.
 *
 * [pretty] is what the budget panel further down uses, and it keeps a tenth of a kilocalorie
 * — right in a line of small print, wrong at 36sp beside a step count written "7 245". Anything
 * that is not a real number falls back to it rather than through rounding, which would turn a NaN
 * out of a hand-edited backup into a confident nought.
 */
internal fun Double.wholeKcal(): String = if (isFinite()) roundToLong().formatted() else pretty()
