package cn.iamplus.pushbox.ui.screens

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * media_slots 是一行一个逗号串。九宫格里面的每一格都去调一次 MessageRow.slotStatus，
 * 就是每格把同一串 split 一遍；一屏几十格全是重复解析。这里钉住：
 * 解析提到行级并挂 remember，格子里只查表，实体上那个逐格解析入口已经删掉。
 */
class SlotStatusRowParseSourceTest {

    private fun sourceOf(relative: String): String =
        listOf(File(relative), File("app", relative)).firstOrNull { it.isFile }?.readText()
            ?: error("找不到 $relative（工作目录 ${File(".").absolutePath}）")

    private fun mainSources(): List<String> {
        val root = listOf(
            File("src/main/java/cn/iamplus/pushbox"),
            File("app/src/main/java/cn/iamplus/pushbox"),
        ).firstOrNull { it.isDirectory }
            ?: error("找不到源码目录（工作目录 ${File(".").absolutePath}）")
        return root.walkTopDown().filter { it.isFile && it.extension == "kt" }
            .map { it.readText() }.toList()
    }

    @Test
    fun bubbleParsesTheRowOnceAndCellsLookUp() {
        val chat = sourceOf("src/main/java/cn/iamplus/pushbox/ui/screens/MessagesScreens.kt")
        assertTrue("行级解析要按 blob remember",
            chat.contains("remember(row.mediaSlots) { parseSlotBlob(row.mediaSlots) }"))
        assertTrue("格子只查表", chat.contains("MediaGrid(row.msgId, row.mediaCount, row.mediaStatus) { idx -> slots[idx] }"))
    }

    @Test
    fun noPerCellParsingEntryRemains() {
        assertTrue("主源码里不该再出现 row.slotStatus 这种逐格入口",
            mainSources().none { it.contains("row.slotStatus(") })
        val entity = sourceOf("src/main/java/cn/iamplus/pushbox/data/PushBoxDatabase.kt")
        assertFalse("实体上那个每次调用都 split 的方法要删掉",
            entity.contains("fun slotStatus(idx: Int)"))
    }
}
