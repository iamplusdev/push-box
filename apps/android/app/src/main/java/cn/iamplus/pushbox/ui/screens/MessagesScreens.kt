package cn.iamplus.pushbox.ui.screens

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricPrompt
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import cn.iamplus.pushbox.data.MessageRow
import cn.iamplus.pushbox.data.parseSlotBlob
import cn.iamplus.pushbox.sync.SyncEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import cn.iamplus.pushbox.data.ConversationRow
import cn.iamplus.pushbox.data.Identity
import cn.iamplus.pushbox.data.ViewedConversation
import cn.iamplus.pushbox.notify.Notifier
import cn.iamplus.pushbox.ui.MediaGrid
import cn.iamplus.pushbox.ui.AvatarCache
import cn.iamplus.pushbox.ui.bubbleTimeLabel
import cn.iamplus.pushbox.ui.dateSectionLabel
import cn.iamplus.pushbox.ui.dateTimeLabel
import cn.iamplus.pushbox.ui.dayKey
import cn.iamplus.pushbox.ui.dayFilterLabel
import cn.iamplus.pushbox.ui.listTimeLabel
import cn.iamplus.pushbox.ui.rememberMediaSaver
import cn.iamplus.pushbox.push.PushService
import cn.iamplus.pushbox.push.SyncWorker
import cn.iamplus.pushbox.ui.LocalPushBoxColors
import cn.iamplus.pushbox.ui.PushBoxTheme
import cn.iamplus.pushbox.App
import cn.iamplus.pushbox.R

private sealed interface MessageListEntry {
    val key: String
    val sortTime: Long
    val pinned: Boolean

    data class Channel(val row: ConversationRow) : MessageListEntry {
        override val key get() = "c:${row.channelNo}:${row.senderId}"
        override val sortTime get() = row.lastMsgAt
        override val pinned get() = row.pinned
    }

    data class Device(val row: cn.iamplus.pushbox.data.DeviceConversationRow) : MessageListEntry {
        override val key get() = "d:${row.peerId}"
        override val sortTime get() = row.lastMsgAt
        override val pinned get() = false
    }
}

