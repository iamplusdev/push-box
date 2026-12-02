package cn.iamplus.pushbox

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R8 规则的收口守卫：Compose/data/net 整包 keep 与 @Composable 成员全 keep 曾把压缩和混淆
 * 一起关掉（mapping.txt 两百多兆），而它们对应的运行期契约早已由各库的 consumer 规则覆盖。
 * 这里钉住"别再长回来"，成本只有一次文本扫描。
 */
class ProguardRulesTest {

    private fun rules(): String {
        val file = listOf(File("proguard-rules.pro"), File("app", "proguard-rules.pro"))
            .firstOrNull { it.isFile }
            ?: error("找不到 proguard-rules.pro（工作目录 ${File(".").absolutePath}）")
        return file.readText()
    }

    @Test
    fun noWholePackageKeepsForComposeOrAppModels() {
        val r = rules()
        assertFalse("Compose 整包 keep 又回来了", r.contains("-keep class androidx.compose.**"))
        assertFalse(
            "Composable 成员全 keep 又回来了",
            r.contains("@androidx.compose.runtime.Composable <methods>"),
        )
        assertFalse("data 整包 keep 又回来了", r.contains("-keep class cn.iamplus.pushbox.data.**"))
        assertFalse("net 整包 keep 又回来了", r.contains("-keep class cn.iamplus.pushbox.net.**"))
    }

    @Test
    fun keepsCryptoAndTraceability() {
        val r = rules()
        assertTrue("BouncyCastle 不再整包保留", r.contains("-keep class org.bouncycastle.** { *; }"))
        assertTrue("崩溃栈不再保留行号，retrace 回不到源码行", r.contains("SourceFile,LineNumberTable"))
    }
}
