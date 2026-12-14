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
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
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
import cn.iamplus.pushbox.net.PushBoxApi
import cn.iamplus.pushbox.net.SourceProbe
import cn.iamplus.pushbox.net.UpdateMirror
import cn.iamplus.pushbox.net.UpdateMirrors
import cn.iamplus.pushbox.net.UpdateNetwork
import cn.iamplus.pushbox.net.UpdateProxyMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import cn.iamplus.pushbox.data.Identity
import cn.iamplus.pushbox.ui.dateTimeLabel
import cn.iamplus.pushbox.ui.LocalPushBoxColors
import cn.iamplus.pushbox.ui.PushBoxTheme
import cn.iamplus.pushbox.App
import cn.iamplus.pushbox.R

/** 频道页：我的频道列表为主，新建/加入放在顶栏「+」的弹层里；点行进入频道详情。 */
@Composable
internal fun ChannelsTab(identity: Identity, modifier: Modifier,
    addOpen: Boolean, onAddOpenChange: (Boolean) -> Unit,
    detailChannelNo: String?, onOpenDetail: (String?) -> Unit) {
    val app = App.get(LocalContext.current)
    val vm: ChannelsViewModel = viewModel(factory = ChannelsViewModel.factory(app))
    val subscribeSecret by vm.subscribeSecret.collectAsState()
    val channels by vm.channels.collectAsState()
    val subscribedOnly by vm.subscribedOnly.collectAsState()
    val issued by vm.issued.collectAsState()
    val busy by vm.busy.collectAsState()
    val error by vm.error.collectAsState()
    val joinDone by vm.joinDone.collectAsState()
    val leaveDone by vm.leaveDone.collectAsState()
    val deviceCount by vm.deviceCount.collectAsState()
    val deviceCountFailed by vm.deviceCountFailed.collectAsState()
    var revealCode by remember { mutableStateOf(false) }
    var archiveTarget by remember { mutableStateOf<PushBoxApi.ChannelInfo?>(null) }
    // 退出频道会让在用的接收关系失效：先问一句再发请求
    var unsubscribeTarget by remember { mutableStateOf<PushBoxApi.ChannelInfo?>(null) }
    // §5.2 接入（订阅）：频道号+密钥登记这台设备；过滤模式是设备级开关，默认关
    var subscribeTarget by remember { mutableStateOf<PushBoxApi.ChannelInfo?>(null) }
    val needBoth = stringResource(R.string.channel_join_needs_both)
    val doneTip = stringResource(R.string.channel_join_done)

    // 每次切回这一页都重拉一次：别处的改动（PC/管理台）不该等到下次冷启才看见。
    LaunchedEffect(Unit) { vm.reload(identity) }

    // 详情是从列表点进来的二级页：列表还没到就等它，到了却没有这个频道就退回列表
    val detailChannel = detailChannelNo?.let { no ->
        channels?.firstOrNull { it.channelNo == no }
    }
    if (detailChannelNo != null && detailChannel == null) {
        val err = error
        if (err != null) InlineError(err, modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            vm.retry(identity)
        } else {
            LoadingState(modifier = modifier, label = stringResource(R.string.channel_loading))
        }
        LaunchedEffect(detailChannelNo, channels) {
            // 列表已经取到却没有这个频道（别处归档/换号了）：别把详情页卡在加载态
            if (channels != null) onOpenDetail(null)
        }
        return
    }
    if (detailChannel != null) {
        ChannelDetailScreen(identity, vm, detailChannel)
        return
    }

    val scroll = rememberScrollState()
    // 新建/接入成功后，一次性密钥那张卡在页面顶部：收起弹层时把页面滚回去，别让结果停在屏外
    LaunchedEffect(issued) { if (issued != null) scroll.animateScrollTo(0) }

    Column(
        modifier.verticalScroll(scroll).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        issued?.let { IssuedChannelCard(identity, it) }

        // 频道都挂在空间下面：先把"这是哪个空间、几台设备、恢复码在哪"摆出来，
        // 新建/加入频道就不会再问"我要建给谁"
        SettingsSection(stringResource(R.string.space_card_title)) {
            CopyableField(stringResource(R.string.space_id_label), identity.groupId)
            val count = deviceCount
            Text(
                when {
                    count != null -> stringResource(R.string.space_devices, count)
                    deviceCountFailed -> stringResource(R.string.space_devices_unknown)
                    else -> stringResource(R.string.space_devices_loading)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider(thickness = 0.5.dp, color = LocalPushBoxColors.current.divider)
            if (identity.recoveryCode != null) {
                RecoveryCodeRow(identity.recoveryCode, revealed = revealCode,
                    onToggle = { revealCode = !revealCode })
            } else {
                Text(stringResource(R.string.space_recovery_join_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // 我的频道是这一页的主体：列表第一屏，刷新挂在组标题右侧，跟列表待在一起
        SettingsSection(stringResource(R.string.channel_list_title),
            trailing = {
                TextButton(enabled = !busy, onClick = { vm.reload(identity) }) {
                    Text(stringResource(R.string.channels_refresh))
                }
            }) {
            val list = channels
            // 弹层开着时错误在弹层里就近显示，列表这一块只管页面自己的拉取与动作
            val err = error.takeIf { !addOpen }
            when {
                // 拉取失败就别再转圈了：错误就地给出重试，用户不用去别处找
                list == null && err != null -> InlineError(err) { vm.retry(identity) }
                list == null -> LoadingState(label = stringResource(R.string.channel_loading))
                list.isEmpty() -> EmptyState(Icons.Filled.Hub,
                    stringResource(R.string.channel_none_title),
                    stringResource(R.string.channel_none_hint)) {
                    OutlinedButton(onClick = { onAddOpenChange(true) }) {
                        Text(stringResource(R.string.channel_add_title))
                    }
                }
                else -> list.forEachIndexed { index, ch ->
                    ChannelListRow(ch, busy = busy,
                        onOpen = { onOpenDetail(ch.channelNo) },
                        onArchive = { archiveTarget = ch },
                        onSubscribe = { subscribeTarget = ch; vm.subscribeSecret.value = "" },
                        onUnsubscribe = { unsubscribeTarget = ch })
                    if (index < list.lastIndex) {
                        HorizontalDivider(thickness = 0.5.dp,
                            color = LocalPushBoxColors.current.divider)
                    }
                }
            }
            // 列表已有内容时，动作（重置/归档/退出接入）的错误挂在列表下面，别甩到页面底部去
            if (list != null && err != null) InlineError(err) { vm.retry(identity) }
        }

        // 弹层开着时错误与进度在弹层里就近显示；这一行只留页面上动作的进度与结果
        if (!addOpen) {
            if (busy) Text(stringResource(R.string.channel_working))
            if (joinDone) Text(doneTip, color = MaterialTheme.colorScheme.primary)
            if (leaveDone) Text(stringResource(R.string.channel_unsubscribe_done),
                color = MaterialTheme.colorScheme.primary)
        }

        SettingsSection(stringResource(R.string.channel_filter_only)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.channel_filter_only_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                Switch(checked = subscribedOnly, enabled = !busy,
                    onCheckedChange = { want -> vm.setSubscribedOnly(identity, want) })
            }
            // 开着过滤却一个都没接入＝这台设备从此静默，这必须是用户自己选的结论，但要提前说出来
            if (subscribedOnly && channels?.any { it.subscribed } != true) {
                Text(stringResource(R.string.channel_filter_only_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error)
            }
        }
    }

    if (addOpen) {
        ChannelAddSheet(identity, vm, needBoth, doneTip, onClose = { onAddOpenChange(false) })
    }
    archiveTarget?.let { t ->
        DangerConfirmDialog(
            title = stringResource(R.string.channel_archive_title),
            body = stringResource(R.string.channel_archive_desc),
            confirmLabel = stringResource(R.string.channel_archive),
            enabled = !busy,
            onDismiss = { archiveTarget = null },
            onConfirm = {
                archiveTarget = null
                vm.archive(identity, t.channelNo)
            })
    }
    unsubscribeTarget?.let { t ->
        DangerConfirmDialog(
            title = stringResource(R.string.channel_leave_title),
            body = stringResource(R.string.channel_leave_desc),
            confirmLabel = stringResource(R.string.confirm_leave),
            enabled = !busy,
            onDismiss = { unsubscribeTarget = null },
            onConfirm = {
                unsubscribeTarget = null
                vm.leave(identity, t.channelNo)
            })
    }
    // 同一张列表里的频道只差密钥：号码已经在这行了，再让人抄一遍频道号只会多出一种打错的方式
    subscribeTarget?.let { t ->
        AlertDialog(
            onDismissRequest = { subscribeTarget = null },
            title = { Text(stringResource(R.string.channel_join_title)) },
            text = {
                Column(Modifier.imePadding(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(t.channelNo)
                    SecretField(subscribeSecret, { vm.subscribeSecret.value = it },
                        stringResource(R.string.channel_join_secret_hint))
                }
            },
            confirmButton = {
                TextButton(enabled = !busy && subscribeSecret.isNotBlank(), onClick = {
                    val target = subscribeTarget
                    subscribeTarget = null
                    if (target != null) vm.subscribe(identity, target.channelNo)
                }) { Text(stringResource(R.string.confirm_ok)) }
            },
            dismissButton = {
                TextButton(onClick = { subscribeTarget = null }) {
                    Text(stringResource(R.string.confirm_cancel))
                }
            })
    }
}

/** 密钥输入：默认遮挡，眼睛按钮临时看明文；键盘按密码类型走，不把按键跳出来。 */
@Composable
internal fun SecretField(value: String, onValueChange: (String) -> Unit, label: String,
    modifier: Modifier = Modifier) {
    var visible by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(
        value = value, onValueChange = onValueChange,
        label = { Text(label) },
        modifier = modifier,
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None
        else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = stringResource(
                        if (visible) R.string.secret_hide else R.string.secret_show))
            }
        })
}

/**
 * 顶栏「+」的弹层：新建与加入并排，页面上只留频道列表。
 *
 * 成功就自动收起并把结果交回页面：创建后顶部是一次性密钥卡，加入后是页面那行"已接入"；
 * 失败留在弹层里，错误就挂在输入框下面，不用收起来再到页面上找。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChannelAddSheet(identity: Identity, vm: ChannelsViewModel,
    needBoth: String, doneTip: String, onClose: () -> Unit) {
    val name by vm.name.collectAsState()
    val joinNo by vm.joinNo.collectAsState()
    val joinSecret by vm.joinSecret.collectAsState()
    val issued by vm.issued.collectAsState()
    val busy by vm.busy.collectAsState()
    val error by vm.error.collectAsState()
    val joinDone by vm.joinDone.collectAsState()
    // 只有亲眼见过这一次提交把 busy 置位，后面的成功才算到这次头上：
    // issued/joinDone 都是残留状态，直接拿来当完成信号会把上一次的结果误收进来。
    var submitting by remember { mutableStateOf(false) }
    var sawBusy by remember { mutableStateOf(false) }
    var issuedBefore by remember { mutableStateOf<PushBoxApi.Channel?>(null) }

    LaunchedEffect(Unit) { vm.clearNotice() }
    LaunchedEffect(busy, issued, joinDone) {
        if (busy) { sawBusy = true; return@LaunchedEffect }
        if (!submitting || !sawBusy) return@LaunchedEffect
        if (issued != issuedBefore || joinDone) {
            submitting = false
            onClose()
        }
    }

    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.fillMaxWidth().imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.channel_add_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface)

            Text(stringResource(R.string.channel_create),
                style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = name, onValueChange = { vm.name.value = it },
                label = { Text(stringResource(R.string.channel_name_optional)) },
                modifier = Modifier.fillMaxWidth(), singleLine = true)
            Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                sawBusy = false
                issuedBefore = issued
                submitting = true
                vm.create(identity)
            }) { Text(stringResource(R.string.channel_create)) }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            // §5.2 加入频道：号码与密钥都手输，因为服务端只在同 Space 内校验它们成对（跨 Space 一律 404）
            Text(stringResource(R.string.channel_join_title),
                style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.channel_join_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value = joinNo, onValueChange = { vm.joinNo.value = it },
                label = { Text(stringResource(R.string.channel_join_no_hint)) },
                modifier = Modifier.fillMaxWidth(), singleLine = true)
            SecretField(joinSecret, { vm.joinSecret.value = it },
                stringResource(R.string.channel_join_secret_hint),
                modifier = Modifier.fillMaxWidth())
            Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                sawBusy = false
                submitting = true
                vm.join(identity, needBoth)
            }) { Text(stringResource(R.string.channel_join_title)) }

            if (busy) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.channel_working),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            error?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error)
            }
            if (joinDone && !busy) {
                Text(doneTip, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

/**
 * §14 频道治理位编辑。数值字段一律留空即"不提交这一项"：
 * 服务端 PUT 区分"没提交"与"提交 null"，把空输入框当 0 发过去会静默清掉用户没打算动的限额。
 */
@Composable
internal fun ChannelGovernanceDialog(channel: PushBoxApi.ChannelInfo,
    onDismiss: () -> Unit, onSave: (PushBoxApi.ChannelPatch) -> Unit) {
    var maxImages by remember { mutableStateOf(channel.maxImages.toString()) }
    var rateLimit by remember { mutableStateOf(channel.rateLimit.toString()) }
    var bodyBytes by remember { mutableStateOf(channel.maxBodyBytes.toString()) }
    var dailyMsg by remember { mutableStateOf(channel.dailyMsgLimit.toString()) }
    var dailyImage by remember { mutableStateOf(channel.dailyImageLimit.toString()) }
    var dailyBytes by remember { mutableStateOf(channel.dailyBytesLimit.toString()) }
    var strictAuth by remember { mutableStateOf(channel.strictAuth) }
    var muted by remember { mutableStateOf(channel.muted) }
    var whitelist by remember { mutableStateOf(channel.senderWhitelistMode) }
    // D25 提醒强度上限：info < warning < error，第三方自报的 level 会被截断到这里。
    // 它以前是列表行上的三个按钮，现在跟其余治理位一起收在这张卡里。
    var maxLevel by remember { mutableStateOf(channel.maxLevel) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.channel_governance_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.channel_max_level),
                    style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("info", "warning", "error").forEach { lvl ->
                        ChoiceChip(stringResource(levelLabel(lvl)),
                            selected = maxLevel == lvl) { maxLevel = lvl }
                    }
                }
                NumberField(stringResource(R.string.channel_g_max_images), maxImages) { maxImages = it }
                NumberField(stringResource(R.string.channel_g_rate_limit), rateLimit) { rateLimit = it }
                NumberField(stringResource(R.string.channel_g_body_bytes), bodyBytes) { bodyBytes = it }
                NumberField(stringResource(R.string.channel_g_daily_msg), dailyMsg) { dailyMsg = it }
                NumberField(stringResource(R.string.channel_g_daily_image), dailyImage) { dailyImage = it }
                NumberField(stringResource(R.string.channel_g_daily_bytes), dailyBytes) { dailyBytes = it }
                Text(stringResource(R.string.channel_g_hint_zero),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                MenuOption(stringResource(R.string.channel_g_strict_auth),
                    { strictAuth = !strictAuth }, checked = strictAuth)
                MenuOption(stringResource(R.string.channel_g_muted),
                    { muted = !muted }, checked = muted)
                MenuOption(stringResource(R.string.channel_g_whitelist),
                    { whitelist = !whitelist }, checked = whitelist)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(governancePatch(GovernanceDraft(maxLevel, maxImages, rateLimit, bodyBytes,
                    dailyMsg, dailyImage, dailyBytes, strictAuth, muted, whitelist), channel))
            }) { Text(stringResource(R.string.channel_governance_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.confirm_cancel))
            }
        })
}

