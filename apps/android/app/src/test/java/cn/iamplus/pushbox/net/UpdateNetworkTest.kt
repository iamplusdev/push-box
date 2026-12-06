package cn.iamplus.pushbox.net

import java.net.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 更新网络的纯判定：镜像候选顺序与自定义前缀归一、自定义代理的协议/端口。
 * 两边（PC/Android）算的是同一套口径，用例也照着同一组边界写。
 */
class UpdateNetworkTest {

    private val asset =
        "https://github.com/iamplusdev/push-box/releases/download/android-v9.9.9/pushbox-release-9.9.9.apk"

    @Test
    fun autoSourceTriesDirectThenBuiltInMirrors() {
        assertEquals(
            listOf(asset, "https://gh-proxy.com/$asset", "https://ghfast.top/$asset"),
            UpdateNetwork(source = UpdateSourceMode.Auto).sourceUrls(asset))

        // 检查那条是 api.github.com：不转发 api 的 ghfast 不参与
        val api = "https://api.github.com/repos/iamplusdev/push-box/releases?per_page=30"
        assertEquals(listOf(api, "https://gh-proxy.com/$api"),
            UpdateNetwork(source = UpdateSourceMode.Auto).sourceUrls(api))
    }

    @Test
    fun directAndCustomSourcesAreExplicit() {
        val url = "https://github.com/a/b/setup.apk"
        assertEquals(listOf(url),
            UpdateNetwork(source = UpdateSourceMode.Direct).sourceUrls(url))

        // 只填域名也行，斜杠会补齐
        assertEquals(listOf("https://gh-proxy.com/$url"),
            UpdateNetwork(source = UpdateSourceMode.Custom, sourcePrefix = " gh-proxy.com ")
                .sourceUrls(url))

        // 填歪了（把端口当主机）退回自动回退，而不是拼出一个陌生地址
        assertEquals(UpdateNetwork(source = UpdateSourceMode.Auto).sourceUrls(url),
            UpdateNetwork(source = UpdateSourceMode.Custom, sourcePrefix = "7890").sourceUrls(url))
    }

    @Test
    fun customProxyNeedsASchemeItUnderstandsAndAnExplicitPort() {
        val http = UpdateNetwork(proxyAddress = "127.0.0.1:7890").proxyOrNull()
        assertEquals(Proxy.Type.HTTP, http?.type())
        assertEquals("127.0.0.1:7890", http?.address().toString().removePrefix("/"))

        // Android 上 Clash 一类的 socks 代理也常见，单独认一种类型
        assertEquals(Proxy.Type.SOCKS,
            UpdateNetwork(proxyAddress = "socks5://127.0.0.1:1080").proxyOrNull()?.type())

        assertNull(UpdateNetwork(proxyAddress = "").proxyOrNull())
        assertNull(UpdateNetwork(proxyAddress = "7890").proxyOrNull())
        assertNull(UpdateNetwork(proxyAddress = "127.0.0.1").proxyOrNull())
        assertNull(UpdateNetwork(proxyAddress = "ftp://127.0.0.1:21").proxyOrNull())
    }
}
