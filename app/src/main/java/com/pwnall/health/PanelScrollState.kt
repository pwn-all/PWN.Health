package com.pwnall.health

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

/** Each panel owns its live scroll positions, including restored and programmatically moved ones. */
internal class PanelScrollState {
    private val scrolls = mutableSetOf<ScrollableState>()
    private val children = mutableSetOf<PanelScrollState>()

    val hasOpenChild: Boolean get() = children.isNotEmpty()

    val canStartClose: Boolean
        get() = scrolls.none { it.canScrollBackward }

    fun register(state: ScrollableState) {
        scrolls.add(state)
    }

    fun unregister(state: ScrollableState) {
        scrolls.remove(state)
    }

    fun registerChild(panel: PanelScrollState) {
        children.add(panel)
    }

    fun unregisterChild(panel: PanelScrollState) {
        children.remove(panel)
    }
}

internal val LocalPanelScrollState = staticCompositionLocalOf<PanelScrollState?> { null }

/** Keep the underlying panel inert until its child has finished leaving composition. */
@Composable
internal fun RegisterChildPanel(panel: PanelScrollState) {
    val parent = LocalPanelScrollState.current
    DisposableEffect(parent, panel) {
        parent?.registerChild(panel)
        onDispose { parent?.unregisterChild(panel) }
    }
}

@Composable
internal fun RegisterPanelScroll(state: ScrollableState) {
    val panel = LocalPanelScrollState.current
    val page = LocalHeroPage.current
    DisposableEffect(panel, page, state) {
        panel?.register(state)
        page?.scrolls?.add(state)
        onDispose {
            panel?.unregister(state)
            page?.scrolls?.remove(state)
        }
    }
}

/**
 * The normal vertical scroll, also exposing its position to the containing panel's close gesture,
 * and coming back where it was left when its page returns from behind a panel before its rows have
 * — see [keepReturnPosition].
 */
@Composable
internal fun Modifier.panelVerticalScroll(state: ScrollState): Modifier {
    RegisterPanelScroll(state)
    return keepReturnPosition(state).verticalScroll(state)
}
