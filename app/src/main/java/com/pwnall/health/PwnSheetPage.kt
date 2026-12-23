package com.pwnall.health

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/**
 * A page opened from another one: the same sheet over the same field as every page of the app, with
 * the bottom bar out of the way and the back gesture answered here. The field is what carries the
 * eye from one page to the other — its dots go from the drawing of the page left to the drawing of
 * this one, and the sheet's edge from where it stood to where it stands — so nothing else moves.
 *
 * A predictive back gesture draws the sheet down as the edge is dragged; let go without committing
 * and it springs back. A back that arrives with no gesture — the top bar's arrow, a key — has no
 * progress and closes straight away.
 */
@Composable
internal fun PwnSheetPage(onClose: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val close by rememberUpdatedState(onClose)
    val panels = LocalPanels.current
    DisposableEffect(panels) {
        panels?.let { it.open++ }
        onDispose { panels?.let { it.open-- } }
    }
    PwnPage(modifier) {
        val page = LocalHeroPage.current
        val scope = rememberCoroutineScope()
        PredictiveBackHandler { events ->
            try {
                events.collect { page?.back?.snapTo(it.progress) }
                page?.back?.snapTo(0f)
                close()
            } catch (cancelled: CancellationException) {
                scope.launch { page?.back?.animateTo(0f, PwnMotion.spatial()) }
                throw cancelled
            }
        }
        // No bar stands over an opened page, so nothing inside one reserves room for one.
        CompositionLocalProvider(LocalBottomBarInset provides 0.dp) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Box(Modifier.widthIn(max = PwnDimensions.maxPaneWidth).fillMaxSize()) { content() }
            }
        }
    }
}

/**
 * A page that was opened from inside the app where [sheet] is true, and one of the places the app
 * stands where it is not.
 *
 * The question is asked at every screen that holds pages of its own — the tabs, the medicine
 * pages, the profile's sections — and answering it here keeps the answer the same everywhere.
 */
@Composable
internal fun PwnPageHost(
    sheet: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (Modifier) -> Unit,
) {
    if (sheet) {
        PwnSheetPage(onClose, modifier) { content(Modifier) }
    } else {
        PwnPage(modifier) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                content(Modifier.widthIn(max = PwnDimensions.maxPaneWidth))
            }
        }
    }
}

/** A page in a window of its own, with a field of its own behind it: the policy, a question on the lock screen. */
@Composable
internal fun PwnWindow(ground: PwnGround, content: @Composable () -> Unit) {
    // The system bars and the display cutout together: in landscape a camera cutout on the side
    // edge is not part of the system bars.
    val safe = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    PwnSection(ground) {
        PwnStage {
            CompositionLocalProvider(LocalPageTop provides safe.asPaddingValues().calculateTopPadding()) {
                PwnPageHost(
                    sheet = false,
                    onClose = {},
                    modifier = Modifier.windowInsetsPadding(
                        safe.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                    ),
                ) { content() }
            }
        }
    }
}

/**
 * True for the one composition that lands back on a page from one opened over it, while the app went
 * on: a page put up again with its Activity comes back too, and is told apart by this.
 */
internal val LocalArrivingBack = compositionLocalOf { false }
