package com.argama147.todaytodo.feature.taskdetail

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
private val ShortDateFormat = DateTimeFormatter.ofPattern("M/d(E)", Locale.JAPAN)
private val DateTimeFormat = DateTimeFormatter.ofPattern("M月d日（E）H:mm", Locale.JAPAN)

/** 年を省いても、どの年か迷わない日数（半年） */
private const val DAYS_WITHOUT_YEAR = 180

/** 日付。今日から半年より離れていたら、年も付ける（一覧の札と同じ決まり） */
internal fun formatDate(date: LocalDate, today: LocalDate): String {
    val format = if (abs(today.daysUntil(date)) > DAYS_WITHOUT_YEAR) DateWithYearFormat else DateFormat
    return format.format(date.toJavaLocalDate())
}

/** 「来週へ」のボタンに添える、短い日付 */
internal fun formatShortDate(date: LocalDate): String = ShortDateFormat.format(date.toJavaLocalDate())

internal fun formatDateTime(dateTime: LocalDateTime): String = DateTimeFormat.format(dateTime.toJavaLocalDateTime())
