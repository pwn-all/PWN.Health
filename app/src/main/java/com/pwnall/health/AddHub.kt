package com.pwnall.health

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One of the four things that take a page to write down: its section's colour, its picture and where it goes. */
private class AddTile(
    val ground: PwnGround,
    val icon: ImageVector,
    val title: Int,
    val body: Int,
    val onClick: () -> Unit,
)

/** One of the things written down in a tap or two. */
internal class QuickAdd(val ground: PwnGround, val icon: ImageVector, val title: Int, val onClick: () -> Unit)

/**
 * What can be written down: the four that take a page as tiles in their sections' own colours, and
 * under them everything that takes a tap. [quick] is what this person is offered, a thing their
 * profile has no place for already left out.
 */
@Composable
internal fun AddHub(
    modifier: Modifier,
    day: String?,
    onMeal: () -> Unit,
    onWorkout: () -> Unit,
    onTrack: () -> Unit,
    onMeasurement: () -> Unit,
    quick: List<QuickAdd>,
    scroll: ScrollState,
) {
    val tiles = listOf(
        AddTile(PwnGround.TEAL, Icons.Outlined.Restaurant, R.string.add_meal, R.string.add_meal_body, onMeal),
        AddTile(
            PwnGround.CORAL,
            Icons.Outlined.FitnessCenter,
            R.string.add_workout,
            R.string.add_workout_body,
            onWorkout,
        ),
        AddTile(PwnGround.SLATE, Icons.Outlined.Route, R.string.add_walk_route, R.string.add_walk_route_body, onTrack),
        AddTile(
            PwnGround.BLUE,
            Icons.Outlined.MonitorHeart,
            R.string.add_measurement,
            R.string.add_measurement_body,
            onMeasurement,
        ),
    )
    FormPage(
        title = stringResource(R.string.add_sheet_title),
        modifier = modifier,
        sub = otherDayText(day) ?: stringResource(R.string.add_sheet_subtitle),
        scroll = scroll,
    ) {
        // Fewer across where the words are set large: they would break in the middle.
        val large = LocalDensity.current.fontScale > LARGE_WORDS
        TileGrid(tiles.size, if (large) 1 else 2) { BigTile(tiles[it]) }
        FormHeading(stringResource(R.string.add_quick))
        TileGrid(quick.size, if (large) 2 else 4) { SmallTile(quick[it]) }
        DataNoteLink(R.string.add_local_body)
    }
}

/** [count] tiles laid [columns] across, each row as tall as its tallest, a short last row keeping their width. */
@Composable
internal fun TileGrid(count: Int, columns: Int, tile: @Composable (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (first in 0 until count step columns) {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (index in first until first + columns) {
                    Box(Modifier.weight(1f).fillMaxHeight()) { if (index < count) tile(index) }
                }
            }
        }
    }
}

@Composable
private fun BigTile(tile: AddTile) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = tile.onClick,
        modifier = Modifier.fillMaxSize().semantics { role = Role.Button },
        shape = rememberPressedShape(interaction, PwnCorners.extraLarge, PwnCorners.largeIncreased),
        color = groundColor(tile.ground),
        contentColor = Color.White,
        interactionSource = interaction,
    ) {
        Column(Modifier.heightIn(min = 112.dp).padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Icon(tile.icon, null, Modifier.size(26.dp))
            Column(Modifier.padding(top = 12.dp)) {
                Text(
                    stringResource(tile.title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(stringResource(tile.body), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun SmallTile(tile: QuickAdd) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = tile.onClick,
        modifier = Modifier.fillMaxSize().semantics { role = Role.Button },
        shape = rememberPressedShape(interaction, PwnCorners.largeIncreased),
        color = PwnSurfaceElevated,
        interactionSource = interaction,
    ) {
        Column(
            Modifier.heightIn(min = 82.dp).padding(horizontal = 4.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        ) {
            PwnSection(tile.ground) {
                Icon(tile.icon, null, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.primary)
            }
            val name = stringResource(tile.title)
            // One word is made smaller rather than broken.
            val words = ' ' in name
            Text(
                name,
                style = MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.Center,
                softWrap = words,
                maxLines = if (words) 2 else 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 12.sp, stepSize = 0.5.sp),
            )
        }
    }
}