@Composable
internal fun MessagesTab(identity: Identity, conversations: List<ConversationRow>?,
    modifier: Modifier, onOpen: (ConversationRow, String?) -> Unit,
    onNavigateToChannels: (() -> Unit)? = null,
    deviceConversations: List<cn.iamplus.pushbox.data.DeviceConversationRow>? = null,
    onOpenDevice: (cn.iamplus.pushbox.data.DeviceConversationRow) -> Unit = {}) {
    val app = App.get(LocalContext.current)
    val vm: MessagesViewModel = viewModel(factory = MessagesViewModel.factory(app))
    val clearError by vm.clearError.collectAsState()
    LaunchedEffect(clearError) {
        clearError?.let {
            Toast.makeText(app, "本地已清空，但同步到其他设备失败：$it", Toast.LENGTH_LONG).show()
            vm.consumeClearError()
        }
    }
    var menuFor by remember { mutableStateOf<ConversationRow?>(null) }
    var renameFor by remember { mutableStateOf<ConversationRow?>(null) }
    // §7.4 本地"设头像"：记住当前要设头像的会话，SAF 回来后把选中的图落到 filesDir 并写库。
    var avatarFor by remember { mutableStateOf<ConversationRow?>(null) }
    var removeDeviceFor by remember { mutableStateOf<cn.iamplus.pushbox.data.DeviceConversationRow?>(null) }
    val avatarPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()) { uri ->
        val row = avatarFor
        avatarFor = null
        if (uri != null && row != null) {
            vm.setAvatar(row, uri)
        }
    }

    val entries = remember(conversations, deviceConversations) {
        buildList {
            conversations.orEmpty().forEach { add(MessageListEntry.Channel(it)) }
            deviceConversations.orEmpty().forEach { add(MessageListEntry.Device(it)) }
        }.sortedWith(compareByDescending<MessageListEntry> { it.pinned }.thenByDescending { it.sortTime })
    }

    Column(modifier.fillMaxWidth()) {
        if (conversations == null && deviceConversations == null) {
            LoadingState()
        } else if (entries.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyState(Icons.Default.Hub,
                    stringResource(R.string.empty_conversations),
                    stringResource(R.string.empty_conversations_hint)) {
                    OutlinedButton(onClick = { onNavigateToChannels?.invoke() }) {
                        Text(stringResource(R.string.empty_create_first_channel))
                    }
                }
            }
        } else {
            // §9.1 列表：整页铺白，行间一条 #DEDEDE 分割线，且分割线起于文本起点（缩过头像那一格）
            val pbc = LocalPushBoxColors.current
            LazyColumn(Modifier.fillMaxWidth().background(pbc.rowBackground)) {
                items(entries, key = { it.key }) { entry ->
                    when (entry) {
                        is MessageListEntry.Channel -> ConversationRowView(entry.row,
                            onOpen = { onOpen(entry.row, null) },
                            onLong = { menuFor = entry.row })
                        is MessageListEntry.Device -> DeviceConversationRowView(entry.row,
                            onOpen = { onOpenDevice(entry.row) },
                            onLong = { removeDeviceFor = entry.row })
                    }
                    HorizontalDivider(Modifier.padding(start = 66.dp),
                        thickness = 0.5.dp, color = pbc.divider)
                }
            }
        }
    }
    val menuRow = menuFor
    if (menuRow != null) {
        ConversationMenu(menuRow, onDismiss = { menuFor = null },
            onTogglePin = {
                vm.togglePin(menuRow)
                menuFor = null
            },
            onToggleMute = {
                vm.toggleMute(menuRow)
                menuFor = null
            },
            onToggleLockPrivate = {
                vm.toggleLockPrivate(menuRow)
                menuFor = null
            },
            onRename = { renameFor = menuRow; menuFor = null },
            onSetAvatar = { avatarFor = menuRow; menuFor = null;
                avatarPicker.launch(
                    androidx.activity.result.PickVisualMediaRequest(
                        ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            onClear = { vm.clear(menuRow, identity) })
    }
    val renameRow = renameFor
    if (renameRow != null) {
        RenameDialog(renameRow, onDismiss = { renameFor = null }, onSave = { name ->
            vm.rename(renameRow, name)
        })
    }
    removeDeviceFor?.let { row ->
        AlertDialog(
            onDismissRequest = { removeDeviceFor = null },
            title = { Text(stringResource(R.string.device_chat_remove_title)) },
            text = {
                Text(stringResource(R.string.device_chat_remove_body,
                    row.name.ifBlank { row.peerId }))
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.removeDeviceConversation(row.peerId)
                    removeDeviceFor = null
                }) { Text(stringResource(R.string.device_chat_remove_action)) }
            },
            dismissButton = {
                TextButton(onClick = { removeDeviceFor = null }) {
                    Text(stringResource(R.string.confirm_cancel))
                }
            })
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun DeviceConversationRowView(
    row: cn.iamplus.pushbox.data.DeviceConversationRow,
    onOpen: () -> Unit, onLong: () -> Unit,
) {
    val app = App.get(LocalContext.current)
    val summaryLines by app.summaryLines.collectAsState()
    val displayName = row.name.ifBlank { row.peerId }
    Row(
        Modifier.fillMaxWidth()
            .combinedClickable(onClick = onOpen, onLongClick = onLong)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(displayName, null, row.peerId)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.device_chat_badge),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary)
            }
            Text(row.lastPreview.ifBlank { stringResource(R.string.device_chat_subtitle) },
                style = MaterialTheme.typography.bodyMedium, maxLines = summaryLines,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (row.lastMsgAt > 0) {
                Text(listTimeLabel(row.lastMsgAt), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        IconButton(onClick = onLong, modifier = Modifier.size(36.dp).padding(start = 4.dp)) {
            Icon(Icons.Filled.MoreVert,
                contentDescription = stringResource(R.string.device_chat_remove_action),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp))
        }
    }
}

/** 长按会话行的操作面板：置顶 / 免打扰 / 重命名 / 设头像 / 清空（§7.3/§7.4）。 */
@Composable
internal fun ConversationMenu(row: ConversationRow, onDismiss: () -> Unit,
    onTogglePin: () -> Unit, onToggleMute: () -> Unit, onToggleLockPrivate: () -> Unit,
    onRename: () -> Unit,
    onSetAvatar: () -> Unit, onClear: () -> Unit) {
    var confirmClear by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val notifier = cn.iamplus.pushbox.notify.Notifier(context)
    // 例外渠道由用户显式建，建完就能在系统设置里单独调；这里只判断有没有，用来决定菜单给哪一组动作
    val hasSenderException = remember(row) {
        notifier.hasSenderException(row.channelNo, row.senderId)
    }
    if (confirmClear) {
        DangerConfirmDialog(
            title = stringResource(R.string.clear_dialog_title),
            body = stringResource(R.string.clear_dialog_body),
            confirmLabel = stringResource(R.string.confirm_clear),
            onDismiss = { confirmClear = false },
            onConfirm = { confirmClear = false; onClear(); onDismiss() })
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(row.displayName, maxLines = 1) },
        text = {
            Column {
                MenuOption(stringResource(
                    if (row.pinned) R.string.conv_action_unpin else R.string.conv_action_pin),
                    onTogglePin)
                MenuOption(stringResource(
                    if (row.muted) R.string.conv_action_unmute else R.string.conv_action_mute),
                    onToggleMute)
                MenuOption(stringResource(
                    if (row.lockPrivate) R.string.conv_action_unlock_private
                    else R.string.conv_action_lock_private), onToggleLockPrivate)
                // §7.3 发送者例外：不影响同频道其他发送者；恢复后立刻回到频道渠道
                if (hasSenderException) {
                    MenuOption(stringResource(R.string.conv_action_sender_notify_adjust), {
                        openSystemChannelSettings(context,
                            cn.iamplus.pushbox.notify.Notifier.senderChannelIdOf(
                                row.channelNo, row.senderId))
                        onDismiss()
                    })
                    MenuOption(stringResource(R.string.conv_action_sender_notify_restore), {
                        notifier.removeSenderException(row.channelNo, row.senderId)
                        Toast.makeText(context, R.string.conv_sender_notify_restored,
                            Toast.LENGTH_SHORT).show()
                        onDismiss()
                    })
                } else {
                    MenuOption(stringResource(R.string.conv_action_sender_notify), {
                        notifier.createSenderException(row.channelNo, row.senderId, row.displayName)
                        openSystemChannelSettings(context,
                            cn.iamplus.pushbox.notify.Notifier.senderChannelIdOf(
                                row.channelNo, row.senderId))
                        onDismiss()
                    })
                }
                MenuOption(stringResource(R.string.conv_action_rename), onRename)
                MenuOption(stringResource(R.string.conv_action_set_avatar), onSetAvatar)
                MenuOption(stringResource(R.string.conv_action_clear),
                    danger = true, onClick = { confirmClear = true })
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.confirm_cancel)) }
        })
}

