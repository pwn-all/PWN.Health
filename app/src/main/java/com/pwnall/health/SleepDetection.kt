package com.pwnall.health

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import android.provider.Settings
import androidx.activity.result.ActivityResultLauncher
import androidx.core.content.edit
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

private const val MIN_SLEEP_GAP_MS = 4L * 60 * 60 * 1_000
private const val MAX_SLEEP_GAP_MS = 16L * 60 * 60 * 1_000
private const val DETECTION_PREFS = "automatic_sleep_detection"
private const val PROCESSED_DAYS = "processed_days"

/** How many night windows, this morning's among them, each reading of the nights looks back over. */
private const val LOOKBACK_NIGHTS = 7

private const val LATE_EVENTS_MS = 60 * 60 * 1_000L

// Events that mean the phone was touched, i.e. the person was awake.
private val INTERACTION_EVENT_TYPES = setOf(
    UsageEvents.Event.ACTIVITY_RESUMED,
    UsageEvents.Event.SCREEN_INTERACTIVE,
    UsageEvents.Event.USER_INTERACTION,
    UsageEvents.Event.KEYGUARD_HIDDEN,
)

// Of those four, the two nobody but a person can produce: a touch and an unlock. A restart makes
// the other two on its own, lighting the lock screen in an empty room.
private val HUMAN_EVENT_TYPES = setOf(
    UsageEvents.Event.USER_INTERACTION,
    UsageEvents.Event.KEYGUARD_HIDDEN,
)

/** How long after a restart its own screen-on and activity resumes keep arriving. */
private const val BOOT_SETTLE_MS = 5L * 60 * 1_000

/** The longest a screen nobody touched stays lit by itself: a notification's, a clock glance's. */
private const val GLANCE_MS = 60L * 1_000

/** The longest waking in the night that a night too late to survive it whole is still read across. */
private const val BRIEF_WAKE_MS = 20L * 60 * 1_000

/** How long before the latest bedtime a waking is one in the middle of the night: from one o'clock on. */
private const val DEEP_NIGHT_MS = 3L * 60 * 60 * 1_000

/** The least sleep before such a waking for it to be the first part of the night. */
private const val FIRST_PART_MS = 2L * 60 * 60 * 1_000

/** One event as the platform reports it, kept with its type so a restart can be told from a hand. */
internal data class UsageEventRecord(val type: Int, val at: Long)

/**
 * The moments somebody was awake, minus the burst a restart makes and a screen lit with nobody at it.
 *
 * A phone that restarts itself in the night — an idle-reboot policy, a crash, an update — lights
 * its lock screen, which is not a person waking up. Filed as one, a single such timestamp would cut
 * the night where it fell: the windows [detectEstimatedSleep] passes want one quiet stretch across
 * 04:00, and a restart at 03:20 would leave 03:21 → 07:00, three and a half hours, under
 * [MIN_SLEEP_GAP_MS]. A touch or an unlock still counts, so somebody who really does restart their
 * phone and unlock it at seven keeps their waking moment.
 *
 * The same goes for a screen that lights by itself: a message, an alarm's page. Each lit spell runs
 * to the screen going dark, and one that went dark within [GLANCE_MS] with no touch or unlock in it
 * is nobody awake; otherwise one message at five would cut a night begun at three into two halves
 * the estimate refuses. A spell that counts adds its going dark, the moment the phone was put down.
 * The first spell may have begun before the events do, so it always counts.
 */
internal fun awakeMoments(events: List<UsageEventRecord>): List<Long> {
    val boots = events.filter { it.type == UsageEvents.Event.DEVICE_STARTUP }.map { it.at }
    fun isBootNoise(event: UsageEventRecord) = event.type !in HUMAN_EVENT_TYPES &&
        boots.any { event.at - it in 0..BOOT_SETTLE_MS }
    val spells = mutableListOf(mutableListOf<UsageEventRecord>())
    events.filter { it.type in INTERACTION_EVENT_TYPES || it.type == UsageEvents.Event.SCREEN_NON_INTERACTIVE }
        .filterNot(::isBootNoise)
        .forEach { event ->
            spells.last() += event
            if (event.type == UsageEvents.Event.SCREEN_NON_INTERACTIVE) spells += mutableListOf<UsageEventRecord>()
        }
    fun used(spell: List<UsageEventRecord>) = spell.any { it.type in HUMAN_EVENT_TYPES } ||
        spell.lastOrNull()?.type != UsageEvents.Event.SCREEN_NON_INTERACTIVE ||
        spell.last().at - spell.first().at >= GLANCE_MS
    return spells.filterIndexed { index, spell -> index == 0 || used(spell) }.flatten().map { it.at }
}

