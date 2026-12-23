package com.pwnall.health

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * A page that is filled in: what is being written drawn on the field, the fields of it on the
 * sheet, and its one filled action at the foot, in reach of a thumb however long the form is.
 */
@Composable
@Suppress("LongParameterList")
internal fun FormPage(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    sub: String? = null,
    scene: DotScene? = null,
    share: Float = if (scene == null) 0f else SCENE_SHARE,
    below: (@Composable ColumnScope.() -> Unit)? = null,
    over: (@Composable BoxScope.() -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
    scroll: ScrollState = rememberScrollState(),
    foot: (@Composable ColumnScope.() -> Unit)? = null,
    flash: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxSize()) {
        PwnHero(
            title,
            onBack = onBack,
            sub = sub,
            scene = scene,
            share = share,
            below = below,
            over = over,
            actions = actions,
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().panelVerticalScroll(scroll).padding(horizontal = SHEET_SIDE)) {
                content()
                Spacer(Modifier.height(if (foot == null) 24.dp + LocalBottomBarInset.current else 16.dp))
            }
            flash?.invoke()
        }
        foot?.let {
            Column(
                Modifier.fillMaxWidth()
                    .padding(horizontal = SHEET_SIDE)
                    .padding(top = 8.dp, bottom = 16.dp + LocalBottomBarInset.current),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = it,
            )
        }
    }
}

/** A figure or a word drawn large on the field, in the face titles are set in. */
@Composable
internal fun rememberLetters(text: String, largest: Float = 150f): DotScene {
    val resources = LocalResources.current
    return remember(text, largest, resources) {
        LettersScene(text, largest = largest, typeface = resources.getFont(R.font.geologica))
    }
}

/**
 * The action at the foot of a form, as wide as the form. A floor rather than a height: a label that
 * wraps at a large font size, or in a language whose "Save changes" runs long, grows the button
 * instead of being cut inside it. [tonal] for the second of two.
 */
