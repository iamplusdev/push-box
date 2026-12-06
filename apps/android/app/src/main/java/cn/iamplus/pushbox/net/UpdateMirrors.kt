package cn.iamplus.pushbox.net

import dev.pushbox.core.protocol.Json

/**
 * 一条镜像的写法。模板里放且只放一个占位符：
 * [URL_TOKEN] 展开成完整地址（gh-proxy 这类前缀转发），
 * [PATH_TOKEN] 展开成 github.com 之后的路径（bgithub 这类换主机名）。
 * 与 PC 端 `UpdateMirror` 同一套口径，改一处就得对另一处。
 *
 * [forApi] 只对 `{url}` 模板有意义：查更新走的是 api.github.com，
 * ghfast 这类只代理 assets 的服务接不住那条接口，检查时不该把它算进候选。
 */
data class UpdateMirror(
    val id: String,
    val name: String,
    val template: String,
    val forApi: Boolean,
    val enabled: Boolean,
    val note: String = "",
) {
    val usesPath: Boolean get() = template.contains(PATH_TOKEN)

    val usesUrl: Boolean get() = template.contains(URL_TOKEN)

    val apiCapable: Boolean get() = forApi && usesUrl && !usesPath

    private val value: String get() = template.trim()

    /** 展开成一条具体地址；模板里占位符不是恰好一个、或 url 不在 github.com 下时返回 null。 */
    fun expand(url: String): String? {
        val text = value
        val hasUrl = text.contains(URL_TOKEN)
        val hasPath = text.contains(PATH_TOKEN)
        if (hasUrl == hasPath) return null
        if (hasUrl) return text.replace(URL_TOKEN, url)

        val path = pathOf(url) ?: return null
        return text.replace(PATH_TOKEN, path)
    }

    companion object {
        const val URL_TOKEN = "{url}"
        const val PATH_TOKEN = "{path}"

        private const val GITHUB_PREFIX = "https://github.com/"

        private const val SAMPLE_ASSET =
            "https://github.com/iamplusdev/push-box/releases/download/android-v1.0.0/pushbox-release-1.0.0.apk"

        /** github.com 之后的路径（含 owner/repo/…）；别的站点没有这条"路径"可换，返回 null。 */
        fun pathOf(url: String): String? =
            if (url.startsWith(GITHUB_PREFIX, ignoreCase = true)) url.substring(GITHUB_PREFIX.length) else null

        /**
         * 自定义前缀归一成 `https://host/`：允许只填域名，斜杠带不带都行。
         * 必须解析出带点的主机名——把 "7890" 拼进去只会得到一个指向陌生主机的地址。
         */
        fun normalizePrefix(prefix: String?): String? {
            var value = prefix.orEmpty().trim()
            if (value.isEmpty()) return null
            // 光一串数字（"7890"）既不像主机也不该被 Uri 当成 IP 收下——先挡在归一之前
            if (!value.contains('.') && !value.contains(':')) return null
            if (!value.contains("://")) value = "https://$value"
            if (!value.endsWith("/")) value += "/"
            val uri = runCatching { java.net.URI(value) }.getOrNull() ?: return null
            val host = uri.host ?: return null
            val scheme = uri.scheme?.lowercase()
            return if ((scheme == "http" || scheme == "https") && host.contains('.')) value else null
        }

        /** 旧设置里的"自定义镜像"落成一条列表项；前缀写歪时保留原文但禁用，让检查还能走直连。 */
        fun custom(prefix: String?): UpdateMirror {
            val raw = prefix.orEmpty().trim()
            val normalized = normalizePrefix(raw)
            return UpdateMirror(
                id = "custom",
                name = "自定义镜像",
                template = (normalized ?: raw) + URL_TOKEN,
                forApi = true,
                enabled = normalized != null,
                note = if (normalized == null) "前缀写法无效" else "",
            )
        }

        /**
         * 模板能不能真的展开成一条 http(s) 地址。设置页的输入与读取旧文件都走这里，
         * 免得两处对"什么算合法"各说各话。返回 null 表示可用，否则是给用户看的一句原因。
         */
        fun isValidTemplate(template: String?, forApi: Boolean): String? {
            val value = template.orEmpty().trim()
            if (value.isEmpty()) return "请填写镜像地址"

            val hasUrl = value.contains(URL_TOKEN)
            val hasPath = value.contains(PATH_TOKEN)
            if (hasUrl == hasPath) return "模板里要有一个 {url} 或 {path}"

            val stripped = value.replace(URL_TOKEN, "").replace(PATH_TOKEN, "")
            if (stripped.contains('{') || stripped.contains('}')) return "只支持 {url} 和 {path} 两种占位符"

            if (forApi && hasPath) return "{path} 模板不能用来查更新接口"

            val probe = UpdateMirror("check", "check", value, forApi, true)
            if (!isHttpUrl(probe.expand(SAMPLE_ASSET))) return "展开后不是有效的 http(s) 地址"
            if (forApi && !isHttpUrl(probe.expand(UpdateApi.RELEASES_URL))) return "展开后查不了更新接口"
            return null
        }

        private fun isHttpUrl(text: String?): Boolean {
            if (text == null) return false
            val uri = runCatching { java.net.URI(text) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase()
            val host = uri.host ?: return false
            return (scheme == "http" || scheme == "https") && host.contains('.')
        }
    }
}

/**
 * 内置清单：六个名字都摆出来，接不住发布包或根本不是代理的那两条默认禁用——
 * 用户看得到它们存在，也知道为什么没参与测速。顺序只是并列展示的顺序，
 * 真正常用哪条由每次并发测速决定。
 */
object UpdateMirrors {

    val DEFAULTS: List<UpdateMirror> = listOf(
        UpdateMirror("gh-proxy", "gh-proxy.com", "https://gh-proxy.com/{url}", true, true),
        UpdateMirror("ghfast", "ghfast.top", "https://ghfast.top/{url}", false, true),
        UpdateMirror("ghproxy-net", "ghproxy.net", "https://ghproxy.net/{url}", true, true),
        UpdateMirror("bgithub", "bgithub.xyz", "https://bgithub.xyz/{path}", false, true),
        UpdateMirror("gitclone", "gitclone.com", "https://gitclone.com/github.com/{path}", false, false,
            "只代理 git clone，不代理发布包"),
        UpdateMirror("akams", "github.akams.cn", "https://github.akams.cn/{url}", false, false,
            "镜像导航站，不是代理前缀"),
    )

    val DIRECT_ONLY_DEFAULTS: List<UpdateMirror> = DEFAULTS.map { it.copy(enabled = false) }

    private const val MAX_ROWS = 50

    /** 落盘用的一行一种写法；字段名与 PC 端 settings.json 的 update_mirrors 对齐。 */
    fun encode(mirrors: List<UpdateMirror>): String {
        val array = Json.MAPPER.createArrayNode()
        for (m in mirrors) {
            val row = Json.MAPPER.createObjectNode()
            row.put("id", m.id)
            row.put("name", m.name)
            row.put("template", m.template)
            row.put("for_api", m.forApi)
            row.put("enabled", m.enabled)
            if (m.note.isNotEmpty()) row.put("note", m.note)
            array.add(row)
        }
        return Json.MAPPER.writeValueAsString(array)
    }

    /**
     * 手改坏一行只丢这一行，别让整份设置退回默认；整段不是 JSON 数组时返回 null，
     * 由调用方按"没存过"处理。`{path}` 模板不许冒充能查 API。
     */
    fun decode(raw: String?): List<UpdateMirror>? {
        if (raw.isNullOrBlank()) return null
        val root = runCatching { Json.MAPPER.readTree(raw) }.getOrNull() ?: return null
        if (!root.isArray) return null

        val out = mutableListOf<UpdateMirror>()
        val seen = mutableSetOf<String>()
        for (row in root) {
            if (!row.isObject || out.size >= MAX_ROWS) continue
            val template = row.path("template").asText("")
            val forApi = row.path("for_api").asBoolean(false) && !template.contains(UpdateMirror.PATH_TOKEN)
            val name = row.path("name").asText("").ifBlank { "镜像 ${out.size + 1}" }
            var id = row.path("id").asText("").ifBlank { "custom-${out.size + 1}" }
            var n = out.size + 1
            while (!seen.add(id)) id = "custom-${++n}"
            out += UpdateMirror(id, name, template, forApi,
                row.path("enabled").asBoolean(false), row.path("note").asText(""))
        }
        return out
    }

    /**
     * 老文件只有三档 update_source：按当时的语义翻过来，读出去之后再保存就是新格式。
     * direct → 只直连；custom（前缀合法）→ 只走那一条自定义镜像；其余一律内置六条 + 直连。
     */
    fun migrateLegacy(source: String?, prefix: String?): UpdateSources = when (source) {
        "direct" -> UpdateSources(direct = true, mirrors = DIRECT_ONLY_DEFAULTS)
        "custom" -> {
            val normalized = UpdateMirror.normalizePrefix(prefix)
            if (normalized != null) {
                UpdateSources(direct = false, mirrors = listOf(UpdateMirror.custom(prefix)))
            } else {
                UpdateSources(direct = true, mirrors = DEFAULTS)
            }
        }
        else -> UpdateSources(direct = true, mirrors = DEFAULTS)
    }
}

/** 一次检查/下载能用的一个具体地址。直连也占一格，好让测速和失败提示用同一套说法。 */
data class UpdateCandidate(val id: String, val name: String, val url: String, val isDirect: Boolean)

/**
 * 设置页"测速"那一行：同一条源查更新与取安装包各测一次。
 * [apiSupported] 为假表示这条模板本来就接不住 api.github.com（{path} 模板），不是失败。
 */
data class SourceProbe(
    val id: String,
    val name: String,
    val isDirect: Boolean,
    val apiSupported: Boolean,
    val apiOk: Boolean,
    val apiMillis: Long,
    val apiError: String,
    val assetOk: Boolean,
    val assetMillis: Long,
    val assetError: String,
)

/**
 * 设置里那一份源口径。直连是一个开关，镜像是一张可增删改的表；
 * [candidates] 只把**启用且展开得出来**的项交出去，顺序仅用于并列兜底（真正先后由测速定）。
 */
data class UpdateSources(
    val direct: Boolean = true,
    val mirrors: List<UpdateMirror> = UpdateMirrors.DEFAULTS,
) {
    fun candidates(url: String, forApi: Boolean): List<UpdateCandidate> {
        val list = mutableListOf<UpdateCandidate>()
        if (direct) list += UpdateCandidate("direct", "直连", url, true)

        for (mirror in mirrors) {
            if (!mirror.enabled) continue
            if (forApi && !mirror.apiCapable) continue
            val expanded = mirror.expand(url) ?: continue
            // 两条模板展开成同一个地址时只留先出现的那条，免得测速把同一份流量算两次
            if (list.any { it.url.equals(expanded, ignoreCase = true) }) continue
            list += UpdateCandidate(mirror.id, mirror.name, expanded, false)
        }
        return list
    }
}