internal data class EstimatedSleep(
    val startAt: Long,
    val endAt: Long,
)

/**
 * Returns the longest interaction-free gap whose beginning and end fit a night window.
 *
 * Failing that, the longest span made of such gaps around a waking of at most [BRIEF_WAKE_MS]: a
 * night begun at three and broken by a minute on the phone at five is two halves the window refuses
 * on their own, too short and too late. Only then, because the first answer is the better one when
 * there is one: the phone checked at seven by somebody who then gets up would stretch the night.
 *
 * A night found either way still begins before such a waking when that one came deep in the night, with a
 * part of it slept already: the phone looked at for a minute at half past two breaks a night, and its
 * second half alone is no account of it. The evening has neither, an hour of a film and a glance
 * at the phone before bed.
 *
 * This is deliberately only an estimate of phone inactivity. It cannot distinguish sleep from a
 * powered-off phone, reading, a movie, travel, or simply leaving the device in another room.
 */
// One parameter per night-window input; a wrapper type would only move them.
@Suppress("LongParameterList")
internal fun estimateNightSleep(
    interactions: List<Long>,
    startEarliest: Long,
    startLatest: Long,
    wakeEarliest: Long,
    wakeLatest: Long,
    minGapMs: Long = MIN_SLEEP_GAP_MS,
    maxGapMs: Long = MAX_SLEEP_GAP_MS,
): EstimatedSleep? {
    val gaps = interactions.filter { it in startEarliest..wakeLatest }.distinct().sorted()
        .zipWithNext { start, end -> EstimatedSleep(start, end) }

    // One part after another: a night can be woken from twice.
    fun EstimatedSleep.withItsFirstParts() = generateSequence(this) { later ->
        gaps.lastOrNull {
            it.endAt in startLatest - DEEP_NIGHT_MS..later.startAt &&
                later.startAt - it.endAt <= BRIEF_WAKE_MS &&
                it.endAt - it.startAt >= FIRST_PART_MS &&
                endAt - it.startAt <= maxGapMs
        }?.let { later.copy(startAt = it.startAt) }
    }.last()

    // The parts first and the longest after: two later parts may be the shorter of the pairs.
    fun Sequence<EstimatedSleep>.longestNight() = filter { it.startAt in startEarliest..startLatest }
        .filter { it.endAt in wakeEarliest..wakeLatest }
        .filter { (it.endAt - it.startAt) in minGapMs..maxGapMs }
        .map { it.withItsFirstParts() }
        .maxByOrNull { it.endAt - it.startAt }
    val acrossBriefWakes = gaps.indices.asSequence().flatMap { first ->
        (first + 1 until gaps.size).asSequence()
            .takeWhile { gaps[it].startAt - gaps[first].endAt <= BRIEF_WAKE_MS }
            .map { EstimatedSleep(gaps[first].startAt, gaps[it].endAt) }
    }
    return gaps.asSequence().longestNight()
        // The end is asked first, being the one the first parts never move: the search for them walks every gap.
        ?: acrossBriefWakes.filter { it.startAt <= startLatest && it.endAt in wakeEarliest..wakeLatest }
            .map { it.withItsFirstParts() }
            .longestNight()
}

internal fun hasUsageStatsAccess(context: Context): Boolean {
    val appOps = context.getSystemService(AppOpsManager::class.java)
    val mode = appOps.checkOpNoThrow(
        AppOpsManager.OPSTR_GET_USAGE_STATS,
        Process.myUid(),
        context.packageName,
    )
    // MODE_DEFAULT is "ask the permission", not "no": on installs where the op was never written —
    // a preload, a device-policy grant — the permission is the only place the answer lives.
    return if (mode == AppOpsManager.MODE_DEFAULT) {
        context.checkSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) ==
            PackageManager.PERMISSION_GRANTED
    } else {
        mode == AppOpsManager.MODE_ALLOWED
    }
}

