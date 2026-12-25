package com.iyftv.app.ui.home

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.launch
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButton
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Tab
import androidx.tv.material3.TabRow
import androidx.tv.material3.Text
import com.iyftv.app.data.history.WatchRecord
import com.iyftv.app.data.model.Category
import com.iyftv.app.ui.category.CategoryViewModel
import com.iyftv.app.ui.category.FilterBar
import com.iyftv.app.ui.common.AppIcons
import com.iyftv.app.ui.common.CardWidth
import com.iyftv.app.ui.common.Message
import com.iyftv.app.ui.common.PosterCard
import com.iyftv.app.ui.common.VideoGrid
import com.iyftv.app.ui.common.formatTime

@Composable
fun HomeScreen(
    vm: HomeViewModel,
    categoryViewModel: @Composable (Category) -> CategoryViewModel,
    onOpenVideo: (String) -> Unit,
    onResume: (WatchRecord) -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
) {
    val categories by vm.categories.collectAsState()
    val allRecent by vm.continueWatching.collectAsState()
    val recent = allRecent.filterNot { it.isFinished }
    val selected by vm.selectedTab.collectAsState()
    // Coming back from a title, focus returns to the tab that was open, so it stays selected.
    val tabFocus = remember { FocusRequester() }
    var listClosedAt by remember { mutableLongStateOf(0L) }
    // Pressing OK on a category tab reloads it: (tab, press count), consumed by that tab's list.
    var refreshRequest by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    // The last key pressed (its Android key code): focus that reaches the tab row with Up comes
    // from the list below, and goes to the open tab rather than switching tabs or to settings.
    val lastKey = remember { IntArray(1) }
    val scope = rememberCoroutineScope()

    Column(
        Modifier.fillMaxSize().onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown) lastKey[0] = it.nativeKeyEvent.keyCode
            false
        },
    ) {
        // One row: 继续观看 as an icon tab, the six categories, then search and settings.
        Row(
            Modifier.fillMaxWidth().padding(start = 40.dp, end = 48.dp, top = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (categories.isNotEmpty()) {
                val current = selected.coerceIn(0..categories.size)
                TabRow(selectedTabIndex = current) {
                    (0..categories.size).forEach { i ->
                        Tab(
                            selected = i == current,
                            // Focus that lands on a tab right after a sort/filter list closes is
                            // the list handing focus back, not the user changing tabs.
                            onFocus = {
                                when {
                                    // Up from a title below another tab goes to the open tab instead.
                                    i != current && lastKey[0] == KeyEvent.KEYCODE_DPAD_UP ->
                                        scope.launch { runCatching { tabFocus.requestFocus() } }
                                    SystemClock.uptimeMillis() - listClosedAt > 1_000 -> vm.selectTab(i)
                                }
                            },
                            onClick = {
                                vm.selectTab(i)
                                if (i > 0) refreshRequest = i to ((refreshRequest?.second ?: 0) + 1)
                            },
                            modifier = if (i == current) Modifier.focusRequester(tabFocus) else Modifier,
                        ) {
                            if (i == 0) {
                                Icon(
                                    AppIcons.History,
                                    contentDescription = CONTINUE_TAB,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).size(24.dp),
                                )
                            } else {
                                Text(categories[i - 1].name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                            }
                        }
                    }
                }
            }
            HeaderButtons(tabFocus, lastKey, onSearch, onSettings)
        }
        if (categories.isEmpty()) return@Column
        val current = selected.coerceIn(0..categories.size)

        LaunchedEffect(Unit) { runCatching { tabFocus.requestFocus() } }

        if (current == 0) {
            ContinueWatching(recent, onResume, vm, up = tabFocus)
            return@Column
        }
        val category = categories[current - 1]
        key(category.id) {
            val gridVm = categoryViewModel(category)
            val state by gridVm.state.collectAsState()
            LaunchedEffect(refreshRequest) {
                if (refreshRequest?.first == current) {
                    gridVm.refresh()
                    refreshRequest = null
                }
            }
            FilterBar(gridVm, up = tabFocus, onListClosed = { listClosedAt = SystemClock.uptimeMillis() })
            VideoGrid(
                state,
                onOpen = { onOpenVideo(it.key) },
                onLoadMore = gridVm::loadMore,
                emptyText = if (gridVm.filter.collectAsState().value.isEmpty()) "没有内容" else "没有符合筛选条件的内容",
            )
        }
    }
}

private const val CONTINUE_TAB = "继续观看"


/**
 * Search and settings. Focus that reaches them with Up comes from the titles at the right of a
 * list (nothing else is below them), and goes on to the open tab instead.
 */
@Composable
private fun HeaderButtons(tabFocus: FocusRequester, lastKey: IntArray, onSearch: () -> Unit, onSettings: () -> Unit) {
    val scope = rememberCoroutineScope()
    Row(
        Modifier
            .onFocusChanged {
                if (it.hasFocus && lastKey[0] == KeyEvent.KEYCODE_DPAD_UP) {
                    scope.launch { runCatching { tabFocus.requestFocus() } }
                }
            }
            .focusGroup(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeaderButton(Icons.Default.Search, "搜索", onSearch)
        HeaderButton(Icons.Default.Settings, "设置", onSettings)
    }
}

@Composable
private fun HeaderButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(icon, contentDescription = label) }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ContinueWatching(recent: List<WatchRecord>, onResume: (WatchRecord) -> Unit, vm: HomeViewModel, up: FocusRequester) {
    if (recent.isEmpty()) {
        Message("还没有看到一半的节目")
        return
    }
    // Long-pressing a title opens its menu; afterwards focus goes back to that title,
    // or to the one now in its place when it was removed.
    var menuFor by remember { mutableStateOf<WatchRecord?>(null) }
    var lastIndex by remember { mutableIntStateOf(-1) }
    val cards = remember { mutableMapOf<String, FocusRequester>() }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(CardWidth),
        // Up out of the top row goes to the 继续观看 tab, not to whichever category tab is above
        // the title (its onFocus would switch tabs).
        modifier = Modifier
            .focusProperties { exit = { if (it == FocusDirection.Up) up else FocusRequester.Default } }
            .focusGroup(),
        contentPadding = PaddingValues(horizontal = 48.dp, vertical = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        itemsIndexed(recent, key = { _, r -> r.videoKey }) { i, r ->
            PosterCard(
                r.title, r.imageUrl, "${r.episodeName} · ${formatTime(r.positionMs)}",
                onClick = { onResume(r) },
                onLongClick = { lastIndex = i; menuFor = r },
                progress = r.progress,
                cardModifier = Modifier.focusRequester(cards.getOrPut(r.videoKey) { FocusRequester() }),
                onImageError = { vm.refreshPoster(r.videoKey, r.title, r.imageUrl) },
            )
            if (r.imageUrl == null) LaunchedEffect(r.videoKey) { vm.refreshPoster(r.videoKey, r.title, null) }
        }
    }
    menuFor?.let { r ->
        TitleMenu(
            r, vm.playerFor(r.videoKey),
            onResetPlayer = { vm.resetPlayer(r.videoKey); menuFor = null },
            onRemove = { vm.removeFromHistory(r.videoKey); menuFor = null },
            onDismiss = { menuFor = null },
        )
    }
    LaunchedEffect(menuFor, recent) {
        if (menuFor != null || lastIndex < 0) return@LaunchedEffect
        val target = recent.getOrNull(lastIndex.coerceAtMost(recent.lastIndex)) ?: return@LaunchedEffect
        runCatching { cards[target.videoKey]?.requestFocus() }
    }
}
