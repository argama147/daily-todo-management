package com.argama147.todaytodo.feature.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.argama147.todo.shared.model.DueCategory
import kotlinx.datetime.LocalDate

internal val ListPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
internal val CardSpacing = Arrangement.spacedBy(8.dp)

private const val LOADING_CARD_COUNT = 5
private const val LOADING_TITLE_WIDTH = 0.7f
private const val LOADING_LABEL_WIDTH = 0.4f

/** 期限別の1区分 */
@Composable
internal fun DuePage(tab: DueTab, nothingForToday: Boolean, today: LocalDate, actions: TasksActions) {
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = ListPadding, verticalArrangement = CardSpacing) {
        if (tab.cards.isEmpty()) {
            // 空のときも引っ張って更新できるように、一覧の中に置く
            item { Message(emptyText(tab.category, nothingForToday), modifier = Modifier.fillParentMaxSize()) }
        }
        items(tab.cards, key = { it.task.id.value }) { card ->
            TaskCard(
                card = card,
                today = today,
                onCompletedChange = { actions.setCompleted(card.task.id, it) },
                onClick = { actions.openTask(card.task.id) },
                modifier = Modifier.animateItem(),
            )
        }
    }
}

@Composable
private fun emptyText(category: DueCategory, nothingForToday: Boolean): String = when (category) {
    DueCategory.TODAY ->
        stringResource(if (nothingForToday) R.string.tasks_empty_no_today else R.string.tasks_empty_all_done)

    DueCategory.COMPLETED_TODAY -> stringResource(R.string.tasks_empty_completed)

    else -> stringResource(R.string.tasks_empty_category, stringResource(category.labelRes))
}

/** 一覧の上に出す、内容についての断り */
@Composable
internal fun Notices(state: TasksUiState.Content) {
    state.staleSince?.let {
        Notice(
            text = stringResource(R.string.tasks_stale, formatDateTime(it)),
            icon = painterResource(R.drawable.ic_schedule),
        )
    }
    if (state.truncated) Notice(text = stringResource(R.string.tasks_truncated))
}

@Composable
private fun Notice(text: String, icon: Painter? = null) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(text, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** 取得を待つ間に、カードの場所だけを見せる */
@Composable
internal fun LoadingCards() {
    val description = stringResource(R.string.tasks_loading)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(ListPadding)
            .clearAndSetSemantics { contentDescription = description },
        verticalArrangement = CardSpacing,
    ) {
        repeat(LOADING_CARD_COUNT) { LoadingCard() }
    }
}

@Composable
private fun LoadingCard() {
    Card(colors = taskCardColors(), modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            LoadingBar(modifier = Modifier.size(24.dp))
            Column(modifier = Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LoadingBar(modifier = Modifier.fillMaxWidth(LOADING_TITLE_WIDTH).height(14.dp))
                LoadingBar(modifier = Modifier.fillMaxWidth(LOADING_LABEL_WIDTH).height(12.dp))
            }
        }
    }
}

@Composable
private fun LoadingBar(modifier: Modifier) {
    Box(modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape))
}

/** 見せるものがなく、取得もできなかった */
@Composable
internal fun LoadFailed(onRetry: () -> Unit) {
    Message(
        text = stringResource(R.string.tasks_load_failed),
        detail = stringResource(R.string.tasks_load_failed_detail),
        modifier = Modifier.scrollableMessage(),
    ) {
        Button(onClick = onRetry) { Text(stringResource(R.string.tasks_reload)) }
    }
}

/** 一覧の外に出す [Message] でも、引っ張って更新できるようにする */
@Composable
internal fun Modifier.scrollableMessage(): Modifier = fillMaxSize().verticalScroll(rememberScrollState())

/** 一覧の代わりに、真ん中に出す言葉 */
@Composable
internal fun Message(
    text: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    action: @Composable () -> Unit = {},
) {
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text(text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        if (detail != null) {
            Text(
                detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        action()
    }
}
