package cn.iamplus.pushbox.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import cn.iamplus.pushbox.App
import cn.iamplus.pushbox.R
import cn.iamplus.pushbox.data.Identity
import cn.iamplus.pushbox.net.PushBoxApi
import cn.iamplus.pushbox.net.SourceProbe
import cn.iamplus.pushbox.net.UpdateApi
import cn.iamplus.pushbox.net.UpdateNetwork
import cn.iamplus.pushbox.notify.Notifier
import cn.iamplus.pushbox.ui.ImageCache
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 一次手动检查的三种落点；Newer 不进状态行，只把版本交给根节点的确认框。 */
internal enum class UpdateCheckKind { Newer, Latest, NoRelease }

/** 没有 apk 资产时"最新"和"没发布"要分开说：前者是已到最新，后者是发布页还没打包完。 */
internal fun updateCheckKind(latest: UpdateApi.Latest, currentVersion: String): UpdateCheckKind =
    when {
        latest.apkUrl == null -> UpdateCheckKind.NoRelease
        UpdateApi.isNewer(latest.version, currentVersion) -> UpdateCheckKind.Newer
        else -> UpdateCheckKind.Latest
    }

/** 进度条文案只认百分比；服务端没给总长（chunked）时停在 0%，不拿已下字节冒充进度。 */
internal fun downloadPercent(done: Long, total: Long): Int =
    if (total > 0) ((done * 100) / total).toInt() else 0

internal enum class Ipv6UrlProblem { INVALID, SAME_AS_EDGE }

internal data class Ipv6UrlResult(val url: String?, val problem: Ipv6UrlProblem? = null)

/** 空白=清空（url 为 null）；非空必须是站点根地址，且不能与 EdgeOne 入口相同。 */
internal fun normalizeIpv6BaseUrl(raw: String?, edgeBaseUrl: String): Ipv6UrlResult {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return Ipv6UrlResult(null)
    if (trimmed.any { it.isWhitespace() }) return Ipv6UrlResult(null, Ipv6UrlProblem.INVALID)
    val uri = runCatching { java.net.URI(trimmed) }.getOrNull()
        ?: return Ipv6UrlResult(null, Ipv6UrlProblem.INVALID)
    val scheme = uri.scheme?.lowercase()
    if (scheme != "http" && scheme != "https") return Ipv6UrlResult(null, Ipv6UrlProblem.INVALID)
    if (uri.host.isNullOrBlank()) return Ipv6UrlResult(null, Ipv6UrlProblem.INVALID)
    if (!uri.rawQuery.isNullOrEmpty() || !uri.rawFragment.isNullOrEmpty() || !uri.rawUserInfo.isNullOrEmpty()) {
        return Ipv6UrlResult(null, Ipv6UrlProblem.INVALID)
    }
    val normalized = trimmed.trimEnd('/')
    val edge = edgeBaseUrl.trim().trimEnd('/')
    if (normalized.equals(edge, ignoreCase = true)) {
        return Ipv6UrlResult(null, Ipv6UrlProblem.SAME_AS_EDGE)
    }
    return Ipv6UrlResult(normalized)
}

/**
 * 设置页的 ViewModel：设备列表、恢复码轮换、本地数据清理、通知渠道行与更新检查/下载。
 * 系统面板（安装器、电池优化、通知设置）与权限判定留在 UI——它们要 Activity 与系统回执，
 * 不是可迁移的纯状态；这里只保证请求本身不会因为旋转换页被打断。
 */
internal class SettingsViewModel(private val app: App) : ViewModel() {

    private val _devices = MutableStateFlow<List<PushBoxApi.DeviceInfo>?>(null)
    val devices = _devices.asStateFlow()
    private val _devicesError = MutableStateFlow<String?>(null)
    val devicesError = _devicesError.asStateFlow()
    private val _devicesBusy = MutableStateFlow(false)
    val devicesBusy = _devicesBusy.asStateFlow()

    // 恢复码从存储重新读：页面拿到的 identity 是进页面那一刻的快照，轮换后它已经过期
    private val _recoveryCode = MutableStateFlow<String?>(null)
    val recoveryCode = _recoveryCode.asStateFlow()
    private val _ipv6BaseUrl = MutableStateFlow("")
    val ipv6BaseUrl = _ipv6BaseUrl.asStateFlow()
    private val _ipv6Hint = MutableStateFlow<String?>(null)
    val ipv6Hint = _ipv6Hint.asStateFlow()
    private val _ipv6Error = MutableStateFlow<String?>(null)
    val ipv6Error = _ipv6Error.asStateFlow()
    private val _rotating = MutableStateFlow(false)
    val rotating = _rotating.asStateFlow()
    private val _rotationError = MutableStateFlow<String?>(null)
    val rotationError = _rotationError.asStateFlow()

