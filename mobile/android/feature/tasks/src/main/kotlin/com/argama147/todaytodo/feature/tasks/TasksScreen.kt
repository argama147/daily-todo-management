package com.argama147.todaytodo.feature.tasks

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.argama147.todaytodo.core.designsystem.CountBadge
import com.argama147.todo.shared.model.DueCategory
import com.argama147.todo.shared.model.ViewMode
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate

@Composable
internal fun TasksScreen(
    state: TasksUiState,
    actions: TasksActions,
    modifier: Modifier = Modifier,
    holdMessages: Boolean = false,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    // 追加のシートの後ろに隠れたまま時間が過ぎないように、シートが開いている間は出さずに待たせる
    MessageEffect((state as? TasksUiState.Content)?.message.takeUnless { holdMessages }, snackbarHostState, actions)
    // ＋ボタンは、Snackbar が出ている間その上に動かす。Scaffold の floatingActionButton は逆に Snackbar を上へ置く
    var snackbarHeight by remember { mutableIntStateOf(0) }
    val snackbarLift = with(LocalDensity.current) { snackbarHeight.toDp() }

    Scaffold(
        modifier = modifier,
        topBar = { TasksTopBar(state.tabs?.viewMode, actions) },
        snackbarHost = {
            SnackbarHost(snackbarHostState, modifier = Modifier.onSizeChanged { snackbarHeight = it.height })
        },
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding).fillMaxSize()) {
            // 出すタブが変わったら、ページの番号が別のタブを指さないように作り直す
            when (val tabs = state.tabs) {
                // 設定を読み終わるまでの一瞬。表示方式が分からないので、何も出さない
                null -> Unit

                is TasksTabs.ByDue -> key(tabs.tabs.map { it.category }) {
                    DuePager(tabs, state, actions, snackbarLift)
                }

                is TasksTabs.ByList -> key(tabs.tabs.map { it.list.id }) {
                    ListPager(tabs, state, actions, snackbarLift)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TasksTopBar(viewMode: ViewMode?, actions: TasksActions) {
    var menuOpen by remember { mutableStateOf(false) }
    TopAppBar(
        title = { ViewModeSwitch(viewMode, onSelect = actions.selectViewMode) },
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
                            actions.refresh()
                        },
                    )
                }
            }
        },
    )
}

/** 期限別とリスト別の切り替え（L1） */
@Composable
private fun ViewModeSwitch(selected: ViewMode?, onSelect: (ViewMode) -> Unit) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.width(232.dp)) {
        ViewMode.entries.forEachIndexed { index, viewMode ->
            SegmentedButton(
                selected = viewMode == selected,
                onClick = { onSelect(viewMode) },
                shape = SegmentedButtonDefaults.itemShape(index, ViewMode.entries.size),
                icon = {},
            ) {
                Text(stringResource(viewMode.labelRes))
            }
        }
    }
}

@get:StringRes
private val ViewMode.labelRes: Int
    get() = when (this) {
        ViewMode.BY_DUE -> R.string.tasks_view_by_due
        ViewMode.BY_LIST -> R.string.tasks_view_by_list
    }

@Composable
private fun DuePager(tabs: TasksTabs.ByDue, state: TasksUiState, actions: TasksActions, fabLift: Dp) {
    TasksPager(
        tabs = tabs.tabs.map {
            PageTab(
                key = it.category.name,
                label = stringResource(it.category.labelRes),
                count = it.count,
                urgent = it.category == DueCategory.EXPIRED,
            )
        },
        initialPage = tabs.tabs.indexOfFirst { it.category == tabs.initialTab },
        emptyText = stringResource(R.string.tasks_empty_no_tabs),
        onTabShown = { actions.dueTabShown(tabs.tabs[it].category) },
        state = state,
        actions = actions,
        fabLift = fabLift,
    ) { page, today -> DuePage(tabs.tabs[page], tabs.nothingForToday, today, actions) }
}

@Composable
private fun ListPager(tabs: TasksTabs.ByList, state: TasksUiState, actions: TasksActions, fabLift: Dp) {
    TasksPager(
        tabs = tabs.tabs.map { tab ->
            PageTab(
                key = tab.list.id.value,
                label = tab.list.title.ifBlank { stringResource(R.string.tasks_untitled_list) },
                count = tab.count,
            )
        },
        initialPage = tabs.tabs.indexOfFirst { it.list.id == tabs.initialTab },
        emptyText = stringResource(R.string.tasks_empty_no_lists),
        onTabShown = { actions.listTabShown(tabs.tabs[it].list.id) },
        state = state,
        actions = actions,
        fabLift = fabLift,
    ) { page, today ->
        ListPage(tabs.tabs[page], today, actions)
    }
}

