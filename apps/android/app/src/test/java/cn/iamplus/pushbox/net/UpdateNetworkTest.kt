package cn.iamplus.pushbox.net

import java.net.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 更新网络的纯判定：自定义代理的协议/端口。
 * 镜像表与源候选的口径在 [UpdateMirrorsTest]，两边（PC/Android）算的是同一套。
 */
class UpdateNetworkTest {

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