    private val _notifyRows = MutableStateFlow<List<ChannelNotifyRow>?>(null)
    val notifyRows = _notifyRows.asStateFlow()
    private val _notifyError = MutableStateFlow<String?>(null)
    val notifyError = _notifyError.asStateFlow()

    private val _checking = MutableStateFlow(false)
    val checking = _checking.asStateFlow()
    private val _checkStatus = MutableStateFlow<UpdateCheckKind?>(null)
    val checkStatus = _checkStatus.asStateFlow()
    private val _checkError = MutableStateFlow<String?>(null)
    val checkError = _checkError.asStateFlow()

    private val _downloadProgress = MutableStateFlow<Pair<Long, Long>?>(null)
    val downloadProgress = _downloadProgress.asStateFlow()
    private val _downloadError = MutableStateFlow<String?>(null)
    val downloadError = _downloadError.asStateFlow()
    private val _downloadedApk = MutableStateFlow<File?>(null)
    val downloadedApk = _downloadedApk.asStateFlow()

    private val _probes = MutableStateFlow<Map<String, SourceProbe>>(emptyMap())
    val probes = _probes.asStateFlow()
    private val _probing = MutableStateFlow(false)
    val probing = _probing.asStateFlow()
    private val _probeNote = MutableStateFlow<String?>(null)
    val probeNote = _probeNote.asStateFlow()

    // 配置一改，上一次的结果就作废。用代号而不是直接清空结果去"拦住"完成回调：
    // 探测本身不能撤销（请求已经发出），只能保证它回来时不再写进界面
    private var probeGeneration = 0

    /** 直连开关、增删改镜像、恢复默认都调这一下：旧结果留着只会让行上的数字对不上新的配置。 */
    fun invalidateProbes() {
        probeGeneration++
        _probes.value = emptyMap()
        _probeNote.value = app.getString(R.string.update_probe_stale)
    }

    fun probeSources(network: UpdateNetwork) {
        if (_probing.value) return
        if (!network.direct && network.mirrors.none { it.enabled }) {
            _probeNote.value = app.getString(R.string.update_mirror_probe_none)
            return
        }
        val generation = probeGeneration
        viewModelScope.launch {
            _probing.value = true
            _probes.value = emptyMap()
            _probeNote.value = app.getString(R.string.update_probing)
            try {
                val results = UpdateApi.probe(app.http, network)
                if (generation == probeGeneration) {
                    _probes.value = results.associateBy { it.id }
                    val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                        .format(java.util.Date())
                    _probeNote.value = app.getString(R.string.update_probed, time)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation == probeGeneration) _probeNote.value = messageOf(e)
            } finally {
                _probing.value = false
            }
        }
    }

    fun loadRecoveryCode() {
        viewModelScope.launch { _recoveryCode.value = app.identity.load()?.recoveryCode }
    }

    fun loadIpv6BaseUrl() {
        viewModelScope.launch {
            _ipv6BaseUrl.value = app.identity.load()?.ipv6BaseUrl.orEmpty()
        }
    }

    fun saveIpv6BaseUrl(raw: String?) {
        viewModelScope.launch {
            val identity = app.identity.load() ?: return@launch
            val checked = normalizeIpv6BaseUrl(raw, identity.baseUrl)
            if (checked.problem != null) {
                _ipv6Hint.value = null
                _ipv6Error.value = app.getString(
                    if (checked.problem == Ipv6UrlProblem.SAME_AS_EDGE) R.string.ipv6_direct_same_as_edge
                    else R.string.ipv6_direct_invalid)
                return@launch
            }
            app.identity.saveIpv6BaseUrl(checked.url)
            app.endpoints.invalidate()
            _ipv6BaseUrl.value = checked.url.orEmpty()
            _ipv6Error.value = null
            _ipv6Hint.value = app.getString(
                if (checked.url == null) R.string.ipv6_direct_cleared else R.string.ipv6_direct_saved)
        }
    }

    fun reloadDevices(identity: Identity) {
        viewModelScope.launch {
            _devices.value = null
            _devicesError.value = null
            request { app.api(identity).listDevices(identity) }
                .onSuccess { _devices.value = it }
                .onFailure { _devicesError.value = messageOf(it) }
        }
    }

