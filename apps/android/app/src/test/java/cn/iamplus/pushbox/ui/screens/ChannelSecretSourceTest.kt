package cn.iamplus.pushbox.ui.screens

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** §9 密钥输入默认遮挡：接入与加入两个入口都走同一个 SecretField，不再各摆一个明文输入框。 */
class ChannelSecretSourceTest {

    @Test
    fun bothSecretEntriesUseMaskedField() {
        val channels = fileContaining("internal fun SecretField(")
        assertTrue(channels.contains("PasswordVisualTransformation()"))
        assertTrue(channels.contains("visible by rememberSaveable { mutableStateOf(false) }"))
        assertTrue(channels.contains("KeyboardType.Password"))
        // 两个入口（列表行接入、加频道弹层）都调 SecretField，而不是自行拼 OutlinedTextField
        val calls = Regex("SecretField\\(").findAll(channels).count()
        assertTrue("SecretField 调用处应至少 3 处（定义 + 两个入口），实际 $calls", calls >= 3)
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