@Composable
internal fun MenuOption(label: String, onClick: () -> Unit, checked: Boolean = false,
    danger: Boolean = false) {
    // 面板里每一项都按 48dp 高走：TextButton 自带下限只有 40dp，手指容易点偏
    TextButton(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), onClick = onClick,
        colors = ButtonDefaults.textButtonColors(
            contentColor = if (danger) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurface)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, modifier = Modifier.weight(1f))
            if (checked) Text("✓", color = MaterialTheme.colorScheme.primary)
        }
    }
}

/** 弹窗里的一组：一个小标题压着几条 [MenuOption]。频道操作有十项，不分段就是一片同质的按钮。 */
@Composable
internal fun DialogGroup(title: String, content: @Composable () -> Unit) {
    Text(title, style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
    content()
}

/** 会话改名弹窗：留空即清除本地名、回落到服务端下发的发送者名。 */
@Composable
internal fun RenameDialog(row: ConversationRow, onDismiss: () -> Unit, onSave: (String?) -> Unit) {
    var text by remember { mutableStateOf(row.displayName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rename_title)) },
        text = {
            OutlinedTextField(value = text, onValueChange = { text = it },
                singleLine = true, modifier = Modifier.fillMaxWidth().imePadding())
        },
        confirmButton = {
            TextButton(onClick = { onSave(text.trim().ifBlank { null }); onDismiss() }) {
                Text(stringResource(R.string.rename_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.confirm_cancel)) }
        })
}

/** 详情页目标：会话 + 可选"要定位到哪条"（外部深链带进来的消息 id）。 */
internal data class ConversationTarget(val conversation: ConversationRow,
    val focusMsgId: String? = null)

