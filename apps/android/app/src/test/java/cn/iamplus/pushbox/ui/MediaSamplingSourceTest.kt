package cn.iamplus.pushbox.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 缩略图采样同样是"没有真机就看不出"的那类：Bitmap 解码在 JVM 单测里跑不了。
 * 这里钉住四条源码约定，防止以后回退成整图解码：
 *
 * - load 接目标边长；九宫格按格子尺寸算，不是固定 1080；
 * - 磁盘与网络两条路都先读 bounds 再 inSampleSize；
 * - 通知栏那张只按小图边长解；
 * - 全屏原图仍走上限默认值（1080），不被缩略图的目标尺寸误伤。
 */
class MediaSamplingSourceTest {

    private val source: String = listOf(
        File("src/main/java/cn/iamplus/pushbox/ui/MediaImages.kt"),
        File("app/src/main/java/cn/iamplus/pushbox/ui/MediaImages.kt"),
    ).firstOrNull { it.isFile }?.readText()
        ?: error("找不到 MediaImages.kt（工作目录 ${File(".").absolutePath}）")

    @Test
    fun loadTakesATargetSideAndBothPathsSample() {
        assertTrue("load 必须接收目标边长", source.contains("maxSidePx: Int = MAX_DECODE_SIDE"))
        assertEquals("bounds 先读一次、盘与网两条路各用一次采样", 2,
            Regex("inJustDecodeBounds = true").findAll(source).count())
        assertTrue("磁盘路要用 decodeFileScaled", source.contains("decodeFileScaled(f, maxSidePx)"))
        assertTrue("网络路要用 decode(bytes, maxSidePx)", source.contains("decode(bytes, maxSidePx)"))
    }

    @Test
    fun gridCellSizeDrivesTheSampleBound() {
        assertTrue("MediaImage 要把格子尺寸 ×2 当目标边长",
            source.contains("(if (single) SINGLE_MAX_WIDTH else cell).toPx() * 2"))
        assertTrue("取图必须带上这个目标边长",
            source.contains("ImageCache.load(msgId, idx, true, maxSidePx)"))
        assertTrue("密度参与采样键", source.contains("mediaStatus, maxSidePx)"))
    }

    @Test
    fun fullScreenViewerKeepsTheMaxSideAndNotificationsStaySmall() {
        assertTrue("全屏原图沿用默认上限",
            source.contains("ImageCache.load(msgId, idx, thumb = false)"))
        assertTrue("通知栏按小图边长解码", source.contains("decodeFileScaled(f, NOTIFY_DECODE_SIDE)"))
    }
}
