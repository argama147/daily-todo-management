package com.argama147.todaytodo.feature.tasks

import java.text.BreakIterator

/** 通知に出すタスク名の最大の長さ。超えたら先頭のこの数だけを出し、「…」を足す（L6） */
internal const val MESSAGE_TITLE_LENGTH = 20

/**
 * 通知に出すタスク名に縮める。改行は空白にし、長ければ先頭の [MESSAGE_TITLE_LENGTH] 文字と「…」にする。
 * 絵文字などの途中では切らない。空なら空のまま返すので、「(タイトルなし)」は呼び出し側で出す。
 */
internal fun shortenTitle(title: String): String {
    val oneLine = title.replace(Regex("""\s*[\r\n]+\s*"""), " ").trim()
    val boundaries = BreakIterator.getCharacterInstance().apply { setText(oneLine) }
    var end = boundaries.first()
    repeat(MESSAGE_TITLE_LENGTH) {
        val next = boundaries.next()
        if (next == BreakIterator.DONE) return oneLine
        end = next
    }
    return if (boundaries.next() == BreakIterator.DONE) oneLine else oneLine.substring(0, end) + "…"
}
