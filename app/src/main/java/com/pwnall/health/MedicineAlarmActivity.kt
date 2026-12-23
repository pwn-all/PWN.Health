package com.pwnall.health

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

/** The lock-screen alarm contains no medicine name or dose. Opening the app keeps its normal lock. */
class MedicineAlarmActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // White icons by day as well: the top of the page is the night's own dark ground in either theme.
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        val body = intent.getStringExtra(MedicineAlarmNotification.EXTRA_BODY).orEmpty()
        onBackPressedDispatcher.addCallback(this) { dismiss() }
        // Answered in the shade — Later or Taken — the page has nothing left to ask: whether that came
        // before the page opened (or was made again) or while it stands.
        val rangAtMs = intent.getLongExtra(
            MedicineAlarmNotification.EXTRA_EXPIRES,
            System.currentTimeMillis() + MedicineAlarmNotification.RING_MS,
        ) - MedicineAlarmNotification.RING_MS
        intent.getStringExtra(MedicineAlarmNotification.EXTRA_KEY)?.let { key ->
            // Listening before looking: an answer between the two would otherwise be heard by neither.
            lifecycleScope.launch(start = CoroutineStart.UNDISPATCHED) {
                MedicineAlarmNotification.withdrawn.collect { if (it == key) finish() }
            }
            if (MedicineAlarmNotification.withdrawnSince(key, rangAtMs)) {
                finish()
                return
            }
        }
        lifecycleScope.launch {
            val expires = intent.getLongExtra(MedicineAlarmNotification.EXTRA_EXPIRES, System.currentTimeMillis())
            delay((expires - System.currentTimeMillis()).coerceIn(0, MedicineAlarmNotification.RING_MS))
            // Only the page goes when the minute is up, never the notification under the dose's tag.
            // The ring takes itself down then (setTimeoutAfter), and the silent card that takes its
            // place goes up under that same tag: a cancel from here — which comes late whenever the
            // phone slept through part of this wait — would take the card down, and nothing would
            // bring the dose back for an hour.
            finish()
        }
        val rangAt = Instant.ofEpochMilli(rangAtMs).atZone(ZoneId.systemDefault())
        setContent {
            PwnFitTheme(isSystemInDarkTheme()) {
                PwnWindow(PwnGround.NIGHT) {
                    MedicineAlarmPage(
                        hour = clockText(rangAt.hour * 60 + rangAt.minute),
                        body = body,
                        onTaken = ::taken,
                        onStop = ::dismiss,
                        onOpen = {
                            // On the tab the dose is on, as the notification's card opens it.
                            startActivity(openAppIntent(this, WidgetRoute.MEDICINE))
                            dismiss()
                        },
                    )
                }
            }
        }
    }

    /**
     * Marks the dose down through the same receiver the notification's own button uses.
     *
     * By broadcast rather than by writing here: this screen finishes in the same breath, and a
     * coroutine started on its lifecycle would be cancelled before the row reached the database.
     */
    private fun taken() {
        intent.getStringExtra(MedicineAlarmNotification.EXTRA_KEY)?.let { key ->
            sendBroadcast(
                Intent(this, MedicineTakenReceiver::class.java)
                    .putExtra(MedicineAlarmNotification.EXTRA_KEY, key),
            )
        }
        finish()
    }

    /** "Stop sound", "Open app" and Back: the person's own answer, which takes the notification with it. */
    private fun dismiss() {
        intent.getStringExtra(MedicineAlarmNotification.EXTRA_KEY)?.let {
            MedicineAlarmNotification.cancel(this, it)
        }
        finish()
    }
}

/**
 * The alarm: a bell that swings while it rings, the hour it rang at, what it is about, and the answers.
 *
 * The rows scroll under the bell when they have to: a split screen or a large font leaves less height
 * than the question and its answers take, and the last of them would otherwise be cut off with no way
 * to reach it.
 */
@Composable
internal fun MedicineAlarmPage(
    hour: String,
    body: String,
    onTaken: () -> Unit,
    onStop: () -> Unit,
    onOpen: () -> Unit,
) {
    MedFrame(
        Modifier,
        hero = {
            PwnHero(
                title = stringResource(R.string.med_reminder_title),
                sub = hour,
                scene = remember { BellScene(rings = true) },
                share = 0.58f,
            )
        },
    ) {
        Text(
            body,
            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        // The answer to the question comes first, and it is the only button here that writes anything
        // down — so it is the tall wide one, which a half-awake thumb finds first.
        Button(
            onClick = onTaken,
            modifier = Modifier.fillMaxWidth().heightIn(min = TAKEN_HEIGHT),
            shape = CircleShape,
        ) {
            Icon(Icons.Outlined.Check, null)
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.med_action_taken), style = MaterialTheme.typography.titleLarge)
        }
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val half = Modifier.weight(1f).fillMaxHeight().heightIn(min = PwnDimensions.mediumButtonHeight)
            PwnOutlinedButton(onClick = onStop, modifier = half, contentPadding = HALF_BUTTON_PADDING) {
                Text(stringResource(R.string.med_alarm_dismiss), textAlign = TextAlign.Center)
            }
            PwnOutlinedButton(onClick = onOpen, modifier = half, contentPadding = HALF_BUTTON_PADDING) {
                Text(stringResource(R.string.med_alarm_open), textAlign = TextAlign.Center)
            }
        }
        Text(
            stringResource(R.string.med_alarm_not_taken),
            Modifier.fillMaxWidth(),
            color = PwnMuted,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
        )
    }
}

private val TAKEN_HEIGHT = 72.dp
