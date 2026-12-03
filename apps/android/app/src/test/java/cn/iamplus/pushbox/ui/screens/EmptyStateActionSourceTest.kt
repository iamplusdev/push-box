package cn.iamplus.pushbox.ui.screens

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** §8 空态直达：会话列表与频道列表没有内容时，按钮要把人送到「添加频道」弹层，而不是先送到频道页再点一次。 */
class EmptyStateActionSourceTest {

    @Test
    fun theEmptyConversationListOpensTheAddChannelSheet() {
        val main = fileContaining("private fun MainShell(")
        assertTrue(main.contains("onNavigateToChannels = { tab = 1; channelSheet = true }"))
    }

    @Test
    fun theEmptyChannelListOffersTheSameSheet() {
        val channels = fileContaining("internal fun ChannelsTab(")
        assertTrue(channels.contains("OutlinedButton(onClick = { onAddOpenChange(true) })"))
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