/** 对话详情（参考微信）：正流展示全部消息、进入即清未读、长按复制/删除。 */
@Composable
internal fun ConversationDetail(app: App, conversation: ConversationRow, focusMsgId: String?,
    onBack: () -> Unit) {
    // 换会话 = 换一块干净的屏幕。外层 key 一变，里面所有 remember 全部重建，
    // 包括 rememberLazyListState() 那个滚动位置——不做这件事，上一条会话读到哪儿、
    // 下一条就开在哪儿，然后被"首次落位"拽回页尾，看上去就是"切个会话它自己滚了一路"。
    // 键只用两把 id 而不是行本身：ConversationRow 是 data class，进这一屏会把未读清零，
    // 行内容当场变一次，拿它当键等于每开一个会话就自己重置自己一遍。
    key(conversation.channelNo, conversation.senderId) {
        ConversationScreen(app, conversation, focusMsgId, onBack)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationScreen(app: App, conversation: ConversationRow, focusMsgId: String?,
    onBack: () -> Unit) {
    // 详情页覆盖在 shell 之上：系统返回键要收起详情，而不是退出 App
    BackHandler(onBack = onBack)
    val scope = rememberCoroutineScope()
    // §7.4：对话页不做"全部/未读/已读"筛选（与 PC 同步删掉）。进这一屏本来就会整条标已读，
    // 筛选按钮点下去只会把刚刚还看得见的内容变没，没有读者。
    // §7.4 会话内不再做关键词搜索：只按"发送日期"看某一天，切日期的查询在 ViewModel 里。
    // 日期要过旋转：选了一天、转一下屏就回到全量时间线，等于白选。
    var filterDay by rememberSaveable(conversation.channelNo, conversation.senderId) {
        mutableStateOf<Long?>(null)
    }
    var pickingDay by remember { mutableStateOf(false) }
    val vm: MessagesViewModel = viewModel(factory = MessagesViewModel.factory(app))
    val fetching by vm.fetching.collectAsState()
    val hasOlder by vm.hasOlder.collectAsState()
    val loadingEarlier by vm.loadingEarlier.collectAsState()
    // 外层 key 隔离会话，冷流只在详情可见时订阅，不为每个打开过的会话保留 ViewModel。
    val result by remember(vm) {
        vm.messages(conversation.channelNo, conversation.senderId, snapshotFlow { filterDay })
    }.collectAsState(initial = ConversationMessages())
    val dayFilter = result.filterDay
    val rowsState = result.rows
    val rows = rowsState.orEmpty()

    // 告诉收消息那条链路"这一屏正开着"：它据此不弹通知、不给这条涨红点。
    // 键只用两把 id，行本身每来一条消息就是一个新对象，挂上去会来回重注册。
    DisposableEffect(conversation.channelNo, conversation.senderId) {
        ViewedConversation.open(conversation.channelNo, conversation.senderId)
        onDispose { ViewedConversation.close(conversation.channelNo, conversation.senderId) }
    }

    // 开屏那一次就够：正在看的这条不涨红点（ViewedConversation 那道门），所以行内容
    // 后续再变也没新的要标；挂行本身等于每次变更都重发一遍已读上报。
    LaunchedEffect(conversation.channelNo, conversation.senderId) {
        vm.markRead(conversation)
    }
    // 先算出首屏下界，时间线才订阅窗口；这一步只读最近一页，不碰更早的历史
    LaunchedEffect(conversation.channelNo, conversation.senderId) {
        vm.openTimeline(conversation.channelNo, conversation.senderId)
    }

    val listState = rememberLazyListState()
    // 接近顶部就自动补一页：加载入口本身就是列表第一项，能看到它说明人已经在翻旧账了。
    // 只认"滚动进行中"这一个条件：大屏上整段历史一屏装得下时，光看下标会一页接一页
    // 把全部历史拉完；按日期看的是单日切片，没有"更早"这一说，直接不跑。
    LaunchedEffect(listState, dayFilter) {
        if (dayFilter != null) return@LaunchedEffect
        snapshotFlow { listState.isScrollInProgress to listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { (scrolling, index) ->
                if (scrolling && index <= LOAD_EARLIER_INDEX) vm.loadEarlier()
            }
    }
    var selected by remember { mutableStateOf<MessageRow?>(null) }
    var highlightId by remember { mutableStateOf<String?>(null) }
    // 从外部带一条消息进来时要落在它上面：定位完成前先把"滚到最新"按住，否则两个效果互相拽。
    // 命中项只存在于服务端（本机没缓存正文）时这里找不到，退回页尾——那一条点开仍能看摘要。
    var awaitingFocus by remember(focusMsgId) { mutableStateOf(focusMsgId != null) }
    LaunchedEffect(awaitingFocus, rows) {
        val target = focusMsgId ?: return@LaunchedEffect
        if (!awaitingFocus) return@LaunchedEffect
        val index = rows.indexOfFirst { it.msgId == target }
        if (index < 0) {
            if (rows.isNotEmpty()) {
                listState.scrollToItem(rows.lastIndex)
                awaitingFocus = false
            }
            return@LaunchedEffect
        }
        listState.scrollToItem(index)
        awaitingFocus = false
        highlightId = target
        delay(FOCUS_HIGHLIGHT_MILLIS)
        highlightId = null
    }
    // §9.3 只在"人本来就贴着底"时跟随新消息。距底不足 2 条也算贴在底——
    // 上一版每次落库都 animateScrollToItem(最后一条)，翻旧账的人每来一条新消息就被拽回页尾。
    val nearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf true
            last.index >= info.totalItemsCount - 1 - NEAR_BOTTOM_ITEMS
        }
    }
    var unseen by remember { mutableIntStateOf(0) }
    var lastCount by remember { mutableIntStateOf(0) }
    var placed by remember { mutableStateOf(false) }
    // 上一条列表的首条。首条变了且旧的首条还在列表里 = 这次变化是"向上补了历史"，
    // 不是新消息——否则每点一次"查看更早"都会冒出"N 条新消息"的胶囊。
    var lastFirstId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(nearBottom) { if (nearBottom) unseen = 0 }
    // 切到某个日期 / 退出日期后，整批行会一次性换掉：重新落位到那一页的末尾，
    // 并且把"之前见过哪些行"的计数清零，免得两批不同的消息被当成"新来了几条"。
    LaunchedEffect(dayFilter) {
        placed = false
        lastCount = 0
        lastFirstId = null
        unseen = 0
    }
    LaunchedEffect(rows.size, awaitingFocus, dayFilter) {
        // 正在定位外部带进来的那条时不抢滚动，也不把这批长度变化算成"新消息"：
        // 跟着把 lastCount 对齐，否则定位结束后 grew 会是整条会话的长度，白白冒一个胶囊。
        if (awaitingFocus) {
            lastCount = rows.size
            return@LaunchedEffect
        }
        if (rows.isEmpty()) return@LaunchedEffect
        val firstId = rows.first().msgId
        if (placed && lastFirstId != null && firstId != lastFirstId) {
            lastFirstId = firstId
            lastCount = rows.size
            return@LaunchedEffect
        }
        lastFirstId = firstId
        val grew = rows.size - lastCount
        lastCount = rows.size
        when {
            // 首次落位只做一次；带命中目标的会话由上面那个 effect 负责，这里不抢。
            // 这一次用 scrollToItem 而不是 animate：这个协程挂在 rows.size 上，Room 每发一帧
            // 就重跑一遍，动画会被打断重来——长会话开屏那一下就是"它自己在往上滚"。
            !placed -> {
                placed = true
                if (focusMsgId == null) listState.scrollToItem(rows.lastIndex)
            }

            nearBottom -> listState.animateScrollToItem(rows.lastIndex)
            grew > 0 -> unseen += grew
        }
    }

    Scaffold(topBar = {
        // §9.1 详情页顶栏：标题居中（微信口径），底色与主列表顶栏同一条 #EDEDED。
        PushBoxTopBar(centerTitle = true,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(conversation.displayName, conversation.avatarPath, conversation.senderId, sizeDp = 30)
                    Spacer(Modifier.width(8.dp))
                    Text(conversation.displayName, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface)
                }
            },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.action_back))
                }
            },
            actions = {
                // 只有一个动作：按日期看历史。不设输入框，选完就是筛选态，顶栏下方会挂一条可清除的日期条。
                IconButton(onClick = { pickingDay = true }) {
                    Icon(Icons.Filled.DateRange, contentDescription =
                    stringResource(R.string.conv_date_entry))
                }
            })
    }) { inset ->
        Column(Modifier.fillMaxSize().padding(inset)) {
            if (dayFilter != null && rowsState != null) {
                // 日期筛选态：一条就够，点它回到全量时间线，不必再开一次日历。
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable { filterDay = null }
                    .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.conv_date_hits, dayFilterLabel(dayFilter), rows.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (rowsState == null) {
                LoadingState()
            } else if (rows.isEmpty()) {
                // 空态与列表/频道用同一个组件：居中、同一套图标大小与间距；
                // 副标题跟着"为什么空"走——这里已经是一条打开着的会话，
                // 再劝人"选择一个会话开始聊天"就是句错话
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    EmptyState(Icons.Default.ChatBubbleOutline,
                        stringResource(if (dayFilter != null) R.string.conv_date_none
                            else R.string.empty_messages),
                        stringResource(if (dayFilter != null) R.string.conv_date_none_hint
                            else R.string.empty_messages_hint))
                }
            } else {
                // 大屏收口：消息列限宽居中，平板/横屏不把右侧半个屏幕晾着
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.widthIn(max = CONTENT_MAX_WIDTH)
                            .fillMaxWidth().fillMaxHeight(),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // 首屏只是最近一页：更早的历史按需再读，打开长会话不再把整段搬进内存。
                        // 按日期看的是单日切片，没有"更早"这一说，不显示这个入口。
                        if (dayFilter == null && hasOlder) {
                            item(key = "load-earlier") {
                                Box(Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    contentAlignment = Alignment.Center) {
                                    TextButton(onClick = { vm.loadEarlier() },
                                        enabled = !loadingEarlier) {
                                        Text(stringResource(if (loadingEarlier) {
                                            R.string.conv_loading_earlier
                                        } else {
                                            R.string.conv_load_earlier
                                        }))
                                    }
                                }
                            }
                        }
                        itemsIndexed(rows, key = { _, row -> row.msgId }) { index, row ->
                            // §7.3 按日期分节：与上一条不同日则插一个分节头（今天/昨天/M月d日）
                            if (index == 0 || dayKey(rows[index - 1].createdAt) != dayKey(row.createdAt)) {
                                DateHeader(dateSectionLabel(row.createdAt))
                            }
                            // 时间智能分组：5分钟内的连续消息只显示一次时间戳
                            val showTime = index == 0 || 
                                (row.createdAt - rows[index - 1].createdAt) > 5 * 60 * 1000L ||
                                dayKey(rows[index - 1].createdAt) != dayKey(row.createdAt)
                            MessageBubble(row, conversation.displayName, showTime = showTime,
                                highlighted = highlightId == row.msgId,
                                fetching = row.msgId in fetching,
                                onFetchFulltext = { vm.fetchFulltext(row.msgId) }) { selected = row }
                        }
                    }
                    // 人在上面读历史时，新消息只在底部报个数，不抢滚动位置
                    if (unseen > 0) {
                        Box(
                            Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp)
                                .heightIn(min = 48.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                                .clickable {
                                    unseen = 0
                                    scope.launch { listState.animateScrollToItem(rows.lastIndex) }
                                }
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(stringResource(R.string.conv_new_messages, unseen),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimary)
                        }
                    }
                }
            }
        }
    }

    if (pickingDay) {
        // DatePicker 记的是 UTC 午夜；没筛过就以"本机今天"为初值打开，避免时区差让日历先落在昨天。
        DayPickerDialog(
            initialMillis = utcMillisOfDay(dayFilter ?: LocalDate.now().toEpochDay()),
            onDismiss = { pickingDay = false },
            onPick = { millis ->
                filterDay = Math.floorDiv(millis, DAY_MILLIS)
                pickingDay = false
            })
    }

    // 保存的协程作用域留在这一层：动作面板一关就销毁，提示与「查看」会跟着被取消
    val saveImage = rememberMediaSaver()
    val target = selected
    if (target != null) {
        MessageActionSheet(target, onDismiss = { selected = null },
            onDelete = { vm.delete(target) },
            onSaveImage = { msgId, idx ->
                selected = null
                saveImage(msgId, idx)
            })
    }
}

