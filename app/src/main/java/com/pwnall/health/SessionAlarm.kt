package com.pwnall.health

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.app.NotificationManagerCompat

/** A stretch of a session the clock will end by itself: when, on SystemClock.elapsedRealtime, and what begins then. */
internal data class SessionCue(val at: Long, val next: String)

/**
 * When the clock ends each stretch from [phase], begun at [startedAt], on: with the stretch that begins then, up to
 * the first that waits for the person. A rest that waits is told when its suggested time is up, and ends the list.
 */
internal fun clockedEnds(phases: List<RoutinePhase>, phase: Int, startedAt: Long): List<Pair<Int, Long>> = buildList {
    var end = startedAt
    var at = phase
    while (at < phases.size && (!phases[at].manual || phases[at].kind == PhaseKind.REST)) {
        end += phases[at].seconds * 1_000L
        add(at + 1 to end)
        // A rest that waits has no next stretch until it is started.
        at = if (phases[at].manual) phases.size else at + 1
    }
}

/**
 * As [clockedEnds], while the page asks about the set at [phase], over at [askedAt]: the rest after it runs from there
 * ([begunAfterQuestion]), and what follows that rest waits for the answer.
 */
internal fun restBehindQuestion(phases: List<RoutinePhase>, phase: Int, askedAt: Long): Pair<Int, Long>? =
    if (phases.getOrNull(phase + 1)?.kind == PhaseKind.REST) {
        clockedEnds(phases, phase + 1, askedAt).firstOrNull()
    } else {
        null
    }

/**
 * The cues of a session whose page is off the screen. The page's own tones need the page: with the screen locked the
 * processor sleeps through the end of a rest, and Android plays an app in the background no tone at all. So the
 * phone's alarm clock wakes a receiver at each end, which says it as a notification that sounds and vibrates as the
 * phone is set to; the page takes it all back as it comes up again ([cancel]).
 */
internal object SessionAlarm {
    private const val CHANNEL = "workout_session"
    private const val TITLE = "title"
    private const val AT = "at"
    private const val NEXT = "next"

    /** How long a cue stands in the shade: the next stretch has long begun by then. */
    private const val CUE_MILLIS = 10 * 60_000L

    /** Books the first of [cues]; the rest follow one from another. */
    fun book(context: Context, title: String, cues: List<SessionCue>) {
        val first = cues.firstOrNull() ?: return
        val alarms = context.getSystemService(AlarmManager::class.java)
        val operation = pending(context) {
            putExtra(TITLE, title)
            putExtra(AT, cues.map(SessionCue::at).toLongArray())
            putExtra(NEXT, cues.map(SessionCue::next).toTypedArray())
        }
        if (alarms.canScheduleExactAlarms()) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, first.at, operation)
                return
            } catch (_: SecurityException) {
                // The permission can be taken back between the check and the booking.
            }
        }
        alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, first.at, operation)
    }

    /** Whether a cue would be shown: the app may notify, and the workouts' channel is not shut off. */
    fun canRing(context: Context): Boolean = noticeShows(context, channel(context))

    private fun channel(context: Context) = NotificationChannel(
        CHANNEL,
        context.getString(R.string.home_workouts),
        NotificationManager.IMPORTANCE_HIGH,
    ).apply { enableVibration(true) }

    fun cancel(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(pending(context) {})
        NotificationManagerCompat.from(context).cancel(NotificationIds.WORKOUT_SESSION)
    }

    /**
     * One end reached: said, and the next one booked. An alarm the phone held back, asleep on a bench, comes after
     * several ends: the last of them is what goes on now, and those before it are not told one by one in its wake.
     */
    fun ring(context: Context, intent: Intent) {
        val title = intent.getStringExtra(TITLE) ?: return
        val next = intent.getStringArrayExtra(NEXT).orEmpty()
        val cues = intent.getLongArrayExtra(AT)?.toList().orEmpty().zip(next, ::SessionCue)
        val now = SystemClock.elapsedRealtime()
        val reached = cues.lastOrNull { it.at <= now } ?: cues.firstOrNull() ?: return
        // With the app swiped out of Recents its session is gone too.
        if (context.getSystemService(ActivityManager::class.java).appTasks.isEmpty()) return
        book(context, title, cues.filter { it.at > maxOf(now, reached.at) })
        postWorkNotice(
            context,
            title,
            reached.next,
            id = NotificationIds.WORKOUT_SESSION,
            channel = channel(context),
            timeoutMs = CUE_MILLIS,
            // The app as it stands, the session on top: a route would open a page over it.
            route = null,
        )
    }

    private fun pending(context: Context, extras: Intent.() -> Unit): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, SessionAlarmReceiver::class.java).apply(extras),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

class SessionAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = SessionAlarm.ring(context, intent)
}
