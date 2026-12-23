package com.argama147.todo.shared.model

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TaskFilterSetsTest {
    private val field = TaskList(TaskListId("field"), "畑")
    private val shopping = TaskList(TaskListId("shopping"), "買い物")
    private val work = TaskList(TaskListId("work"), "仕事")

    // --- 1つのセット ---

    /** オンのリストだけを、渡した順のまま返す */
    @Test
    fun filter_keepsIncludedListsInOrder() {
        val set = TaskFilterSet.create("家", listOf(field, shopping, work))
            .withLists(listOf(shopping.id), included = false)

        assertEquals(listOf(work, field), set.filter(listOf(work, shopping, field)))
    }

    /** 後からできたリストは、ALL だけ自動でオンになる（W24） */
    @Test
    fun newList_isIncludedOnlyInAll() {
        val custom = TaskFilterSet.create("家", listOf(field))
        val all = TaskFilterSets().selected.withLists(listOf(field.id), included = false)

        assertEquals(listOf(field), custom.filter(listOf(field, shopping)))
        assertEquals(listOf(shopping), all.filter(listOf(field, shopping)))
    }

    /** リストの名前が変わっても、選んだままになる */
    @Test
    fun renamedList_staysIncluded() {
        val set = TaskFilterSet.create("家", listOf(field))
        val renamed = field.copy(title = "家庭菜園")

        assertEquals(listOf(renamed), set.filter(listOf(renamed)))
    }

    /** 全部オフなら何も出さない。Web版と同じ */
    @Test
    fun filter_returnsNothingWhenAllListsAreOff() {
        val set = TaskFilterSet.create("家", listOf(field, shopping))
            .withLists(listOf(field.id, shopping.id), included = false)

        assertEquals(emptyList(), set.filter(listOf(field, shopping)))
    }

    /** 名前は前後の空白を除いて1〜10文字 */
    @Test
    fun name_isTrimmedAndLimitedTo10Characters() {
        assertTrue(TaskFilterSet.isValidName(" あいうえおかきくけこ "))
        assertFalse(TaskFilterSet.isValidName("あいうえおかきくけこさ"))
        assertFalse(TaskFilterSet.isValidName("  "))

        assertEquals("家", TaskFilterSet.create(" 家 ", emptyList()).name)
        assertEquals("職場", TaskFilterSet.create("家", emptyList()).renamed(" 職場 ").name)
        assertFailsWith<IllegalArgumentException> { TaskFilterSet.create(" ", emptyList()) }
    }

    // --- セットの集まり ---

    /** はじめは ALL だけがあり、すべてのリストを出す */
    @Test
    fun initial_hasOnlyAll() {
        val sets = TaskFilterSets()

        assertEquals(listOf("ALL"), sets.sets.map { it.name })
        assertTrue(sets.selected.isDefault)
        assertEquals(listOf(field, shopping), sets.selected.filter(listOf(field, shopping)))
    }

    /** 足したセットは最後に付く。足しただけでは選択は変わらない */
    @Test
    fun add_appendsWithoutSelecting() {
        val home = TaskFilterSet.create("家", listOf(field))

        val sets = TaskFilterSets().add(home)

        assertEquals(listOf("ALL", "家"), sets.sets.map { it.name })
        assertTrue(sets.selected.isDefault)
        assertEquals(home, sets.select(home.id).selected)
    }

    /** 選択中のセットを変えると、選択中のものにも反映される */
    @Test
    fun update_replacesSetWithSameId() {
        val home = TaskFilterSet.create("家", listOf(field))
        val sets = TaskFilterSets().add(home).select(home.id)

        assertEquals("畑だけ", sets.update(home.renamed("畑だけ")).selected.name)
    }

    /** 選択中のセットを消したら ALL に戻る。ほかを消しても選択は変わらない */
    @Test
    fun remove_fallsBackToAllOnlyWhenSelected() {
        val home = TaskFilterSet.create("家", listOf(field))
        val office = TaskFilterSet.create("職場", listOf(work))
        val sets = TaskFilterSets().add(home).add(office).select(home.id)

        assertTrue(sets.remove(home.id).selected.isDefault)
        assertEquals(home, sets.remove(office.id).selected)
    }

    /** ALL は消せない */
    @Test
    fun remove_keepsAll() {
        val sets = TaskFilterSets()

        assertEquals(sets, sets.remove(sets.selected.id))
    }

    /** 端末に JSON で保存して読み戻せる */
    @Test
    fun json_roundTrips() {
        val home = TaskFilterSet.create("家", listOf(field)).withLists(listOf(shopping.id), included = false)
        val sets = TaskFilterSets().add(home).select(home.id)

        val restored = Json.decodeFromString<TaskFilterSets>(Json.encodeToString(sets))

        assertEquals(sets, restored)
        assertEquals(home, restored.selected)
    }
}