/** 定位到命中那条后高亮停留多久。再久一点就会被读成"这条消息有什么特别"。 */
private const val FOCUS_HIGHLIGHT_MILLIS = 1_600L

/** Material3 日期选择器用 UTC 午夜表示"哪一天"，一天毫秒数即它与 epochDay 的换算刻度。 */
private const val DAY_MILLIS = 86_400_000L

private fun utcMillisOfDay(epochDay: Long): Long = epochDay * DAY_MILLIS

/** 只选日子不选时刻的日历。选中的一天由 ViewModel 按本机时区切成 [当天 0 点, 次日 0 点)。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DayPickerDialog(initialMillis: Long, onDismiss: () -> Unit, onPick: (Long) -> Unit) {
    val state = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(enabled = state.selectedDateMillis != null,
                onClick = { state.selectedDateMillis?.let(onPick) }) {
                Text(stringResource(R.string.confirm_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.confirm_cancel)) }
        }) {
        DatePicker(state = state, title = {
            Text(stringResource(R.string.conv_date_pick_title),
                modifier = Modifier.padding(start = 24.dp, top = 16.dp),
                style = MaterialTheme.typography.titleMedium)
        })
    }
}

/** 距列表末尾不足两条就算"贴着底"：新消息可以跟随；再往上就是人在读历史，只报数不抢滚动。 */
private const val NEAR_BOTTOM_ITEMS = 1

/** 加载更早的那一项恒在列表第 0 位；可见下标走到 2 时提前补页，别等它真的顶到屏幕边。 */
private const val LOAD_EARLIER_INDEX = 2

/** 消息列的最大宽度：手机上看不出区别，平板上把内容收成一列读起来不费劲。 */
private val CONTENT_MAX_WIDTH = 680.dp