/** タブ1つの見出し。[key] は、同じ表示方式の中で重ならないもの */
private data class PageTab(val key: String, val label: String, val count: Int, val urgent: Boolean = false)

/**
 * タブと、横スワイプで移るページ。どちらの表示方式でも同じ。
 *
 * @param emptyText 一覧はあるのに、出すタブが1つもないときの言葉
 * @param page 一覧があるときの中身。引数はタブの番号と今日
 */
@Composable
private fun TasksPager(
    tabs: List<PageTab>,
    initialPage: Int,
    emptyText: String,
    onTabShown: (Int) -> Unit,
    state: TasksUiState,
    actions: TasksActions,
    fabLift: Dp,
    page: @Composable (Int, LocalDate) -> Unit,
) {
    val pagerState = rememberPagerState(initialPage.coerceAtLeast(0)) { tabs.size }
    val currentOnTabShown by rememberUpdatedState(onTabShown)
    LaunchedEffect(pagerState) {
        // 最初の1つは開いたときのタブなので、覚え直さない
        snapshotFlow { pagerState.settledPage }.drop(1).collect { currentOnTabShown(it) }
    }

    Box {
        Column {
            if (tabs.isNotEmpty()) TasksTabRow(tabs, pagerState)
            if (state is TasksUiState.Content) Notices(state)
            Box {
                RefreshBox(state, actions) {
                    if (tabs.isEmpty()) {
                        PageBody(state, actions) { Message(emptyText, modifier = Modifier.scrollableMessage()) }
                    } else {
                        HorizontalPager(state = pagerState, key = { tabs[it].key }) { index ->
                            PageBody(state, actions) { today -> page(index, today) }
                        }
                    }
                }
                if (state is TasksUiState.Content && state.refreshing == RefreshTrigger.AUTO) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter))
                }
            }
        }
        if (state is TasksUiState.Content) {
            // スワイプの途中でも、見えているタブ（currentPage）で決める。覚えたタブは直後には古い
            val start = addStartOf(state, pagerState.currentPage)
            if (start != null) AddButton(onClick = { actions.addTask(start) }, lift = fabLift)
        }
    }
}

/** 右下の＋。Snackbar が出ている間は、その上に動かす */
@Composable
private fun BoxScope.AddButton(onClick: () -> Unit, lift: Dp) {
    val bottom by animateDpAsState(AddButtonMargin + lift, label = "add-button-lift")
    val description = stringResource(R.string.tasks_add_button)
    FloatingActionButton(
        onClick = onClick,
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(end = AddButtonMargin, bottom = bottom)
            .semantics { contentDescription = description },
    ) {
        Icon(painterResource(R.drawable.ic_add), contentDescription = null)
    }
}

private val AddButtonMargin = 16.dp

@Composable
private fun TasksTabRow(tabs: List<PageTab>, pagerState: PagerState) {
    val scope = rememberCoroutineScope()
    PrimaryScrollableTabRow(selectedTabIndex = pagerState.currentPage, edgePadding = 0.dp) {
        tabs.forEachIndexed { index, tab ->
            Tab(
                selected = index == pagerState.currentPage,
                onClick = { scope.launch { pagerState.animateScrollToPage(index) } },
                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                text = { TabLabel(tab) },
            )
        }
    }
}

/** タブの名前と、右上の件数。名前が2文字だと BadgedBox では件数が文字に重なるので、横に並べる */
@Composable
private fun TabLabel(tab: PageTab) {
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = tab.label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 200.dp),
        )
        CountBadge(count = tab.count, urgent = tab.urgent, modifier = Modifier.offset(y = (-4).dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RefreshBox(state: TasksUiState, actions: TasksActions, content: @Composable () -> Unit) {
    PullToRefreshBox(
        isRefreshing = (state as? TasksUiState.Content)?.refreshing == RefreshTrigger.PULL,
        onRefresh = actions.pullToRefresh,
    ) { content() }
}

/** 一覧がないときは、どのタブでも読み込み中か失敗を出す */
@Composable
private fun PageBody(state: TasksUiState, actions: TasksActions, content: @Composable (LocalDate) -> Unit) {
    when (state) {
        is TasksUiState.Loading -> LoadingCards()
        is TasksUiState.Failed -> LoadFailed(onRetry = actions.refresh)
        is TasksUiState.Content -> content(state.today)
    }
}
