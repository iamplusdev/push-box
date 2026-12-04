package cn.iamplus.pushbox.ui.screens

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 滚顶自动补历史是纯 UI 行为，JVM 单测观察不到滚动。这里钉住它的三个约束：
 * 监听的是"滚动进行中 + 首项下标"两个量、只在非日期筛选态生效、到阈值就调 loadEarlier。
 * 少了"滚动进行中"这一条，大屏上一屏装得下的会话会被一页接一页自动拉完。
 */
class AutoLoadEarlierSourceTest {

    private val source: String = listOf(
        File("src/main/java/cn/iamplus/pushbox/ui/screens/MessagesScreens.kt"),
        File("app/src/main/java/cn/iamplus/pushbox/ui/screens/MessagesScreens.kt"),
    ).firstOrNull { it.isFile }?.readText()
        ?: error("找不到 MessagesScreens.kt（工作目录 ${File(".").absolutePath}）")

    @Test
    fun scrollNearTopTriggersOneEarlierPage() {
        assertTrue("要同时看滚动状态与首项下标",
            source.contains("snapshotFlow { listState.isScrollInProgress to listState.firstVisibleItemIndex }"))
        assertTrue("滚动中且接近顶部才补页",
            source.contains("if (scrolling && index <= LOAD_EARLIER_INDEX) vm.loadEarlier()"))
        assertTrue("阈值要有名字", source.contains("private const val LOAD_EARLIER_INDEX = 2"))
    }

    @Test
    fun dateFilterModeDoesNotAutoLoad() {
        assertTrue("按日期看的是单日切片，没有更早，直接不跑这个效应",
            source.contains("if (dayFilter != null) return@LaunchedEffect"))
    }
}
