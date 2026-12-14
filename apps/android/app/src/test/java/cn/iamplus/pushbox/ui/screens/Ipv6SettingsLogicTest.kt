package cn.iamplus.pushbox.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Ipv6SettingsLogicTest {

    private val edge = "https://edge.example.com"

    @Test
    fun blankMeansClear() {
        assertEquals(Ipv6UrlResult(null), normalizeIpv6BaseUrl(null, edge))
        assertEquals(Ipv6UrlResult(null), normalizeIpv6BaseUrl("   ", edge))
    }

    @Test
    fun validAddressIsTrimmedAndAccepted() {
        assertEquals(Ipv6UrlResult("https://v6.example.com"),
            normalizeIpv6BaseUrl("  https://v6.example.com/ ", edge))
        assertEquals(Ipv6UrlResult("http://v6.example.com/pushbox"),
            normalizeIpv6BaseUrl("http://v6.example.com/pushbox/", edge))
    }

    @Test
    fun malformedAddressIsRejected() {
        listOf("not a url", "ftp://v6.example.com", "https://v6.example.com?token=x",
            "https://v6.example.com#frag", "https://user:pass@v6.example.com",
            "https://v6 .example.com").forEach {
            val result = normalizeIpv6BaseUrl(it, edge)
            assertEquals("input=$it", Ipv6UrlProblem.INVALID, result.problem)
            assertNull(result.url)
        }
    }

    @Test
    fun sameAddressAsEdgeOneIsRejectedIgnoringCaseAndTrailingSlash() {
        listOf(edge, "https://EDGE.example.com/", "HTTPS://edge.example.com")
            .forEach {
                val result = normalizeIpv6BaseUrl(it, "$edge/")
                assertEquals("input=$it", Ipv6UrlProblem.SAME_AS_EDGE, result.problem)
                assertNull(result.url)
            }
    }
}
