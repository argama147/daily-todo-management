package com.argama147.todaytodo.feature.taskdetail

import com.argama147.todo.shared.model.TaskListId
import kotlinx.datetime.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AddTaskInputTest {
    /** 書きかけは、タイトルかメモに文字があるとき。空白と改行だけ、期限かリストだけを変えたときは、書きかけではない */
    @Test
    fun isDirty_onlyWithRealText() {
        assertFalse(AddTaskInput().isDirty)
        assertFalse(AddTaskInput(title = " \n ", notes = "\n  ").isDirty)
        assertFalse(AddTaskInput(due = LocalDate(2026, 12, 30), listId = TaskListId("a")).isDirty)
        assertTrue(AddTaskInput(title = "牛乳").isDirty)
        assertTrue(AddTaskInput(notes = "メモ").isDirty)
    }

    /** 空白と改行だけのタイトルは空とみなし、追加できない */
    @Test
    fun canSubmit_needsTitle() {
        assertFalse(AddTaskInput(notes = "メモ").canSubmit)
        assertFalse(AddTaskInput(title = "  ").canSubmit)
        assertTrue(AddTaskInput(title = " a ").canSubmit)
    }

    /** 日曜は「明日」と「来週」が同じ日なので、「明日」だけを選んだ色にする */
    @Test
    fun dueChoice_onSunday_prefersTomorrow() {
        val sunday = LocalDate(2027, 1, 3)
        val monday = LocalDate(2027, 1, 4)

        assertEquals(AddDueChoice.TOMORROW, dueChoiceOf(monday, sunday))
        assertEquals(AddDueChoice.NEXT_WEEK, dueChoiceOf(LocalDate(2027, 1, 11), monday))
        assertEquals(AddDueChoice.TODAY, dueChoiceOf(sunday, sunday))
        assertEquals(AddDueChoice.NONE, dueChoiceOf(null, sunday))
        assertEquals(AddDueChoice.DATE, dueChoiceOf(LocalDate(2027, 2, 1), sunday))
    }

    /** 日付が変わったら、選んだ日付は変えず、ボタンの色と言葉だけが合わせ直される */
    @Test
    fun dueChoice_followsToday_whileDateStays() {
        val due = LocalDate(2026, 12, 30)

        assertEquals(AddDueChoice.TOMORROW, dueChoiceOf(due, LocalDate(2026, 12, 29)))
        assertEquals(AddDueChoice.TODAY, dueChoiceOf(due, LocalDate(2026, 12, 30)))
    }
}
