package com.argama147.todaytodo.feature.tasks

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toJavaLocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

// 画面の言葉は日本語だけなので、端末の言語に合わせず日本語で書く
private val DateFormat = DateTimeFormatter.ofPattern("M月d日（E）", Locale.JAPAN)
private val DateWithYearFormat = DateTimeFormatter.ofPattern("y年M月d日（E）", Locale.JAPAN)
private val DateTimeFormat = DateTimeFormatter.ofPattern("M月d日 H:mm", Locale.JAPAN)

/** 年を省いても、どの年か迷わない日数（半年） */
private const val DAYS_WITHOUT_YEAR = 180

/** 期限の日付。今日から半年より離れていたら、年も付ける */
internal fun formatDueDate(due: LocalDate, today: LocalDate): String {
    val format = if (abs(today.daysUntil(due)) > DAYS_WITHOUT_YEAR) DateWithYearFormat else DateFormat
    return format.format(due.toJavaLocalDate())
}

internal fun formatDateTime(dateTime: LocalDateTime): String = DateTimeFormat.format(dateTime.toJavaLocalDateTime())
