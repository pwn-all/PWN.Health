package com.pwnall.health

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * What the top of one page says to the field behind it: which drawing it wants, on which ground,
 * between which lines, and where its words are.
 */
@Stable
internal class HeroState(ground: PwnGround, scrolled: MutableFloatState) {
    /** The home page changes it with the figure it shows. */
    var ground by mutableStateOf(ground)
    var scene: DotScene? = null
        private set

    /** Raised with every change the field has to know of. */
    var version = 0
        private set
    val words = HashMap<Any, FloatArray>()
    var stage: DotStage? = null

    /** In pixels of the window: where the title's words end, and where the sheet rests when nothing is scrolled. */
    var roof = 0f
        private set
    var floor = 0f
        private set

    /** Where the sheet's edge is now, and how far it still is from there while the page comes on. */
    var edge by mutableFloatStateOf(0f)
        private set
    var slide by mutableFloatStateOf(0f)

    /** How much of the page's own words and rows is seen yet. */
    var shown by mutableFloatStateOf(1f)
    private var arrived = false

    /** How far the sheet has been scrolled up over the field, out of [range]; [laid] as the page was last measured. */
    var gone by scrolled
    var laid = 0f
        private set
    var range = 0f
        private set

    fun draw(next: DotScene?) {
        scene = next
        changed()
    }

    /** The page has been measured: [height] is where its sheet begins now, [floor] where it rests. */
    fun lay(roof: Float, floor: Float, height: Float, range: Float) {
        this.range = range
        laid = gone
        edge = height
        if (!arrived) {
            arrived = true
            val from = stage?.lastEdge ?: Float.NaN
            if (!from.isNaN()) {
                slide = from - height
                shown = 0f
            }
        }
        if (roof == this.roof && floor == this.floor) return
        this.roof = roof
        this.floor = floor
        changed()
    }

    fun say(key: Any, at: FloatArray) {
        if (words[key]?.contentEquals(at) == true) return
        words[key] = at
        changed()
    }

    fun unsay(key: Any) {
        if (words.remove(key) != null) changed()
    }

    private fun changed() {
        version++
        stage?.ask()
    }
}

/** The top of the page being composed, for what stands on its field; null outside of one. */
internal val LocalHero = compositionLocalOf<HeroState?> { null }

/**
 * The page a [PwnHero] belongs to: its sheet, and the scroll that carries the sheet over the field. The sheet
 * rises only for rows it still hides: one whose rows all fit stands still, and none leaves bare sheet under them.
 */
@Stable
internal class HeroPage(val stage: DotStage?) : NestedScrollConnection {
    var hero by mutableStateOf<HeroState?>(null)

    /** How far a back gesture has drawn the sheet down, 0 to 1. */
    val back = Animatable(0f)

    /** The page's own scrolls ([RegisterPanelScroll]). A wheel or a list inside the page is none of them. */
    val scrolls = mutableStateListOf<ScrollableState>()

    /** Whether the sheet stands higher than its rows need: they have become fewer since it was raised. */
    val loose: Boolean
        get() = (hero?.gone ?: 0f) > 0f && scrolls.isNotEmpty() &&
            scrolls.none { it.isScrollInProgress || it.hidden() > 0f }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        val hero = hero ?: return Offset.Zero
        val hidden = scrolls.filter { it.isScrollInProgress }.maxOfOrNull { it.hidden() } ?: return Offset.Zero
        if (available.y >= 0f) return Offset.Zero
        val before = hero.gone
        // What it has risen by since the rows were measured is not in their count yet.
        val left = (hidden - (before - hero.laid)).coerceIn(0f, (hero.range - before).coerceAtLeast(0f))
        hero.gone = before + (-available.y).coerceAtMost(left)
        return Offset(0f, before - hero.gone)
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        val hero = hero ?: return Offset.Zero
        if (available.y <= 0f || scrolls.none { it.isScrollInProgress }) return Offset.Zero
        val before = hero.gone
        hero.gone = (before - available.y).coerceAtLeast(0f)
        return Offset(0f, before - hero.gone)
    }
}