@Composable
internal fun NumberField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = { onChange(it.filter { c -> c.isDigit() }) },
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true, modifier = Modifier.fillMaxWidth())
}

/** 只有真的改了才提交；非数字（含空串）也视作"没改"，让校验交给服务端。 */
internal fun changedInt(text: String, current: Int): Int? =
    text.toIntOrNull()?.takeIf { it != current }

internal fun changedLong(text: String, current: Long): Long? =
    text.toLongOrNull()?.takeIf { it != current }

/** §14 容量报表：服务端按频道统计，用来判断"该清一清了"。 */
@Composable
internal fun ChannelCapacityDialog(identity: Identity, channel: PushBoxApi.ChannelInfo,
    onDismiss: () -> Unit) {
    val context = LocalContext.current
    val app = App.get(context)
    var attempt by remember { mutableIntStateOf(0) }
    // 失败必须退出"统计中…"：原实现 getOrNull() 吞错，失败和加载中在界面上长得一模一样
    val report by produceState<Result<PushBoxApi.Capacity>?>(initialValue = null, channel, attempt) {
        value = null
        value = withContext(Dispatchers.IO) {
            runCatching {
                app.api(identity).channelCapacity(identity, channel.channelNo)
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.channel_capacity)) },
        text = {
            val r = report
            when {
                r == null -> Text(stringResource(R.string.channel_capacity_loading))
                r.isSuccess -> {
                    val c = r.getOrThrow()
                    Text(stringResource(R.string.channel_capacity_body,
                        c.totalMessages, humanBytes(context, c.totalTextBytes), c.totalImages,
                        humanBytes(context, c.totalImageBytes),
                        if (c.earliestMsgAt > 0) dateTimeLabel(c.earliestMsgAt) else "—"))
                }
                else -> Text(stringResource(R.string.channel_capacity_failed))
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.confirm_ok)) }
        },
        dismissButton = {
            // 失败时给一条重试路径，不用关掉再开一遍
            if (report?.isFailure == true) {
                TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.channel_capacity_retry)) }
            }
        })
}

