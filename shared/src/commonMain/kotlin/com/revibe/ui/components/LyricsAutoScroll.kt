package com.revibe.ui.components

import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.revibe.platform.currentTimeMillis
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.roundToInt

/** How long following stays off after the listener scrolls the lyrics by hand. */
private const val MANUAL_SCROLL_PAUSE_MS = 4000L

/** Scrolls started by us are ignored by the manual-scroll detector for this long. */
private const val AUTO_SCROLL_GRACE_MS = 1000L

/**
 * Keeps the synced lyric line in the middle of the list while the track plays.
 *
 * [listIndex] is the LazyColumn item index of the active line; callers that add
 * leading items (such as a half-viewport spacer) must include them. A manual
 * scroll suspends following for a few seconds so the listener can read back.
 */
@Composable
fun LyricsAutoScroll(
    listState: LazyListState,
    listIndex: Int,
    enabled: Boolean,
) {
    var manualPause by remember { mutableStateOf(false) }
    var lastAutoScrollAt by remember { mutableStateOf(0L) }

    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .filter { it }
            .collect {
                // Programmatic scrolls also flip this flag; only a scroll that
                // starts outside our own window is the listener's.
                if (currentTimeMillis() - lastAutoScrollAt > AUTO_SCROLL_GRACE_MS) {
                    manualPause = true
                    delay(MANUAL_SCROLL_PAUSE_MS)
                    manualPause = false
                }
            }
    }

    LaunchedEffect(listState, listIndex, enabled, manualPause) {
        if (!enabled || manualPause || listIndex < 0) return@LaunchedEffect

        fun targetInfo() = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == listIndex }
        fun centreDelta(item: LazyListItemInfo): Float {
            val layout = listState.layoutInfo
            val viewport = layout.viewportEndOffset - layout.viewportStartOffset
            return layout.viewportStartOffset + (viewport - item.size) / 2f - item.offset
        }

        var item = targetInfo()
        if (item == null) {
            lastAutoScrollAt = currentTimeMillis()
            listState.scrollToItem(listIndex)
            // Wait until the target has actually been laid out; its offset is
            // not in layoutInfo on the frame the jump happens.
            snapshotFlow { targetInfo() }.filterNotNull().first()
            item = targetInfo()
        }
        item?.let { visible ->
            val layout = listState.layoutInfo
            val viewport = layout.viewportEndOffset - layout.viewportStartOffset
            val delta = centreDelta(visible)
            if (abs(delta) > 1f) {
                lastAutoScrollAt = currentTimeMillis()
                // Absolute target rather than a relative scroll: animating by a
                // delta is unreliable on a lazily-laid-out, variable-height list.
                val top = -((viewport - visible.size) / 2f).roundToInt()
                listState.animateScrollToItem(listIndex, scrollOffset = top)
            }
        }
    }
}
