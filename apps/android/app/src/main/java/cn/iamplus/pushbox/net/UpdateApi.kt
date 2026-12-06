package cn.iamplus.pushbox.net

import android.content.Context
import android.os.Build
import dev.pushbox.core.protocol.Json
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * GitHub Releases 版本更新检查（自托管 / 直装分发用）。
 *
 * 这是与业务服务器 [PushBoxApi] 完全无关的第三条网络出口：明文公开 JSON、不需要 device token、
 * 不签名、也不是密封盒——所以绝不能复用 PushBoxApi（它强制 unseal），这里只用一个带 UA 的裸 GET。
 * api.github.com 未认证限流 60 次/小时/IP，检查必须低频（启动一次 + 手点），不要放进 15min 轮询。
 *
 * 源不止一条：直连和各条启用的镜像**并发测速**，能返回合法 JSON 的里面选最快的；
 * 一小时内再查/再下先走上次赢家，网络变了就退回全量测速。全部失败时把试过的几类源一起说清。
 */
object UpdateApi {

    private const val OWNER = "iamplusdev"
    private const val REPO = "push-box"

    // 分端发布后每个平台各占一个 Release，/releases/latest 只会返回"最后发的那个"：
    // Android 可能读到 Windows 的 Release（没有 apk → 永远不提示更新），反过来也一样。
    // 所以改读列表，按资产名挑出属于本平台的那一条；标签也因此不能假定是 vX.Y.Z。
    const val RELEASES_URL = "https://api.github.com/repos/$OWNER/$REPO/releases?per_page=30"

    /**
     * 还不知道这次要下哪个安装包时，测速拿这一个小文件代替：同是 github.com 上的原始下载，
     * 镜像的转发路径一致，读 64KB 就能比出快慢。
     */
    const val SAMPLE_ASSET_URL = "https://github.com/iamplusdev/push-box/raw/main/README.md"

    /** 下载测速只读这么多字节：够看出握手与吞吐，又不至于把整包拉两遍。 */
    private const val PROBE_BYTES = 64 * 1024

    /** 一条源测不通就换下一条，不让一个慢镜像把"检查更新"按在那里几十秒。 */
    private const val PROBE_TIMEOUT_MS = 10_000L

    /** 命中过的源记这么久：一小时内重复检查/下载先走它，网络变了再退回全量测速。 */
    private const val CACHE_TTL_MS = 60L * 60L * 1000L

    data class Latest(
        val tag: String,
        val version: String,
        val notes: String,
        val apkUrl: String?,
        val apkName: String,
        val apkSize: Long,
    )

    data class Current(val versionName: String, val versionCode: Long)

    /** 运行时版本只认 packageInfo：写进 strings.xml 的那份迟早和真实构建号对不上。 */
    fun currentVersion(context: Context): Current {
        val pi = context.packageManager.getPackageInfo(context.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pi.longVersionCode
        } else {
            @Suppress("DEPRECATION") pi.versionCode.toLong()
        }
        return Current(pi.versionName ?: "0.0.0", code)
    }

    /**
     * 拉 releases 列表，挑出第一条带 Android 签名包的。候选 = 直连开关 + 所有启用且能展开的镜像；
     * 多条时并发探测，合法 JSON 里最快的胜出并记进缓存；一条都没有就报"没有启用的更新源"。
     * [cacheTtlMillis] 传 0 可以关掉缓存（用例用）。
     */
    suspend fun check(baseClient: OkHttpClient, network: UpdateNetwork = UpdateNetwork(),
        cacheTtlMillis: Long = CACHE_TTL_MS): Latest = withContext(Dispatchers.IO) {
        val candidates = network.sources.candidates(RELEASES_URL, forApi = true)
        if (candidates.isEmpty()) throw IOException("更新检查失败：没有启用的更新源")

        // 只有一条就别测了：测速那趟请求本身就是这次检查，省一次往返
        if (candidates.size == 1) {
            return@withContext checkOne(sourceClient(baseClient, network, candidates[0]), candidates[0].url)
        }

        val key = cacheKey("check", candidates)
        val cached = SourceCache.get(key, cacheTtlMillis)
        val failures = mutableListOf<Pair<UpdateCandidate, IOException>>()

        val first = cached?.let { id -> candidates.firstOrNull { it.id == id } }
        if (first != null) {
            try {
                val latest = checkOne(sourceClient(baseClient, network, first), first.url)
                SourceCache.put(key, first.id, cacheTtlMillis)
                return@withContext latest
            } catch (e: IOException) {
                failures += first to e
            }
        }

        val rest = if (first == null) candidates else candidates - first
        val probes = coroutineScope {
            rest.map { c -> async { probeApi(sourceClient(baseClient, network, c), c) } }.awaitAll()
        }
        for (probe in probes) probe.error?.let { failures += probe.candidate to it }

        val best = probes.filter { it.latest != null }.minByOrNull { it.millis }
            ?: throw aggregateFailure("更新检查失败", candidates, failures, "返回可用的更新信息")
        SourceCache.put(key, best.candidate.id, cacheTtlMillis)
        best.latest!!
    }

