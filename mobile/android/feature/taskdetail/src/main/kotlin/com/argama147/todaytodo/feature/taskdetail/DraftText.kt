package com.argama147.todaytodo.feature.taskdetail

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus

/** タイトルの最大の長さ（Google Tasks の上限） */
internal const val TITLE_MAX_LENGTH = 1_024

/** メモの最大の長さ（Google Tasks の上限） */
internal const val NOTES_MAX_LENGTH = 8_192

private val LineBreaks = Regex("""[\r\n]+""")

/** 入力欄に入れる文字。改行は空白にし、上限を超えた分は入れない */
internal fun sanitizeTitleInput(raw: String): String = raw.replace(LineBreaks, " ").take(TITLE_MAX_LENGTH)

internal fun sanitizeNotesInput(raw: String): String = raw.take(NOTES_MAX_LENGTH)

/** 保存するタイトル。前後の空白を除く。空なら保存しない */
internal fun normalizeTitle(raw: String): String = raw.replace(LineBreaks, " ").trim()

/** 保存するメモ。最後の空白と改行を除く。空ならメモなし */
internal fun normalizeNotes(raw: String): String? = raw.trimEnd().ifEmpty { null }

/** 「来週へ」の日付。今日より後の、いちばん近い月曜（S2）。月曜なら7日後、日曜なら翌日 */
internal fun nextWeekStart(
    today: LocalDate,
): LocalDate = today + DatePeriod(days = DAYS_IN_WEEK + 1 - today.dayOfWeek.isoDayNumber)

private const val DAYS_IN_WEEK = 7
