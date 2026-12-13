package com.mangashaduston.vaultgallery

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * Long-press a cell and drag over others to select them all, like Google Photos.
 * Everything between the first cell and the one under your finger is selected, so dragging
 * down rows selects whole rows. Starting on a cell that's already selected deselects instead.
 * Dragging near the top or bottom edge scrolls the grid.
 *
 * [keys] are the grid's items in display order; grid item index i must show keys[i].
 */
@Composable
fun <K> Modifier.dragToSelect(
    state: LazyGridState,
    keys: List<K>,
    selection: Set<K>,
    onSelectionChange: (Set<K>) -> Unit,
    onStart: () -> Unit,
): Modifier {
    val currentKeys by rememberUpdatedState(keys)
    val currentSelection by rememberUpdatedState(selection)
    val change by rememberUpdatedState(onSelectionChange)
    val start by rememberUpdatedState(onStart)
    val haptics = LocalHapticFeedback.current
    val edge = with(LocalDensity.current) { 72.dp.toPx() }
    val drag = remember { DragState<K>() }
    var scrollSpeed by remember { mutableFloatStateOf(0f) }

    fun indexAt(point: Offset): Int? =
        state.layoutInfo.visibleItemsInfo
            .firstOrNull { IntRect(it.offset, it.size).contains(point.round()) }
            ?.index
            ?.takeIf { it < currentKeys.size }

    fun extendTo(point: Offset) {
        val index = indexAt(point) ?: return
        if (index == drag.last) return
        drag.last = index
        val keys = currentKeys
        val range = (minOf(drag.anchor, index)..maxOf(drag.anchor, index)).mapTo(HashSet()) { keys[it] }
        change(if (drag.deselecting) drag.base - range else drag.base + range)
    }

    // Keep scrolling while the finger rests near an edge, selecting what passes under it.
    LaunchedEffect(scrollSpeed) {
        if (scrollSpeed == 0f) return@LaunchedEffect
        while (isActive) {
            state.scrollBy(scrollSpeed)
            extendTo(drag.pointer)
            delay(16)
        }
    }

    fun stop() {
        drag.anchor = -1
        scrollSpeed = 0f
    }

    return this.pointerInput(state) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            // A quick tap or a scroll ends here and reaches the grid and its cells as usual.
            val press = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            val index = indexAt(press.position) ?: return@awaitEachGesture
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            start()
            drag.anchor = index
            drag.last = -1
            drag.base = currentSelection
            drag.deselecting = currentKeys[index] in currentSelection
            drag.pointer = press.position
            extendTo(press.position)
            try {
                while (true) {
                    // Take every event before the cells see it, so lifting the finger isn't also
                    // a tap on the cell and the grid doesn't scroll under the finger.
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == press.id } ?: event.changes.first()
                    event.changes.forEach { it.consume() }
                    val point = change.position
                    drag.pointer = point
                    extendTo(point)
                    if (!change.pressed) break
                    val height = size.height
                    // Faster the closer to the edge, up to about 25 px per frame.
                    scrollSpeed = when {
                        point.y > height - edge -> 25f * ((point.y - (height - edge)) / edge).coerceAtMost(1f)
                        point.y < edge -> -25f * ((edge - point.y) / edge).coerceAtMost(1f)
                        else -> 0f
                    }
                }
            } finally {
                stop()
            }
        }
    }
}

private class DragState<K> {
    var anchor = -1
    var last = -1
    var base: Set<K> = emptySet()
    var deselecting = false
    var pointer = Offset.Zero
}