/**
 * The Usage access screen, on our own row where Settings takes the package. The platform documents
 * this screen as taking no input; builds whose filter has no such scheme reject it, and the plain
 * screen is the answer there — the order [settingsAttempts] keeps for onboarding's page too.
 */
internal fun ActivityResultLauncher<Intent>.openUsageAccess(context: Context) {
    openSettingsScreen(Settings.ACTION_USAGE_ACCESS_SETTINGS, context.packageName)
}

/**
 * Turns the estimate from phone use on in the stored profile and reads the nights by it at once: a
 * course taken on waking is timed by the night it records.
 */
internal suspend fun enableSleepEstimate(context: Context) {
    val dao = StepsDb.get(context).dao()
    val profile = dao.profileNow() ?: return
    if (!profile.automaticSleepDetection) dao.saveProfile(profile.copy(automaticSleepDetection = true))
    withContext(Dispatchers.IO) { detectEstimatedSleep(context) }
}

/** One reading of the nights at a time; see [detectEstimatedSleep]. */
private val sleepDetection = Mutex()

/**
 * Whether the journal already holds [estimate] as the night's row, which is then left as it stands.
 * Saved again on every opening of the app whether or not it had changed, each of the week's estimated
 * nights would be a row stamped as edited by hand, published to Health Connect once more, the
 * medicine alarms worked out again and four widgets redrawn, seven times over, before anything else
 * the opening had to do.
 */
internal fun estimateIsOnFile(existing: JournalEntry?, estimate: EstimatedSleep): Boolean =
    existing != null && existing.sleepStartAt == estimate.startAt && existing.sleepEndAt == estimate.endAt

/**
 * Looks back over the latest seven night windows whenever PWN.Health is opened. No monitoring service
 * runs in the background, and of the usage events nothing is kept but the night they add up to: its
 * start and end, saved as a sleep row like any other, which goes to Health Connect with the rest of
 * the journal when that exchange is on ([writeLocalHealthIfAvailable]).
 *
 * One run at a time. The app coming to the front starts one, and so does switching the estimate on,
 * which is done on the way back from the Usage access page — a coming to the front as well. Side by
 * side, the two would each find a night without a row, and each write it one.
 */
internal suspend fun detectEstimatedSleep(context: Context): Int {
    val appContext = context.applicationContext
    val db = StepsDb.get(appContext)
    val saved = sleepDetection.withLock { estimateNights(appContext, db) }
    // Outside the lock: the exchange with Health Connect can take its time, and a second reading
    // of the nights has no need to wait for it.
    if (saved > 0) writeLocalHealthIfAvailable(appContext, db)
    return saved
}

// One guard per reason a night window cannot be estimated.
@Suppress("LongMethod")
private suspend fun estimateNights(appContext: Context, db: StepsDb): Int {
    val profile = db.dao().profileNow() ?: return 0
    if (!profile.automaticSleepDetection || !hasUsageStatsAccess(appContext)) return 0

    val now = System.currentTimeMillis()
    val today = LocalDate.now()
    val zone = ZoneId.systemDefault()
    val usage = appContext.getSystemService(UsageStatsManager::class.java)
    val prefs = appContext.getSharedPreferences(DETECTION_PREFS, Context.MODE_PRIVATE)
    val processed = nightsStillLookedAt(prefs.getStringSet(PROCESSED_DAYS, emptySet()).orEmpty(), today)
        .toMutableSet()
    var saved = 0

    repeat(LOOKBACK_NIGHTS) { daysAgo ->
        val wakeDay = today.minusDays(daysAgo.toLong())
        val dayKey = wakeDay.toString()
        val existing = db.dao().estimatedSleepOn(dayKey)
        if (dayKey in processed && existing == null) return@repeat
        val window = nightWindow(wakeDay, zone, now) ?: return@repeat
        if (window.readWhole(nightsReadAt)) return@repeat
        val interactions = awakeMoments(usage.eventsBetween(window.startEarliest, window.wakeLatest)) +
            window.openedNow(now)
        val estimate = window.estimate(interactions) ?: return@repeat
        if (estimateIsOnFile(existing, estimate)) return@repeat

        val entry = existing?.copy(
            day = dayKey,
            occurredAt = estimate.endAt,
            sleepStartAt = estimate.startAt,
            sleepEndAt = estimate.endAt,
        ) ?: JournalEntry(
            day = dayKey,
            occurredAt = estimate.endAt,
            kind = KIND_MEASUREMENT,
            title = appContext.getString(R.string.measurement_sleep_title),
            calories = 0.0,
            sleepStartAt = estimate.startAt,
            sleepEndAt = estimate.endAt,
            measurementSource = PHONE_ESTIMATE,
            note = appContext.getString(R.string.auto_sleep_event_note),
        )
        if (!db.saveEstimatedNight(entry)) return@repeat
        processed += dayKey
        saved++
    }

    nightsReadAt = now
    if (saved > 0) prefs.edit { putStringSet(PROCESSED_DAYS, processed) }
    return saved
}

