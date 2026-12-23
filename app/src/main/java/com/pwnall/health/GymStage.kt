package com.pwnall.health

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * A workout under way: its drawing on the field, the sheet with what there is to read, and the foot
 * with the buttons a hand reaches for.
 *
 * While a set runs ([falls]) nobody reads: the sheet falls onto the foot and lies there with only its
 * edge showing — [peek] says which set it is — and the drawing has the whole page. A finger pulls the
 * sheet up again, or a tap on its edge; stopping the set brings it back by itself.
 */
@Composable
@Suppress("LongParameterList")
internal fun GymStage(
    title: String,
    onBack: () -> Unit,
    scene: DotScene?,
    foot: @Composable ColumnScope.() -> Unit,
    modifier: Modifier = Modifier,
    sub: String? = null,
    falls: Boolean = false,
    peek: String = "",
    over: (@Composable BoxScope.() -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val page = LocalHeroPage.current
    val density = LocalDensity.current
    val window = LocalWindowInfo.current.containerSize.height
    // The set that starts next falls again, however this one was read.
    var lifted by rememberSaveable(falls) { mutableStateOf(false) }
    val fallen = falls && !lifted && with(density) { window.toDp() } >= SHORTEST_STAGE
    var pageHeight by remember { mutableIntStateOf(0) }
    var footHeight by remember { mutableIntStateOf(0) }
    var edgeHeight by remember { mutableIntStateOf(0) }
    val cap = with(density) { STAGE_CAP.roundToPx() }
    val low = if (pageHeight == 0) 0f else (pageHeight - footHeight - edgeHeight - cap) / window.toFloat()
    val scroll = rememberScrollState()
    val landing = remember { Animatable(0f) }
    var let by remember { mutableIntStateOf(0) }
    LaunchedEffect(fallen, let) {
        val hero = page?.hero ?: return@LaunchedEffect
        if (hero.gone > 0f && (falls || let > 0)) {
            animate(hero.gone, 0f, animationSpec = PwnMotion.spatial()) { now, _ -> hero.gone = now }
        }
    }
    LaunchedEffect(fallen) {
        if (!fallen) return@LaunchedEffect
        scroll.scrollTo(0)
        delay(FALL_MS)
        landing.animateTo(1f, tween(LAND_MS))
        landing.animateTo(0f, PwnMotion.fastSpatial())
    }
    Column(modifier.fillMaxSize().onSizeChanged { pageHeight = it.height }) {
        PwnHero(
            title = title,
            onBack = onBack,
            sub = sub,
            scene = scene,
            share = if (fallen) maxOf(low, STAGE_SHARE) else STAGE_SHARE,
            over = over,
            actions = actions,
        )
        if (falls) {
            SheetEdge(
                peek,
                fallen,
                // At its own height even while the sheet overshoots: how far it falls is told by it.
                Modifier.wrapContentHeight(Alignment.Top, unbounded = true).onSizeChanged { edgeHeight = it.height },
                onLet = { let++ },
            ) { lifted = !it }
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().panelVerticalScroll(scroll).padding(horizontal = GYM_SIDE),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            content()
            Spacer(Modifier.height(4.dp))
        }
        Column(
            Modifier.fillMaxWidth()
                .wrapContentHeight(Alignment.Bottom, unbounded = true)
                .onSizeChanged { footHeight = it.height }
                // What the sheet lands on gives under it for a moment.
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0.5f, 1f)
                    scaleY = 1f - LAND_SQUASH * landing.value
                }
                .padding(start = GYM_SIDE, end = GYM_SIDE, top = 10.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            content = foot,
        )
    }
}

/**
 * The sheet's edge while a set runs: what a finger takes it by. It follows the finger up over the
 * drawing and, let go past a little way, stays up; pulled down it falls again.
 */
@Composable
private fun SheetEdge(
    peek: String,
    fallen: Boolean,
    modifier: Modifier,
    onLet: () -> Unit,
    onFall: (Boolean) -> Unit,
) {
    val page = LocalHeroPage.current
    val slack = with(LocalDensity.current) { PULL_SLACK.toPx() }
    var pulled by remember { mutableFloatStateOf(0f) }
    val drag = rememberDraggableState { by ->
        pulled += by
        page?.hero?.let { it.gone = (it.gone - by).coerceIn(0f, it.range) }
    }
    val state = disclosureState(!fallen)
    Column(
        modifier.fillMaxWidth()
            .draggable(
                drag,
                Orientation.Vertical,
                onDragStarted = { pulled = 0f },
                onDragStopped = { speed ->
                    val up = pulled < -slack || speed < -FLING
                    val down = pulled > slack || speed > FLING
                    if (if (fallen) up else down) onFall(!fallen)
                    onLet()
                },
            )
            .disclosureSemantics(!fallen, state) { onFall(!it) }
            .clickable(onClickLabel = stringResource(R.string.gym_details), role = Role.Button) { onFall(!fallen) }
            .heightIn(min = 60.dp)
            .padding(horizontal = GYM_SIDE),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Top),
    ) {
        Box(
            Modifier.size(width = 40.dp, height = 5.dp)
                .background(MaterialTheme.colorScheme.outlineVariant, CircleShape),
        )
        Text(
            peek,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * The figure in the middle of a stage's rings, and under it what it is a figure of. [spoken] is what a
 * screen reader hears as the stretch changes: the figure turns over every second and is not said.
 */
@Composable
internal fun BoxScope.StageFigure(figure: String, caption: String, spoken: String) {
    Column(
        Modifier.align(Alignment.Center),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            figure,
            Modifier.onField(),
            style = MaterialTheme.typography.displayMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        Text(
            caption,
            Modifier.onField().semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = spoken
            },
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
}

/**
 * The rings of an exercise's sets, [done] of them full and the next one [part] of the way, with
 * [rest] still to go round them. More sets than the field has room for go round again from the first ring.
 */
internal fun setRings(sets: Int, done: Int, part: Float, rest: Float): DotScene {
    val from = done.coerceIn(0, maxOf(sets - 1, 0)) / STAGE_RINGS * STAGE_RINGS
    return SetRingsScene((sets - from).coerceIn(1, STAGE_RINGS), done - from, part, rest)
}

/** One of the quiet buttons in a row at a workout's foot: its sign over its word. */
@Composable
internal fun RowScope.StageControl(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.weight(1f).heightIn(min = 56.dp),
        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 4.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, Modifier.size(24.dp))
            ControlLabel(label, maxSize = MaterialTheme.typography.labelMedium.fontSize)
        }
    }
}

/** A line of a workout's sheet that only says something: its sign on a disc, and [text] under its [name]. */
@Composable
internal fun StageNote(icon: ImageVector, text: String, name: String? = null) {
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PwnDisc(icon)
        Spacer(Modifier.width(14.dp))
        Column {
            name?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PwnMuted) }
            Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
        }
    }
}

/** How much of the window the drawing takes while the sheet stands. */
private const val STAGE_SHARE = 0.5f
private const val STAGE_RINGS = 6

/** As a page's top does, a stage in a lower window gives the drawing up, and there is nothing to fall over. */
private val SHORTEST_STAGE = 560.dp

/** The part of the sheet over its first row, as the page's top lays it. */
private val STAGE_CAP = 20.dp
private val PULL_SLACK = 40.dp
private const val FLING = 900f
private const val FALL_MS = 200L
private const val LAND_MS = 70
private const val LAND_SQUASH = 0.06f