/** §14 白名单：开模式前必须先加人，服务端那条 400 的文案就是照这个界面写的。 */
@Composable
internal fun ChannelSendersDialog(identity: Identity, channel: PushBoxApi.ChannelInfo,
    onDismiss: () -> Unit, onError: (String) -> Unit) {
    val app = App.get(LocalContext.current)
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<PushBoxApi.SenderEntry>?>(null) }
    var newSender by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    suspend fun reload() {
        runCatching { app.api(identity).listSenders(identity, channel.channelNo) }
            .onSuccess { entries = it }
            .onFailure { onError(it.message ?: it::class.java.simpleName) }
    }
    LaunchedEffect(channel) { reload() }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.channel_senders_title)) },
        text = {
            Column(Modifier.imePadding().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newSender, onValueChange = { newSender = it },
                        label = { Text(stringResource(R.string.channel_senders_hint)) },
                        singleLine = true, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    TextButton(enabled = !busy && newSender.isNotBlank(), onClick = {
                        scope.launch {
                            busy = true
                            runCatching {
                                app.api(identity).putSender(identity,
                                    channel.channelNo, newSender.trim(), true)
                            }.onFailure { onError(it.message ?: it::class.java.simpleName) }
                            newSender = ""
                            busy = false
                            reload()
                        }
                    }) { Text(stringResource(R.string.channel_senders_add)) }
                }
                val list = entries
                when {
                    list == null -> Text(stringResource(R.string.channel_loading))
                    list.isEmpty() -> Text(stringResource(R.string.channel_senders_empty),
                        style = MaterialTheme.typography.bodyMedium)
                    else -> list.forEach { e ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(e.senderId, style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f), maxLines = 1)
                            Text(stringResource(if (e.enabled) R.string.channel_senders_enabled
                                else R.string.channel_senders_disabled),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(enabled = !busy, onClick = {
                                scope.launch {
                                    busy = true
                                    runCatching {
                                        app.api(identity).putSender(identity,
                                            channel.channelNo, e.senderId, !e.enabled)
                                    }.onFailure { onError(it.message ?: it::class.java.simpleName) }
                                    busy = false
                                    reload()
                                }
                            }) { Text(stringResource(R.string.channel_senders_toggle)) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.confirm_ok)) }
        })
}

