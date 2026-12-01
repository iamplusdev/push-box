package cn.iamplus.pushbox.ui.screens

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 锁屏两件小事：键盘不按写死的 76dp 排（320dp 屏会溢出），生物识别开着就自己拉一次。 */
class AppLockScreenSourceTest {

    @Test
    fun keypadCellSizeFollowsAvailableWidth() {
        val main = fileContaining("private fun AppLockScreen(")
        assertTrue(main.contains("BoxWithConstraints("))
        // (宽-两边留白 64dp-两个间隙 40dp)/3，再以 76dp 封顶
        assertTrue(main.contains("((maxWidth - 64.dp - 40.dp) / 3).coerceAtMost(76.dp)"))
        assertTrue(main.contains("Modifier.size(keySize)"))
        assertFalse("键位不能再写死 76dp", main.contains("Modifier.size(76.dp)"))
    }

    @Test
    fun biometricPopsOnceOnEntryWithPinAsFallback() {
        val main = fileContaining("private fun AppLockScreen(")
        // 自动拉只试一次，取消/失败停在 PIN；等窗口 RESUMED 再起来
        assertTrue(main.contains("var autoTried by remember"))
        assertTrue(main.contains("first { it.isAtLeast(Lifecycle.State.RESUMED) }"))
        assertTrue(main.contains("canPromptBiometric(biometricActivity)"))
        // 手动入口还在，PIN 键盘和按钮始终保留
        assertTrue(main.contains("R.string.app_lock_use_biometric"))
        assertTrue(main.contains("R.string.app_lock_unlock"))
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