/** When this process last read the nights; under [sleepDetection], as the reading is. */
private var nightsReadAt = 0L

/**
 * Whether a reading at [readAt] had the whole of this night before it, the hour the platform may be
 * late with an event included. What is past does not change, and the week's six closed nights read out
 * of the system again at every opening of the app would find what they found before.
 */
internal fun NightWindow.readWhole(readAt: Long): Boolean = wakeLatest + LATE_EVENTS_MS < readAt

/**
 * Files the estimate of a night nothing else accounts for. A measured night beats a guess from screen
 * use, and two records of one night are worse than either of them alone; a nap is no record of the
 * night. The days either side are asked too: after a flight the same hours may end on another date.
 *
 * Asked inside the write, not before the phone's events are read: an import or a night typed in
 * meanwhile would end up beside the estimate, and an estimate deleted or corrected by hand meanwhile
 * would come back as [entry] has it.
 */
internal suspend fun StepsDb.saveEstimatedNight(entry: JournalEntry): Boolean = withContext(NonCancellable) {
    val from = entry.sleepStartAt ?: return@withContext false
    val to = entry.sleepEndAt ?: return@withContext false
    val saved = withTransaction {
        val day = LocalDate.parse(entry.day)
        val around = dao().sleepAround(day)
        val standing = entry.id == 0L || around.any { it.id == entry.id && it.measurementSource == PHONE_ESTIMATE }
        val files = standing && around.none { it.id != entry.id && it.sleepOverlaps(from, to) }
        if (files) saveJournalEvent(entry)
        files
    }
    if (saved) refreshAfterRecalculation()
    saved
}

/**
 * The nights of [processed] a reading on [today] still looks at. A night is remembered so that one
 * whose estimate was deleted is not written again, which only matters while it is in the look-back;
 * kept for good, the set would take on a day for every night estimated and be read and written whole.
 */
internal fun nightsStillLookedAt(processed: Set<String>, today: LocalDate): Set<String> {
    val oldest = today.minusDays(LOOKBACK_NIGHTS - 1L).toString()
    return processed.filterTo(HashSet()) { it >= oldest }
}

/** Every event of the window, not only the interactions: DEVICE_STARTUP is what tells the two apart. */
private fun UsageStatsManager.eventsBetween(startAt: Long, endAt: Long): List<UsageEventRecord> {
    val events = queryEvents(startAt, endAt)
    val event = UsageEvents.Event()
    return buildList {
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            add(UsageEventRecord(event.eventType, event.timeStamp))
        }
    }
}

/**
 * The hours one night is looked for in: it starts between seven in the evening and four in the
 * morning, and ends between four and noon of the day woken on — or now, for a morning
 * still under way. Shared by the sleep estimate and the morning check-in's waking, so the two can
 * never disagree about which gap was the night.
 */