    private data class ApiProbe(
        val candidate: UpdateCandidate,
        val latest: Latest?,
        val millis: Long,
        val error: IOException?,
    )

    /**
     * 设置页"测速"按钮：同一条源并行测两件事——能不能返回 releases JSON，以及下载前 64KB 要多久。
     * 两组探测一起发，总耗时取较慢的那一组；单条源失败只记在它自己那一行，不影响别的行。
     * 结果按"检查候选在前、只下载的候选在后"排，与 PC 端测速行同一口径。
     */
    suspend fun probe(baseClient: OkHttpClient, network: UpdateNetwork,
        assetUrl: String? = null): List<SourceProbe> = withContext(Dispatchers.IO) {
        val apiCandidates = network.sources.candidates(RELEASES_URL, forApi = true)
        val assetCandidates = network.sources.candidates(assetUrl ?: SAMPLE_ASSET_URL, forApi = false)

        coroutineScope {
            // 两组同时发：先启任务再 await，别让检查跑完才去摸下载
            val apiTask = async {
                apiCandidates.map { c -> async { probeApi(sourceClient(baseClient, network, c), c) } }.awaitAll()
            }
            val assetTask = async {
                assetCandidates.map { c -> async { probeAsset(baseClient, c, network) } }.awaitAll()
            }
            val api = apiTask.await()
            val asset = assetTask.await()

            val order = mutableListOf<String>()
            val map = linkedMapOf<String, SourceProbe>()
            for (p in api) {
                order += p.candidate.id
                map[p.candidate.id] = SourceProbe(p.candidate.id, p.candidate.name, p.candidate.isDirect,
                    true, p.latest != null, p.millis, probeMessage(p.error), false, 0, "")
            }
            for (p in asset) {
                val existing = map[p.candidate.id]
                map[p.candidate.id] = if (existing != null) {
                    existing.copy(assetOk = p.ok, assetMillis = p.millis, assetError = probeMessage(p.error))
                } else {
                    order += p.candidate.id
                    SourceProbe(p.candidate.id, p.candidate.name, p.candidate.isDirect,
                        false, false, 0, "", p.ok, p.millis, probeMessage(p.error))
                }
            }
            order.distinct().map { map.getValue(it) }
        }
    }

    /** 去掉各层探测自己加的前缀，设置页只需要那句原因。 */
    private fun probeMessage(error: IOException?): String {
        if (error == null) return ""
        return clean(error.message.orEmpty()).removePrefix("下载探测失败：")
    }

    private fun probeApi(client: OkHttpClient, candidate: UpdateCandidate): ApiProbe {
        val started = System.nanoTime()
        return try {
            ApiProbe(candidate, checkOne(probeClient(client), candidate.url), millisSince(started), null)
        } catch (e: InterruptedIOException) {
            // OkHttp 的 callTimeout 抛的就是它：把"超时"说成人话，别把 "timeout" 直接漏给用户
            ApiProbe(candidate, null, millisSince(started),
                IOException("更新检查失败：在 ${PROBE_TIMEOUT_MS / 1000} 秒内没有响应", e))
        } catch (e: IOException) {
            ApiProbe(candidate, null, millisSince(started), e)
        }
    }

