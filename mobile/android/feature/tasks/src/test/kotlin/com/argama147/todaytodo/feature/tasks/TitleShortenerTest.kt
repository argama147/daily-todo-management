package com.argama147.todaytodo.feature.tasks

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** 通知に出すタスク名の縮め方（L6） */
class TitleShortenerTest {
    @Test
    fun twentyChars_isKept() {
        val title = "あ".repeat(20)

        assertEquals(title, shortenTitle(title))
    }

    @Test
    fun twentyOneChars_isCutWithEllipsis() {
        assertEquals("あ".repeat(20) + "…", shortenTitle("あ".repeat(21)))
    }

    @Test
    fun empty_staysEmpty() {
        assertEquals("", shortenTitle(""))
        assertEquals("", shortenTitle("  "))
    }

    @Test
    fun newline_becomesSpace() {
        assertEquals("牛乳 卵", shortenTitle("牛乳\n卵"))
        assertEquals("牛乳 卵", shortenTitle("牛乳\r\n卵"))
    }

    /** 絵文字は1文字と数え、途中で切らない */
    @Test
    fun emoji_isNotCutInTheMiddle() {
        val family = "👨‍👩‍👧"
        val title = "あ".repeat(19) + family + "い"

        assertEquals("あ".repeat(19) + family + "…", shortenTitle(title))
    }
}
