package com.pwnall.health

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext

/**
 * The colour a part of the app stands on. White is read at 4.5:1 on every one of them, and each is
 * the accent of its own pages: what is pressed, chosen and drawn there wears it.
 */
internal enum class PwnGround(argb: Long) {
    BLUE(0xFF2C68D2),
    TEAL(0xFF0A7A6D),
    CORAL(0xFFBF431A),
    INDIGO(0xFF3F3CA8),
    BLOOD(0xFFB3263E),
    ROSE(0xFFB32D6B),
    NIGHT(0xFF2B3270),
    AZURE(0xFF0D6EB0),
    COFFEE(0xFF7D4B2A),
    FOREST(0xFF22704A),
    SLATE(0xFF48566D),
    VIOLET(0xFF7440A8),
    PLUM(0xFF7F2F73),
    ;

    val color = Color(argb)

    /** The ground by night: the same colour, a third of the way to the night's own page. */
    val dark = lerp(Color(argb), PwnDarkColors.background, 0.32f)

    /** What is chosen or pressed on this ground's pages by night, on their dark sheet. */
    val lightAccent = lerp(Color(argb), Color.White, 0.55f)
}

/** The ground the page being composed stands on. */
internal val LocalPwnGround = compositionLocalOf { PwnGround.BLUE }