/** How much more there is of a scroll's rows than it shows, in pixels: all of it for a list not seen whole. */
private fun ScrollableState.hidden(): Float = when {
    this is ScrollState -> maxValue.toFloat()

    !canScrollForward && !canScrollBackward -> 0f

    this is LazyListState -> layoutInfo.run {
        val rows = visibleItemsInfo
        val room = viewportEndOffset - afterContentPadding
        rows.maxOfOrNull { it.offset + it.size }.hidden(rows.firstOrNull()?.offset, room, rows.size < totalItemsCount)
    }

    this is LazyGridState -> layoutInfo.run {
        val rows = visibleItemsInfo
        val room = viewportEndOffset - afterContentPadding
        val foot = rows.maxOfOrNull { it.offset.y + it.size.height }
        foot.hidden(rows.firstOrNull()?.offset?.y, room, rows.size < totalItemsCount)
    }

    else -> Float.MAX_VALUE
}

/** The same for rows from [head] to this in a [room]: all there is while there are [more] than are laid out. */
private fun Int?.hidden(head: Int?, room: Int, more: Boolean): Float =
    if (this == null || head == null || more) Float.MAX_VALUE else (this - head - room).coerceAtLeast(0).toFloat()

internal val LocalHeroPage = compositionLocalOf<HeroPage?> { null }

/** The room the status bar takes at the top of a page that runs under it. */
internal val LocalPageTop = compositionLocalOf { 0.dp }

/**
 * A page over the field: the sheet its rows stand on, with the title above it on the ground. The
 * page puts a [PwnHero] (or a [PwnTopBar], which is one) first and its scroll under it; the rest is
 * done here — the scroll takes the sheet up over the drawing first, and the sheet sets off from
 * where the last page's sheet stood.
 *
 * A page with no hero gets a plain sheet over the whole window.
 */
@Composable
internal fun PwnPage(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val stage = LocalDotStage.current
    val page = remember(stage) { HeroPage(stage) }
    val outer = LocalHeroPage.current
    val sheet = MaterialTheme.colorScheme.background
    Box(
        modifier.fillMaxSize().nestedScroll(page).drawBehind {
            // A page inside a page draws its own sheet; the outer one has no hero while it stands.
            val hero = page.hero
            if (hero == null) {
                if (outer == null && stage?.hero == null) drawRect(sheet)
            } else {
                drawSheet(hero.edge + hero.slide + page.back.value * BACK_TRAVEL.toPx(), sheet)
            }
        },
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                alpha = page.hero?.shown ?: 1f
                translationY = (page.hero?.slide ?: 0f) + page.back.value * BACK_TRAVEL.toPx()
            },
        ) {
            CompositionLocalProvider(
                LocalHeroPage provides page,
                LocalContentColor provides MaterialTheme.colorScheme.onBackground,
                content = content,
            )
        }
    }
}

/** The sheet: from its rounded edge down past the foot of the window. */
private fun DrawScope.drawSheet(edge: Float, color: Color) {
    val corner = SHEET_CORNER.toPx()
    if (edge >= size.height) return
    drawRoundRect(
        color,
        topLeft = Offset(0f, edge),
        size = Size(size.width, size.height - edge + corner * 2),
        cornerRadius = CornerRadius(corner),
    )
}