    private fun checkOne(client: OkHttpClient, url: String): Latest {
        val request = Request.Builder().url(url)
            .header("User-Agent", "PushBox-Android")
            .header("Accept", "application/vnd.github+json")
            .get().build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("更新检查失败：HTTP ${response.code}")
            }
            val text = response.body?.string() ?: throw IOException("更新检查：空响应")
            val root = Json.MAPPER.readTree(text)
            if (!root.isArray) throw IOException("更新检查：GitHub 返回的不是 releases 列表")
            // 列表按创建时间倒序，逐条找第一条带 Android 签名包的 release。
            // 只认 CI 产的 pushbox-release-*：不退回 debug 包，也不"随便挑一个 .apk"。
            // 装上签名不同的包，下一次升级就是 INSTALL_FAILED_UPDATE_INCOMPATIBLE，
            // 用户只能卸载重装、本地历史全丢——而这一步当场看不出任何问题。
            for (release in root) {
                val assets = release.path("assets")
                if (!assets.isArray) continue
                for (a in assets) {
                    if (!a.path("name").asText("").startsWith("pushbox-release-")) continue
                    val tag = release.path("tag_name").asText("")
                    return Latest(
                        tag = tag,
                        version = versionOf(tag),
                        notes = release.path("body").asText(""),
                        apkUrl = a.path("browser_download_url").asText(null),
                        apkName = a.path("name").asText("pushbox-update.apk"),
                        apkSize = a.path("size").asLong(0L),
                    )
                }
            }
            // 一条带 APK 的 Release 都没有：等同"没有可装的版本"，界面会说已是最新。
            return Latest(tag = "", version = "0.0.0", notes = "",
                apkUrl = null, apkName = "pushbox-update.apk", apkSize = 0L)
        }
    }

    /**
     * 镜像加速＝直接连镜像：镜像候选强制 NO_PROXY，代理那一档只作用于"直连 GitHub"这一条。
     * 否则配了代理的人会发现镜像也绕代理走，既慢又说明不了"镜像能通"。
     */
    private fun sourceClient(base: OkHttpClient, network: UpdateNetwork,
        candidate: UpdateCandidate): OkHttpClient =
        clientFor(base, network, bypassProxy = !candidate.isDirect)

    /** 按设置里那一档代理落到 OkHttp：默认就是系统 ProxySelector；自定义填歪了也按系统走。 */
    private fun clientFor(base: OkHttpClient, network: UpdateNetwork,
        bypassProxy: Boolean = false): OkHttpClient {
        if (bypassProxy) return base.newBuilder().proxy(Proxy.NO_PROXY).build()
        val custom = if (network.proxy == UpdateProxyMode.Custom) network.proxyOrNull() else null
        return base.newBuilder().apply {
            when (network.proxy) {
                UpdateProxyMode.System -> Unit
                UpdateProxyMode.Direct -> proxy(Proxy.NO_PROXY)
                UpdateProxyMode.Custom -> if (custom != null) proxy(custom)
            }
        }.build()
    }

    private fun probeClient(client: OkHttpClient): OkHttpClient =
        client.newBuilder().callTimeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS).build()

    /**
     * 流式下载 APK 到 [dest]。用一个关掉整调用超时的客户端（业务 app.http 的 callTimeout=30s 会掐断大包）。
     * 代理按设置那一档走；[network] 的源给多条时，先各读 64KB 并发测速，最快的先下，
     * 报了错（连不上、非 2xx、下断了）再按测速顺序换下一条，半截的临时文件不会留到下一次。
     */
    suspend fun download(baseClient: OkHttpClient, url: String, dest: File,
        network: UpdateNetwork = UpdateNetwork(),
        cacheTtlMillis: Long = CACHE_TTL_MS,
        onProgress: (downloaded: Long, total: Long) -> Unit) = withContext(Dispatchers.IO) {
        val candidates = network.sources.candidates(url, forApi = false)
        if (candidates.isEmpty()) throw IOException("下载失败：没有启用的下载源")

        // 只有一条就别测了：测速读的 64KB 和真正下载的第一步是同一份流量
        if (candidates.size == 1) {
            downloadOne(baseClient, candidates[0], dest, network, onProgress)
            return@withContext
        }

        val key = cacheKey("download", candidates)
        val cached = SourceCache.get(key, cacheTtlMillis)
        val failures = mutableListOf<Pair<UpdateCandidate, IOException>>()

        val first = cached?.let { id -> candidates.firstOrNull { it.id == id } }
        if (first != null) {
            try {
                downloadOne(baseClient, first, dest, network, onProgress)
                SourceCache.put(key, first.id, cacheTtlMillis)
                return@withContext
            } catch (e: IOException) {
                failures += first to e
                File(dest.parentFile, dest.name + ".tmp").delete()
            }
        }

        val rest = if (first == null) candidates else candidates - first
        val probes = coroutineScope {
            rest.map { c -> async { probeAsset(baseClient, c, network) } }.awaitAll()
        }
        for (probe in probes) probe.error?.let { failures += probe.candidate to it }

        val order = probes.filter { it.ok }.sortedBy { it.millis }.map { it.candidate }
        if (order.isEmpty()) throw aggregateFailure("下载失败", candidates, failures, "提供安装包")

        SourceCache.put(key, order[0].id, cacheTtlMillis)
        for (candidate in order) {
            try {
                downloadOne(baseClient, candidate, dest, network, onProgress)
                return@withContext
            } catch (e: IOException) {
                failures += candidate to e
                File(dest.parentFile, dest.name + ".tmp").delete()
            }
        }
        throw aggregateFailure("下载失败", candidates, failures, "提供安装包")
    }

    private data class AssetProbe(
        val candidate: UpdateCandidate,
        val ok: Boolean,
        val millis: Long,
        val error: IOException?,
    )

    /** 并发测速的一份读数：只读到够判断快慢，不落盘、不报进度。 */
    private fun probeAsset(baseClient: OkHttpClient, candidate: UpdateCandidate,
        network: UpdateNetwork): AssetProbe {
        val started = System.nanoTime()
        return try {
            val client = probeClient(sourceClient(baseClient, network, candidate))
            val request = Request.Builder().url(candidate.url)
                .header("User-Agent", "PushBox-Android")
                // 只取前 64KB；服务端不认 Range 时也无妨，读满就放开连接
                .header("Range", "bytes=0-${PROBE_BYTES - 1}")
                .header("Accept", "application/octet-stream")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val body = response.body ?: throw IOException("没有读出任何数据")
                val buffer = ByteArray(8 * 1024)
                var read = 0L
                body.byteStream().use { input ->
                    while (read < PROBE_BYTES) {
                        val want = minOf(buffer.size.toLong(), PROBE_BYTES - read).toInt()
                        val n = input.read(buffer, 0, want)
                        if (n < 0) break
                        read += n
                    }
                }
                if (read == 0L) throw IOException("没有读出任何数据")
            }
            AssetProbe(candidate, true, millisSince(started), null)
        } catch (e: InterruptedIOException) {
            AssetProbe(candidate, false, millisSince(started),
                IOException("下载探测失败：测速在 ${PROBE_TIMEOUT_MS / 1000} 秒内没读完", e))
        } catch (e: IOException) {
            AssetProbe(candidate, false, millisSince(started), IOException("下载探测失败：${e.message}", e))
        }
    }

    private fun downloadOne(baseClient: OkHttpClient, candidate: UpdateCandidate, dest: File,
        network: UpdateNetwork, onProgress: (downloaded: Long, total: Long) -> Unit) {
        val client = sourceClient(baseClient, network, candidate).newBuilder()
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .build()
        val request = Request.Builder().url(candidate.url)
            .header("User-Agent", "PushBox-Android").build()
        dest.parentFile?.mkdirs()
        val temp = File(dest.parentFile, dest.name + ".tmp")
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("下载失败：HTTP ${response.code}")
            val total = response.body?.contentLength() ?: -1L
            response.body?.byteStream()?.use { input ->
                temp.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var downloaded = 0L
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        output.write(buf, 0, read)
                        downloaded += read
                        onProgress(downloaded, total)
                    }
                    output.flush()
                }
            } ?: throw IOException("下载失败：空响应体")
        }
        // 先写临时再替换：中途被杀不会留下半个 apk（对齐 MediaCache 的做法）
        if (dest.exists()) dest.delete()
        temp.renameTo(dest) || throw IOException("下载失败：无法落位 $dest")
    }

    private fun cacheKey(kind: String, candidates: List<UpdateCandidate>): String =
        kind + "|" + candidates.joinToString("|") { "${it.id}=${it.url}" }

    private fun millisSince(startNanos: Long): Long = (System.nanoTime() - startNanos) / 1_000_000

    /** 把"试过哪几类源、最后一条为什么不行"拼成一句能直接贴到界面上的话（与 PC 端同一句）。 */
    private fun aggregateFailure(head: String, candidates: List<UpdateCandidate>,
        failures: List<Pair<UpdateCandidate, IOException>>, expected: String): IOException {
        val direct = candidates.any { it.isDirect }
        val mirrors = candidates.count { !it.isDirect }
        val who = if (direct) {
            if (mirrors > 0) "直连与 $mirrors 个镜像" else "直连"
        } else {
            "$mirrors 个镜像"
        }

        val last = failures.lastOrNull()
        val detail = if (last == null) "" else "（最后：${last.first.name}：${clean(last.second.message.orEmpty())}）"
        return IOException("$head：${who}都没能$expected$detail", last?.second)
    }

    /** 单条源自己的错误已经带着"更新检查失败："，汇总时不该再说第二遍。 */
    private fun clean(message: String): String = message.removePrefix("更新检查失败：")

    /** android-v1.2.3 与旧的 v1.2.3 都取 1.2.3；别的组件的 Release 不会走到这里（已按资产过滤）。 */
    private fun versionOf(tag: String): String =
        tag.trim().removePrefix("android-v").removePrefix("v")

    /**
     * 纯数字段比较（每段取前导数字，容忍 "1.2.0-beta" 与尾随缺失段）。
     * >0 表示 latest 比 current 新。versionCode 暂不参与（用户拍板：检测用 versionName/tag）。
     */
    fun isNewer(latestVersion: String, currentVersion: String): Boolean =
        compare(latestVersion, currentVersion) > 0

    private fun compare(a: String, b: String): Int {
        val pa = a.trim().removePrefix("v").split('.')
        val pb = b.trim().removePrefix("v").split('.')
        val n = maxOf(pa.size, pb.size)
        for (i in 0 until n) {
            val na = leadingInt(pa.getOrElse(i) { "" })
            val nb = leadingInt(pb.getOrElse(i) { "" })
            if (na != nb) return if (na > nb) 1 else -1
        }
        return 0
    }

    private fun leadingInt(s: String): Int {
        val digits = s.takeWhile { it.isDigit() }
        return digits.toIntOrNull() ?: 0
    }
}

/**
 * 上次跑赢的源，按"用途 + 候选地址集合"记一小时。网络变差时缓存里的那条会先失败，
 * 调用方回过头上做一次全量测速，所以缓存只是省掉重复探测，不会把一条死源焊死。
 */
internal object SourceCache {
    private data class Entry(val atMillis: Long, val id: String)

    private val entries = ConcurrentHashMap<String, Entry>()

    fun get(key: String, ttlMillis: Long): String? {
        if (ttlMillis <= 0) return null
        val entry = entries[key] ?: return null
        if (System.currentTimeMillis() - entry.atMillis > ttlMillis) {
            entries.remove(key)
            return null
        }
        return entry.id
    }

    fun put(key: String, id: String, ttlMillis: Long) {
        if (ttlMillis <= 0) return
        if (entries.size > 128) {
            val now = System.currentTimeMillis()
            entries.entries.removeIf { now - it.value.atMillis > ttlMillis }
        }
        entries[key] = Entry(System.currentTimeMillis(), id)
    }
}
