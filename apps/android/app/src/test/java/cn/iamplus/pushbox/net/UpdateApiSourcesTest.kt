package cn.iamplus.pushbox.net

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/**
 * 检查与下载的"并发测速选最快 + 换源兜底"：用本机 HTTP 服务器把几条镜像摆成
 * 快、慢、坏三种，验证赢家、兜底与全部失败时的那一句话。
 * 走 [UpdateProxyMode.Direct] 绕开系统代理，测试不碰外网也不被本机代理软件干扰。
 */
class UpdateApiSourcesTest {

    private lateinit var server: HttpServer
    private var port = 0
    private val hits = Collections.synchronizedList(mutableListOf<String>())

    private val client = OkHttpClient()

    @Before
    fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        port = server.address.port
        server.createContext("/") { ex -> handle(ex) }
        server.executor = Executors.newCachedThreadPool()
        server.start()
    }

    @After
    fun stopServer() {
        server.stop(0)
    }

    @Test
    fun theFastestHealthySourceWinsAndBothAreProbed() = runBlocking {
        val sources = mirrors(
            mirror("fast", "/fast/"),
            mirror("slow", "/slow/"),
        )

        val latest = UpdateApi.check(client, sources, cacheTtlMillis = 0)

        // 慢的那条也给了有效结果（8.8.8），但快的那条先回来：赢家必须是快的
        assertEquals("9.9.9", latest.version)
        assertTrue("两条候选都要真的被探测过", hits.any { it.startsWith("/fast/") })
        assertTrue(hits.any { it.startsWith("/slow/") })
    }

    @Test
    fun aBrokenProbeFallsBackToTheHealthyOne() = runBlocking {
        val sources = mirrors(
            mirror("broken", "/broken/"),
            mirror("fast", "/fast/"),
        )

        assertEquals("9.9.9", UpdateApi.check(client, sources, cacheTtlMillis = 0).version)
    }

    @Test
    fun whenEverySourceFailsTheMessageSaysWhoWasTried() = runBlocking {
        val sources = mirrors(
            mirror("one", "/broken1/"),
            mirror("two", "/broken2/"),
        )

        try {
            UpdateApi.check(client, sources, cacheTtlMillis = 0)
            fail("两条源都 500 时不该给出更新信息")
        } catch (e: java.io.IOException) {
            val message = e.message.orEmpty()
            assertTrue(message, message.contains("2 个镜像都没能返回可用的更新信息"))
            assertTrue(message, message.contains("HTTP 500"))
        }
    }

    @Test
    fun withNothingEnabledTheCheckSaysSoInsteadOfTrying() = runBlocking {
        val sources = UpdateNetwork(direct = false, mirrors = emptyList())

        try {
            UpdateApi.check(client, sources, cacheTtlMillis = 0)
            fail("没有启用的源时不该发任何请求")
        } catch (e: java.io.IOException) {
            assertTrue(e.message.orEmpty().contains("没有启用的更新源"))
        }
        assertTrue(hits.isEmpty())
    }

    @Test
    fun downloadFallsBackToTheHealthyMirrorAndWritesTheWholeFile() = runBlocking {
        val sources = mirrors(
            mirror("broken", "/broken/"),
            mirror("apk", "/apk/"),
        )
        val dest = File(tempDir(), "pushbox-update.apk")

        UpdateApi.download(client, "https://github.com/o/r/releases/download/v1/a.apk",
            dest, sources, cacheTtlMillis = 0) { _, _ -> }

        assertArrayEquals(payload(), dest.readBytes())
    }

    @Test
    fun whenEveryDownloadSourceFailsTheMessageSaysSo() = runBlocking {
        val sources = mirrors(
            mirror("one", "/broken1/"),
            mirror("two", "/broken2/"),
        )
        val dest = File(tempDir(), "pushbox-update.apk")

        try {
            UpdateApi.download(client, "https://github.com/o/r/releases/download/v1/a.apk",
                dest, sources, cacheTtlMillis = 0) { _, _ -> }
            fail("两条源都 500 时不该落出安装包")
        } catch (e: java.io.IOException) {
            val message = e.message.orEmpty()
            assertTrue(message, message.contains("2 个镜像都没能提供安装包"))
            assertTrue(message, message.contains("HTTP 500"))
        }
    }

    @Test
    fun probeReportsBothSidesOfEverySource() = runBlocking {
        val sources = mirrors(
            mirror("fast", "/fast/"),
            mirror("broken", "/broken/"),
            // {path} 模板接不住 api.github.com：检查那一侧标"不支持"，下载那一侧照常能测
            UpdateMirror("pathy", "pathy", "http://127.0.0.1:$port/apk/{path}", true, true),
        )

        val results = UpdateApi.probe(client, sources)
        assertEquals(3, results.size)

        val fast = results.first { it.id == "fast" }
        assertTrue(fast.apiSupported)
        assertTrue(fast.apiOk)
        assertTrue(fast.assetOk)

        val broken = results.first { it.id == "broken" }
        assertTrue(broken.apiSupported)
        assertFalse(broken.apiOk)
        assertFalse(broken.assetOk)
        assertTrue(broken.apiError, broken.apiError.contains("HTTP 500"))

        val pathy = results.first { it.id == "pathy" }
        assertFalse(pathy.apiSupported)
        assertFalse(pathy.apiOk)
        assertTrue(pathy.assetOk)
    }

    /**
     * 镜像加速＝直接连镜像：代理配成一条死地址，镜像照样要能查、能下。
     * 旧行为（镜像也走代理）在这里会直接连不上代理而失败。
     */
    @Test
    fun aDeadProxyDoesNotBlockTheMirrorOnCheck() = runBlocking {
        val network = UpdateNetwork(proxy = UpdateProxyMode.Custom, proxyAddress = "127.0.0.1:1",
            direct = false, mirrors = listOf(mirror("fast", "/fast/")))

        assertEquals("9.9.9", UpdateApi.check(client, network, cacheTtlMillis = 0).version)
    }

    @Test
    fun aDeadProxyDoesNotBlockTheMirrorOnDownload() = runBlocking {
        val network = UpdateNetwork(proxy = UpdateProxyMode.Custom, proxyAddress = "127.0.0.1:1",
            direct = false, mirrors = listOf(mirror("apk", "/apk/")))
        val dest = File(tempDir(), "pushbox-update.apk")

        UpdateApi.download(client, "https://github.com/o/r/releases/download/v1/a.apk",
            dest, network, cacheTtlMillis = 0) { _, _ -> }

        assertArrayEquals(payload(), dest.readBytes())
    }

    // ---- 本地服务器 ----

    private fun handle(ex: HttpExchange) {
        val path = ex.requestURI.path
        hits += path
        try {
            when {
                path.startsWith("/fast/") -> respond(ex, 200, releases("android-v9.9.9").toByteArray())
                path.startsWith("/slow/") -> {
                    // 与快源拉开足够大的差距：并行编译/别的用例抢 CPU 时，几百毫秒的薄差距会翻车
                    Thread.sleep(800)
                    respond(ex, 200, releases("android-v8.8.8").toByteArray())
                }
                path.startsWith("/apk/") -> respond(ex, 200, payload())
                else -> respond(ex, 500, ByteArray(0))
            }
        } finally {
            ex.close()
        }
    }

    private fun respond(ex: HttpExchange, code: Int, body: ByteArray) {
        ex.responseHeaders.add("Content-Type", "application/json")
        ex.sendResponseHeaders(code, if (body.isEmpty()) -1 else body.size.toLong())
        if (body.isNotEmpty()) ex.responseBody.use { it.write(body) }
    }

    private fun releases(tag: String) = """
        [{"tag_name":"$tag","body":"notes","assets":[
          {"name":"pushbox-release-${tag.removePrefix("android-v")}.apk",
           "browser_download_url":"https://github.com/iamplusdev/push-box/releases/download/$tag/pushbox-release.apk",
           "size":123}]}]
    """.trimIndent()

    private fun payload(): ByteArray = ByteArray(100_000) { (it % 251).toByte() }

    private fun mirror(id: String, prefix: String) =
        UpdateMirror(id, id, "http://127.0.0.1:$port$prefix{url}", true, true)

    private fun mirrors(vararg list: UpdateMirror) =
        UpdateNetwork(proxy = UpdateProxyMode.Direct, direct = false, mirrors = list.toList())

    private fun tempDir(): File =
        java.nio.file.Files.createTempDirectory("pushbox-update-test").toFile().also { it.deleteOnExit() }
}