/**
 * The top of a page: its title on the ground, what is drawn on the field under it, and the edge of
 * the sheet. [share] is how much of the window it takes before anything is scrolled; a window too
 * short for a drawing, a keyboard or a page standing outside a [PwnPage] gets the title alone.
 *
 * [below] stands under the title, over the field — a large figure, the choice of what is drawn.
 * [over] is laid on the drawing itself, in a box from the title's foot to the sheet's edge.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
@Suppress("LongParameterList")
internal fun PwnHero(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    sub: String? = null,
    scene: DotScene? = null,
    share: Float = if (scene == null) 0f else SCENE_SHARE,
    below: (@Composable ColumnScope.() -> Unit)? = null,
    over: (@Composable BoxScope.() -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
) {
    val ground = LocalPwnGround.current
    val page = LocalHeroPage.current
    val stage = LocalDotStage.current.takeIf { page != null }
    // Kept with the page's own scroll: a page come back to where it was left stands under a sheet
    // that is where it was left too.
    val scrolled = rememberSaveable(saver = SCROLLED) { mutableFloatStateOf(0f) }
    val hero = remember(page) { HeroState(ground, scrolled).also { it.stage = stage } }
    HeroEntrance(hero, page, stage)
    SideEffect {
        hero.ground = ground
        if (hero.scene !== scene) hero.draw(scene)
    }

    val window = windowHeight()
    val open = heroFits() && !WindowInsets.isImeVisible
    val rests = if (open) share else 0f
    val stands by animateFloatAsState(rests, PwnMotion.spatial(), label = "sheet")
    val top = if (page != null) LocalPageTop.current else 0.dp
    val plain = groundColor(ground)
    val sheet = MaterialTheme.colorScheme.background
    CompositionLocalProvider(LocalHero provides hero) {
        OnGround {
            Layout(
                content = {
                    HeroBar(title, sub, onBack, Modifier.padding(top = top), actions)
                    Column(Modifier.padding(horizontal = HERO_SIDE).fillMaxWidth()) { if (open) below?.invoke(this) }
                    Box(Modifier.fillMaxWidth()) { if (open) over?.invoke(this) }
                },
                modifier = modifier.fillMaxWidth().drawWithContent {
                    val edge = size.height - SHEET_CAP.toPx()
                    // Outside of a page there is no one else to draw the ground and the sheet's edge.
                    if (page == null) {
                        drawRect(plain)
                        drawSheet(edge, sheet)
                    }
                    // The sheet goes over the words as it is scrolled up. Only its edge cuts them:
                    // while the page comes on, the title stands above the page's own top.
                    clipRect(top = -size.height * 2, bottom = edge) { this@drawWithContent.drawContent() }
                },
            ) { measurables, constraints ->
                val loose = constraints.copy(minWidth = 0, minHeight = 0, maxHeight = Constraints.Infinity)
                val bar = measurables[0].measure(loose)
                val under = measurables[1].measure(loose)
                val words = bar.height + under.height
                fun reach(share: Float) = maxOf((window * share).roundToPx(), words)
                val floor = reach(rests)
                val now = reach(stands)
                val overlay = measurables[2].measure(Constraints.fixed(constraints.maxWidth, floor - words))
                val range = now - bar.height
                val edge = now - hero.gone.roundToInt().coerceIn(0, range)
                hero.lay(words.toFloat(), floor.toFloat(), edge.toFloat(), range.toFloat())
                layout(constraints.maxWidth, edge + SHEET_CAP.roundToPx()) {
                    // The page moves with its sheet while it comes on; the words on the field do not.
                    bar.placeRelativeWithLayer(0, 0) { translationY = -hero.slide }
                    under.placeRelativeWithLayer(0, bar.height) { translationY = -hero.slide }
                    overlay.placeRelativeWithLayer(0, words) { translationY = -hero.slide }
                }
            }
        }
    }
}

/**
 * Whether a page's drawing has a place here at all: not in a window too short for one, nor outside of a
 * [PwnPage]. What is on the drawing and nowhere else then has to stand among the page's rows.
 */
@Composable
internal fun heroFits(): Boolean = LocalHeroPage.current != null && windowHeight() >= SHORTEST_WINDOW

@Composable
internal fun windowHeight(): Dp = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }

private val SCROLLED = Saver<MutableFloatState, Float>(
    save = { it.floatValue },
    restore = { mutableFloatStateOf(it) },
)

