package cn.iamplus.pushbox.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 镜像表的口径：模板展开、默认清单的启用位、旧三档迁移、落盘编解码。
 * 与 PC 端 `UpdateMirror`/`ClientSettings` 的用例对齐，两边改一处就得两边一起改。
 */
class UpdateMirrorsTest {

    private val asset =
        "https://github.com/iamplusdev/push-box/releases/download/android-v9.9.9/pushbox-release-9.9.9.apk"
    private val api = "https://api.github.com/repos/iamplusdev/push-box/releases?per_page=30"

    @Test
    fun theDefaultsShowSixMirrorsAndDisableTheTwoThatCannotServe() {
        val byId = UpdateMirrors.DEFAULTS.associateBy { it.id }
        assertEquals(6, byId.size)
        assertTrue(byId.getValue("gh-proxy").enabled)
        assertTrue(byId.getValue("ghfast").enabled)
        assertTrue(byId.getValue("ghproxy-net").enabled)
        assertTrue(byId.getValue("bgithub").enabled)
        // 只代理 git clone 与镜像导航站：摆出来，但默认不参与
        assertFalse(byId.getValue("gitclone").enabled)
        assertFalse(byId.getValue("akams").enabled)
        assertNotNull(byId.getValue("gitclone").note)

        // 检查候选只收能接 api.github.com 的：ghfast 与 bgithub 都不行
        val apiIds = UpdateSources().candidates(api, forApi = true).map { it.id }
        assertEquals(listOf("direct", "gh-proxy", "ghproxy-net"), apiIds)

        // 下载候选是直连 + 四条启用的镜像
        val assetIds = UpdateSources().candidates(asset, forApi = false).map { it.id }
        assertEquals(listOf("direct", "gh-proxy", "ghfast", "ghproxy-net", "bgithub"), assetIds)
    }

    @Test
    fun prefixTemplatesKeepTheWholeUrlAndPathTemplatesSwapTheHost() {
        val prefix = UpdateMirrors.DEFAULTS.first { it.id == "gh-proxy" }
        assertEquals("https://gh-proxy.com/$asset", prefix.expand(asset))

        val host = UpdateMirrors.DEFAULTS.first { it.id == "bgithub" }
        assertEquals(
            "https://bgithub.xyz/iamplusdev/push-box/releases/download/android-v9.9.9/pushbox-release-9.9.9.apk",
            host.expand(asset))
        // 别的站点没有"github.com 之后"的路径可换
        assertNull(host.expand("https://gitlab.com/a/b.apk"))
    }

    @Test
    fun aTemplateNeedsExactlyOneKnownPlaceholder() {
        assertNull(UpdateMirror.isValidTemplate("https://gh-proxy.com/{url}", forApi = true))
        assertNull(UpdateMirror.isValidTemplate("https://bgithub.xyz/{path}", forApi = false))

        assertNotNull(UpdateMirror.isValidTemplate("", forApi = false))
        assertNotNull(UpdateMirror.isValidTemplate("https://gh-proxy.com/", forApi = false))
        assertNotNull(UpdateMirror.isValidTemplate("https://x/{url}/{path}", forApi = false))
        assertNotNull(UpdateMirror.isValidTemplate("https://x/{url}/{other}", forApi = false))
        // {path} 模板接不住 api.github.com，不许冒充能查更新
        assertNotNull(UpdateMirror.isValidTemplate("https://bgithub.xyz/{path}", forApi = true))
        assertNotNull(UpdateMirror.isValidTemplate("7890/{url}", forApi = false))
    }

    @Test
    fun aCustomPrefixIsNormalizedAndABadOneStaysDisabled() {
        val good = UpdateMirror.custom(" gh-proxy.com ")
        assertTrue(good.enabled)
        assertEquals("https://gh-proxy.com/{url}", good.template)
        assertEquals("https://gh-proxy.com/$asset", good.expand(asset))

        val bad = UpdateMirror.custom("7890")
        assertFalse(bad.enabled)
        assertEquals("7890{url}", bad.template)
        assertTrue(bad.note.isNotEmpty())
    }

    @Test
    fun theLegacyThreeWayChoiceMigratesOntoTheTable() {
        assertEquals(UpdateSources(true, UpdateMirrors.DIRECT_ONLY_DEFAULTS),
            UpdateMirrors.migrateLegacy("direct", null))

        val custom = UpdateMirrors.migrateLegacy("custom", "gh-proxy.com")
        assertFalse(custom.direct)
        val only = custom.mirrors.single()
        assertEquals("custom", only.id)
        assertTrue(only.enabled)
        assertEquals("https://gh-proxy.com/{url}", only.template)

        // 前缀写歪或根本没存过：回到直连 + 内置六条
        assertEquals(UpdateSources(true, UpdateMirrors.DEFAULTS),
            UpdateMirrors.migrateLegacy("custom", "7890"))
        assertEquals(UpdateSources(true, UpdateMirrors.DEFAULTS),
            UpdateMirrors.migrateLegacy(null, null))
        assertEquals(UpdateSources(true, UpdateMirrors.DEFAULTS),
            UpdateMirrors.migrateLegacy("ftp", null))
    }

    @Test
    fun everythingRoundTripsAndABrokenRowIsDroppedWithoutLosingTheRest() {
        val written = listOf(
            UpdateMirror("mine", "我的镜像", "https://mirror.example/{url}", true, true, "公司内网"),
            UpdateMirror("other", "另一个", "https://other.example/{path}", false, false),
        )
        assertEquals(written, UpdateMirrors.decode(UpdateMirrors.encode(written)))

        val broken = """
            [{"id":"good","name":"好的","template":"https://good.example/{url}","enabled":true},
             {"id":"api-path","name":"路径","template":"https://path.example/{path}","for_api":true,"enabled":true},
             "not an object"]
        """.trimIndent()
        val loaded = UpdateMirrors.decode(broken)!!
        assertEquals(2, loaded.size)
        assertEquals("good", loaded[0].id)
        // {path} 模板不许冒充能查 API：读进来就把 for_api 压成 false
        assertFalse(loaded[1].forApi)
        assertTrue(loaded[1].name == "路径")
    }

    @Test
    fun garbageInTheStoreReadsAsNeverSaved() {
        assertNull(UpdateMirrors.decode(null))
        assertNull(UpdateMirrors.decode(""))
        assertNull(UpdateMirrors.decode("不是 JSON"))
        assertNull(UpdateMirrors.decode("{\"not\":\"an array\"}"))
        // 空数组是合法的"一条镜像都没有"，不能当成没存过
        assertEquals(emptyList<UpdateMirror>(), UpdateMirrors.decode("[]"))
    }
}
