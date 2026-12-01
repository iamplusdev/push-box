package cn.iamplus.pushbox.ui.screens

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** §8 长按面板：每项触控高统一 48dp，不可恢复的动作一律走 danger 色，不再各取各的。 */
class MenuOptionSourceTest {

    @Test
    fun everyMenuOptionIsAtLeast48dpTall() {
        val messages = fileContaining("internal fun MenuOption(")
        assertTrue(messages.contains("Modifier.fillMaxWidth().heightIn(min = 48.dp)"))
    }

    @Test
    fun irreversibleActionsUseDangerColor() {
        val messages = fileContaining("internal fun MessageActionSheet(")
        assertTrue(messages.contains("MenuOption(stringResource(R.string.conv_action_clear),"))
        assertTrue(messages.contains("danger = true, onClick = { confirmClear = true })"))
        assertTrue(messages.contains("MenuOption(stringResource(R.string.message_action_delete),"))
        assertTrue(messages.contains("danger = true, onClick = { confirmDelete = true })"))

        val channels = fileContaining("internal fun ChannelActionsDialog(")
        assertTrue(channels.contains("R.string.channel_clear),\n                        danger = true"))
        assertTrue(channels.contains("R.string.channel_archive),\n                        danger = true"))
    }

    private fun fileContaining(marker: String): String {
        val root = listOf(
            File("src/main/java/cn/iamplus/pushbox"),
            File("app/src/main/java/cn/iamplus/pushbox"),
        ).firstOrNull { it.isDirectory }
            ?: error("找不到 UI 源码目录（工作目录 ${File(".").absolutePath}）")
        return root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .map { it.readText() }
            .firstOrNull { it.contains(marker) }
            ?: error("找不到包含 $marker 的源码文件")
    }
}