/** 服务端级别是 info/warning/error，界面一律说人话；列表行和治理弹窗共用这一套。 */
@StringRes
internal fun levelLabel(level: String): Int = when (level) {
    "warning" -> R.string.level_warning
    "error" -> R.string.level_error
    else -> R.string.level_info
}

/** 容量报表跟着 1024 进位走，一位小数；单位文字放 strings.xml，跟界面其他文案一个口径。 */
internal fun humanBytes(context: android.content.Context, bytes: Long): String = when {
    bytes >= 1L shl 30 -> context.getString(R.string.size_unit_gb, bytes / 1073741824.0)
    bytes >= 1L shl 20 -> context.getString(R.string.size_unit_mb, bytes / 1048576.0)
    bytes >= 1024 -> context.getString(R.string.size_unit_kb, bytes / 1024.0)
    else -> context.getString(R.string.size_unit_b, bytes)
}

/** 创建/重置成功后唯一能看到明文密钥的地方：频道号、密钥、curl 命令各带一个复制。 */
@Composable
internal fun IssuedChannelCard(identity: Identity, channel: PushBoxApi.Channel) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.channel_created),
                style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.secret_once_hint),
                style = MaterialTheme.typography.bodyMedium)
            CopyableField(stringResource(R.string.field_channel_no), channel.channelNo)
            CopyableField(stringResource(R.string.field_channel_secret), channel.secret)
            Text(stringResource(R.string.channel_curl_hint),
                style = MaterialTheme.typography.bodyMedium)
            CopyableField(stringResource(R.string.field_curl), curlExample(identity, channel))
        }
    }
}

/**
 * 频道列表的一行：点整行进详情；⋮ 只留最常用的加入/退出、复制号码与归档。
 * 治理、白名单、容量、重命名、换号与清空这些低频动作都在详情页里分节摆放。
 */
@Composable
internal fun ChannelListRow(channel: PushBoxApi.ChannelInfo, busy: Boolean,
    onOpen: () -> Unit, onArchive: () -> Unit,
    onSubscribe: () -> Unit, onUnsubscribe: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val copyNo = rememberCopyAction(channel.channelNo)
    Row(Modifier.fillMaxWidth().clickable(enabled = !busy, onClick = onOpen)
        .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(channel.name.ifBlank { stringResource(R.string.channel_unnamed) },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false))
                // §5.2 接入标记是设备级的：同一张列表在另一台设备上可以全是"未接入"
                Spacer(Modifier.width(6.dp))
                Text(stringResource(if (channel.subscribed) R.string.channel_subscribed
                    else R.string.channel_not_subscribed),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (channel.subscribed) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant)
                if (channel.muted) {
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.channel_flag_muted),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row {
                Text(channel.channelNo, style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f, fill = false))
                Text(" · " + stringResource(R.string.channel_level_prefix,
                    stringResource(levelLabel(channel.maxLevel))),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(8.dp))
        IconButton(enabled = !busy, onClick = { menu = true }) {
            Icon(Icons.Filled.MoreVert,
                contentDescription = stringResource(R.string.channel_actions))
        }
    }
    if (menu) {
        val dismiss: () -> Unit = { menu = false }
        ChannelActionsDialog(channel, dismiss, copyNo,
            onSubscribe = onSubscribe, onUnsubscribe = onUnsubscribe,
            onArchive = { dismiss(); onArchive() })
    }
}

/**
 * ⋮ 的内容：只留复制号码、加入/退出与归档。其余（含复制密钥）都在详情页里——
 * 那里有地方分节说明，也不用把 60px 宽的菜单撑成滚动条。
 */
@Composable
internal fun ChannelActionsDialog(channel: PushBoxApi.ChannelInfo,
    onDismiss: () -> Unit, copyNo: () -> Unit,
    onSubscribe: () -> Unit, onUnsubscribe: () -> Unit, onArchive: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(channel.name.ifBlank { stringResource(R.string.channel_unnamed) },
            maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(channel.channelNo, style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                DialogGroup(stringResource(R.string.channel_grp_access)) {
                    MenuOption(stringResource(if (channel.subscribed) R.string.channel_unsubscribe
                        else R.string.channel_subscribe),
                        onClick = if (channel.subscribed) onUnsubscribe else onSubscribe)
                    MenuOption(stringResource(R.string.channel_copy_no), onClick = copyNo)
                }
                DialogGroup(stringResource(R.string.channel_grp_danger)) {
                    MenuOption(stringResource(R.string.channel_archive),
                        danger = true, onClick = onArchive)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.confirm_close)) }
        })
}

