package cn.iamplus.pushbox.ui.screens

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** §8 危险操作确认：确认键统一红字动词，退出频道/重置密钥这类会断凭证的动作必须先问。 */
class DangerConfirmSourceTest {

    @Test
    fun sharedDialogDrawsItsConfirmInErrorColor() {
        val common = fileContaining("internal fun DangerConfirmDialog(")
        assertTrue(common.contains("MaterialTheme.colorScheme.error"))
        assertTrue(common.contains("R.string.confirm_cancel"))
    }

    @Test
    fun leaveAndRotateAskBeforeCallingTheViewModel() {
        val channels = fileContaining("internal fun ChannelListRow(")
        assertTrue(channels.contains("R.string.channel_leave_title"))
        assertTrue(channels.contains("R.string.channel_leave_desc"))
        assertTrue(channels.contains("R.string.channel_rotate_title"))
        assertTrue(channels.contains("onUnsubscribe = { unsubscribeTarget = ch }"))
        assertTrue(channels.contains("onRotate = { rotateTarget = ch }"))
        // 直连 ViewModel 的那两行必须已经消失，否则确认框只是一层装饰
        assertFalse(channels.contains("onUnsubscribe = { vm.leave(identity, ch.channelNo) }"))
        assertFalse(channels.contains("onRotate = { vm.rotate(identity, ch.channelNo) }"))
    }

    @Test
    fun leavingReportsLeavingNotJoining() {
        val vm = fileContaining("internal class ChannelsViewModel")
        val leave = vm.substringAfter("fun leave(").substringBefore("fun rotate(")
        assertTrue(leave.contains("_leaveDone.value = true"))
        assertFalse(leave.contains("_joinDone.value = true"))
        assertTrue(vm.contains("val leaveDone = _leaveDone.asStateFlow()"))
        val channels = fileContaining("internal fun ChannelListRow(")
        assertTrue(channels.contains("R.string.channel_unsubscribe_done"))
    }

    @Test
    fun conversationClearSaysTheServerDeletesToo() {
        val strings = File("src/main/res/values/strings.xml").takeIf { it.isFile }
            ?: File("app/src/main/res/values/strings.xml")
        val xml = strings.readText()
        assertTrue(xml.contains("服务端同步删除并同步到其他设备"))
        assertFalse(xml.contains("服务端仍保留历史"))
    }

    @Test
    fun destructiveSettingsDialogsUseTheSharedComponent() {
        val settings = fileContaining("internal fun SettingsConnectPage(")
        listOf("change_server_desc", "device_revoke_desc", "recovery_code_rotate_desc",
            "data_clear_confirm", "data_clear_media_confirm").forEach {
            assertTrue("SettingsScreens 缺 $it 的确认", settings.contains("R.string.$it"))
        }
        assertTrue(settings.contains("DangerConfirmDialog("))
        val messages = fileContaining("internal fun ConversationMenu(")
        assertTrue(messages.contains("R.string.clear_dialog_body"))
        assertTrue(messages.contains("DangerConfirmDialog("))
    }

    private fun fileContaining(marker: String): String {
        val root = listOf(
            File("src/main/java/cn/iamplus/pushbox"),
            File("app/src/main/java/cn/iamplus/pushbox"),
        ).firstOrNull { it.isDirectory }
            ?: error("找不到 UI 源码目录（工作目录 ${File(".").absolutePath}）")
        return root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .map { it.readText() }
            .firstOrNull { it.contains(marker) }
            ?: error("找不到包含 $marker 的源码文件")
    }
}
