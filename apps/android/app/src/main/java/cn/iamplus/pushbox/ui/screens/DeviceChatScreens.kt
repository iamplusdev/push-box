package cn.iamplus.pushbox.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import cn.iamplus.pushbox.App
import cn.iamplus.pushbox.R
import cn.iamplus.pushbox.data.Identity
import cn.iamplus.pushbox.data.deviceMessagePreview
import cn.iamplus.pushbox.net.DeviceMessageFrame
import cn.iamplus.pushbox.net.PushBoxApi
import cn.iamplus.pushbox.peer.DirectTransfer
import cn.iamplus.pushbox.ui.bubbleTimeLabel
import cn.iamplus.pushbox.ui.dateSectionLabel
import dev.pushbox.core.crypto.Hashes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** 聊天页只需要展示对端是谁；公钥与直连地址由 ViewModel 打开时现查。 */
internal data class DevicePeer(val deviceId: String, val name: String, val platform: String)

internal class DeviceChatViewModel(private val app: App, private val peerId: String) : ViewModel() {

    private val _messages = MutableStateFlow<List<DeviceMessageFrame>>(emptyList())
    val messages = _messages.asStateFlow()
    private val _loading = MutableStateFlow(true)
    val loading = _loading.asStateFlow()
    private val _sending = MutableStateFlow(false)
    val sending = _sending.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private val _peer = MutableStateFlow<PushBoxApi.DeviceInfo?>(null)
    val peer = _peer.asStateFlow()

    init {
        refresh()
        viewModelScope.launch {
            app.deviceMessages.collect { frame ->
                if (frame.fromDevice != peerId && frame.toDevice != peerId) return@collect
                merge(frame)
                recordPreview(frame)
            }
        }
        viewModelScope.launch {
            app.peerTransfer.transfers.collect { all ->
                val changes = all.values.filter { it.peerId == peerId }
                if (changes.isEmpty()) return@collect
                _messages.update { list ->
                    list.map { msg ->
                        val live = all[msg.msgId] ?: return@map msg
                        when (live.status) {
                            "sent" -> msg.copy(fileStatus = "sent")
                            "failed" -> msg.copy(fileStatus = "failed")
                            else -> msg
                        }
                    }
                }
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            val identity = app.identity.load()
            if (identity == null) {
                _loading.value = false
                return@launch
            }
            runCatching { app.api(identity).deviceMessages(identity, peerId, 0, 200) }
                .onSuccess { page ->
                    _messages.value = page.messages.sortedBy { it.seq }
                    page.messages.maxByOrNull { it.seq }?.let { recordPreview(it) }
                    runCatching { app.api(identity).listDevices(identity) }
                        .onSuccess { list ->
                            val info = list.firstOrNull { it.deviceId == peerId }
                            _peer.value = info
                            if (info != null) {
                                viewModelScope.launch(Dispatchers.IO) {
                                    app.dao.updateDeviceConversationProfile(peerId,
                                        info.name.ifBlank { peerId }, info.platform)
                                }
                            }
                        }
                }
                .onFailure { _error.value = it.message }
            _loading.value = false
        }
    }

    fun sendText(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || _sending.value) return
        viewModelScope.launch {
            _sending.value = true
            _error.value = null
            val identity = app.identity.load()
            if (identity == null) {
                _sending.value = false
                return@launch
            }
            runCatching { app.api(identity).sendDeviceMessage(identity, peerId, "text", trimmed, null) }
                .onSuccess { sent -> sent.message?.let { merge(it) } }
                .onFailure { _error.value = it.message }
            _sending.value = false
        }
    }

    /** 先复制进应用缓存并算 SHA-256，再登记元数据；直传在 App 协程域里继续，切屏不会中断。 */
    fun sendFile(uri: Uri) {
        if (_sending.value) return
        viewModelScope.launch {
            _sending.value = true
            _error.value = null
            val identity = app.identity.load()
            if (identity == null) {
                _sending.value = false
                return@launch
            }
            val context = app
            val prepared = runCatching {
                withContext(Dispatchers.IO) { prepare(uri, context.cacheDir) }
            }.onFailure { _error.value = it.message }.getOrNull()
            if (prepared == null) {
                _sending.value = false
                return@launch
            }
            runCatching {
                val api = app.api(identity)
                val out = api.sendDeviceMessage(identity, peerId, "file", null,
                    PushBoxApi.OutgoingFile(prepared.name, prepared.file.length(), prepared.mime,
                        prepared.sha256))
                val msg = out.message ?: error("服务端没有返回消息")
                merge(msg)
                app.peerTransfer.send(identity, peerId, msg, prepared.file, prepared.mime)
            }.onFailure { _error.value = it.message }
            _sending.value = false
        }
    }