/**
 * 频道详情：从列表点进来，按接入 / 治理 / 危险分节。
 * 原先这些都挤在行内 ⋮ 里（11 项、4 组、要滚动）；点进去之后每节都能放说明，
 * 危险动作也和日常动作彻底分开。
 */
@Composable
internal fun ChannelDetailScreen(identity: Identity, vm: ChannelsViewModel,
    channel: PushBoxApi.ChannelInfo) {
    val app = App.get(LocalContext.current)
    val busy by vm.busy.collectAsState()
    val error by vm.error.collectAsState()
    val issued by vm.issued.collectAsState()
    val joinDone by vm.joinDone.collectAsState()
    val leaveDone by vm.leaveDone.collectAsState()
    val renameText by vm.renameText.collectAsState()
    val subscribeSecret by vm.subscribeSecret.collectAsState()
    val secret = app.channelSecrets.collectAsState().value[channel.channelNo]
    val copySecret = rememberCopyAction(secret.orEmpty())
    var renameOpen by remember { mutableStateOf(false) }
    var governanceOpen by remember { mutableStateOf(false) }
    var sendersOpen by remember { mutableStateOf(false) }
    var capacityOpen by remember { mutableStateOf(false) }
    var rotateOpen by remember { mutableStateOf(false) }
    var resetNoOpen by remember { mutableStateOf(false) }
    var clearOpen by remember { mutableStateOf(false) }
    var archiveOpen by remember { mutableStateOf(false) }
    var leaveOpen by remember { mutableStateOf(false) }
    var joinOpen by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // 重置密钥的结果只出现这一次，就地给，别让用户回列表里找
        issued?.takeIf { it.channelNo == channel.channelNo }?.let {
            IssuedChannelCard(identity, it)
        }

        SettingsSection(stringResource(R.string.channel_grp_access),
            trailing = {
                TextButton(onClick = {
                    vm.renameText.value = channel.name
                    renameOpen = true
                }) { Text(stringResource(R.string.channel_rename)) }
            }) {
            CopyableField(stringResource(R.string.field_channel_no), channel.channelNo)
            InfoRow(stringResource(R.string.channel_detail_name),
                channel.name.ifBlank { stringResource(R.string.channel_unnamed) })
            InfoRow(stringResource(R.string.channel_max_level),
                stringResource(levelLabel(channel.maxLevel)))
            InfoRow(stringResource(R.string.channel_detail_max_images),
                channel.maxImages.toString())
            InfoRow(stringResource(R.string.channel_detail_access),
                stringResource(if (channel.subscribed) R.string.channel_subscribed
                else R.string.channel_not_subscribed))
            HorizontalDivider(thickness = 0.5.dp, color = LocalPushBoxColors.current.divider)
            MenuOption(stringResource(if (channel.subscribed) R.string.channel_unsubscribe
                else R.string.channel_subscribe),
                onClick = {
                    if (channel.subscribed) leaveOpen = true
                    else {
                        vm.subscribeSecret.value = ""
                        joinOpen = true
                    }
                })
            if (secret != null) {
                MenuOption(stringResource(R.string.channel_copy_secret), onClick = copySecret)
            } else {
                Text(stringResource(R.string.channel_secret_missing),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        SettingsSection(stringResource(R.string.channel_grp_govern)) {
            MenuOption(stringResource(R.string.channel_governance),
                onClick = { governanceOpen = true })
            MenuOption(stringResource(R.string.channel_senders),
                onClick = { sendersOpen = true })
            MenuOption(stringResource(R.string.channel_capacity),
                onClick = { capacityOpen = true })
        }

        SettingsSection(stringResource(R.string.channel_grp_danger)) {
            MenuOption(stringResource(R.string.channel_rotate),
                danger = true, onClick = { rotateOpen = true })
            MenuOption(stringResource(R.string.channel_reset_no),
                danger = true, onClick = { resetNoOpen = true })
            MenuOption(stringResource(R.string.channel_clear),
                danger = true, onClick = { clearOpen = true })
            MenuOption(stringResource(R.string.channel_archive),
                danger = true, onClick = { archiveOpen = true })
        }

        if (busy) Text(stringResource(R.string.channel_working))
        if (joinDone) Text(stringResource(R.string.channel_join_done),
            color = MaterialTheme.colorScheme.primary)
        if (leaveDone) Text(stringResource(R.string.channel_unsubscribe_done),
            color = MaterialTheme.colorScheme.primary)
        error?.let { InlineError(it) { vm.retry(identity) } }
    }

    if (renameOpen) AlertDialog(
        onDismissRequest = { renameOpen = false },
        title = { Text(stringResource(R.string.channel_rename_title)) },
        text = {
            OutlinedTextField(
                value = renameText, onValueChange = { vm.renameText.value = it },
                label = { Text(stringResource(R.string.channel_rename_hint)) },
                singleLine = true, modifier = Modifier.imePadding())
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                renameOpen = false
                vm.rename(identity, channel.channelNo)
            }) { Text(stringResource(R.string.confirm_ok)) }
        },
        dismissButton = {
            TextButton(onClick = { renameOpen = false }) {
                Text(stringResource(R.string.confirm_cancel))
            }
        })
    if (governanceOpen) {
        // 点保存即关：进度与失败落在详情页那一行上，请求进 ViewModel 后不再随弹窗销毁被取消
        ChannelGovernanceDialog(channel, onDismiss = { governanceOpen = false },
            onSave = { patch ->
                governanceOpen = false
                vm.saveGovernance(identity, channel.channelNo, patch)
            })
    }
    if (sendersOpen) ChannelSendersDialog(identity, channel,
        onDismiss = { sendersOpen = false }, onError = { vm.reportError(it) })
    if (capacityOpen) ChannelCapacityDialog(identity, channel,
        onDismiss = { capacityOpen = false })
    if (rotateOpen) DangerConfirmDialog(
        title = stringResource(R.string.channel_rotate_title),
        body = stringResource(R.string.channel_rotate_desc),
        confirmLabel = stringResource(R.string.confirm_rotate),
        enabled = !busy,
        onDismiss = { rotateOpen = false },
        onConfirm = {
            rotateOpen = false
            vm.rotate(identity, channel.channelNo)
        })
    if (resetNoOpen) DangerConfirmDialog(
        title = stringResource(R.string.channel_reset_no_title),
        body = stringResource(R.string.channel_reset_no_desc),
        confirmLabel = stringResource(R.string.confirm_reset_no),
        enabled = !busy,
        onDismiss = { resetNoOpen = false },
        onConfirm = {
            resetNoOpen = false
            vm.resetNo(identity, channel.channelNo)
        })
    if (clearOpen) DangerConfirmDialog(
        title = stringResource(R.string.channel_clear_title),
        body = stringResource(R.string.channel_clear_desc),
        confirmLabel = stringResource(R.string.channel_clear),
        enabled = !busy,
        onDismiss = { clearOpen = false },
        onConfirm = {
            clearOpen = false
            vm.clear(identity, channel.channelNo)
        })
    if (archiveOpen) DangerConfirmDialog(
        title = stringResource(R.string.channel_archive_title),
        body = stringResource(R.string.channel_archive_desc),
        confirmLabel = stringResource(R.string.channel_archive),
        enabled = !busy,
        onDismiss = { archiveOpen = false },
        onConfirm = {
            archiveOpen = false
            vm.archive(identity, channel.channelNo)
        })
    if (leaveOpen) DangerConfirmDialog(
        title = stringResource(R.string.channel_leave_title),
        body = stringResource(R.string.channel_leave_desc),
        confirmLabel = stringResource(R.string.confirm_leave),
        enabled = !busy,
        onDismiss = { leaveOpen = false },
        onConfirm = {
            leaveOpen = false
            vm.leave(identity, channel.channelNo)
        })
    if (joinOpen) AlertDialog(
        onDismissRequest = { joinOpen = false },
        title = { Text(stringResource(R.string.channel_join_title)) },
        text = {
            Column(Modifier.imePadding(),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(channel.channelNo)
                SecretField(subscribeSecret, { vm.subscribeSecret.value = it },
                    stringResource(R.string.channel_join_secret_hint))
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && subscribeSecret.isNotBlank(), onClick = {
                joinOpen = false
                vm.subscribe(identity, channel.channelNo)
            }) { Text(stringResource(R.string.confirm_ok)) }
        },
        dismissButton = {
            TextButton(onClick = { joinOpen = false }) {
                Text(stringResource(R.string.confirm_cancel))
            }
        })
}

