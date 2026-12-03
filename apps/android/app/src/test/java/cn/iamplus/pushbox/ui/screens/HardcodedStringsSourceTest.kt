package cn.iamplus.pushbox.ui.screens

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 界面文案统一走 strings.xml：这四处曾经是散在 Kotlin 里的字面量。 */
class HardcodedStringsSourceTest {

    @Test
    fun jsonTitleComesFromResources() {
        val messages = fileContaining("internal fun MessageBubble(")
        assertTrue(messages.contains("R.string.message_json_title"))
        assertFalse(messages.contains("Text(\"JSON\")"))
    }

    @Test
    fun installPromptsComeFromResources() {
        val channels = fileContaining("internal fun startInstall(")
        assertTrue(channels.contains("R.string.install_need_unknown_sources"))
        assertTrue(channels.contains("R.string.install_open_failed"))
        assertFalse(channels.contains("请先在系统设置里允许本应用安装未知应用"))
    }

    @Test
    fun byteUnitsComeFromResources() {
        val channels = fileContaining("internal fun humanBytes(")
        assertTrue(channels.contains("context: android.content.Context"))
        assertTrue(channels.contains("R.string.size_unit_gb"))
        assertTrue(channels.contains("R.string.size_unit_b"))
        assertFalse(channels.contains("\"%.1f GB\""))
    }

    @Test
    fun keepaliveStepNumbersUseOneTemplate() {
        val settings = fileContaining("internal fun KeepAliveGuideScreen(")
        // 四项压成一屏后只剩两处：电池行的 step 参数与共用的动作行各一处
        assertEquals(2, Regex("R\\.string\\.keepalive_step").findAll(settings).count())
        assertFalse(settings.contains("Text(\"1) "))
        assertFalse(settings.contains("\"\$step) "))
    }

    @Test
    fun newStringsExist() {
        val res = File("src/main/res/values/strings.xml").takeIf { it.isFile }
            ?: File("app/src/main/res/values/strings.xml")
        val xml = res.readText()
        listOf("message_json_title", "install_need_unknown_sources", "install_open_failed",
            "size_unit_gb", "size_unit_mb", "size_unit_kb", "size_unit_b", "keepalive_step")
            .forEach { assertTrue("strings.xml 缺 $it", xml.contains("name=\"$it\"")) }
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
