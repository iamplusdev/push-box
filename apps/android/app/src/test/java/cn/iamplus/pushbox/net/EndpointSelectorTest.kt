package cn.iamplus.pushbox.net

import cn.iamplus.pushbox.data.Identity
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import dev.pushbox.core.crypto.Ed25519
import dev.pushbox.core.crypto.X25519
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 双入口选路：有可用 IPv6 且直连探活成功时优先直连，否则回落 EdgeOne；
 * 运行中 IPv6 传输失败立即回落并退避。用本机 HTTP 服务器模拟两个入口，不碰外网。
 */
class EndpointSelectorTest {

    private val enc = X25519.generate()
    private val sign = Ed25519.generate()

    private fun identity(edge: String, ipv6: String) = Identity(
        encPrivate = enc.privateKey(),
        signPrivate = sign.privateKey(),
        deviceId = "dev_7f3a",
        token = "pbk_test",
        groupId = "grp_001",
        recoveryCode = null,
        serverPubFp = "e76604b23bcf585d",
        baseUrl = edge,
        lastSeq = 0L,
        ipv6BaseUrl = ipv6,
    )

    private class LocalServer(handler: (HttpExchange) -> Unit) {
        val hits: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

        init {
            server.createContext("/") { ex ->
                hits.add(ex.requestURI.path)
                handler(ex)
            }
            server.executor = Executors.newCachedThreadPool()
            server.start()
        }

        val url: String get() = "http://127.0.0.1:${server.address.port}"
        fun stop() = server.stop(0)
    }

