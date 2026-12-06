package cn.iamplus.pushbox.net

import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI

/** 更新包走哪条网络。只影响更新流量，业务连接（PushBoxApi）仍走系统默认。 */
enum class UpdateProxyMode { System, Direct, Custom }

/** 更新走哪个源：直连、自动回退（直连失败再依次试内置镜像），或手动锁一个自定义前缀。 */
enum class UpdateSourceMode { Auto, Direct, Custom }

/**
 * 更新网络的一份设置（DataStore 里四个键）。与 PC 端同一口径：代理三档、镜像自动回退，
 * 前缀拼法是"前缀 + 原始 URL"。
 */
data class UpdateNetwork(
    val proxy: UpdateProxyMode = UpdateProxyMode.System,
    val proxyAddress: String = "",
    val source: UpdateSourceMode = UpdateSourceMode.Auto,
    val sourcePrefix: String = "",
) {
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

    /** 按这一档给出候选 URL，顺序就是尝试顺序，至少一条。 */
    fun sourceUrls(url: String): List<String> {
        if (source == UpdateSourceMode.Direct) return listOf(url)
        if (source == UpdateSourceMode.Custom) {
            // 自定义前缀填歪了退回自动回退：至少还有一个能查到更新的可能
            normalizePrefix(sourcePrefix)?.let { return listOf(it + url) }
        }

        // 自动回退：直连优先，镜像只作为连不上时的第二条路。
        // 检查那条是 api.github.com 时，不转发 api 的镜像（ghfast）不参与，免得白试一次。
        val api = apiUrl(url)
        return listOf(url) + BUILT_IN_MIRRORS.filter { !api || it.second }.map { it.first + url }
    }

    companion object {
        /** 内置镜像（前缀, 是否转发 api.github.com）。与 PC 端 UpdateSource.BuiltInMirrors 同一批、同一顺序。 */
        val BUILT_IN_MIRRORS: List<Pair<String, Boolean>> = listOf(
            "https://gh-proxy.com/" to true,
            "https://ghfast.top/" to false,
        )

        private fun apiUrl(url: String): Boolean =
            runCatching { URI(url).host }.getOrNull()
                ?.endsWith("api.github.com", ignoreCase = true) == true

        /** 归一成 https://host/：只填域名也行。解析不出带点的主机名（比如把端口当主机）返回 null。 */
        fun normalizePrefix(prefix: String): String? {
            var value = prefix.trim()
            if (value.isEmpty()) return null
            // 光一串数字（"7890"）既不像主机也不该被当成 IP 收下
            if (!value.contains('.') && !value.contains(':')) return null
            if (!value.contains("://")) value = "https://$value"
            if (!value.endsWith("/")) value += "/"
            val uri = runCatching { URI(value) }.getOrNull() ?: return null
            val host = uri.host ?: return null
            val scheme = uri.scheme?.lowercase()
            return if ((scheme == "http" || scheme == "https") && host.contains('.')) value else null
        }
    }
}
