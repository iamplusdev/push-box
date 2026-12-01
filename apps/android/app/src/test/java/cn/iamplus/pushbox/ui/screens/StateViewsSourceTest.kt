package cn.iamplus.pushbox.ui.screens

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** §7 空态/加载/报错只有一套口径：三个小组件同处一文件，三处页面都调到它们，而不是各写一套。 */
class StateViewsSourceTest {

    @Test
    fun threeStateViewsLiveTogether() {
        val common = fileContaining("internal fun EmptyState(")
        assertTrue(common.contains("internal fun LoadingState("))
        assertTrue(common.contains("internal fun InlineError("))
    }

    @Test
    fun messageScreensUseTheSharedEmptyState() {
        val messages = fileContaining("internal fun MessageBubble(")
        assertTrue(messages.contains("EmptyState(Icons.Default.Hub"))
        assertTrue(messages.contains("EmptyState(Icons.Default.ChatBubbleOutline"))
        assertFalse("会话空态不再单独调透明度", messages.contains("alpha = 0.3f"))
        assertFalse("详情空态不再单独写 48dp 上边距", messages.contains("top = 48.dp"))
    }

    @Test
    fun channelStatesUseSharedLoadingEmptyAndInlineError() {
        val channels = fileContaining("internal fun ChannelsTab(")
        assertTrue(channels.contains("LoadingState(label = stringResource(R.string.channel_loading))"))
        assertTrue(channels.contains("EmptyState(Icons.Filled.Hub"))
        // 拉取失败时换成错误而不是继续转圈；重试就从错误行里发起
        assertTrue(channels.contains("list == null && err != null -> InlineError(err)"))
        assertTrue(channels.contains("if (list != null && err != null) InlineError(err)"))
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