/** §5.2 设备行：名称 + 平台 + 在线状态；本机标「当前」，他端给聊天与吊销入口。 */
@Composable
internal fun DeviceRow(dev: PushBoxApi.DeviceInfo, busy: Boolean, onRevoke: () -> Unit,
    onChat: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (dev.online && !dev.revoked) {
                    Box(Modifier.padding(end = 6.dp).size(8.dp)
                        .background(androidx.compose.ui.graphics.Color(0xFF34C759),
                            androidx.compose.foundation.shape.CircleShape))
                }
                Text(dev.name.ifBlank { dev.deviceId }, style = MaterialTheme.typography.titleMedium)
            }
            val seen = if (dev.lastSeenAt > 0) dateTimeLabel(dev.lastSeenAt) else "-"
            val sub = buildString {
                if (dev.platform.isNotBlank()) append(dev.platform).append(" · ")
                if (dev.online) append(stringResource(R.string.device_online))
                else append(stringResource(R.string.device_last_seen)).append(' ').append(seen)
                dev.direct?.let { ep ->
                    if (!dev.revoked) {
                        append(" · ")
                        append(if (ep.lanHosts.isNotEmpty()) "LAN" else "IPv6")
                    }
                }
            }
            Text(sub, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        when {
            dev.current -> Text(stringResource(R.string.device_current),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary)
            dev.revoked -> Text(stringResource(R.string.device_revoked),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.error)
            else -> Row(verticalAlignment = Alignment.CenterVertically) {
                if (onChat != null) {
                    TextButton(onClick = onChat) {
                        Text(stringResource(R.string.device_chat))
                    }
                }
                OutlinedButton(enabled = !busy, onClick = onRevoke) {
                    Text(stringResource(R.string.device_revoke))
                }
            }
        }
    }
}

/** 关于页的版本块：自动检查开关、更新网络、镜像表 + 手动"检查更新"。查到新版只把它交给根节点的
 *  [UpdateConfirmDialog]，下载并安装这一步统一在那只确认框里点，和冷启动静默查到的走同一条路。 */
