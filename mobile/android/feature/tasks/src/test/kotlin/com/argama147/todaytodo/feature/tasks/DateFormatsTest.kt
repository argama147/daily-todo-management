package com.argama147.todaytodo.feature.tasks

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DateFormatsTest {
    private val today = LocalDate(2026, 12, 25)

    /** 年末に見る来年1月の期限は、年がなくても迷わない */
    @Test
    fun nearDate_omitsYear() {
        assertEquals("12月20日（日）", formatDueDate(LocalDate(2026, 12, 20), today))
        assertEquals("1月8日（金）", formatDueDate(LocalDate(2027, 1, 8), today))
    }

    @Test
    fun farDate_showsYear() {
        assertEquals("2027年7月13日（火）", formatDueDate(LocalDate(2027, 7, 13), today))
        assertEquals("2026年1月5日（月）", formatDueDate(LocalDate(2026, 1, 5), today))
    }

    @Test
    fun dateTime_usesTwoDigitMinutes() {
        assertEquals("12月24日 9:05", formatDateTime(LocalDateTime(2026, 12, 24, 9, 5)))
    }
}
