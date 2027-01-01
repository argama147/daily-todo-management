package com.argama147.todaytodo

import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import com.argama147.todaytodo.feature.taskdetail.DetailDraft
import com.argama147.todaytodo.feature.taskdetail.TextField

/** 画面の切り替えの、1つ1つの行き先 */
internal sealed interface Screen {
    /** ナビゲーションの中で、同じ画面を見分ける印 */
    val key: String

    data object Tasks : Screen {
        override val key = "tasks"
    }

    /** タスクの詳細。[drafts] は「入力に戻る」で開き直すときの、入力した文字（欄ごと） */
    data class Detail(val taskId: String, val drafts: List<DetailDraft> = emptyList()) : Screen {
        override val key = "detail:$taskId:" + drafts.joinToString(":") { "${it.field}:${it.text}" }
    }
}

/** アプリが作り直されても、開いていた画面に戻れるようにする */
internal val BackStackSaver = listSaver<SnapshotStateList<Screen>, List<String>>(
    save = { stack -> stack.map(Screen::encode) },
    restore = { saved -> saved.map(::decodeScreen).toMutableStateList() },
)

private const val TASKS = "tasks"
private const val DETAIL = "detail"

private fun Screen.encode(): List<String> = when (this) {
    Screen.Tasks -> listOf(TASKS)

    // 詳細の印、タスク、そのあとに欄と文字を1組ずつ並べる
    is Screen.Detail -> listOf(DETAIL, taskId) + drafts.flatMap { listOf(it.field.name, it.text) }
}

private fun decodeScreen(saved: List<String>): Screen = when (saved.first()) {
    DETAIL -> Screen.Detail(
        taskId = saved[1],
        drafts = saved.drop(2).chunked(2).map { (field, text) -> DetailDraft(TextField.valueOf(field), text) },
    )

    else -> Screen.Tasks
}
