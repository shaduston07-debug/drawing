package com.mangashaduston.vaultgallery

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DragSelectTest {
    @get:Rule
    val compose = createComposeRule()

    private var selection by mutableStateOf(setOf<Int>())
    private var selecting by mutableStateOf(false)
    private var tapped = mutableListOf<Int>()
    private val keys = (0 until 300).toList()
    private var firstVisible = 0

    /** A 300 x 300 dp grid of 3 columns: each cell is 100 dp, so 3 rows are visible. */
    private fun setGrid() {
        compose.setContent {
            val state = rememberLazyGridState()
            firstVisible = state.firstVisibleItemIndex
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                state = state,
                modifier = Modifier.size(300.dp).testTag("grid").dragToSelect(
                    state = state, keys = keys, selection = selection,
                    onSelectionChange = { selection = it }, onStart = { selecting = true },
                ),
            ) {
                items(keys.size) { i ->
                    Box(Modifier.aspectRatio(1f).background(Color.Gray).clickable { tapped += i })
                }
            }
        }
    }

    private fun cell(col: Int, row: Int, density: Float) =
        Offset((col * 100 + 50) * density, (row * 100 + 50) * density)

    @Test
    fun longPressAloneSelectsOneItem() {
        setGrid()
        compose.onNodeWithTag("grid").performTouchInput {
            down(cell(1, 0, density))
            advanceEventTime(1000)
            up()
        }
        compose.waitForIdle()
        assertTrue(selecting)
        assertEquals(setOf(1), selection)
        assertTrue("a long press must not also count as a tap", tapped.isEmpty())
    }

    @Test
    fun draggingAcrossAndDownSelectsTheRange() {
        setGrid()
        compose.onNodeWithTag("grid").performTouchInput {
            down(cell(0, 0, density))
            advanceEventTime(1000)
            moveTo(cell(2, 0, density))
            moveTo(cell(1, 1, density))
            moveTo(cell(1, 2, density))
            up()
        }
        compose.waitForIdle()
        // From item 0 to item 7 (row 2, column 1), like Google Photos.
        assertEquals((0..7).toSet(), selection)
    }

    @Test
    fun draggingBackShrinksTheSelection() {
        setGrid()
        compose.onNodeWithTag("grid").performTouchInput {
            down(cell(0, 0, density))
            advanceEventTime(1000)
            moveTo(cell(2, 1, density))
            moveTo(cell(1, 0, density))
            up()
        }
        compose.waitForIdle()
        assertEquals(setOf(0, 1), selection)
    }

    @Test
    fun startingOnASelectedItemDeselects() {
        selection = (0..8).toSet()
        setGrid()
        compose.onNodeWithTag("grid").performTouchInput {
            down(cell(0, 1, density))
            advanceEventTime(1000)
            moveTo(cell(2, 1, density))
            up()
        }
        compose.waitForIdle()
        assertEquals(setOf(0, 1, 2, 6, 7, 8), selection)
    }

    @Test
    fun holdingNearTheBottomScrollsAndKeepsSelecting() {
        setGrid()
        compose.onNodeWithTag("grid").performTouchInput {
            down(cell(0, 0, density))
            advanceEventTime(1000)
            moveTo(Offset(50 * density, 295 * density))
        }
        compose.mainClock.advanceTimeBy(2000)
        compose.onNodeWithTag("grid").performTouchInput {
            moveTo(Offset(51 * density, 295 * density))
            up()
        }
        compose.waitForIdle()
        assertTrue("expected the grid to scroll and select past the first screen, got ${selection.size}", selection.size > 12)
        assertEquals("the selection must be one unbroken run from the start", (0 until selection.size).toSet(), selection)
    }

    @Test
    fun aQuickTapStillOpensTheItem() {
        setGrid()
        compose.onNodeWithTag("grid").performTouchInput {
            down(cell(2, 2, density))
            advanceEventTime(50)
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf(8), tapped)
        assertTrue(selection.isEmpty())
    }

    @Test
    fun aNormalSwipeScrollsInsteadOfSelecting() {
        setGrid()
        compose.onNodeWithTag("grid").performTouchInput {
            swipeUp(startY = 280 * density, endY = 20 * density, durationMillis = 200)
        }
        compose.waitForIdle()
        assertTrue(selection.isEmpty())
        assertTrue(!selecting)
        assertTrue("expected the grid to scroll, first visible item is $firstVisible", firstVisible > 0)
    }
}
