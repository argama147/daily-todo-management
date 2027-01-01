package com.argama147.todaytodo.feature.taskdetail

import kotlinx.datetime.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class DraftTextTest {
    /** 月曜に押すと7日後（S2） */
    @Test
    fun nextWeekStart_onMonday_isSevenDaysLater() {
        assertEquals(LocalDate(2027, 1, 4), nextWeekStart(LocalDate(2026, 12, 28)))
    }

    /** 日曜に押すと翌日（S2） */
    @Test
    fun nextWeekStart_onSunday_isTomorrow() {
        assertEquals(LocalDate(2026, 12, 28), nextWeekStart(LocalDate(2026, 12, 27)))
    }

    /** 年をまたいでも、次の月曜になる */
    @Test
    fun nextWeekStart_acrossNewYear() {
        assertEquals(LocalDate(2027, 1, 4), nextWeekStart(LocalDate(2026, 12, 30)))
        assertEquals(LocalDate(2027, 1, 4), nextWeekStart(LocalDate(2027, 1, 1)))
    }

    /** 火曜から土曜は、同じ週の次の月曜 */
    @Test
    fun nextWeekStart_onSaturday_isTwoDaysLater() {
        assertEquals(LocalDate(2026, 12, 28), nextWeekStart(LocalDate(2026, 12, 26)))
    }

    /** 貼り付けた改行は空白にし、上限を超えた分は入れない */
    @Test
    fun sanitizeTitleInput_replacesLineBreaksAndCuts() {
        assertEquals("a b c", sanitizeTitleInput("a\nb\r\nc"))
        assertEquals(TITLE_MAX_LENGTH, sanitizeTitleInput("あ".repeat(TITLE_MAX_LENGTH + 5)).length)
    }

    @Test
    fun sanitizeNotesInput_cutsLongText() {
        assertEquals(NOTES_MAX_LENGTH, sanitizeNotesInput("あ".repeat(NOTES_MAX_LENGTH + 5)).length)
    }

    /** タイトルは前後の空白を除く */
    @Test
    fun normalizeTitle_trims() {
        assertEquals("牛乳", normalizeTitle("  牛乳\n"))
        assertEquals("", normalizeTitle("  \n "))
    }

    /** メモは最後の空白と改行だけを除き、空ならメモなしにする */
    @Test
    fun normalizeNotes_trimsEndAndEmptyIsNull() {
        val lines = listOf("  一行目", "二行目")
        assertEquals(
            lines.joinToString(System.lineSeparator()),
            normalizeNotes(lines.joinToString(System.lineSeparator()) + System.lineSeparator() + " "),
        )
        assertNull(normalizeNotes(" \n"))
    }
}
