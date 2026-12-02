package cn.iamplus.pushbox.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 头像并发去重是"没有真机就测不到"的那一类：AvatarCache 依赖 Application/磁盘/网络，
 * JVM 单测里起不来。这里退一步钉住源码里的结构——它恰恰是以后重构最容易拆掉的那几行：
 *
 * - resolve 先算 token，再拿该 token 的锁；
 * - 真正打网络的 fetchAvatar 只在 resolveLocked 里出现一次；
 * - 加锁的粒度是 token，不是全局一把锁（全局锁会把不同头像也串成一条队）。
 */
class AvatarSingleFlightSourceTest {

    private val source: String = listOf(
        File("src/main/java/cn/iamplus/pushbox/ui/AvatarCache.kt"),
        File("app/src/main/java/cn/iamplus/pushbox/ui/AvatarCache.kt"),
    ).firstOrNull { it.isFile }?.readText()
        ?: error("找不到 AvatarCache.kt（工作目录 ${File(".").absolutePath}）")

    @Test
    fun resolveSerializesByTokenBeforeTouchingNetwork() {
        val resolve = source.substringAfter("suspend fun resolve(").substringBefore("private suspend fun resolveLocked")
        assertTrue("resolve 应先用 token 取锁", resolve.contains("locks.getOrPut(token) { Mutex() }"))
        assertTrue("网络解析必须在 withLock 里", resolve.contains("lock.withLock { resolveLocked("))
        assertTrue("锁表要按 token 建", source.contains("ConcurrentHashMap<String, Mutex>()"))
    }

    @Test
    fun networkCallSitsOnlyInsideTheLockedBody() {
        assertEquals("fetchAvatar 只应有一处调用，且在被锁包住的 resolveLocked 里", 1,
            Regex("fetchAvatar\\(").findAll(source).count())
        val locked = source.substringAfter("private suspend fun resolveLocked")
        assertTrue("fetchAvatar 应落在 resolveLocked 内", locked.contains("fetchAvatar("))
    }
}
