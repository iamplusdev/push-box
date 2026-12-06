package cn.iamplus.pushbox.net

import java.net.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 更新网络的纯判定：旧三档 UI 的临时映射与自定义代理的协议/端口。
 * 镜像表本身的口径在 [UpdateMirrorsTest]，两边（PC/Android）算的是同一套。
 */
class UpdateNetworkTest {

    @Test
    fun theOldThreeChipUiMapsOntoTheMirrorTable() {
        // 自动：直连 + 内置六条（其中四条启用）
        val auto = UpdateNetwork().withSource(UpdateSourceMode.Auto)
        assertTrue(auto.direct)
        assertEquals(UpdateMirrors.DEFAULTS, auto.mirrors)

        // 直连：镜像一条不剩，但名单保留，切回自动还是原来那六条
        val only = UpdateNetwork().withSource(UpdateSourceMode.Direct)
        assertTrue(only.direct)
        assertEquals(6, only.mirrors.size)
        assertTrue(only.mirrors.none { it.enabled })

        // 自定义：落成一条 custom 行，直连让位
        val custom = UpdateNetwork().withSourcePrefix(" gh-proxy.com ")
        assertEquals(UpdateSourceMode.Custom, custom.source)
        assertEquals("https://gh-proxy.com/", custom.sourcePrefix)
        assertTrue(!custom.direct)
        assertEquals(listOf("custom"), custom.mirrors.map { it.id })
        assertTrue(custom.mirrors[0].enabled)
    }

    @Test
    fun anInvalidCustomPrefixKeepsTheRowButLeavesNothingEnabled() {
        // 填歪了（把端口当主机）：行还在（好让输入框留着原文），但禁用 → 没有候选，
        // 检查会明说"没有启用的更新源"，而不是拼出一个陌生地址去打
        val broken = UpdateNetwork().withSourcePrefix("7890")
        assertEquals(UpdateSourceMode.Custom, broken.source)
        assertTrue(!broken.mirrors[0].enabled)
        assertTrue(broken.sources.candidates(UpdateApi.RELEASES_URL, forApi = true).isEmpty())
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
