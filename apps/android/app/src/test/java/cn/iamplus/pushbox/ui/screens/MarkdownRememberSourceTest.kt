package cn.iamplus.pushbox.ui.screens

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Markdown 的解析与富文本拼接都是纯函数，但原先写在组合体里，气泡每次重组（滚动、
 * 高亮、时间戳变化都会触发）就整段重切一遍。JVM 单测没有组合运行时，这里钉源码：
 * 两处计算都必须挂 remember，且键里带上正文。
 */
class MarkdownRememberSourceTest {

    private val source: String = listOf(
        File("src/main/java/cn/iamplus/pushbox/ui/screens/MessagesScreens.kt"),
        File("app/src/main/java/cn/iamplus/pushbox/ui/screens/MessagesScreens.kt"),
    ).firstOrNull { it.isFile }?.readText()
        ?: error("找不到 MessagesScreens.kt（工作目录 ${File(".").absolutePath}）")

    private val markdownBody = source.substringAfter("internal fun MarkdownBody(")
        .substringBefore("internal fun parseMarkdownBlocks")

    private val renderRich = source.substringAfter("internal fun renderRichText(")
        .substringBefore("internal fun trimUrlTail")

    @Test
    fun blocksAreParsedOncePerText() {
        assertTrue("分块解析要按正文 remember",
            markdownBody.contains("remember(text) { parseMarkdownBlocks(text) }"))
        assertFalse("MarkdownBody 里不许再直接重算",
            markdownBody.contains("parseMarkdownBlocks(text).forEach"))
    }

    @Test
    fun richTextIsBuiltOncePerTextAndTheme() {
        assertTrue("AnnotatedString 要按正文 + 主题色 remember",
            renderRich.contains("remember(text, linkColor, codeColor, codeBg, context)"))
    }
}