@Composable
internal fun UpdateControls(context: android.content.Context, app: App, vm: SettingsViewModel) {
    val bodyMedium = MaterialTheme.typography.bodyMedium
    val variant = MaterialTheme.colorScheme.onSurfaceVariant
    val checking by vm.checking.collectAsState()
    val status by vm.checkStatus.collectAsState()
    val error by vm.checkError.collectAsState()
    val current = remember { cn.iamplus.pushbox.net.UpdateApi.currentVersion(context).versionName }
    val autoCheck by app.autoCheckUpdate.collectAsState()
    val network by app.updateNetwork.collectAsState()
    val probes by vm.probes.collectAsState()
    val probing by vm.probing.collectAsState()
    val probeNote by vm.probeNote.collectAsState()

    // 编辑草稿：""=新建，其余=正在改的那条 id；null=收起。String 存得住，转屏不会丢输入
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var draftName by rememberSaveable { mutableStateOf("") }
    var draftTemplate by rememberSaveable { mutableStateOf("") }
    var draftForApi by rememberSaveable { mutableStateOf(true) }
    val newMirrorName = stringResource(R.string.update_mirror_new_name)

    // 配置一改旧的测速数字就作废：行上留着上一份模板的毫秒数是这类页面最容易骗人的地方
    fun setNetwork(next: UpdateNetwork) {
        vm.invalidateProbes()
        app.setUpdateNetwork(next)
    }

    fun openEditor(mirror: UpdateMirror?) {
        editing = mirror?.id ?: ""
        draftName = mirror?.name ?: newMirrorName
        draftTemplate = mirror?.template ?: ""
        draftForApi = mirror?.forApi ?: true
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        androidx.compose.foundation.layout.Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.update_auto_check), style = bodyMedium)
                Text(stringResource(R.string.update_auto_check_desc),
                    style = bodyMedium, color = variant)
            }
            Switch(checked = autoCheck, onCheckedChange = { app.setAutoCheckUpdate(it) })
        }
        HorizontalDivider()
        // 更新网络：只影响更新流量。没有代理软件时直连 GitHub 常常连不上，所以镜像默认参与
        Text(stringResource(R.string.update_proxy_label), style = bodyMedium)
        androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ChoiceChip(stringResource(R.string.update_proxy_system), network.proxy == UpdateProxyMode.System) {
                setNetwork(network.copy(proxy = UpdateProxyMode.System))
            }
            ChoiceChip(stringResource(R.string.update_proxy_direct), network.proxy == UpdateProxyMode.Direct) {
                setNetwork(network.copy(proxy = UpdateProxyMode.Direct))
            }
            ChoiceChip(stringResource(R.string.update_proxy_custom), network.proxy == UpdateProxyMode.Custom) {
                setNetwork(network.copy(proxy = UpdateProxyMode.Custom))
            }
        }
        if (network.proxy == UpdateProxyMode.Custom) {
            OutlinedTextField(
                value = network.proxyAddress,
                onValueChange = { app.setUpdateNetwork(network.copy(proxyAddress = it)) },
                label = { Text(stringResource(R.string.update_proxy_address)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth())
            Text(stringResource(R.string.update_proxy_address_desc), style = bodyMedium, color = variant)
        }
        Text(stringResource(R.string.update_proxy_scope), style = bodyMedium, color = variant)
        HorizontalDivider()
        SwitchRow(stringResource(R.string.update_direct_label),
            stringResource(R.string.update_direct_desc),
            checked = network.direct) { setNetwork(network.copy(direct = it)) }
        probes["direct"]?.takeIf { network.direct }?.let {
            Text(probeStatus(it), style = bodyMedium, color = variant)
        }
        androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(stringResource(R.string.update_mirrors_title), style = bodyMedium,
                modifier = Modifier.weight(1f))
            TextButton(onClick = { openEditor(null) }) {
                Text(stringResource(R.string.update_mirror_add))
            }
            TextButton(onClick = { vm.probeSources(network) }, enabled = !probing) {
                Text(stringResource(if (probing) R.string.update_mirror_probing_short
                else R.string.update_mirror_probe))
            }
            TextButton(onClick = {
                setNetwork(network.copy(direct = true, mirrors = UpdateMirrors.DEFAULTS))
                editing = null
            }) { Text(stringResource(R.string.update_mirror_reset)) }
        }
        if (network.mirrors.isEmpty()) {
            Text(stringResource(R.string.update_mirror_none), style = bodyMedium, color = variant)
        }
        network.mirrors.forEachIndexed { index, mirror ->
            if (index > 0) HorizontalDivider()
            MirrorRow(
                mirror = mirror,
                probe = probes[mirror.id],
                probing = probing,
                onToggle = { enabled ->
                    setNetwork(network.copy(mirrors = network.mirrors.map {
                        if (it.id == mirror.id) it.copy(enabled = enabled) else it
                    }))
                },
                onEdit = { openEditor(mirror) },
                onDelete = {
                    setNetwork(network.copy(mirrors = network.mirrors.filter { it.id != mirror.id }))
                    if (editing == mirror.id) editing = null
                })
        }
        if (editing != null) {
            val templateError = if (draftTemplate.isBlank()) null
            else UpdateMirror.isValidTemplate(draftTemplate, draftForApi)
            val canSave = UpdateMirror.isValidTemplate(draftTemplate, draftForApi) == null
            val pathTemplate = draftTemplate.contains(UpdateMirror.PATH_TOKEN)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(top = 4.dp)) {
                Text(stringResource(if (editing == "") R.string.update_mirror_add_title
                else R.string.update_mirror_edit_title), style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(value = draftName, onValueChange = { draftName = it },
                    label = { Text(stringResource(R.string.update_mirror_name)) },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = draftTemplate, onValueChange = { draftTemplate = it },
                    label = { Text(stringResource(R.string.update_mirror_template)) },
                    singleLine = true, isError = templateError != null,
                    modifier = Modifier.fillMaxWidth())
                templateError?.let {
                    Text(it, style = bodyMedium, color = MaterialTheme.colorScheme.error)
                }
                Text(stringResource(R.string.update_mirror_template_hint), style = bodyMedium,
                    color = variant)
                SwitchRow(stringResource(R.string.update_mirror_api),
                    stringResource(R.string.update_mirror_api_desc),
                    checked = draftForApi && !pathTemplate,
                    enabled = !pathTemplate) { draftForApi = it }
                androidx.compose.foundation.layout.Row(
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = { editing = null }) {
                        Text(stringResource(R.string.update_mirror_cancel))
                    }
                    TextButton(enabled = canSave, onClick = {
                        val template = draftTemplate.trim()
                        val forApi = draftForApi && !template.contains(UpdateMirror.PATH_TOKEN)
                        val name = draftName.trim().ifBlank { newMirrorName }
                        val next = if (editing == "") {
                            network.mirrors + UpdateMirror(
                                id = nextMirrorId(network.mirrors), name = name,
                                template = template, forApi = forApi, enabled = true)
                        } else {
                            network.mirrors.map {
                                if (it.id == editing) it.copy(name = name, template = template, forApi = forApi)
                                else it
                            }
                        }
                        setNetwork(network.copy(mirrors = next))
                        editing = null
                    }) { Text(stringResource(R.string.update_mirror_save)) }
                }
            }
        }
        Text(stringResource(R.string.update_mirror_probe_hint), style = bodyMedium, color = variant)
        probeNote?.let { Text(it, style = bodyMedium, color = variant) }
        Text(stringResource(R.string.update_network_desc), style = bodyMedium, color = variant)
        androidx.compose.foundation.layout.Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(stringResource(R.string.update_source),
                style = bodyMedium, color = variant, modifier = Modifier.weight(1f))
            TextButton(onClick = { vm.checkUpdate(current) }, enabled = !checking) {
                Text(stringResource(if (checking) R.string.update_checking else R.string.update_check))
            }
        }
        status?.let {
            Text(stringResource(if (it == UpdateCheckKind.NoRelease) R.string.update_no_release
                else R.string.update_latest), style = bodyMedium, color = variant)
        }
        error?.let { Text(it, style = bodyMedium, color = MaterialTheme.colorScheme.error) }
    }
}

