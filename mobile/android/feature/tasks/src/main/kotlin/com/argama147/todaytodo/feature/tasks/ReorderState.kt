package com.argama147.todaytodo.feature.tasks

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.platform.LocalHapticFeedback
import com.argama147.todo.shared.model.TaskId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

/** 端に近づいたとみなす幅と、そのとき1フレームで送る量。どちらも、つかんだカードの高さに対する割合 */
private const val EDGE_FRACTION = 0.5f
private const val SCROLL_FRACTION = 0.12f

/** 放した後、新しい並び順の一覧が届くのを待つ時間。届かなければ、届いている一覧のとおりに戻す */
private val DROP_TIMEOUT = 2.seconds

/**
 * 長押しでの並べ替え（Q21）。
 *
 * つかんでいる間は手元の並び順で見せ、放したときに1度だけ [onMove] を呼ぶ。
 * 指は一覧全体で受ける。カードで受けると、画面の外へ送られたときに途切れる。
 */
@Stable
internal class ReorderState(
    val listState: LazyListState,
    private val scope: CoroutineScope,
    private val onMove: (TaskId, previousId: TaskId?) -> Unit,
) {
    private var upstream by mutableStateOf<List<TaskCardState>>(emptyList())

    /** 手元の並び順。null なら、届いている一覧のとおり */
    private var order by mutableStateOf<List<TaskId>?>(null)

    var draggedId by mutableStateOf<TaskId?>(null)
        private set

    /** つかんだカードの上端。一覧の表示範囲の中での位置 */
    private var draggedTop by mutableFloatStateOf(0f)

    /** 放したカード。置き場所に収まるまで、[settlingOffset] だけずらして見せる */
    private var settlingId by mutableStateOf<TaskId?>(null)
    private var settlingOffset by mutableFloatStateOf(0f)
    private var settlingJob: Job? = null

    /** 見せる順のカード */
    val cards: List<TaskCardState> by derivedStateOf {
        val byId = upstream.associateBy { it.task.id }
        order?.mapNotNull { byId[it] }?.takeIf { it.size == byId.size } ?: upstream
    }

    /** つかんだカードと、一緒に動くサブタスク */
    private val draggedIds: Set<TaskId> by derivedStateOf { cards.blockIds(draggedId) }
    private val settlingIds: Set<TaskId> by derivedStateOf { cards.blockIds(settlingId) }

    /** 一覧が届いた。順番かタスクが変わったら、手元の並び順をやめて届いたものに合わせる */
    fun update(cards: List<TaskCardState>) {
        if (cards == upstream) return
        val changed = cards.map { it.task.id } != upstream.map { it.task.id }
        upstream = cards
        if (changed) {
            order = null
            draggedId = null
        }
    }

    fun isDragged(id: TaskId): Boolean = id in draggedIds

    /** 指か、放した後の動きに合わせて、一覧の並びと別に動いているか */
    fun isMoving(id: TaskId): Boolean = id in draggedIds || id in settlingIds

    /** 本来の場所からのずれ */
    fun offsetOf(id: TaskId): Float = when {
        id in draggedIds -> draggedId?.let(listState::itemOf)?.let { draggedTop - it.offset } ?: 0f
        id in settlingIds -> settlingOffset
        else -> 0f
    }

    /** @return そこにつかめるカードがあったか */
    fun start(y: Float): Boolean {
        val top = y + listState.layoutInfo.viewportStartOffset
        val item = listState.layoutInfo.visibleItemsInfo
            .firstOrNull { top >= it.offset && top < it.offset + it.size } ?: return false
        val card = cards.firstOrNull { it.task.id.value == item.key } ?: return false
        // 応答を待っている仮のカードは、ID が替わるので動かせない
        if (card.pending) return false
        val id = card.task.id
        order = cards.map { it.task.id }
        draggedTop = item.offset.toFloat()
        draggedId = id
        return true
    }

    fun dragBy(delta: Float) {
        if (draggedId == null) return
        draggedTop += delta
        swapIfPassed()
    }

    fun drop() {
        val id = draggedId ?: return
        settle(id)
        val previousId = cards.previousSiblingOf(id)
        if (previousId == upstream.previousSiblingOf(id)) {
            order = null
            return
        }
        onMove(id, previousId)
        val dropped = order
        scope.launch {
            delay(DROP_TIMEOUT)
            if (draggedId == null && order === dropped) order = null
        }
    }

    fun cancel() {
        val id = draggedId ?: return
        settle(id)
        order = null
    }

    /** つかんでいる間、1フレームごとに、端にあれば一覧を送り、隣を過ぎていれば入れ替える */
    suspend fun followDrag() {
        while (draggedId != null) {
            withFrameNanos { }
            val item = draggedId?.let(listState::itemOf) ?: continue
            val delta = listState.edgeScroll(draggedTop, item.size)
            if (delta != 0f) listState.scrollBy(delta)
            swapIfPassed()
        }
    }

    private fun settle(id: TaskId) {
        settlingOffset = offsetOf(id)
        draggedId = null
        settlingId = id
        settlingJob?.cancel()
        settlingJob = scope.launch {
            animate(initialValue = settlingOffset, targetValue = 0f) { value, _ -> settlingOffset = value }
            settlingId = null
        }
    }

    /** 隣のかたまりの半分を過ぎたら、入れ替える */
    private fun swapIfPassed() {
        val id = draggedId ?: return
        val current = cards
        // 入れ替えた直後は、並べ直した場所がまだ分からない。次の動きまで待つ
        val shownIds = listState.layoutInfo.visibleItemsInfo.map { it.key }
        val expected = current.map { it.task.id.value }.filter { it in shownIds }
        if (shownIds.filter { it in expected } != expected) return

        val index = current.indexOfTask(id) ?: return
        val item = listState.itemOf(id) ?: return
        val shift = draggedTop - item.offset
        val swapped = if (shift > 0) {
            val moved = current.movedDown(id) ?: return
            // 前に出てくるものの高さ。画面の外の分は数えない
            val passed = moved.subList(index, moved.indexOfTask(id) ?: return)
            moved.takeIf { shift > listState.heightOf(passed) / 2 }
        } else {
            val moved = current.movedUp(id) ?: return
            val passed = current.subList(moved.indexOfTask(id) ?: return, index)
            moved.takeIf { -shift > listState.heightOf(passed) / 2 }
        } ?: return

        // 一番上に見えているカードを動かすと、一覧がそれを追って送られてしまうので、今の位置にとどめる
        listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
        order = swapped.map { it.task.id }
    }
}

