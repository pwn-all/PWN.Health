package com.pwnall.health

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * The picture for an exercise: the how-to panel's own opening pose where the exercise has a panel,
 * and the drawn set's general illustration where it does not.
 *
 * Each panel is of one exercise and the general set is not, so the thumbnails cut from the panels
 * are what gives each exercise that has one a picture of its own: five barbell rows are told apart
 * by their pictures, which are a way of finding a row rather than decoration.
 *
 * What is left on the general set is walking, running, hiking and the two catch-all rows, each with a
 * picture of its own, and [OTHER_WORKOUT_CODES], which all wear interval training's.
 */
internal fun ActivitySpec.art(): Int = drawn()?.thumb ?: generalArt()

/**
 * [art] at the size a page's top drawing is shown: the same opening pose, cut at 528px so a 200dp
 * drawing is drawn near its own pixels rather than the 44dp thumbnail stretched three times.
 */
internal fun ActivitySpec.heroArt(): Int = drawn()?.hero ?: generalArt()

/**
 * The general drawn set, for the rows that have no how-to panel.
 *
 * `STRENGTH` and `CALISTHENICS` are catalogue rows rather than movements — a session of unspecified
 * lifting is not a thing anyone can be photographed doing — so a general picture is the honest one
 * for them rather than a gap waiting to be filled.
 */
private fun ActivitySpec.generalArt(): Int = when (code) {
    in OTHER_WORKOUT_CODES -> R.drawable.ic_art_running

    "WALK" -> R.drawable.ic_art_steps

    "RUN" -> R.drawable.ic_art_running

    "HIKING" -> R.drawable.ic_art_hiking

    "CALISTHENICS" -> R.drawable.ic_art_bodyweight

    "STRENGTH" -> R.drawable.ic_art_barbell

    // No row in the catalogue lands here, but a when over a String has to end somewhere,
    // and the drawing of sport in general is the honest thing to end it with.
    else -> R.drawable.ic_art_sport
}

/**
 * What has been drawn for an exercise: the wide how-to panel, and the thumbnail cut out of it.
 *
 * One table rather than two, because the thumbnail is made from the panel by
 * [tools/pose-icons.py](tools/pose-icons.py) and a row that had one without the other would be
 * either a panel no list can show or a thumbnail of a drawing that no longer exists.
 *
 * The panel draws the start pose and the end pose side by side, an arrow from the first to the
 * second, and small rings around the joints that are meant to stay where they are — the elbow that
 * should not drift, the back that should not swing. There is not one word on it, and that is the
 * point. The app is read in sixteen languages, so any caption baked into the picture would be
 * legible to one of them and noise to the other fifteen, and would quietly fall out of step the
 * first time a translation was corrected. A ring drawn round an elbow says "this does not move" in
 * all sixteen at once and can never go stale.
 *
 * The panel is a wide, opaque card that carries its own pale background: lay it out at full width
 * and leave it in its own colours, never tinted. The thumbnail is the opposite — one pose lifted
 * off that background, square and transparent, for the places an icon goes.
 *
 * The two pulldowns each get a panel of their own even though the general set has one machine for
 * both of them, because the grip is precisely what a panel is good at showing.
 *
 * A workout of the clock has its panel alone: its picture is the general set's runner.
 *
 * Null is the ordinary answer rather than a fault: some rows are things a diagram cannot help with —
 * running, football, the catch-all rows, and the classes that are a hundred poses each — and a caller
 * is expected to show the general picture and say nothing about it. Walking's stairs, the pool,
 * basketball and yoga have a panel each all the same.
 */
private class Drawn(val panel: Int, val thumb: Int? = null, val hero: Int? = null)