/** [content] on [ground]: its accents, its tints and the field behind it are that colour's. */
@Composable
internal fun PwnSection(ground: PwnGround, content: @Composable () -> Unit) {
    val dark = isDarkPage()
    val custom = ThemeColorRole.MAIN_ACCENT in LocalThemePalette.current.overrides
    val base = LocalBaseColors.current ?: MaterialTheme.colorScheme
    val scheme = remember(ground, dark, custom, base) { if (custom) base else base.on(ground, dark) }
    val ownIcons = LocalThemePalette.current.overrides.keys.any { it in ICON_ROLES }
    val icons = if (custom || ownIcons) LocalThemeIconColors.current else scheme.icons()
    CompositionLocalProvider(
        LocalPwnGround provides ground,
        LocalBaseColors provides base,
        LocalThemeIconColors provides icons,
        LocalAccentIconColors provides if (custom || ownIcons) LocalAccentIconColors.current else icons,
    ) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

private val ICON_ROLES = setOf(ThemeColorRole.ICON, ThemeColorRole.ICON_MID, ThemeColorRole.ICON_LIGHT)

/** The drawn set in a scheme's accent: the figure in it, its second tone a step towards the page. */
private fun ColorScheme.icons() =
    ThemeIconColors(primary, lerp(primary, surface, ICON_SECOND_TONE), primaryContainer, primary)

/** As light as the second tone goes and still owes a graphic's 3:1 to the card on every ground (DesignContrastTest). */
internal const val ICON_SECOND_TONE = 0.2f

/** The least height, in dp, a drawing is given at all. */
private const val LEAST_ROOM = 24f

/** The theme's own colours, before a section laid its accent over them. */
private val LocalBaseColors = staticCompositionLocalOf<ColorScheme?> { null }

@Composable
internal fun isDarkPage(): Boolean = darkOr(Color.Black, Color.White) == Color.Black

internal fun ColorScheme.on(ground: PwnGround, dark: Boolean): ColorScheme {
    val accent = if (dark) ground.lightAccent else ground.color
    val onAccent = if (dark) background else Color.White
    val tint = lerp(surface, if (dark) ground.color else accent, if (dark) 0.42f else 0.1f)
    val deeper = lerp(surface, if (dark) ground.color else accent, if (dark) 0.52f else 0.16f)
    return copy(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = tint,
        onPrimaryContainer = onSurface,
        inversePrimary = if (dark) ground.color else ground.lightAccent,
        secondary = lerp(accent, onSurfaceVariant, 0.35f),
        onSecondary = onAccent,
        secondaryContainer = deeper,
        onSecondaryContainer = onSurface,
        tertiary = lerp(accent, onSurface, 0.2f),
        onTertiary = onAccent,
        tertiaryContainer = tint,
        onTertiaryContainer = onSurface,
        surfaceTint = accent,
    )
}

/** What stands on the ground itself: white, and the ground where white would be the page. */
internal fun ColorScheme.onGround(ground: Color): ColorScheme = copy(
    primary = Color.White,
    onPrimary = ground,
    primaryContainer = Color.White.copy(alpha = 0.18f),
    onPrimaryContainer = Color.White,
    secondary = Color.White,
    onSecondary = ground,
    secondaryContainer = Color.White.copy(alpha = 0.18f),
    onSecondaryContainer = Color.White,
    background = ground,
    onBackground = Color.White,
    surface = ground,
    onSurface = Color.White,
    surfaceVariant = Color.White.copy(alpha = 0.18f),
    onSurfaceVariant = Color.White,
    outline = Color.White.copy(alpha = 0.7f),
    outlineVariant = Color.White.copy(alpha = 0.4f),
)

/** The colour under the white words of a page: the section's own, or the person's accent if they chose one. */
@Composable
internal fun groundColor(ground: PwnGround): Color {
    val palette = LocalThemePalette.current
    val dark = isDarkPage()
    val own = palette.overrides[ThemeColorRole.MAIN_ACCENT]
    return remember(ground, dark, own) {
        when {
            own != null -> legibleUnderWhite(Color(own))
            dark -> ground.dark
            else -> ground.color
        }
    }
}

/** [accent] as light as it can stay with white words on it. */
private fun legibleUnderWhite(accent: Color): Color {
    var ground = accent
    while (contrastRatio(ground, Color.White) < 4.5f) ground = lerp(ground, Color.Black, 0.04f)
    return ground
}

/**
 * The field behind the app and what it is showing. One of it stands behind every page, so that the
 * dots of one page are the dots of the next.
 */
internal class DotStage {
    private val field = DotField()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val heroes = mutableStateListOf<HeroState>()
    private var frames by mutableIntStateOf(0)
    private var density = Density(1f)
    private var size = IntSize.Zero
    private var laid = -1
    private var started = 0L
    private var shown: HeroState? = null
    private var touch = Offset.Unspecified

    /** Where the sheet's edge last stood, in pixels: the next page's sheet sets off from there. */
    var lastEdge = Float.NaN

    /** The page the field is drawing for: the last one to come on. */
    val hero: HeroState? get() = heroes.lastOrNull()

    fun resize(size: IntSize, density: Density) {
        this.size = size
        this.density = density
        ask()
    }

    fun touched(at: Offset) {
        touch = at
    }

    fun enter(hero: HeroState) {
        heroes.add(hero)
        ask()
    }

    fun leave(hero: HeroState) {
        heroes.remove(hero)
        ask()
    }

    /** Asks for a frame: something the field draws has changed. */
    fun ask() {
        wake.trySend(Unit)
    }

    /** Draws frames for as long as anything moves, and none at all when nothing does. */
    suspend fun run() {
        field.calm = currentCoroutineContext()[MotionDurationScale]?.scaleFactor == 0f
        while (true) {
            wake.receive()
            var motion = DotMotion.SETTLING
            while (motion != DotMotion.REST) {
                motion = if (motion == DotMotion.ENDLESS) {
                    withInfiniteAnimationFrameNanos(::frame)
                } else {
                    withFrameNanos(::frame)
                }
                if (wake.tryReceive().isSuccess) motion = DotMotion.SETTLING
            }
        }
    }

    private fun frame(nanos: Long): DotMotion {
        val hero = hero ?: return DotMotion.REST
        val d = density.density
        if (size == IntSize.Zero) return DotMotion.REST
        val resized = field.resize(size.width / d, size.height / d)
        if (resized || hero !== shown || laid != hero.version) {
            laid = hero.version
            shown = hero
            field.hush(hero.words.values.map { r -> FloatArray(4) { r[it] / d } })
            val from = touch.takeIf { it != Offset.Unspecified } ?: Offset(size.width / 2f, size.height * 0.4f)
            // Another page's room is another drawing even when it draws the same thing.
            val moved = field.frameTo(hero.roof / d, hero.floor / d)
            // Between a title and a sheet right under it a drawing is a smear behind the words.
            val scene = hero.scene?.takeIf { (hero.floor - hero.roof) / d >= LEAST_ROOM } ?: RestScene
            if (moved && scene.key == field.scene.key && !resized) field.travel(from.x / d, from.y / d)
            field.show(scene, from.x / d, from.y / d)
        }
        // Counted from the first frame: a Float of the phone's own uptime is too coarse after a day or two.
        if (started == 0L) started = nanos
        val motion = field.frame((nanos - started) / 1e9f)
        frames++
        return motion
    }

    fun draw(canvas: android.graphics.Canvas, until: Float) {
        // Read so that a new frame draws again.
        if (frames < 0) return
        field.draw(canvas, density.density, until / density.density)
    }

    /** For what stands on the drawing itself: the names under its bars, the pins on its hours. */
    fun <T> room(read: (DotField) -> T): T = read(field)
}

internal val LocalDotStage = staticCompositionLocalOf<DotStage?> { null }

/** The field, over the whole window, behind [content]. */
@Composable
internal fun PwnStage(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val stage = remember { DotStage() }
    val density = LocalDensity.current
    val ground = groundColor(stage.hero?.ground ?: LocalPwnGround.current)
    val page = MaterialTheme.colorScheme.background
    val under by animateColorAsState(
        if (stage.hero == null) page else ground,
        spring(dampingRatio = 1f, stiffness = 120f),
        label = "ground",
    )
    LaunchedEffect(stage) { stage.run() }
    Box(
        modifier.fillMaxSize().pointerInput(stage) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.firstOrNull { it.pressed && !it.previousPressed }?.let { stage.touched(it.position) }
                }
            }
        },
    ) {
        Canvas(Modifier.fillMaxSize().onSizeChanged { stage.resize(it, density) }) {
            drawRect(under)
            val hero = stage.hero ?: return@Canvas
            drawIntoCanvas { stage.draw(it.nativeCanvas, hero.edge + hero.slide + 40 * this.density) }
        }
        CompositionLocalProvider(LocalDotStage provides stage) { content() }
    }
}

/** Marks words that lie on the field: the dots step back from them. */
@Composable
internal fun Modifier.onField(): Modifier {
    val hero = LocalHero.current ?: return this
    val key = remember { Any() }
    DisposableEffect(hero, key) { onDispose { hero.unsay(key) } }
    return onGloballyPositioned {
        val r = it.boundsInRoot()
        hero.say(key, floatArrayOf(r.left, r.top, r.right, r.bottom))
    }
}

/** [content] in the colours of the ground it stands on. */
@Composable
internal fun OnGround(content: @Composable () -> Unit) {
    val ground = groundColor(LocalPwnGround.current)
    val base = MaterialTheme.colorScheme
    val scheme = remember(ground, base) { base.onGround(ground) }
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(
            LocalContentColor provides Color.White,
            LocalThemeIconColors provides
                ThemeIconColors(Color.White, Color.White.copy(alpha = 0.8f), ground, Color.White),
            content = content,
        )
    }
}