/** 镜像表的一行：名字、模板、这一条的测速结果，右侧是启用开关，底下是编辑/删除。 */
@Composable
private fun MirrorRow(
    mirror: UpdateMirror,
    probe: SourceProbe?,
    probing: Boolean,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)) {
        androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(mirror.name, style = MaterialTheme.typography.titleMedium)
                Text(mirror.template, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Switch(checked = mirror.enabled, onCheckedChange = onToggle)
        }
        val statusText = when {
            !mirror.enabled -> stringResource(R.string.update_mirror_disabled)
            probing -> stringResource(R.string.update_mirror_probing)
            probe != null -> probeStatus(probe)
            else -> stringResource(R.string.update_mirror_untested)
        }
        Text(statusText, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (mirror.note.isNotEmpty()) {
            Text(mirror.note, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onEdit) { Text(stringResource(R.string.update_mirror_edit)) }
            TextButton(onClick = onDelete) { Text(stringResource(R.string.update_mirror_delete)) }
        }
    }
}

/** "检查 120 ms · 下载 80 ms" 这一类读数；失败就把原因截短接在后面，不把整段堆栈甩进设置页。 */
@Composable
private fun probeStatus(probe: SourceProbe): String {
    fun short(text: String) = if (text.length > 60) text.take(60) + "…" else text
    val check = when {
        !probe.apiSupported -> stringResource(R.string.probe_check_unsupported)
        probe.apiOk -> stringResource(R.string.probe_check_ms, probe.apiMillis)
        else -> stringResource(R.string.probe_check_fail, short(probe.apiError))
    }
    val download = if (probe.assetOk) stringResource(R.string.probe_download_ms, probe.assetMillis)
    else stringResource(R.string.probe_download_fail, short(probe.assetError))
    return "$check · $download"
}

/** 新建镜像的 id：custom-N 里挑最小的空位，和手工写进 settings 的那些行不打架。 */
private fun nextMirrorId(mirrors: List<UpdateMirror>): String {
    val used = mirrors.map { it.id }.toSet()
    return generateSequence(1) { it + 1 }.map { "custom-$it" }.first { it !in used }
}


/**
 * 发现新版的确认框：挂在 [PushBoxRoot] 上观察 App.pendingUpdate。
 * 文案只"问一句"，点"下载并安装"才真的取包；下完拉起系统安装面板——Android 无法静默自装，这步系统强制用户点。
 */
@Composable
internal fun UpdateConfirmDialog(app: App) {
    val context = LocalContext.current
    // 与设置页同一个 Activity 级实例：下载进度不会因为这里重新组合而丢
    val vm: SettingsViewModel = viewModel(factory = SettingsViewModel.factory(app))
    val latest by app.pendingUpdate.collectAsState()
    val apk by vm.downloadedApk.collectAsState()
    // 装包只能由 Activity 拉起，所以这一步留在组合层。它必须挂在早退之前：
    // 下载完成时 pendingUpdate 已被清空，框里那段内容不会再组合，埋在里面就永远不放。
    LaunchedEffect(apk) {
        val file = apk ?: return@LaunchedEffect
        val problem = startInstall(context, file)
        vm.consumeDownloadedApk()
        app.pendingUpdate.value = null
        if (problem != null) Toast.makeText(context, problem, Toast.LENGTH_LONG).show()
    }
    val info = latest ?: return
    val progress by vm.downloadProgress.collectAsState()
    val error by vm.downloadError.collectAsState()
    val bodyMedium = MaterialTheme.typography.bodyMedium
    val variant = MaterialTheme.colorScheme.onSurfaceVariant

    AlertDialog(
        onDismissRequest = { if (progress == null) app.pendingUpdate.value = null },
        title = { Text(stringResource(R.string.update_available, info.version)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.update_confirm_body), style = bodyMedium, color = variant)
                if (info.notes.isNotBlank()) {
                    Text(info.notes.take(600), style = bodyMedium, color = variant)
                }
                val p = progress
                if (p != null) {
                    val pct = downloadPercent(p.first, p.second)
                    Text(stringResource(R.string.update_downloading, "$pct%"),
                        style = bodyMedium, color = variant)
                } else {
                    Text(stringResource(R.string.update_install_hint), style = bodyMedium, color = variant)
                }
                error?.let { Text(it, style = bodyMedium, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = { vm.downloadUpdate(info) }, enabled = progress == null) {
                Text(stringResource(R.string.update_download))
            }
        },
        dismissButton = {
            TextButton(onClick = { if (progress == null) app.pendingUpdate.value = null }) {
                Text(stringResource(R.string.update_later))
            }
        }
    )
}

/**
 * 拉起系统安装面板。返回 null 表示已拉起；否则返回要告诉用户的原因。
 * 未授予"安装未知应用"时先跳系统设置页——用户开回来后再点一次下载/安装才会真正拉起。
 */
internal fun startInstall(context: android.content.Context, file: java.io.File): String? {
    if (!context.packageManager.canRequestPackageInstalls()) {
        val settings = android.content.Intent(
            android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            android.net.Uri.parse("package:${context.packageName}"))
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(settings) }
        return context.getString(R.string.install_need_unknown_sources)
    }
    val uri = androidx.core.content.FileProvider.getUriForFile(
        context, "${context.packageName}.fileprovider", file)
    val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/vnd.android.package-archive")
        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
            android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return runCatching { context.startActivity(intent) }
        .exceptionOrNull()?.let { context.getString(R.string.install_open_failed, it.message.toString()) }
}