/** 长按气泡的操作面板：复制 / 删除（§7.3 长按气泡动作）。 */
@Composable
internal fun MessageActionSheet(row: MessageRow, onDismiss: () -> Unit, onDelete: () -> Unit,
    onSaveImage: (String, Int) -> Unit) {
    val copy = rememberCopyAction(messageText(row))
    var confirmDelete by remember { mutableStateOf(false) }
    var showJson by remember { mutableStateOf(false) }
    // §7.4 D17：长按气泡补"保存图片 / 查看原始 JSON"
    if (confirmDelete) {
        DangerConfirmDialog(
            title = stringResource(R.string.delete_dialog_title),
            body = stringResource(R.string.delete_dialog_body),
            confirmLabel = stringResource(R.string.confirm_delete),
            onDismiss = { confirmDelete = false },
            onConfirm = { confirmDelete = false; onDismiss(); onDelete() })
        return
    }
    if (showJson) {
        AlertDialog(
            onDismissRequest = { showJson = false },
            title = { Text(stringResource(R.string.message_json_title)) },
            text = {
                Text(rawMessageJson(row), style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()))
            },
            confirmButton = {
                TextButton(onClick = { showJson = false }) {
                    Text(stringResource(R.string.confirm_ok))
                }
            })
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.message_actions_title)) },
        text = {
            Column {
                MenuOption(stringResource(R.string.message_action_copy), copy)
                if (row.mediaCount > 0) {
                    MenuOption(
                        label = stringResource(R.string.message_action_save_image),
                        onClick = { onSaveImage(row.msgId, 0) })
                }
                MenuOption(
                    label = stringResource(R.string.message_action_raw_json),
                    onClick = { showJson = true })
                MenuOption(stringResource(R.string.message_action_delete),
                    danger = true, onClick = { confirmDelete = true })
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.confirm_cancel)) }
        })
}

/** 把消息序列化成易读的 JSON 文本（用于调试/导出排查）。 */
internal fun rawMessageJson(row: MessageRow): String = buildString {
    append("{\n")
    append("  \"msg_id\": \"${row.msgId}\",\n")
    append("  \"seq\": ${row.seq},\n")
    append("  \"channel_no\": \"${row.channelNo}\",\n")
    append("  \"sender_id\": \"${row.senderId}\",\n")
    append("  \"msg_type\": \"${row.msgType}\",\n")
    append("  \"title\": ${row.title?.let { "\"$it\"" } ?: "null"},\n")
    append("  \"summary\": ${row.summary?.let { "\"$it\"" } ?: "null"},\n")
    append("  \"body\": ${row.body?.let { "\"$it\"" } ?: "null"},\n")
    append("  \"level\": \"${row.level}\",\n")
    append("  \"link_url\": ${row.linkUrl?.let { "\"$it\"" } ?: "null"},\n")
    append("  \"media_status\": ${row.mediaStatus?.let { "\"$it\"" } ?: "null"},\n")
    append("  \"media_count\": ${row.mediaCount},\n")
    append("  \"created_at\": ${row.createdAt},\n")
    append("  \"read_state\": ${row.readState}\n")
    append("}")
}

internal fun messageText(row: MessageRow): String = row.body ?: row.summary ?: row.title.orEmpty()

