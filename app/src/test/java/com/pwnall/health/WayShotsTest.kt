package com.pwnall.health

import android.content.Context
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.core.graphics.createBitmap
import com.pwnall.health.ScreenShots.Themed
import com.pwnall.health.ScreenShots.shoot
import kotlinx.coroutines.flow.first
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

/** The states of the walk and device pages the navigation alone does not reach. Runs only with -Pscreens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "ru-w411dp-h880dp-xhdpi", application = android.app.Application::class)
class WayShotsTest {
    private val compose = createComposeRule()

    @get:Rule val rules: TestRule = ScreenShots.hosted(compose)

    private fun settle(ms: Int) = repeat(ms / 50) {
        Thread.sleep(8)
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(50)
    }

    private fun tap(words: Int) {
        val said = RuntimeEnvironment.getApplication().getString(words)
        compose.onAllNodes(hasContentDescription(said) or hasText(said)).onFirst().performClick()
        settle(2_500)
    }

    private fun scroll() {
        compose.onRoot().performTouchInput {
            swipe(Offset(centerX, height * 0.9f), Offset(centerX, height * 0.1f), 300)
        }
        settle(1_500)
    }

    private val near = listOf(
        DirectDevice("11:22", "Mi Scale 2", DirectDeviceKind.SCALE, advertisementOnly = true),
        DirectDevice("8B:41", "BLESmart_00000116", DirectDeviceKind.BLOOD_PRESSURE),
        DirectDevice("C2:9D", "Polar H10", DirectDeviceKind.HEART_RATE),
        DirectDevice("A0:77", "Contour Next One", DirectDeviceKind.GLUCOSE_METER),
        DirectDevice("5E:10", "R02_4C1A", DirectDeviceKind.COLMI_RING),
        DirectDevice("F1:33", "KICKR CORE", DirectDeviceKind.FITNESS_MACHINE),
    )

    @Composable
    private fun Near(group: DeviceGroup?, devices: List<DirectDevice>, scanning: Boolean) = DeviceListPage(
        title = "Bluetooth",
        devices = devices,
        scanning = scanning,
        near = nearbyWords(devices.size, scanning),
        linked = "C2:9D",
        asked = group,
        onBack = {},
        onOpen = {},
        notice = null,
        banner = {},
        foot = { Button({}, Modifier.fillMaxWidth()) { Text("Остановить поиск") } },
        help = {},
    )

    @Composable
    private fun One(device: DirectDevice, pair: PairState, figure: String?, state: Int) = DevicePage(
        top = {
            val said = RuntimeEnvironment.getApplication().getString(state)
            DeviceHero(device.name, device.kind, pair, figure, said, {}, null)
        },
        foot = { Button({}, Modifier.fillMaxWidth()) { Text("Подключить") } },
    ) { if (figure == null) DeviceSends(device.kind) }

    @Composable
    private fun Page(page: String, profile: UserProfile, walk: Long) =
        PwnSection(if (page == "track" || page == "walk") PwnGround.SLATE else PwnGround.AZURE) {
            PwnPage(Modifier) {
                when (page) {
                    "track" -> TrackScreen(Modifier, profile, {}, {})
                    "walk" -> WalkScreen(Modifier, profile, walk) {}
                    "devices" -> Near(null, near, scanning = true)
                    "devices-asked" -> Near(DeviceGroup.VITAL, near, scanning = false)
                    "devices-none" -> Near(null, emptyList(), scanning = true)
                    "device" -> One(near[1], PairState.APART, null, R.string.device_state_nearby)
                    "device-waits" -> One(near[1], PairState.WAITING, null, R.string.device_state_waiting)
                    "device-fails" -> One(near[1], PairState.FAILED, null, R.string.device_state_failed)
                    "device-reads" -> One(near[1], PairState.TOGETHER, "118/76", R.string.device_state_received)
                }
            }
        }

    /** The longest walk of the record again, today, with a run and two stops on it and three photographs. */
    private suspend fun eventful(app: Context): TrackEntity {
        val dao = StepsDb.get(app).dao()
        val plain = dao.tracks().first().maxBy { it.distanceMeters }
        val later = 20 * 60 * 60_000L
        val walk = plain.copy(id = 0, startedAt = plain.startedAt + later, endedAt = plain.endedAt?.plus(later))
        val id = dao.insertTrack(walk)
        val points = dao.trackPointsNow(plain.id).mapIndexed { index, point ->
            val movement = when (index) {
                in 60..64, in 170..176 -> RouteMovement.STOPPED
                in 100..150 -> RouteMovement.RUNNING
                else -> RouteMovement.WALKING
            }
            point.copy(id = 0, trackId = id, timestamp = point.timestamp + later, movementType = movement.name)
        }
        dao.insertPoints(points)
        val dir = File(app.filesDir, WALK_PHOTO_DIR).apply { mkdirs() }
        listOf(30, 125, 200).forEach { index ->
            val at = points[index]
            val file = "${at.timestamp}.jpg"
            createBitmap(400, 300).apply { eraseColor(0xFF6B8E5A.toInt() + index * 0x1000) }.let { picture ->
                File(dir, file).outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 80, it) }
            }
            dao.saveTrackPhoto(
                TrackPhotoEntity(
                    trackId = id,
                    takenAt = at.timestamp,
                    file = file,
                    lat = at.lat,
                    lon = at.lon,
                    bearingDeg = index * 2f,
                ),
            )
        }
        return walk.copy(id = id)
    }

    private fun shots(dark: Boolean, prefix: String) {
        val dir = ScreenShots.shotsDir()
        val app = RuntimeEnvironment.getApplication()
        runBlocking { DemoRecord.fill(StepsDb.get(app), app.resources, "FEMALE") }
        val profile = DemoRecord.profile("FEMALE")
        val walk = runBlocking { eventful(app) }
        var page by mutableStateOf("track")
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Themed(dark = dark) {
                PwnStage {
                    // What the app's own frame gives every page: its text, light on dark by night.
                    Surface(color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground) {
                        key(page) { Page(page, profile, walk.id) }
                    }
                }
            }
        }
        settle(4_000)
        compose.shoot(dir, "$prefix-track")
        tap(R.string.track_map_expand)
        compose.shoot(dir, "$prefix-track-whole")
        tap(R.string.track_map_close)
        tap(R.string.track_info_title)
        compose.shoot(dir, "$prefix-track-info")
        scroll()
        compose.shoot(dir, "$prefix-track-info-low")
        repeat(3) { scroll() }
        compose.shoot(dir, "$prefix-track-info-end")
        tap(R.string.common_back)
        tap(R.string.track_history)
        settle(3_000)
        compose.shoot(dir, "$prefix-track-saved")
        page = "walk"
        settle(6_000)
        compose.shoot(dir, "$prefix-walk")
        repeat(3) { scroll() }
        compose.shoot(dir, "$prefix-walk-end")
        tap(R.string.track_map_flat)
        compose.shoot(dir, "$prefix-walk-flat")
        tap(R.string.track_map_tilted)
        tap(R.string.walk_fly)
        settle(3_000)
        compose.shoot(dir, "$prefix-walk-fly")
        listOf(
            "devices",
            "devices-asked",
            "devices-none",
            "device",
            "device-waits",
            "device-fails",
            "device-reads",
        ).forEach {
            page = it
            settle(2_500)
            compose.shoot(dir, "$prefix-$it")
        }
    }

    @Test fun light() = shots(dark = false, prefix = "way-light")

    @Test
    @Config(qualifiers = "ru-w411dp-h880dp-night-xhdpi")
    fun dark() = shots(dark = true, prefix = "way-dark")

    @Test
    @Config(qualifiers = "ru-w360dp-h640dp-xhdpi")
    fun small() = shots(dark = false, prefix = "way-small")

    @Test
    @Config(qualifiers = "ar-ldrtl-w411dp-h880dp-xhdpi")
    fun mirrored() = shots(dark = false, prefix = "way-mirrored")

    @Test
    fun large() {
        RuntimeEnvironment.setFontScale(2f)
        shots(dark = false, prefix = "way-large")
    }
}