    private fun HttpExchange.respond(code: Int, body: String) {
        val bytes = body.toByteArray()
        sendResponseHeaders(code, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    @Test
    fun noIpv6ConfiguredOrUnavailableStaysOnEdgeWithoutProbing() {
        val server = LocalServer { it.respond(200, PING_OK) }
        try {
            val selector = EndpointSelector(OkHttpClient(), ipv6Available = { true })
            val noIpv6 = selector.resolve(identity(server.url, ""))
            assertFalse(noIpv6.isIpv6)
            assertEquals(server.url, noIpv6.baseUrl)

            val unavailable = EndpointSelector(OkHttpClient(), ipv6Available = { false })
                .resolve(identity(server.url, server.url))
            assertFalse(unavailable.isIpv6)
            assertEquals(server.url, unavailable.baseUrl)
            assertTrue("不配置或本机无 IPv6 都不该探活", server.hits.isEmpty())
        } finally {
            server.stop()
        }
    }

    @Test
    fun validPingSelectsIpv6AndIsCachedUntilPositiveTtlExpires() {
        var now = 1_000L
        val server = LocalServer { it.respond(200, PING_OK) }
        try {
            val selector = EndpointSelector(OkHttpClient(), ipv6Available = { true },
                clockMs = { now })
            val edge = "http://edge.invalid"

            val first = selector.resolve(identity(edge, server.url))
            assertTrue(first.isIpv6)
            assertEquals(server.url, first.baseUrl)
            assertEquals(listOf(EndpointSelector.PING_PATH), server.hits)

            now += EndpointSelector.POSITIVE_TTL_MS - 1
            assertTrue(selector.resolve(identity(edge, server.url)).isIpv6)
            assertEquals(1, server.hits.size)

            now += 1
            assertTrue(selector.resolve(identity(edge, server.url)).isIpv6)
            assertEquals(2, server.hits.size)
        } finally {
            server.stop()
        }
    }

    @Test
    fun badPingFallsBackToEdgeAndBacksOff() {
        var now = 0L
        for (response in listOf("", "{\"ok\":false,\"service\":\"pushbox\"}",
            "{\"ok\":true,\"service\":\"other\"}", "<html>ok</html>")) {
            val server = LocalServer { it.respond(200, response) }
            try {
                val selector = EndpointSelector(OkHttpClient(), ipv6Available = { true },
                    clockMs = { now })
                val edge = "http://edge.invalid"

                assertFalse(selector.resolve(identity(edge, server.url)).isIpv6)
                assertEquals("body=$response", 1, server.hits.size)

                now += EndpointSelector.NEGATIVE_TTL_MS - 1
                assertFalse(selector.resolve(identity(edge, server.url)).isIpv6)
                assertEquals(1, server.hits.size)

                now += 1
                assertFalse(selector.resolve(identity(edge, server.url)).isIpv6)
                assertEquals(2, server.hits.size)
            } finally {
                server.stop()
            }
        }
    }

    @Test
    fun markFailedImmediatelyFallsBackAndSkipsProbeDuringBackoff() {
        var now = 500_000L
        val server = LocalServer { it.respond(200, PING_OK) }
        try {
            val selector = EndpointSelector(OkHttpClient(), ipv6Available = { true },
                clockMs = { now })
            val edge = "http://edge.invalid"
            val id = identity(edge, server.url)

            assertTrue(selector.resolve(id).isIpv6)
            selector.markFailed(server.url)
            assertFalse(selector.resolve(id).isIpv6)
            assertEquals(1, server.hits.size)

            now += EndpointSelector.NEGATIVE_TTL_MS
            assertTrue(selector.resolve(id).isIpv6)
            assertEquals(2, server.hits.size)
        } finally {
            server.stop()
        }
    }

    @Test
    fun invalidateForcesANewProbe() {
        val server = LocalServer { it.respond(200, PING_OK) }
        try {
            val selector = EndpointSelector(OkHttpClient(), ipv6Available = { true })
            val id = identity("http://edge.invalid", server.url)
            selector.resolve(id)
            selector.invalidate()
            selector.resolve(id)
            assertEquals(2, server.hits.size)
        } finally {
            server.stop()
        }
    }

    @Test
    fun mediaRequestsUseIpv6WhenProbeSucceeds() = runBlocking {
        val v6 = LocalServer { ex ->
            when {
                ex.requestURI.path == EndpointSelector.PING_PATH -> ex.respond(200, PING_OK)
                else -> ex.respond(200, "IMG")
            }
        }
        val edge = LocalServer { it.respond(200, "EDGE") }
        try {
            val selector = EndpointSelector(OkHttpClient(), ipv6Available = { true })
            val api = PushBoxApi(edge.url, OkHttpClient(), selector)
            val id = identity(edge.url, v6.url)

            assertArrayEquals("IMG".toByteArray(),
                api.fetchMedia(id, "m1", 0, thumb = false))

            assertEquals(listOf(EndpointSelector.PING_PATH, "/api/v1/media/m1/0"), v6.hits)
            assertTrue("走通 IPv6 时不能碰 EdgeOne", edge.hits.isEmpty())
        } finally {
            v6.stop()
            edge.stop()
        }
    }

    @Test
    fun httpErrorOnIpv6IsNotRetriedOnEdge() = runBlocking {
        val v6 = LocalServer { ex ->
            if (ex.requestURI.path == EndpointSelector.PING_PATH) ex.respond(200, PING_OK)
            else ex.respond(500, "boom")
        }
        val edge = LocalServer { it.respond(200, "EDGE") }
        try {
            val selector = EndpointSelector(OkHttpClient(), ipv6Available = { true })
            val api = PushBoxApi(edge.url, OkHttpClient(), selector)
            val id = identity(edge.url, v6.url)

            try {
                api.fetchMedia(id, "m1", 0, thumb = false)
                fail("500 应当抛 ApiError")
            } catch (_: PushBoxApi.ApiError) {
            }

            assertTrue("HTTP 结论不是传输失败，不得回落重试", edge.hits.isEmpty())
            assertEquals(1, v6.hits.count { it == "/api/v1/media/m1/0" })
        } finally {
            v6.stop()
            edge.stop()
        }
    }

    @Test
    fun transportFailureOnIpv6FallsBackToEdgeAndCachesTheFallback() = runBlocking {
        val v6 = LocalServer { ex ->
            when (ex.requestURI.path) {
                EndpointSelector.PING_PATH -> ex.respond(200, PING_OK)
                // 不回任何响应直接断开：OkHttp 视为 IOException（传输失败），触发一次回落
                else -> ex.close()
            }
        }
        val edge = LocalServer { it.respond(200, "EDGE") }
        try {
            val selector = EndpointSelector(OkHttpClient(), ipv6Available = { true })
            val api = PushBoxApi(edge.url, OkHttpClient(), selector)
            val id = identity(edge.url, v6.url)

            assertArrayEquals("EDGE".toByteArray(), api.fetchMedia(id, "m1", 0, thumb = false))
            assertEquals("EdgeOne 只应收到一次回落请求", 1, edge.hits.size)
            assertEquals(1, v6.hits.count { it == EndpointSelector.PING_PATH })

            assertArrayEquals("EDGE".toByteArray(), api.fetchMedia(id, "m2", 0, thumb = true))
            assertEquals(2, edge.hits.size)
            assertEquals("失败已负缓存，下一次不再探活 IPv6", 1,
                v6.hits.count { it == EndpointSelector.PING_PATH })
        } finally {
            v6.stop()
            edge.stop()
        }
    }

    private companion object {
        const val PING_OK = "{\"ok\":true,\"service\":\"pushbox\"}"
    }
}
