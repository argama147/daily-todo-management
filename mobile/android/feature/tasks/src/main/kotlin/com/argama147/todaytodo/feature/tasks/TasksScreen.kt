package com.argama147.todaytodo.feature.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.argama147.todaytodo.core.designsystem.CountBadge
import com.argama147.todo.shared.model.DueCategory
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

@Composable
internal fun TasksScreen(state: TasksUiState, actions: TasksActions, modifier: Modifier = Modifier) {
    val snackbarHostState = remember { SnackbarHostState() }
    MessageEffect((state as? TasksUiState.Content)?.message, snackbarHostState, actions)

    Scaffold(
        modifier = modifier,
        topBar = { TasksTopBar(onRefresh = actions.refresh) },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding).fillMaxSize()) {
            when {
                state.tabs.isNotEmpty() -> {
                    // 出す区分が変わったら、ページの番号が別の区分を指さないように作り直す
                    key(state.tabs.map { it.category }) { DuePager(state, actions) }
                }

                state is TasksUiState.Content -> Message(stringResource(R.string.tasks_empty_no_tabs))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TasksTopBar(onRefresh: () -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    TopAppBar(
        title = { Text(stringResource(R.string.tasks_title)) },
        actions = {
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.tasks_menu))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.tasks_refresh)) },
                        onClick = {
                            menuOpen = false
                            onRefresh()
                        },
                    )
                }
            }
        },
    )
}

/** 区分のタブと、横スワイプで移るページ */
@Composable
private fun DuePager(state: TasksUiState, actions: TasksActions) {
    val tabs = state.tabs
    val pagerState = rememberPagerState(
        initialPage = tabs.indexOfFirst { it.category == state.initialTab }.coerceAtLeast(0),
    ) { tabs.size }

    val currentTabs by rememberUpdatedState(tabs)
    val tabShown by rememberUpdatedState(actions.tabShown)
    LaunchedEffect(pagerState) {
        // 最初の1つは開いたときのタブなので、覚え直さない
        snapshotFlow { pagerState.settledPage }.drop(1).collect { tabShown(currentTabs[it].category) }
    }

    Column {
        DueTabRow(tabs, pagerState)
        if (state is TasksUiState.Content) Notices(state)
        Box {
            RefreshablePages(state, pagerState, actions)
            if (state is TasksUiState.Content && state.refreshing == RefreshTrigger.AUTO) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter))
            }
        }
    }
}

@Composable
private fun DueTabRow(tabs: List<DueTab>, pagerState: PagerState) {
    val scope = rememberCoroutineScope()
    PrimaryScrollableTabRow(selectedTabIndex = pagerState.currentPage, edgePadding = 0.dp) {
        tabs.forEachIndexed { index, tab ->
            Tab(
                selected = index == pagerState.currentPage,
                onClick = { scope.launch { pagerState.animateScrollToPage(index) } },
                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                text = { DueTabLabel(tab) },
            )
        }
    }
}

/** 区分の名前と、右上の件数。名前が2文字だと BadgedBox では件数が文字に重なるので、横に並べる */
@Composable
private fun DueTabLabel(tab: DueTab) {
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(tab.category.labelRes))
        CountBadge(
            count = tab.count,
            urgent = tab.category == DueCategory.EXPIRED,
            modifier = Modifier.offset(y = (-4).dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RefreshablePages(state: TasksUiState, pagerState: PagerState, actions: TasksActions) {
    PullToRefreshBox(
        isRefreshing = (state as? TasksUiState.Content)?.refreshing == RefreshTrigger.PULL,
        onRefresh = actions.pullToRefresh,
    ) {
        HorizontalPager(state = pagerState, key = { state.tabs[it].category }) { page ->
            val category = state.tabs[page].category
            when (state) {
                is TasksUiState.Loading -> LoadingCards()
                is TasksUiState.Failed -> LoadFailed(onRetry = actions.refresh)
                is TasksUiState.Content -> DuePage(category, state)
            }
        }
    }
}

@Composable
private fun MessageEffect(message: TasksMessage?, snackbarHostState: SnackbarHostState, actions: TasksActions) {
    if (message == null) return
    val text = when (message) {
        TasksMessage.RefreshFailed -> stringResource(R.string.tasks_refresh_failed)
    }
    val retry = stringResource(R.string.tasks_retry)
    val currentActions by rememberUpdatedState(actions)
    LaunchedEffect(message) {
        when (snackbarHostState.showSnackbar(text, actionLabel = retry)) {
            SnackbarResult.ActionPerformed -> currentActions.refresh()
            SnackbarResult.Dismissed -> currentActions.messageShown()
        }
    }
}