internal data class NightWindow(
    val startEarliest: Long,
    val startLatest: Long,
    val wakeEarliest: Long,
    val fullWakeLatest: Long,
    val wakeLatest: Long,
) {
    /**
     * The moment of looking, as one more sign of somebody awake: opening the app is a touch, and
     * the platform reports it a little late, so a night still ending now would otherwise run on.
     */
    fun openedNow(now: Long): List<Long> = listOfNotNull(now.takeIf { it in wakeEarliest..fullWakeLatest })

    fun estimate(interactions: List<Long>): EstimatedSleep? = estimateNightSleep(
        interactions = interactions,
        startEarliest = startEarliest,
        startLatest = startLatest,
        wakeEarliest = wakeEarliest,
        wakeLatest = wakeLatest,
    )
}

/** [wakeDay]'s night window, or null while its morning has not begun. */
internal fun nightWindow(wakeDay: LocalDate, zone: ZoneId, now: Long): NightWindow? {
    fun at(day: LocalDate, hour: Int) = day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    val fullWakeLatest = at(wakeDay, 12)
    val window = NightWindow(
        startEarliest = at(wakeDay.minusDays(1), 19),
        startLatest = at(wakeDay, 4),
        wakeEarliest = at(wakeDay, 4),
        fullWakeLatest = fullWakeLatest,
        wakeLatest = minOf(fullWakeLatest, now),
    )
    return window.takeIf { it.wakeLatest >= it.wakeEarliest }
}

/**
 * When the phone was first picked up after the night: the night is the gap [detectEstimatedSleep]
 * would find, by its own rules and from the same [awakeMoments], and the waking is the first touch
 * or unlock at or after the gap's end. Usually that is the end itself. It is later when the gap was
 * closed by something no hand did — a notification lighting the screen, an alarm's own page coming
 * up. Where no hand followed before noon there is no phone waking: a screen nobody touched is not a
 * use of the phone, and the check-in would print it as one.
 *
 * The moment of looking closes a night still under way, as it does for the sleep estimate, but it
 * is never the waking itself: a morning whose only sign of a hand is the app being opened has no
 * phone waking, since that is the moment of answering, which the check-in offers as just that. The
 * unlock and the taps that open the app are reported a little before the moment of looking, so a
 * first touch within [OPENING_SPAN_MS] of it is the opening, not a waking. The span is timed from
 * the moment of looking — the page reading the phone — not from the app's own opening: an unlock
 * into the app minutes before the morning page is opened is offered as the first use, and it is.
 *
 * Null when the window holds no night — too little use to see one, or a phone in use all night —
 * when no hand followed the night, and when the waking would be the opening of the app.
 */
internal fun phoneWakeAt(events: List<UsageEventRecord>, window: NightWindow, now: Long): Long? {
    val opened = window.openedNow(now)
    val night = window.estimate(awakeMoments(events) + opened)
    val touches = events.filter { it.type in HUMAN_EVENT_TYPES }.map { it.at }
    val waking = night?.let { found -> touches.filter { it in found.endAt..window.wakeLatest }.minOrNull() }
    return waking?.takeIf { opened.isEmpty() || now - it >= OPENING_SPAN_MS }
}

/** The source the sleep estimate files its nights under: the phone's own reading, never a record. */
internal const val PHONE_ESTIMATE = "PHONE_USAGE_ESTIMATE"

/**
 * How long before the moment of looking a first touch still belongs to opening the app: the unlock,
 * the launcher's tap and the page's own taps come within seconds of each other.
 */
internal const val OPENING_SPAN_MS = 2L * 60 * 1_000

/**
 * This morning's [phoneWakeAt] read off the phone, for the morning check-in. Null without the usage
 * access the sleep estimate already asks for, or with no night in the window. Not gated on the
 * estimate's own switch: that one decides whether a guessed night is written into the journal, and
 * nothing here is written until the person files the morning with the time in front of them.
 */
internal suspend fun phoneWakeOn(context: Context, day: LocalDate): Long? = withContext(Dispatchers.IO) {
    val app = context.applicationContext
    val now = System.currentTimeMillis()
    val window = nightWindow(day, ZoneId.systemDefault(), now)
    if (window == null || !hasUsageStatsAccess(app)) {
        null
    } else {
        val usage = app.getSystemService(UsageStatsManager::class.java)
        runCatching { phoneWakeAt(usage.eventsBetween(window.startEarliest, window.wakeLatest), window, now) }
            .getOrNull()
    }
}