@Composable
internal fun FormButton(
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tonal: Boolean = false,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val shape = rememberPressedShape(interaction, rest = PwnDimensions.mediumButtonHeight / 2)
    val sized = modifier.fillMaxWidth().heightIn(min = PwnDimensions.mediumButtonHeight)
    if (tonal) {
        FilledTonalButton(onClick, sized, enabled, shape = shape, interactionSource = interaction) {
            Text(label, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        }
    } else {
        Button(onClick, sized, enabled, shape = shape, interactionSource = interaction) {
            Text(label, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        }
    }
}

/** A day named whole, as it stands under a page's title: "Monday, 19 October". */
@Composable
internal fun fullDayText(day: LocalDate): String {
    val locale = LocalLocale.current.platformLocale
    val pattern = remember(locale) { localizedDatePattern(locale, "EEEEdMMMM", "EEEE, d MMMM") }
    return day.format(pattern).sentence()
}

/** A phrase written to stand inside a line, at the start of one of its own. */
@Composable
internal fun String.sentence(): String {
    val locale = LocalLocale.current.platformLocale
    return replaceFirstChar { it.titlecase(locale) }
}

/** The room beside a form's rows, on both sides of the sheet. */
internal val SHEET_SIDE = 20.dp

/** The name of a part of a page, with what it comes to at its end. */
@Composable
internal fun FormHeading(title: String, modifier: Modifier = Modifier, content: (@Composable () -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().padding(top = 20.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            title,
            Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        content?.invoke()
    }
}

/**
 * One figure to set: the figure itself, large, and the ruler under it. The ruler is for a change of
 * a little; a tap on the figure is for a number read off somewhere and typed as it stands. [read] turns
 * what was typed into one of [values], and is left out where a figure is not one number, as feet
 * and inches are not. While nothing has been set the figure is a dash, and [unset] says so in words.
 */
@Composable
internal fun FigurePicker(
    name: String,
    unit: String,
    values: List<Int>,
    value: Int,
    text: (Int) -> String,
    onValue: (Int) -> Unit,
    modifier: Modifier = Modifier,
    read: ((String) -> Int?)? = null,
    unset: String? = null,
) {
    var typing by remember { mutableStateOf<String?>(null) }
    val taken by rememberUpdatedState(read)
    // The ruler or a device moved the figure on: what was typed before it is over.
    LaunchedEffect(value) { if (typing?.let { taken?.invoke(it.decimalInput()) } != value) typing = null }
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (read == null) {
                Text(text(value), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
            } else {
                TypedFigure(
                    name = name,
                    shown = typing ?: if (unset == null) text(value) else "",
                    onLeave = { typing = null },
                ) { typed ->
                    typing = typed
                    read(typed.decimalInput())?.takeIf { it in values }?.let(onValue)
                }
            }
            if (unit.isNotEmpty()) {
                Text(
                    unit,
                    Modifier.padding(bottom = 6.dp),
                    style = MaterialTheme.typography.titleMedium,
                    color = PwnMuted,
                )
            }
        }
        unset?.let {
            Text(it, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium, color = PwnMuted)
        }
        Spacer(Modifier.height(8.dp))
        RulerPicker(values = values, value = value, onValue = onValue, label = text, name = name)
    }
}

/** A large figure that is a field: it holds what is being typed until the keyboard leaves it, then what was taken. */
@Composable
private fun TypedFigure(
    name: String,
    shown: String,
    onLeave: () -> Unit = {},
    look: TextStyle = MaterialTheme.typography.displaySmall,
    onTyped: (String) -> Unit,
) {
    val field = rememberSyncedText(shown, onTyped)
    val line = MaterialTheme.colorScheme.outlineVariant
    val style = look.copy(
        color = PwnInk,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
    )
    BasicTextField(
        state = field.state,
        inputTransformation = field.handOff,
        outputTransformation = rememberDecimalSeparator(),
        modifier = Modifier.width(IntrinsicSize.Min).widthIn(min = 56.dp)
            .onFocusChanged { if (!it.isFocused) onLeave() }
            .drawBehind {
                val y = size.height + 2.dp.toPx()
                drawLine(line, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            }
            .semantics { contentDescription = name },
        lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        textStyle = style,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        decorator = { inner ->
            Box(Modifier.heightIn(min = PwnDimensions.minimumTarget), contentAlignment = Alignment.Center) {
                if (shown.isEmpty()) Text("—", Modifier.clearAndSetSemantics {}, style = style, color = PwnMuted)
                inner()
            }
        },
    )
}

/**
 * A figure between a minus and a plus, at the end of the row that names it; a sign with nothing past
 * it is dark. With [onTyped] the figure is a field too, for a number that is known and not looked for;
 * [unit] then stands beside it.
 */
@Composable
@Suppress("LongParameterList")
internal fun StepRow(
    title: String,
    figure: String,
    onLess: (() -> Unit)?,
    onMore: (() -> Unit)?,
    modifier: Modifier = Modifier,
    sub: String? = null,
    unit: String = "",
    onTyped: ((String) -> Unit)? = null,
    less: String = stringResource(R.string.ruler_decrease),
    more: String = stringResource(R.string.ruler_increase),
) {
    val steps: @Composable RowScope.() -> Unit = {
        StepButton(Icons.Outlined.Remove, "$less, $title", onLess)
        if (onTyped == null) {
            // Focus stays on the button after a tap, so the figure it landed on is announced from here.
            Text(
                figure,
                Modifier.widthIn(min = 64.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TypedFigure(title, figure, look = MaterialTheme.typography.titleMedium, onTyped = onTyped)
                Text(unit, style = MaterialTheme.typography.bodyMedium, color = PwnMuted)
            }
        }
        StepButton(Icons.Outlined.Add, "$more, $title", onMore)
    }
    if (LocalDensity.current.fontScale <= LARGE_WORDS) {
        PwnRow(title, modifier, sub = sub, trailing = steps)
    } else {
        // Beside the buttons there is no room left for a word set large, so it stands over them.
        Column(modifier) {
            PwnRow(title, sub = sub, rule = false)
            Row(
                Modifier.fillMaxWidth().padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
                content = steps,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

/** Past this size of the system's text a page lays its words out one under another. */
internal const val LARGE_WORDS = 1.3f

/** One sign of a step, dark where there is nothing past it. */
@Composable
internal fun StepButton(icon: ImageVector, name: String, onClick: (() -> Unit)?) {
    FilledTonalIconButton(
        onClick = { onClick?.invoke() },
        enabled = onClick != null,
        modifier = Modifier.size(PwnDimensions.minimumTarget),
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = PwnSurfaceElevated,
            contentColor = PwnInk,
        ),
    ) { Icon(icon, name) }
}

/**
 * The finger over [count] things side by side, a tap or a drag along them; a screen reader steps
 * through them as through a slider's stops and hears [spoken]. The first stands where the page is read from.
 */
@Composable
private fun Modifier.picksAcross(
    count: Int,
    chosen: Int,
    name: String,
    spoken: String,
    onChosen: (Int) -> Unit,
): Modifier {
    val pick by rememberUpdatedState(onChosen)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return semantics {
        contentDescription = name
        stateDescription = spoken
        progressBarRangeInfo = ProgressBarRangeInfo(chosen.toFloat(), 0f..(count - 1f), (count - 2).coerceAtLeast(0))
        setProgress { to ->
            pick(to.roundToInt().coerceIn(0, count - 1))
            true
        }
    }.pointerInput(count, rtl) {
        fun at(x: Float) = ((if (rtl) size.width - x else x) / size.width * count).toInt().coerceIn(0, count - 1)
        pickAcross { pick(at(it)) }
    }
}

/**
 * Bars side by side, one of them chosen: its day under the [title] and its figure at the end of it.
 * [days] is what each is called when chosen, [marks] the word under each.
 */
@Composable
private fun ChosenBars(
    title: String,
    values: List<Float>,
    days: List<String>,
    marks: List<String>,
    figure: (Int) -> String,
    modifier: Modifier = Modifier,
) {
    var chosen by rememberSaveable(values.size) { mutableIntStateOf(values.lastIndex) }
    val fill = MaterialTheme.colorScheme.primary
    val most = (values.maxOrNull() ?: 0f).coerceAtLeast(1e-6f)
    ChartHead(title, days[chosen], figure(chosen), modifier)
    Row(
        Modifier.fillMaxWidth()
            .picksAcross(values.size, chosen, title, "${days[chosen]}, ${figure(chosen)}") { chosen = it },
    ) {
        values.forEachIndexed { index, value ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().height(BARS_HEIGHT), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier.fillMaxWidth(0.62f)
                            .fillMaxHeight(value / most)
                            // A day with nothing in it is a line on the floor, not a gap.
                            .heightIn(min = 2.dp)
                            .background(
                                fill.copy(alpha = if (index == chosen) 1f else 0.42f),
                                RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp),
                            ),
                    )
                }
                Text(
                    marks[index],
                    Modifier.padding(top = 6.dp).semantics { hideFromAccessibility() },
                    style = MaterialTheme.typography.labelSmall,
                    color = PwnMuted,
                    maxLines = 1,
                )
            }
        }
    }
}

/** The seven days up to [last] as bars, [of] a day being its height and [figure] what is said of it when chosen. */
@Composable
internal fun WeekBars(last: LocalDate, of: (LocalDate) -> Double, figure: @Composable (Double) -> String) {
    val locale = LocalLocale.current.platformLocale
    val days = remember(last) { List(HABIT_WINDOW_DAYS) { last.minusDays(HABIT_WINDOW_DAYS - 1L - it) } }
    val values = days.map(of)
    val figures = values.map { figure(it) }
    ChosenBars(
        title = stringResource(R.string.screen_time_week),
        values = values.map(Double::toFloat),
        days = days.map { fullDayText(it) },
        marks = days.map { it.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, locale) },
        figure = figures::get,
    )
}

/** What a chart shows, the moment chosen on it, and the figure of that moment. */
@Composable
private fun ChartHead(title: String, moment: String, figure: String, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(top = 20.dp, bottom = 10.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(moment, style = MaterialTheme.typography.bodySmall, color = PwnMuted)
        }
        Text(figure, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * Readings one after another as a line, oldest first, each as far along as the time it was taken
 * at ([at], in any one unit). The finger goes from reading to reading, not between them: between two
 * weighings there is no weight to name.
 */
@Composable
internal fun ReadingLine(
    title: String,
    at: List<Long>,
    values: List<Double>,
    moment: (Int) -> String,
    figure: (Int) -> String,
    modifier: Modifier = Modifier,
) {
    var chosen by rememberSaveable(values.size) { mutableIntStateOf(values.lastIndex) }
    val ink = MaterialTheme.colorScheme.primary
    val rule = MaterialTheme.colorScheme.outlineVariant
    val rim = MaterialTheme.colorScheme.background
    ChartHead(title, moment(chosen), figure(chosen), modifier)
    Canvas(
        Modifier.fillMaxWidth().height(LINE_HEIGHT)
            .picksAcross(values.size, chosen, title, "${moment(chosen)}, ${figure(chosen)}") { chosen = it },
    ) {
        val rtl = layoutDirection == LayoutDirection.Rtl
        val low = values.min()
        val span = (values.max() - low).coerceAtLeast(1e-6)
        val time = (at.last() - at.first()).coerceAtLeast(1)
        val edge = 10.dp.toPx()
        val points = values.mapIndexed { index, value ->
            val along = (at[index] - at.first()) / time.toFloat()
            Offset(
                edge + (size.width - 2 * edge) * if (rtl) 1 - along else along,
                size.height - edge - ((value - low) / span).toFloat() * (size.height - 2 * edge),
            )
        }
        val line = Path().apply {
            points.forEachIndexed { index, p ->
                if (index == 0) {
                    moveTo(p.x, p.y)
                } else {
                    val before = points[index - 1]
                    val middle = (before.x + p.x) / 2
                    cubicTo(middle, before.y, middle, p.y, p.x, p.y)
                }
            }
        }
        val under = Path().apply {
            addPath(line)
            lineTo(points.last().x, size.height)
            lineTo(points.first().x, size.height)
            close()
        }
        drawPath(under, Brush.verticalGradient(listOf(ink.copy(alpha = 0.16f), ink.copy(alpha = 0f))))
        drawPath(line, ink, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        val here = points[chosen]
        drawLine(rule, Offset(here.x, 0f), Offset(here.x, size.height), 1.dp.toPx())
        drawCircle(rim, 7.dp.toPx(), here)
        drawCircle(ink, 5.dp.toPx(), here)
    }
}

private val BARS_HEIGHT = 96.dp
private val LINE_HEIGHT = 120.dp

/** The way to what was written down before: the same clock at the top of every form. */
@Composable
internal fun HistoryButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(Icons.Outlined.History, stringResource(R.string.measurement_history)) }
}

/** What was written down of [kinds] lately and [keep] agrees to, newest first: the page behind [HistoryButton]. */
@Composable
internal fun RecordsPage(
    title: String,
    kinds: List<String>,
    onBack: () -> Unit,
    imperial: Boolean = false,
    keep: (JournalEntry) -> Boolean = { true },
) {
    val context = LocalContext.current
    val today = rememberToday()
    val entries by remember(today) {
        val from = today.minusDays(RECORD_DAYS).toString()
        StepsDb.get(context).dao().journalOfKindsBetween(kinds, from, today.toString())
    }.collectAsStateWithLifecycle(null)
    PwnSheetPage(onClose = onBack) {
        FormPage(title = title, sub = stringResource(R.string.measurement_history), onBack = onBack) {
            val shown = entries?.filter(keep)?.sortedByDescending(JournalEntry::occurredAt)
            if (shown?.isEmpty() == true) {
                Text(
                    stringResource(R.string.measurement_history_empty),
                    Modifier.padding(vertical = 16.dp),
                    color = PwnMuted,
                )
            }
            shown?.forEach { entry ->
                val clock = Instant.ofEpochMilli(entry.occurredAt).atZone(entry.clockZone(ZoneId.systemDefault()))
                PwnRow(
                    title = entry.shortDetails(imperial),
                    // One stop for the record and its time.
                    modifier = Modifier.semantics(mergeDescendants = true) {},
                    sub = dayMonthClock(clock, rememberDayMonth()),
                )
            }
        }
    }
}

// shortcut: three months, composed at once; the calendar holds the rest.
private const val RECORD_DAYS = 90L