    fun revokeDevice(identity: Identity, deviceId: String) {
        viewModelScope.launch {
            _devicesBusy.value = true
            _devicesError.value = null
            request { app.api(identity).revokeDevice(identity, deviceId) }
                .onFailure { _devicesError.value = messageOf(it) }
            _devicesBusy.value = false
            reloadDevices(identity)
        }
    }

    fun rotateRecoveryCode(identity: Identity) {
        viewModelScope.launch {
            _rotating.value = true
            _rotationError.value = null
            request { app.api(identity).rotateRecoveryCode(identity) }
                .onSuccess {
                    app.identity.saveRecoveryCode(it)
                    _recoveryCode.value = it
                }
                .onFailure { _rotationError.value = messageOf(it) }
            _rotating.value = false
        }
    }

    fun reloadNotifyRows(identity: Identity) {
        viewModelScope.launch {
            _notifyRows.value = null
            _notifyError.value = null
            request { app.api(identity).channelListPage(identity).channels }
                .onSuccess { list ->
                    val notifier = Notifier(app)
                    // 顺手对齐系统渠道名：用户从这一行点进系统设置时看到的应该是频道名而不是号码
                    notifier.syncChannelNames(list.associate { it.channelNo to it.name })
                    _notifyRows.value = list.map {
                        ChannelNotifyRow(it.channelNo, it.name, notifier.channelImportanceOf(it.channelNo))
                    }
                }
                .onFailure { _notifyError.value = messageOf(it) }
        }
    }

    /** §7.4 清空本地库；走 IO、进 viewModelScope，旋转不会把删到一半的事务打断。 */
    fun clearLocalData() {
        viewModelScope.launch(Dispatchers.IO) { app.db.clearAllTables() }
    }

    /** §7.4 只清已读消息关联的图片磁盘缓存，不动消息本体与身份。 */
    fun clearReadMediaCache() {
        viewModelScope.launch(Dispatchers.IO) {
            ImageCache.clearForReadMessages(app.dao.readMessagesWithMedia().map { it.msgId to it.mediaCount })
        }
    }

    fun checkUpdate(currentVersion: String) {
        if (_checking.value) return
        viewModelScope.launch {
            _checking.value = true
            _checkError.value = null
            _checkStatus.value = null
            val network = app.identity.updateNetwork()
            request { UpdateApi.check(app.http, network) }
                .onSuccess { latest ->
                    when (updateCheckKind(latest, currentVersion)) {
                        // 发现新版就交给确认框：这里不留下载按钮，避免"两个入口都能起下载"
                        UpdateCheckKind.Newer -> app.pendingUpdate.value = latest
                        UpdateCheckKind.Latest -> _checkStatus.value = UpdateCheckKind.Latest
                        UpdateCheckKind.NoRelease -> _checkStatus.value = UpdateCheckKind.NoRelease
                    }
                }
                .onFailure { _checkError.value = messageOf(it) }
            _checking.value = false
        }
    }

    /**
     * 下载交给 viewModelScope：对话框被组合重建或用户返回上一页都不会把进度弄丢。
     * 完成后只把文件交出去，撤掉 pendingUpdate 与拉起安装面板由 UI 做——
     * 安装器要 Activity，ViewModel 拿不到。
     */
    fun downloadUpdate(latest: UpdateApi.Latest) {
        val url = latest.apkUrl ?: return
        if (_downloadProgress.value != null) return
        viewModelScope.launch {
            _downloadError.value = null
            // 非空即"下载中"：真正的总长要等回调，先占位让按钮立刻禁用
            _downloadProgress.value = 0L to 0L
            request {
                val dir = File(app.cacheDir, "updates").apply { mkdirs() }
                val dest = File(dir, latest.apkName)
                val network = app.identity.updateNetwork()
                UpdateApi.download(app.http, url, dest, network) { done, total ->
                    _downloadProgress.value = done to total
                }
                dest
            }.onSuccess {
                _downloadProgress.value = null
                _downloadedApk.value = it
            }.onFailure {
                _downloadProgress.value = null
                _downloadError.value = messageOf(it)
            }
        }
    }

    fun consumeDownloadedApk() {
        _downloadedApk.value = null
    }

    private suspend fun <T> request(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private fun messageOf(e: Throwable): String = e.message ?: e::class.java.simpleName

    companion object {
        fun factory(app: App): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                SettingsViewModel(app) as T
        }
    }
}