@Composable
internal fun MessageBubble(row: MessageRow, senderName: String, showTime: Boolean = true,
    highlighted: Boolean = false, fetching: Boolean, onFetchFulltext: () -> Unit,
    onClick: (() -> Unit)? = null, onLong: () -> Unit) {
    val colors = LocalPushBoxColors.current
    val context = LocalContext.current
    val text = messageText(row)
    // 槽位状态是行级的一份逗号串：九宫格每格各调一次 slotStatus 就是每格 split 一遍，
    // 一屏几十格全是重复解析。按这一行的 blob remember 成 Map，格子只查表。
    val slots = remember(row.mediaSlots) { parseSlotBlob(row.mediaSlots) }
    val accent = levelAccent(row.level)
    val longPressMs = LocalViewConfiguration.current.longPressTimeoutMillis
    
    // 使用 Column 包裹整个消息：时间在组上方居中，气泡行里是头像与正文
    Column {
        // 时间智能显示：只在分组第一条或跨日期时显示。放在组上方而不是首条气泡下方——
        // 它代表的是"后面这几条"的起点，画在脚注位置会读成上一条的落款
        if (showTime) {
            Text(bubbleTimeLabel(row.createdAt), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp))
        }
        Row(verticalAlignment = Alignment.Top) {
            // §7.3 微信式对话流：每条左侧带发送者头像，与列表页/标题栏用的是同一套取图规则
            Avatar(senderName, senderId = row.senderId, sizeDp = 40)
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.Start) {
                // §7.3 消息类型标签：只有正文/九宫格说不清的非常见类型才挂，
                // 连发几张图时每条都顶一个「图片」只是噪音
                typeBadge(row.msgType)?.let {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.padding(start = 4.dp, bottom = 4.dp)
                    ) {
                        Text(it, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                }
                Column(
                    Modifier
                        .widthIn(max = 320.dp)
                        .background(if (highlighted) MaterialTheme.colorScheme.primaryContainer
                            else colors.bubble, MaterialTheme.shapes.small)
                        // §7.3 非 info 级别在气泡左侧加一条竖向色条（warning 琥珀 / error 红）。
                        // 画在自身背景之上而不是另起一个 3dp Box：外层不再需要 IntrinsicSize.Min，
                        // 九宫格里的图片单元是不定高度的，内在测量会在 intrinsic 查询上直接崩。
                        .then(if (accent == null) Modifier else Modifier.drawBehind {
                            drawRect(accent, size = Size(3.dp.toPx(), size.height))
                        })
                        // 边框走 token：原先写死黑色 8% 透明，深色气泡上压一道黑边等于没有
                        .then(Modifier.drawBehind {
                            drawRect(colors.divider, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()))
                        })
                        // 只在会话内搜索时点得动：那一下是"退出筛选并跳到这条"，
                        // 不搜索时气泡保持原样（点它不该有任何事发生）。
                        // 不能用 detectTapGestures：它一按下就 consume，正文里 URL 的
                        // 点击层（Text 自己叠的 combinedClickable）会先被这把锁住。
                        // 这里只认长按，普通抬起留给链接/滚动认领。
                        .pointerInput(text, onClick, onLong, longPressMs) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                var cancelled = false
                                val up = withTimeoutOrNull(longPressMs) {
                                    waitForUpOrCancellation() ?: let {
                                        cancelled = true
                                        null
                                    }
                                }
                                when {
                                    up == null && !cancelled -> onLong()
                                    up != null && !up.isConsumed -> onClick?.invoke()
                                    // 被链接或滚动消费：不做事
                                }
                            }
                        }
                        .padding(10.dp)) {
                    // §4.5 图片链路：有媒体槽就先出图（竖排九宫格），正文（若有）在图下方
                    if (row.mediaCount > 0) {
                        MediaGrid(row.msgId, row.mediaCount, row.mediaStatus) { idx -> slots[idx] }
                    }
                    if (text.isNotBlank()) MarkdownBody(text)
                }
                // §5.3 实时帧被 frame-max-bytes 削过正文：本机这条只是前缀，点一下按 id 回捞全文。
                // 落库后时间线会重新发射，这个按钮随 truncated 位一起消失。
                if (row.truncated) {
                    TextButton(enabled = !fetching, onClick = onFetchFulltext) {
                        Text(stringResource(if (fetching) R.string.message_fulltext_loading
                            else R.string.message_fulltext))
                    }
                }
                // §4.4 带 link 的消息给一个可点"打开链接"（第三方把 URL 放在 url 字段而非正文）。
                // 正文里已经写着同一个地址时不重复画：正文里的 URL 本身可点
                row.linkUrl?.takeIf { it.isNotBlank() && !text.contains(it.trim()) }?.let { link ->
                    TextButton(onClick = { openUrl(context, link) },
                        modifier = Modifier.padding(start = 0.dp, top = 4.dp)) {
                        Icon(Icons.Default.Link, contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.message_open_link), maxLines = 1,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

internal fun typeLabel(type: String): String? = when (type) {
    "markdown" -> "Markdown"
    "image" -> "图片"
    "file" -> "文件"
    "audio" -> "音频"
    "video" -> "视频"
    "link" -> "链接"
    else -> null
}

/** 徽标只在"正文自己说不清"时挂：图片有九宫格、链接有可点的地址，不必每条都顶一个字。 */
internal fun typeBadge(type: String): String? =
    typeLabel(type)?.takeIf { type != "image" && type != "link" }

internal fun openUrl(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

internal val INLINE_URL = Regex("""https?://[^\s<>"']+""")
internal val INLINE_MD = Regex("""\*\*(.+?)\*\*|`(.+?)`""")

/**
 * §8 轻量 Markdown：仅 **粗体** 与 `行内代码`，并给正文里的裸 URL 上蓝色下划线样式。
 * 分词后一次性拼 AnnotatedString，URL 着色在拼接后的整串上扫描，索引天然对齐；
 * 完整 CommonMark 渲染留给后续引入渲染库，这里不手搓解析器以免边界 bug。
 *
 * 正文里的 URL 挂 Clickable 链接注解：没有 url 字段的消息靠它自己就能点开，
 * 有 url 字段但正文已含同一地址时，气泡底下那个"打开链接"按钮也就不必再画。
 */
@Composable
internal fun renderRichText(text: String): AnnotatedString {
    val linkColor = MaterialTheme.colorScheme.primary
    val codeColor = MaterialTheme.colorScheme.onSurface
    val codeBg = MaterialTheme.colorScheme.surfaceVariant
    val context = LocalContext.current
    // 气泡每次重组都会走到这里；正文不变时 AnnotatedString 是纯函数的产物，没必要重拼。
    // 主题色与 context 是拼接结果的一部分，跟着进键。
    return remember(text, linkColor, codeColor, codeBg, context) {
        val md = buildAnnotatedString {
            var cursor = 0
            INLINE_MD.findAll(text).forEach { m ->
                if (m.range.first > cursor) append(text.substring(cursor, m.range.first))
                val g = m.groups
                when {
                    g[1] != null -> {
                        pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                        append(g[1]!!.value); pop()
                    }
                    g[2] != null -> {
                        pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = codeColor,
                            background = codeBg))
                        append(g[2]!!.value); pop()
                    }
                }
                cursor = m.range.last + 1
            }
            if (cursor < text.length) append(text.substring(cursor))
        }
        // 在拼好的整串上扫 URL：Builder.toString() 是 Any 的调试串，得先拿到 AnnotatedString 再扫
        val out = AnnotatedString.Builder(md)
        INLINE_URL.findAll(md.text).forEach { m ->
            val url = trimUrlTail(m.value)
            if (url.isEmpty()) return@forEach
            val start = m.range.first
            val end = start + url.length
            out.addStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
                start, end)
            out.addLink(LinkAnnotation.Clickable(tag = "url",
                linkInteractionListener = { openUrl(context, url) }), start, end)
        }
        out.toAnnotatedString()
    }
}

/** 中文正文里地址常直接接句号/顿号（"文档在https://x.y/z。"），这些标点不属于地址。 */
internal fun trimUrlTail(url: String): String =
    url.trimEnd { it in "。，、；：！？…）】》」』”’" }