/** Registers [hero] with its page and the field, and brings the page on. */
@Composable
private fun HeroEntrance(hero: HeroState, page: HeroPage?, stage: DotStage?) {
    DisposableEffect(hero, page, stage) {
        page?.hero = hero
        stage?.enter(hero)
        onDispose {
            if (page?.hero === hero) page.hero = null
            stage?.lastEdge = hero.edge + hero.slide
            stage?.leave(hero)
        }
    }
    LaunchedEffect(hero, page) {
        // Slowly at first: a sheet that stands just as high as its rows need is not seen to move at all.
        snapshotFlow { page?.loose == true }.collectLatest { loose ->
            var step = 1f
            while (loose && hero.gone > 0f) {
                withFrameNanos { hero.gone = (hero.gone - step).coerceAtLeast(0f) }
                step *= 1.4f
            }
        }
    }
    LaunchedEffect(hero) {
        // The first layout has said by now how far the last page's sheet was from this one's.
        withFrameNanos { }
        launch { animate(hero.shown, 1f, animationSpec = PwnMotion.effects()) { now, _ -> hero.shown = now } }
        animate(hero.slide, 0f, animationSpec = spring(0.86f, 380f)) { now, _ -> hero.slide = now }
    }
}

/** The top row alone, for a page whose ground is not the field but a map of its own: see [MapBar]. */
@Composable
internal fun HeroBar(
    title: String,
    sub: String?,
    onBack: (() -> Unit)?,
    modifier: Modifier,
    content: (@Composable () -> Unit)?,
) {
    Row(
        modifier.fillMaxWidth()
            .heightIn(min = PwnDimensions.topBarHeight)
            .padding(start = if (onBack == null) HERO_SIDE else 4.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        onBack?.let {
            IconButton(onClick = it) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.common_back))
            }
        }
        Column(Modifier.weight(1f).padding(start = if (onBack == null) 0.dp else 2.dp, end = 8.dp)) {
            if (title.isNotEmpty()) {
                Text(
                    title,
                    // The page's name is its first heading, so a screen reader can jump by headings.
                    modifier = Modifier.semantics { heading() }.onField(),
                    style = if (onBack == null) {
                        MaterialTheme.typography.headlineSmall
                    } else {
                        MaterialTheme.typography.titleLarge
                    },
                    maxLines = TITLE_LINES,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            sub?.takeIf(String::isNotEmpty)?.let {
                Text(it, Modifier.onField(), style = MaterialTheme.typography.bodyMedium)
            }
        }
        content?.let { Row(verticalAlignment = Alignment.CenterVertically) { it() } }
    }
}

/**
 * Words in the middle of a drawing: a [figure], and under it what it is a figure of. It stands
 * where the drawing's own middle is, and the dots step back from it.
 */
@Composable
internal fun BoxScope.HeroFigure(figure: String, caption: String?, modifier: Modifier = Modifier) {
    Column(modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
        val style = MaterialTheme.typography.displaySmall
        Text(
            figure,
            Modifier.onField(),
            style = style,
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = style.fontSize, stepSize = 1.sp),
        )
        caption?.let { Text(it, Modifier.onField(), style = MaterialTheme.typography.bodyMedium, maxLines = 2) }
    }
}

/** How much of the window the top of a page takes when it has a drawing and does not say. */
internal const val SCENE_SHARE = 0.42f

/** The room for a page's words on both sides of the ground. */
internal val HERO_SIDE = 22.dp

/** The part of the sheet above its first row: enough for its corners to turn in. */
private val SHEET_CAP: Dp = 20.dp
private val SHEET_CORNER = PwnCorners.extraLargeIncreased

/** How far a back gesture draws the sheet down before it is let go. */
private val BACK_TRAVEL = 72.dp

/** A window this short is all rows: a drawing in it would leave them no room. */
internal val SHORTEST_WINDOW = 560.dp
private const val TITLE_LINES = 2