private fun LazyListState.itemOf(id: TaskId): LazyListItemInfo? =
    layoutInfo.visibleItemsInfo.firstOrNull { it.key == id.value }

private fun LazyListState.heightOf(cards: List<TaskCardState>): Float {
    val items = cards.mapNotNull { itemOf(it.task.id) }
    // 1つも見えていなければ、入れ替えない
    if (items.isEmpty()) return Float.POSITIVE_INFINITY
    return items.sumOf { it.size + layoutInfo.mainAxisItemSpacing }.toFloat()
}

/** 上端が [top]、高さが [size] のカードが端にあるとき、1フレームで送る量。端になければ 0 */
private fun LazyListState.edgeScroll(top: Float, size: Int): Float {
    val edge = size * EDGE_FRACTION
    return when {
        top - layoutInfo.viewportStartOffset < edge -> -size * SCROLL_FRACTION
        layoutInfo.viewportEndOffset - (top + size) < edge -> size * SCROLL_FRACTION
        else -> 0f
    }
}

@Composable
internal fun rememberReorderState(
    cards: List<TaskCardState>,
    listState: LazyListState,
    onMove: (TaskId, previousId: TaskId?) -> Unit,
): ReorderState {
    val scope = rememberCoroutineScope()
    val currentOnMove by rememberUpdatedState(onMove)
    val state =
        remember(listState) { ReorderState(listState, scope) { id, previousId -> currentOnMove(id, previousId) } }
    state.update(cards)
    LaunchedEffect(state, state.draggedId) { state.followDrag() }
    return state
}

/** 一覧に付ける。[enabled] は手動順のときだけ */
@Composable
internal fun Modifier.reorderable(state: ReorderState, enabled: Boolean): Modifier {
    if (!enabled) return this
    val haptic = LocalHapticFeedback.current
    return pointerInput(state) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val press = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            if (!state.start(press.position.y)) return@awaitEachGesture
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            try {
                followPointer(down.id, onMove = state::dragBy, onUp = state::drop)
            } finally {
                // 放す前に途切れたとき。放した後なら何もしない
                state.cancel()
            }
        }
    }
}

/**
 * つかんだ指を追う。一覧の送りや引っ張って更新より先に受け取り（[PointerEventPass.Initial]）、そちらには渡さない。
 */
private suspend fun AwaitPointerEventScope.followPointer(id: PointerId, onMove: (Float) -> Unit, onUp: () -> Unit) {
    while (true) {
        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == id } ?: return
        if (change.changedToUpIgnoreConsumed()) {
            change.consume()
            onUp()
            return
        }
        onMove(change.positionChangeIgnoreConsumed().y)
        change.consume()
    }
}