// A lookup table, one row per drawn exercise: its length is the catalogue's, not a procedure's.
@Suppress("CyclomaticComplexMethod", "LongMethod")
private fun ActivitySpec.drawn(): Drawn? = when (code) {
    "LAT_PULLDOWN" -> Drawn(
        R.drawable.ic_howto_lat_pulldown,
        R.drawable.ic_pose_lat_pulldown,
        R.drawable.ic_pose_lat_pulldown_hero,
    )

    "LAT_PULLDOWN_CLOSE" -> Drawn(
        R.drawable.ic_howto_lat_pulldown_close,
        R.drawable.ic_pose_lat_pulldown_close,
        R.drawable.ic_pose_lat_pulldown_close_hero,
    )

    "SEATED_ROW" -> Drawn(
        R.drawable.ic_howto_seated_row,
        R.drawable.ic_pose_seated_row,
        R.drawable.ic_pose_seated_row_hero,
    )

    "TRICEPS_PUSHDOWN" -> Drawn(
        R.drawable.ic_howto_triceps_pushdown,
        R.drawable.ic_pose_triceps_pushdown,
        R.drawable.ic_pose_triceps_pushdown_hero,
    )

    "CHEST_PRESS" -> Drawn(
        R.drawable.ic_howto_chest_press,
        R.drawable.ic_pose_chest_press,
        R.drawable.ic_pose_chest_press_hero,
    )

    "PEC_DECK" -> Drawn(R.drawable.ic_howto_pec_deck, R.drawable.ic_pose_pec_deck, R.drawable.ic_pose_pec_deck_hero)

    "CABLE_CROSSOVER" -> Drawn(
        R.drawable.ic_howto_cable_crossover,
        R.drawable.ic_pose_cable_crossover,
        R.drawable.ic_pose_cable_crossover_hero,
    )

    "SHOULDER_PRESS_MACHINE" -> Drawn(
        R.drawable.ic_howto_shoulder_press_machine,
        R.drawable.ic_pose_shoulder_press_machine,
        R.drawable.ic_pose_shoulder_press_machine_hero,
    )

    "LATERAL_RAISE" -> Drawn(
        R.drawable.ic_howto_lateral_raise,
        R.drawable.ic_pose_lateral_raise,
        R.drawable.ic_pose_lateral_raise_hero,
    )

    "LEG_PRESS" -> Drawn(R.drawable.ic_howto_leg_press, R.drawable.ic_pose_leg_press, R.drawable.ic_pose_leg_press_hero)

    "LEG_EXTENSION" -> Drawn(
        R.drawable.ic_howto_leg_extension,
        R.drawable.ic_pose_leg_extension,
        R.drawable.ic_pose_leg_extension_hero,
    )

    "LEG_CURL" -> Drawn(R.drawable.ic_howto_leg_curl, R.drawable.ic_pose_leg_curl, R.drawable.ic_pose_leg_curl_hero)

    "CALF_RAISE" -> Drawn(
        R.drawable.ic_howto_calf_raise,
        R.drawable.ic_pose_calf_raise,
        R.drawable.ic_pose_calf_raise_hero,
    )

    "HIP_THRUST" -> Drawn(
        R.drawable.ic_howto_hip_thrust,
        R.drawable.ic_pose_hip_thrust,
        R.drawable.ic_pose_hip_thrust_hero,
    )

    "HIP_ABDUCTION" -> Drawn(
        R.drawable.ic_howto_hip_abduction,
        R.drawable.ic_pose_hip_abduction,
        R.drawable.ic_pose_hip_abduction_hero,
    )

    "BACK_EXTENSION" -> Drawn(
        R.drawable.ic_howto_back_extension,
        R.drawable.ic_pose_back_extension,
        R.drawable.ic_pose_back_extension_hero,
    )

    "DEADLIFT" -> Drawn(R.drawable.ic_howto_deadlift, R.drawable.ic_pose_deadlift, R.drawable.ic_pose_deadlift_hero)

    "BENCH_PRESS" -> Drawn(
        R.drawable.ic_howto_bench_press,
        R.drawable.ic_pose_bench_press,
        R.drawable.ic_pose_bench_press_hero,
    )

    "SQUATS" -> Drawn(R.drawable.ic_howto_squats, R.drawable.ic_pose_squats, R.drawable.ic_pose_squats_hero)

    "OVERHEAD_PRESS" -> Drawn(
        R.drawable.ic_howto_overhead_press,
        R.drawable.ic_pose_overhead_press,
        R.drawable.ic_pose_overhead_press_hero,
    )

    "BARBELL_ROW" -> Drawn(
        R.drawable.ic_howto_barbell_row,
        R.drawable.ic_pose_barbell_row,
        R.drawable.ic_pose_barbell_row_hero,
    )

    "PULLUPS" -> Drawn(R.drawable.ic_howto_pullups, R.drawable.ic_pose_pullups, R.drawable.ic_pose_pullups_hero)

    "PUSHUPS" -> Drawn(R.drawable.ic_howto_pushups, R.drawable.ic_pose_pushups, R.drawable.ic_pose_pushups_hero)

    "DIPS" -> Drawn(R.drawable.ic_howto_dips, R.drawable.ic_pose_dips, R.drawable.ic_pose_dips_hero)

    "LUNGES" -> Drawn(R.drawable.ic_howto_lunges, R.drawable.ic_pose_lunges, R.drawable.ic_pose_lunges_hero)

    "BICEPS_CURL" -> Drawn(
        R.drawable.ic_howto_biceps_curl,
        R.drawable.ic_pose_biceps_curl,
        R.drawable.ic_pose_biceps_curl_hero,
    )

    "TRICEPS_DUMBBELL" -> Drawn(
        R.drawable.ic_howto_triceps_dumbbell,
        R.drawable.ic_pose_triceps_dumbbell,
        R.drawable.ic_pose_triceps_dumbbell_hero,
    )

    "TRICEPS_BODY" -> Drawn(
        R.drawable.ic_howto_triceps_body,
        R.drawable.ic_pose_triceps_body,
        R.drawable.ic_pose_triceps_body_hero,
    )

    "ABS" -> Drawn(R.drawable.ic_howto_abs, R.drawable.ic_pose_abs, R.drawable.ic_pose_abs_hero)

    "PLANK" -> Drawn(R.drawable.ic_howto_plank, R.drawable.ic_pose_plank, R.drawable.ic_pose_plank_hero)

    "BURPEES" -> Drawn(R.drawable.ic_howto_burpees, R.drawable.ic_pose_burpees, R.drawable.ic_pose_burpees_hero)

    "JUMPING_JACKS" -> Drawn(
        R.drawable.ic_howto_jumping_jacks,
        R.drawable.ic_pose_jumping_jacks,
        R.drawable.ic_pose_jumping_jacks_hero,
    )

    "JUMP_ROPE" -> Drawn(R.drawable.ic_howto_jump_rope, R.drawable.ic_pose_jump_rope, R.drawable.ic_pose_jump_rope_hero)

    "ROWING_MACHINE" -> Drawn(R.drawable.ic_howto_rowing_machine)

    "BAR_LEG_RAISE" -> Drawn(
        R.drawable.ic_howto_bar_leg_raise,
        R.drawable.ic_pose_bar_leg_raise,
        R.drawable.ic_pose_bar_leg_raise_hero,
    )

    "BICYCLE_CRUNCH" -> Drawn(
        R.drawable.ic_howto_bicycle_crunch,
        R.drawable.ic_pose_bicycle_crunch,
        R.drawable.ic_pose_bicycle_crunch_hero,
    )

    "HIP_ADDUCTION" -> Drawn(
        R.drawable.ic_howto_hip_adduction,
        R.drawable.ic_pose_hip_adduction,
        R.drawable.ic_pose_hip_adduction_hero,
    )

    "REVERSE_FLY" -> Drawn(
        R.drawable.ic_howto_reverse_fly,
        R.drawable.ic_pose_reverse_fly,
        R.drawable.ic_pose_reverse_fly_hero,
    )

    "STAIRS" -> Drawn(
        R.drawable.ic_howto_stairs,
        R.drawable.ic_pose_stairs,
        R.drawable.ic_pose_stairs_hero,
    )

    "SWIMMING" -> Drawn(R.drawable.ic_howto_swimming)

    "BASKETBALL" -> Drawn(R.drawable.ic_howto_basketball)

    "YOGA" -> Drawn(R.drawable.ic_howto_yoga)

    else -> null
}

