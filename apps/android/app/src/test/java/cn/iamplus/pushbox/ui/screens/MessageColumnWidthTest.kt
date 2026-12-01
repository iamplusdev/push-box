package cn.iamplus.pushbox.ui.screens

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** §11 大屏收口：消息列表本身限宽居中，而不是把整块屏铺满让右侧空着。 */
class MessageColumnWidthTest {

    @Test
    fun messageListIsCappedAndCentered() {
        val messages = fileContaining("private val CONTENT_MAX_WIDTH")
        assertTrue(messages.contains("CONTENT_MAX_WIDTH = 680.dp"))
        assertTrue(messages.contains("Modifier.widthIn(max = CONTENT_MAX_WIDTH)"))
        assertTrue(messages.contains("Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter)"))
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
