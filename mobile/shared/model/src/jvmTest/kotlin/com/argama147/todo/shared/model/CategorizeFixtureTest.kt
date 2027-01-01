package com.argama147.todo.shared.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/**
 * 期限別の区分の共通テストケース（api/fixtures/categorize/cases.json）を全件回す。
 * ファイルを読むので commonTest ではなく jvmTest に置く。
 */
class CategorizeFixtureTest {
    private val json = Json { ignoreUnknownKeys = true }

    // Gradle はモジュールのフォルダ（mobile/shared/model）でテストを動かす
    private val fixture: Fixture =
        json.decodeFromString(File("../../../api/fixtures/categorize/cases.json").readText())

    @Test
    fun categories_matchFixture() {
        assertEquals(fixture.categories, DueCategory.entries.map { it.name })
    }

    /** 9区分と「期限別に出ない」のどれにも例があること。例が読めずに素通りするのも防ぐ */
    @Test
    fun cases_coverEveryResult() {
        assertEquals(fixture.categories.toSet() + null, fixture.cases.map { it.expected }.toSet())
    }

    /** 今の時刻と端末のタイムゾーンから、期待どおりの「今日」が出る */
    @Test
    fun today_matchesFixture() {
        assertAllCases({ it.today.toString() }) { case ->
            Instant.parse(case.now).toLocalDateTime(TimeZoneContext.System.get(case.timeZone)).date.toString()
        }
    }

    @Test
    fun categoryOf_matchesFixture() {
        assertAllCases({ it.expected }) { case ->
            TaskCategorizer.categoryOf(case.task.toTask(), case.today, TimeZoneContext.System.get(case.timeZone))?.name
        }
    }

    /** 1件ずつ止めず、ずれた例を id つきで一度に全部見せる */
    private fun assertAllCases(expected: (Case) -> String?, actual: (Case) -> String?) {
        assertEquals(
            fixture.cases.map { "${it.id}: ${expected(it)}" },
            fixture.cases.map { "${it.id}: ${actual(it)}" },
        )
    }

    @Serializable
    private data class Fixture(val categories: List<String>, val cases: List<Case>)

    @Serializable
    private data class Case(
        val id: String,
        val now: String,
        val timeZone: String,
        val today: LocalDate,
        val task: CaseTask,
        val expected: String?,
    )

    @Serializable
    private data class CaseTask(val status: String, val due: LocalDate?, val completedAt: String?) {
        fun toTask() = Task(
            id = TaskId("task"),
            listId = TaskListId("list"),
            title = "",
            notes = null,
            status = when (status) {
                "needsAction" -> TaskStatus.NEEDS_ACTION
                "completed" -> TaskStatus.COMPLETED
                else -> error("知らない status: $status")
            },
            due = due,
            completedAt = completedAt?.let(Instant::parse),
            parentId = null,
            position = "0",
            updatedAt = Instant.fromEpochSeconds(0),
        )
    }
}
