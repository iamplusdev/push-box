package cn.iamplus.pushbox.net

import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI

/** 更新包走哪条网络。只影响更新流量，业务连接（PushBoxApi）仍走系统默认。 */
enum class UpdateProxyMode { System, Direct, Custom }

/** 旧"关于"页的三档源写法：存储已经换成直连 + 镜像表，这里只是 Step 4 换 UI 前的临时映射。 */
enum class UpdateSourceMode { Auto, Direct, Custom }

/**
 * 更新网络的一份设置：代理三档 + 源口径（直连开关 + 镜像表）。与 PC 端同一口径。
 * 代理拼法是"前缀 + 原始 URL"的那套旧行为由 [UpdateMirror.custom] 承接。
 */
data class UpdateNetwork(
    val proxy: UpdateProxyMode = UpdateProxyMode.System,
    val proxyAddress: String = "",
    val direct: Boolean = true,
    val mirrors: List<UpdateMirror> = UpdateMirrors.DEFAULTS,
) {
    /** 检查与下载都读这一份；直连一个开关，镜像一张表。 */
    val sources: UpdateSources get() = UpdateSources(direct, mirrors)

    /**
     * 自定义代理落成 OkHttp 那头：http(s) 与 socks5 都认，没写协议按 http；必须带显式端口。
     * 解析不出来返回 null——调用方按"跟随系统"走，不拿一个歪地址把下载拦下来。
     */
    fun proxyOrNull(): Proxy? {
        val value = proxyAddress.trim()
        if (value.isEmpty()) return null
        val withScheme = if (value.contains("://")) value else "http://$value"
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
        val host = uri.host ?: return null
        if (uri.port <= 0) return null
        val type = when (uri.scheme?.lowercase()) {
            "socks", "socks5" -> Proxy.Type.SOCKS
            "http", "https" -> Proxy.Type.HTTP
            else -> return null
        }
        return Proxy(type, InetSocketAddress(host, uri.port))
    }

    // ---- 旧三档 UI 的临时映射（Step 4 换成镜像表编辑后整段删掉） ----

    val source: UpdateSourceMode
        get() = when {
            mirrors.size == 1 && mirrors[0].id == "custom" -> UpdateSourceMode.Custom
            direct && mirrors.none { it.enabled } -> UpdateSourceMode.Direct
            else -> UpdateSourceMode.Auto
        }

    val sourcePrefix: String
        get() = mirrors.firstOrNull { it.id == "custom" }
            ?.template?.removeSuffix(UpdateMirror.URL_TOKEN).orEmpty()

    fun withSource(mode: UpdateSourceMode): UpdateNetwork = when (mode) {
        UpdateSourceMode.Auto -> copy(direct = true, mirrors = UpdateMirrors.DEFAULTS)
        UpdateSourceMode.Direct -> copy(direct = true, mirrors = UpdateMirrors.DIRECT_ONLY_DEFAULTS)
        UpdateSourceMode.Custom -> copy(direct = false, mirrors = listOf(UpdateMirror.custom(sourcePrefix)))
    }

    fun withSourcePrefix(prefix: String): UpdateNetwork =
        copy(direct = false, mirrors = listOf(UpdateMirror.custom(prefix)))
}