    private fun merge(frame: DeviceMessageFrame) {
        _messages.update { list ->
            if (list.any { it.msgId == frame.msgId }) {
                list.map { if (it.msgId == frame.msgId) frame else it }
            } else {
                (list + frame).sortedBy { it.seq }
            }
        }
        recordPreview(frame)
    }

    private fun recordPreview(frame: DeviceMessageFrame) {
        viewModelScope.launch(Dispatchers.IO) {
            val own = app.identity.load()?.deviceId ?: return@launch
            val peer = if (frame.fromDevice == own) frame.toDevice else frame.fromDevice
            if (peer.isBlank() || peer == own) return@launch
            app.dao.touchDeviceConversation(peer,
                deviceMessagePreview(frame.isFile, frame.text, frame.fileName), frame.createdAt)
        }
    }

    private data class Prepared(val file: File, val name: String, val mime: String, val sha256: String)

    private fun prepare(uri: Uri, cacheDir: File): Prepared {
        val resolver = app.contentResolver
        var name = "file"
        var size = -1L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) name = c.getString(nameIdx) ?: name
                if (sizeIdx >= 0 && !c.isNull(sizeIdx)) size = c.getLong(sizeIdx)
            }
        }
        if (size > MAX_FILE_BYTES) throw IllegalArgumentException("文件过大（上限 100 GB）")
        val safe = name.substringAfterLast('/').substringAfterLast('\\').ifBlank { "file" }
        val dir = File(cacheDir, "peer_out").apply { mkdirs() }
        val target = File(dir, "${System.nanoTime()}_$safe")
        val digest = MessageDigest.getInstance("SHA-256")
        resolver.openInputStream(uri)?.use { ins ->
            target.outputStream().use { out ->
                val buf = ByteArray(512 * 1024)
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    digest.update(buf, 0, n)
                    out.write(buf, 0, n)
                }
            }
        } ?: throw IllegalStateException("无法读取所选文件")
        val mime = resolver.getType(uri) ?: "application/octet-stream"
        return Prepared(target, safe, mime, Hashes.toHex(digest.digest()))
    }

    companion object {
        private const val MAX_FILE_BYTES = 100L * 1024 * 1024 * 1024

        fun factory(app: App, peerId: String) = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return DeviceChatViewModel(app, peerId) as T
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeviceChatDetail(identity: Identity, peer: DevicePeer, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val app = App.get(LocalContext.current)
    val vm: DeviceChatViewModel = viewModel(key = "dm-${peer.deviceId}",
        factory = DeviceChatViewModel.factory(app, peer.deviceId))
    val messages by vm.messages.collectAsState()
    val loading by vm.loading.collectAsState()
    val sending by vm.sending.collectAsState()
    val error by vm.error.collectAsState()
    val peerState by vm.peer.collectAsState()
    val presence by app.peerPresence.collectAsState()
    val transfers by app.peerTransfer.transfers.collectAsState()
    val received by app.peerTransfer.received.collectAsState()
    val online = presence[peer.deviceId] ?: peerState?.online ?: false
    val displayName = peerState?.name?.takeIf { it.isNotBlank() }
        ?: peer.name.ifBlank { peer.deviceId }

    var draft by remember { mutableStateOf("") }
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            runCatching {
                context.contentResolver.takePersistableUriPermission(it,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            vm.sendFile(it)
        }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    Scaffold(topBar = {
        PushBoxTopBar(centerTitle = true, title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(
                    if (online) Color(0xFF34C759) else MaterialTheme.colorScheme.outline,
                    CircleShape))
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(displayName,
                        style = MaterialTheme.typography.titleLarge, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Text(stringResource(if (online) R.string.device_online else R.string.device_offline),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }, navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.action_back))
            }
        })
    }, bottomBar = {
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))) {
            Text(stringResource(R.string.device_chat_direct_only),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.Bottom) {
                IconButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !sending) {
                    Icon(Icons.Filled.AttachFile,
                        contentDescription = stringResource(R.string.device_chat_attach))
                }
                OutlinedTextField(value = draft, onValueChange = { draft = it },
                    modifier = Modifier.weight(1f), maxLines = 4,
                    shape = RoundedCornerShape(20.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = {
                        val text = draft
                        if (text.isNotBlank() && !sending) {
                            draft = ""
                            vm.sendText(text)
                        }
                    }),
                    placeholder = { Text(stringResource(R.string.device_chat_placeholder)) })
                IconButton(enabled = draft.isNotBlank() && !sending, onClick = {
                    val text = draft
                    draft = ""
                    vm.sendText(text)
                }) {
                    if (sending) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Filled.Send,
                            contentDescription = stringResource(R.string.device_chat_send))
                    }
                }
            }
        }
    }) { inset ->
        Column(Modifier.fillMaxSize().padding(inset)) {
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }
            when {
                loading && messages.isEmpty() -> Box(Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.device_chat_loading),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                messages.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.device_chat_empty),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium)
                }

                else -> LazyColumn(state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(messages, key = { _, it -> it.msgId }) { index, msg ->
                        val day = dateSectionLabel(msg.createdAt)
                        val prevDay = messages.getOrNull(index - 1)?.let { dateSectionLabel(it.createdAt) }
                        if (index == 0 || day != prevDay) {
                            Text(day, modifier = Modifier.fillMaxWidth(),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        DeviceBubble(app, msg, mine = msg.fromDevice == identity.deviceId,
                            transfer = transfers[msg.msgId],
                            received = received[msg.msgId] ?: app.peerTransfer.findReceived(
                                msg.msgId, msg.fileName))
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceBubble(app: App, msg: DeviceMessageFrame, mine: Boolean,
    transfer: DirectTransfer.TransferState?, received: File?) {
    val context = LocalContext.current
    val bubbleColor = if (mine) MaterialTheme.colorScheme.primaryContainer
    else MaterialTheme.colorScheme.surfaceVariant
    Row(Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Column(Modifier.fillMaxWidth(0.82f),
            horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
            Column(Modifier.background(bubbleColor, RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp)) {
                if (msg.isFile) {
                    Text(msg.fileName ?: "file", style = MaterialTheme.typography.bodyLarge,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(formatSize(msg.fileSize), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val label = fileLabel(msg, transfer)
                    if (label != null) {
                        Text(label, style = MaterialTheme.typography.labelSmall,
                            color = if (msg.fileStatus == "failed") MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.primary)
                    }
                    val total = msg.fileSize.coerceAtLeast(1)
                    if (transfer != null && transfer.status in setOf("sending", "receiving")) {
                        LinearProgressIndicator(progress = { (transfer.done.toFloat() / total).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                    }
                    if (!mine && received != null && received.isFile) {
                        TextButton(onClick = {
                            runCatching {
                                val uri = FileProvider.getUriForFile(context,
                                    "${context.packageName}.fileprovider", received)
                                context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(uri, msg.fileMime ?: "*/*")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                })
                            }
                        }) { Text(stringResource(R.string.device_chat_open_file)) }
                    }
                } else {
                    Text(msg.text, style = MaterialTheme.typography.bodyLarge)
                }
            }
            Text(bubbleTimeLabel(msg.createdAt), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp, start = 4.dp, end = 4.dp))
        }
    }
}

@Composable
private fun fileLabel(msg: DeviceMessageFrame, transfer: DirectTransfer.TransferState?): String? {
    if (!msg.isFile) return null
    if (transfer != null) {
        when (transfer.status) {
            "connecting" -> return stringResource(R.string.device_chat_file_pending)
            "sending" -> return stringResource(R.string.device_chat_file_sending) +
                " ${percent(transfer.done, transfer.total)}%"
            "receiving" -> return stringResource(R.string.device_chat_file_receiving) +
                " ${percent(transfer.done, transfer.total)}%"
            "received" -> return stringResource(R.string.device_chat_file_received)
            "sent" -> return stringResource(R.string.device_chat_file_sent)
            "failed" -> return stringResource(R.string.device_chat_file_failed) +
                (transfer.error?.let { "：$it" } ?: "")
        }
    }
    return when (msg.fileStatus) {
        "pending" -> stringResource(R.string.device_chat_file_pending)
        "sent" -> stringResource(R.string.device_chat_file_sent)
        "failed" -> stringResource(R.string.device_chat_file_failed)
        else -> null
    }
}

private fun percent(done: Long, total: Long): Int =
    if (total <= 0) 0 else ((done * 100) / total).toInt().coerceIn(0, 100)

private fun formatSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.1f MB".format(bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 -> "%.1f KB".format(bytes / (1L shl 10).toDouble())
    else -> "$bytes B"
}