/** §7.4/§9.2 轻量 Markdown：标题/列表/引用/代码块(横向滚动)/表格/段落；内联沿用 renderRichText。 */
@Composable
internal fun MarkdownBody(text: String) {
    // 分块解析是纯函数，气泡每重组一次就整段重切太亏；正文变了才重来。
    val blocks = remember(text) { parseMarkdownBlocks(text) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Paragraph -> Text(renderRichText(block.text),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface)
                // 标题只走 H1–H4 四档，且必须带行高：只写 fontSize 时行高落回字体默认的 ~1.2×，
                // 同一个气泡里 H1 反而比正文（1.53×）更挤
                is MdBlock.Heading -> {
                    val base = when (block.level) {
                        1 -> MaterialTheme.typography.headlineLarge
                        2 -> MaterialTheme.typography.headlineMedium
                        3 -> MaterialTheme.typography.headlineSmall
                        else -> MaterialTheme.typography.bodyLarge
                    }
                    Text(renderRichText(block.text),
                        style = base.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(top = 4.dp))
                }
                is MdBlock.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
                    Box(Modifier.width(3.dp).fillMaxHeight()
                        .background(MaterialTheme.colorScheme.outline))
                    Text(renderRichText(block.text),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp))
                }
                is MdBlock.Code -> Box(
                    Modifier.horizontalScroll(rememberScrollState())
                        .background(MaterialTheme.colorScheme.surfaceVariant,
                            MaterialTheme.shapes.small)) {
                    Text(block.text, fontFamily = FontFamily.Monospace, softWrap = false,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(8.dp))
                }
                is MdBlock.ListBlock -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    block.items.forEachIndexed { i, item ->
                        val bullet = if (block.ordered) "${i + 1}." else "•"
                        Row {
                            Text(bullet, style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(renderRichText(item),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
                is MdBlock.Table -> Column {
                    block.rows.forEachIndexed { r, cells ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            cells.forEach { c ->
                                Text(renderRichText(c),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f).padding(end = 6.dp))
                            }
                        }
                        if (r == 0) HorizontalDivider(
                            color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }
    }
}

internal sealed class MdBlock {
    class Paragraph(val text: String) : MdBlock()
    class Heading(val level: Int, val text: String) : MdBlock()
    class Quote(val text: String) : MdBlock()
    class Code(val text: String) : MdBlock()
    class ListBlock(val items: List<String>, val ordered: Boolean) : MdBlock()
    class Table(val rows: List<List<String>>) : MdBlock()
}

internal val MD_HEADING = Regex("""^(#{1,6})\s+(.*)$""")
internal val MD_UL = Regex("""^\s*[-*+]\s+(.*)$""")
internal val MD_OL = Regex("""^\s*\d+\.\s+(.*)$""")
internal val MD_QUOTE = Regex("""^\s*>\s?(.*)$""")

/** 逐行分组为块：代码围栏、表格、引用、有序/无序列表、段落；未识别语法降级为普通段落。 */
internal fun parseMarkdownBlocks(src: String): List<MdBlock> {
    val out = mutableListOf<MdBlock>()
    val lines = src.split("\n")
    var i = 0
    val para = StringBuilder()
    fun flushPara() {
        if (para.isNotEmpty()) {
            out.add(MdBlock.Paragraph(para.toString().trimEnd()))
            para.setLength(0)
        }
    }
    while (i < lines.size) {
        val line = lines[i]
        when {
            line.trim().startsWith("```") -> {
                flushPara(); i++
                val code = StringBuilder()
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    code.appendLine(lines[i]); i++
                }
                i++
                out.add(MdBlock.Code(code.toString().trimEnd('\n')))
            }
            line.contains('|') && i + 1 < lines.size &&
                lines[i + 1].contains(Regex("""[-|: ]+\|""")) &&
                lines[i + 1].contains('-') -> {
                flushPara()
                val rows = mutableListOf<List<String>>()
                rows.add(splitTableRow(line)); i += 2   // 跳过分隔行
                while (i < lines.size && lines[i].contains('|')) {
                    rows.add(splitTableRow(lines[i])); i++
                }
                out.add(MdBlock.Table(rows))
            }
            MD_HEADING.matches(line) -> {
                flushPara()
                val m = MD_HEADING.matchEntire(line)!!
                out.add(MdBlock.Heading(m.groupValues[1].length, m.groupValues[2].trim()))
                i++
            }
            MD_QUOTE.matches(line) -> {
                flushPara()
                val q = StringBuilder()
                while (i < lines.size && MD_QUOTE.matches(lines[i])) {
                    if (q.isNotEmpty()) q.append('\n')
                    q.append(MD_QUOTE.matchEntire(lines[i])!!.groupValues[1]); i++
                }
                out.add(MdBlock.Quote(q.toString()))
            }
            MD_UL.matches(line) || MD_OL.matches(line) -> {
                flushPara()
                val ordered = MD_OL.matches(line)
                val items = mutableListOf<String>()
                while (i < lines.size) {
                    val rx = if (ordered) MD_OL else MD_UL
                    if (!rx.matches(lines[i])) break
                    items.add(rx.matchEntire(lines[i])!!.groupValues[1]); i++
                }
                out.add(MdBlock.ListBlock(items, ordered))
            }
            line.isBlank() -> { flushPara(); i++ }
            else -> {
                if (para.isNotEmpty()) para.append('\n')
                para.append(line); i++
            }
        }
    }
    flushPara()
    if (out.isEmpty()) out.add(MdBlock.Paragraph(src))
    return out
}

internal fun splitTableRow(line: String): List<String> =
    line.trim().removePrefix("|").removeSuffix("|").split("|")
        .map { it.trim() }

/** 会话列表/详情页的日期分节头：居中、弱化的时间标签。 */
@Composable
internal fun DateHeader(label: String) {
    if (label.isEmpty()) return
    Text(label, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun levelAccent(level: String): Color? = when (level) {
    // 深浅两套各有一档：写死的深红/琥珀在深色气泡上会发闷
    "error" -> LocalPushBoxColors.current.levelError
    "warning" -> LocalPushBoxColors.current.levelWarning
    else -> null
}
