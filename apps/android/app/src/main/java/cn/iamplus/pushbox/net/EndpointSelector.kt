package cn.iamplus.pushbox.net

import cn.iamplus.pushbox.data.Identity
import java.net.Inet6Address
import java.net.NetworkInterface
import java.net.SocketException
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

data class Endpoint(val baseUrl: String, val isIpv6: Boolean)

/**
 * 双入口选路：本机有可用 IPv6 且直连入口探活成功时优先走 IPv6，否则回落到 EdgeOne。
 * 结论短时缓存；运行中 IPv6 失败立即标记不可用并退避重探；网络变化或用户改地址时清缓存。
 */
class EndpointSelector(
    http: OkHttpClient,
    private val ipv6Available: () -> Boolean = ::hasLocalIpv6,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val positiveTtlMs: Long = POSITIVE_TTL_MS,
    private val negativeTtlMs: Long = NEGATIVE_TTL_MS,
    probeTimeoutMs: Long = PROBE_TIMEOUT_MS,
) {
    private val probeClient: OkHttpClient = http.newBuilder()
        .callTimeout(probeTimeoutMs, TimeUnit.MILLISECONDS)
        .connectTimeout(probeTimeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(probeTimeoutMs, TimeUnit.MILLISECONDS)
        .build()

    private val gate = Any()
    private var cachedFor: String? = null
    private var cachedOk = false
    private var expiresAtMs = 0L
    private var failures = 0

    fun resolve(identity: Identity): Endpoint = resolveNow(identity.baseUrl, identity.ipv6BaseUrl)

    /** 阻塞探活，只应在 IO 线程调用（最长约 1.2 秒）。 */
    fun resolveNow(baseUrl: String, ipv6BaseUrl: String?): Endpoint {
        val edge = Endpoint(baseUrl, false)
        val ipv6 = ipv6BaseUrl.orEmpty().trim()
        if (ipv6.isEmpty() || !ipv6Available()) return edge
        val now = clockMs()
        synchronized(gate) {
            if (cachedFor == ipv6 && now < expiresAtMs) {
                return if (cachedOk) Endpoint(ipv6, true) else edge
            }
        }
        val ok = probe(ipv6)
        synchronized(gate) { recordLocked(ipv6, ok, now) }
        return if (ok) Endpoint(ipv6, true) else edge
    }

    fun markFailed(ipv6BaseUrl: String?) {
        val ipv6 = ipv6BaseUrl.orEmpty().trim()
        if (ipv6.isEmpty()) return
        synchronized(gate) { recordLocked(ipv6, false, clockMs()) }
    }

    fun invalidate() {
        synchronized(gate) {
            cachedFor = null
            expiresAtMs = 0L
            failures = 0
        }
    }

    private fun recordLocked(ipv6: String, ok: Boolean, now: Long) {
        if (cachedFor != ipv6) failures = 0
        cachedFor = ipv6
        cachedOk = ok
        if (ok) {
            failures = 0
            expiresAtMs = now + positiveTtlMs
            return
        }
        failures = minOf(failures + 1, 5)
        val backoff = negativeTtlMs * (1L shl (failures - 1))
        expiresAtMs = now + minOf(backoff, MAX_NEGATIVE_TTL_MS)
    }

    private fun probe(ipv6BaseUrl: String): Boolean {
        val request = try {
            Request.Builder().url(ipv6BaseUrl.trimEnd('/') + PING_PATH).get().build()
        } catch (_: IllegalArgumentException) {
            return false
        }
        return try {
            probeClient.newCall(request).execute().use { response ->
                if (response.code != 200) return false
                val text = response.body?.string().orEmpty()
                if (text.isEmpty() || text.length > 512) return false
                val node = Wire.parse(text) ?: return false
                node.path("ok").asBoolean(false) && node.path("service").asText() == "pushbox"
            }
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        const val PING_PATH = "/api/v1/ping"
        const val PROBE_TIMEOUT_MS = 1200L
        const val POSITIVE_TTL_MS = 5 * 60_000L
        const val NEGATIVE_TTL_MS = 30_000L
        const val MAX_NEGATIVE_TTL_MS = 5 * 60_000L

        fun hasLocalIpv6(): Boolean {
            return try {
                val interfaces = NetworkInterface.getNetworkInterfaces() ?: return false
                while (interfaces.hasMoreElements()) {
                    val nic = interfaces.nextElement()
                    if (!nic.isUp || nic.isLoopback) continue
                    val addresses = nic.inetAddresses
                    while (addresses.hasMoreElements()) {
                        val addr = addresses.nextElement() as? Inet6Address ?: continue
                        if (addr.isLoopbackAddress || addr.isLinkLocalAddress ||
                            addr.isMulticastAddress || addr.isSiteLocalAddress) continue
                        return true
                    }
                }
                false
            } catch (_: SocketException) {
                false
            }
        }
    }
}