/** The wide instructional panel for an exercise, where one has been drawn. */
internal fun ActivitySpec.howTo(): Int? = drawn()?.panel

internal fun Muscle.labelRes(): Int = when (this) {
    Muscle.CHEST -> R.string.muscle_chest
    Muscle.BACK -> R.string.muscle_back
    Muscle.SHOULDERS -> R.string.muscle_shoulders
    Muscle.ARMS -> R.string.muscle_arms
    Muscle.CORE -> R.string.muscle_core
    Muscle.GLUTES -> R.string.muscle_glutes
    Muscle.LEGS -> R.string.muscle_legs
}

/** An exercise by name and what it works beside it, as a rail of pills that scrolls when there are more than fit. */
@Composable
internal fun MuscleTitleRow(title: String, muscles: Set<Muscle>, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium)
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Muscle.entries.filter { it in muscles }.forEach { muscle ->
                Text(
                    stringResource(muscle.labelRes()),
                    Modifier.background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * One muscle group's mask on one view, as a polygon in the picture's own 0..1 space.
 *
 * [mirrored] draws the twin across the figure's own axis, which every plate here is centred on:
 * the two arms are one shape written once, and they cannot drift apart.
 */
private class MusclePatch(val group: Muscle, val mirrored: Boolean, vararg pts: Float) {
    val points: List<Offset> = pts.toList().chunked(2).map { Offset(it[0], it[1]) }
}

/**
 * The front plate: deltoids, pectorals, the arm down to the wrist, the abdominal wall, and the
 * thigh and shin of each leg. The back muscles and the glutes have no patch here, because they are
 * not in this view and lighting the nearest thing that is would be a lie about the picture.
 */
private val BODY_FRONT = listOf(
    MusclePatch(
        Muscle.SHOULDERS, true,
        0.215f, 0.048f, 0.285f, 0.062f, 0.322f, 0.100f, 0.318f, 0.152f,
        0.262f, 0.190f, 0.178f, 0.184f, 0.140f, 0.140f, 0.150f, 0.085f,
    ),
    MusclePatch(
        Muscle.CHEST, true,
        0.500f, 0.052f, 0.380f, 0.060f, 0.322f, 0.092f, 0.310f, 0.140f,
        0.358f, 0.180f, 0.440f, 0.200f, 0.500f, 0.192f,
    ),
    // One patch from the shoulder to the wrist, not an upper arm and a forearm: the seam between
    // two of them falls across the elbow, and a mask with a notch in it reads as a mistake in the
    // picture rather than as a boundary.
    MusclePatch(
        Muscle.ARMS, true,
        0.300f, 0.166f, 0.292f, 0.222f, 0.278f, 0.280f, 0.256f, 0.336f,
        0.232f, 0.392f, 0.172f, 0.418f, 0.104f, 0.390f, 0.058f, 0.326f,
        0.066f, 0.258f, 0.100f, 0.208f, 0.156f, 0.194f,
    ),
    MusclePatch(
        Muscle.CORE, false,
        0.400f, 0.180f, 0.600f, 0.180f, 0.622f, 0.240f, 0.610f, 0.300f,
        0.560f, 0.342f, 0.500f, 0.356f, 0.440f, 0.342f, 0.390f, 0.300f, 0.378f, 0.240f,
    ),
    MusclePatch(
        Muscle.LEGS, true,
        0.280f, 0.360f, 0.430f, 0.350f, 0.470f, 0.420f, 0.470f, 0.500f,
        0.450f, 0.570f, 0.410f, 0.612f, 0.350f, 0.602f, 0.300f, 0.530f, 0.270f, 0.440f,
    ),
    MusclePatch(
        Muscle.LEGS, true,
        0.300f, 0.630f, 0.410f, 0.630f, 0.430f, 0.692f, 0.418f, 0.758f,
        0.386f, 0.822f, 0.340f, 0.828f, 0.310f, 0.762f, 0.292f, 0.688f,
    ),
)

/**
 * The back plate: rear deltoids, the trapezius and latissimus sheet, the triceps and forearm, the
 * glutes, and the hamstring and calf of each leg. The chest and the abdominal wall are not in this
 * view and have no patch in it.
 */
private val BODY_BACK = listOf(
    MusclePatch(
        Muscle.SHOULDERS, true,
        0.218f, 0.046f, 0.288f, 0.060f, 0.326f, 0.100f, 0.322f, 0.152f,
        0.266f, 0.188f, 0.180f, 0.182f, 0.142f, 0.138f, 0.152f, 0.082f,
    ),
    MusclePatch(
        Muscle.BACK, false,
        0.500f, 0.022f, 0.588f, 0.040f, 0.648f, 0.086f, 0.686f, 0.150f,
        0.698f, 0.212f, 0.658f, 0.268f, 0.575f, 0.288f, 0.500f, 0.294f,
        0.425f, 0.288f, 0.342f, 0.268f, 0.302f, 0.212f, 0.314f, 0.150f,
        0.352f, 0.086f, 0.412f, 0.040f,
    ),
    MusclePatch(
        Muscle.ARMS, true,
        0.304f, 0.164f, 0.296f, 0.220f, 0.282f, 0.274f, 0.260f, 0.324f,
        0.236f, 0.376f, 0.178f, 0.402f, 0.110f, 0.376f, 0.068f, 0.314f,
        0.076f, 0.250f, 0.108f, 0.202f, 0.158f, 0.192f,
    ),
    MusclePatch(
        Muscle.GLUTES, false,
        0.322f, 0.298f, 0.420f, 0.288f, 0.500f, 0.292f, 0.580f, 0.288f,
        0.678f, 0.298f, 0.700f, 0.352f, 0.664f, 0.408f, 0.580f, 0.430f,
        0.500f, 0.426f, 0.420f, 0.430f, 0.336f, 0.408f, 0.300f, 0.352f,
    ),
    MusclePatch(
        Muscle.LEGS, true,
        0.302f, 0.442f, 0.428f, 0.436f, 0.462f, 0.490f, 0.458f, 0.550f,
        0.428f, 0.598f, 0.372f, 0.610f, 0.320f, 0.574f, 0.294f, 0.502f,
    ),
    MusclePatch(
        Muscle.LEGS, true,
        0.306f, 0.618f, 0.424f, 0.618f, 0.448f, 0.680f, 0.440f, 0.750f,
        0.402f, 0.808f, 0.350f, 0.800f, 0.318f, 0.734f, 0.300f, 0.664f,
    ),
)

/** Whether one of [groups] is at ([x], [y]) of a plate, both 0 to 1. */
internal fun muscleAt(front: Boolean, x: Float, y: Float, groups: Set<Muscle>): Boolean =
    (if (front) BODY_FRONT else BODY_BACK).any { patch ->
        patch.group in groups && (inside(patch.points, x, y) || (patch.mirrored && inside(patch.points, 1 - x, y)))
    }

/** And how strongly it is still there. Faded, not deleted — the body has to stay a body. */
internal const val MUSCLE_IDLE_ALPHA = 0.42f

/**
 * Which photographed plate a profile is drawn on: a woman's for a female profile, a man's for
 * anything else — including no answer, since the man's plate is the one the catalogue was drawn on.
 */
internal fun bodyPlateRes(sex: String, isFront: Boolean): Int {
    val woman = sex == "FEMALE"
    return when {
        woman && isFront -> R.drawable.ic_body_woman_front
        woman -> R.drawable.ic_body_woman_back
        isFront -> R.drawable.ic_body_man_front
        else -> R.drawable.ic_body_man_back
    }
}

/**
 * How a crop of a plate sits in a frame: fitted rather than stretched, and centred.
 *
 * [source] is in the image's own pixels. [place] and [unplace] work for any point of the plate's
 * 0..1 space and past it, so a stroke that runs off the plate maps outside the image rather than
 * onto its edge.
 */
internal class PlateFit(val source: Rect, val imageWidth: Float, val imageHeight: Float, frame: Size) {
    // An anatomical plate that does not keep its proportions is a picture of a different body.
    val scale = minOf(frame.width / source.width, frame.height / source.height)
    val drawn = Size(source.width * scale, source.height * scale)
    val origin = Offset((frame.width - drawn.width) / 2f, (frame.height - drawn.height) / 2f)

    fun place(point: Offset) = Offset(
        origin.x + (point.x * imageWidth - source.left) * scale,
        origin.y + (point.y * imageHeight - source.top) * scale,
    )

    /** The inverse of [place]: a point of the frame, back in the plate's 0..1 space. */
    fun unplace(point: Offset) = Offset(
        ((point.x - origin.x) / scale + source.left) / imageWidth,
        ((point.y - origin.y) / scale + source.top) / imageHeight,
    )
}

/** A closed straight-edged mask through its own corners. No smoothing: these are regions, not organs. */
internal fun polygon(points: List<Offset>): Path = Path().apply {
    moveTo(points[0].x, points[0].y)
    points.drop(1).forEach { lineTo(it.x, it.y) }
    close()
}

/** The picker row: the drawing, the name, what it works, and a yellow tick on the one chosen. */
@Composable
internal fun ActivityRow(spec: ActivitySpec, selected: Boolean, onClick: () -> Unit) = ExerciseRow(
    spec,
    stringResource(spec.titleRes),
    spec.musclesLine().ifBlank { "${spec.met} MET" },
    // The tick is silent to a screen reader; selected is what says the row is chosen.
    Modifier.semantics { this.selected = selected },
    onClick = onClick,
) {
    if (selected) ChosenTick()
}
