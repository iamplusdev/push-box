package cn.iamplus.pushbox.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.iamplus.pushbox.App
import cn.iamplus.pushbox.net.UpdateMirrors
import cn.iamplus.pushbox.net.UpdateNetwork
import cn.iamplus.pushbox.ui.screens.SettingsViewModel
import cn.iamplus.pushbox.ui.screens.UpdateControls
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 更新源那一块的插桩回归：真机上真的把镜像表渲染出来，并走一遍"添加 / 删除 / 恢复默认 / 模板校验"。
 * 不点"测速"（那会真的出网），测速的判定在 JVM 用例 [cn.iamplus.pushbox.net.UpdateApiSourcesTest]。
 */
@RunWith(AndroidJUnit4::class)
class UpdateMirrorsUiTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var app: App
    private lateinit var vm: SettingsViewModel

    @Before
    fun setUp() {
        app = App.get(ApplicationProvider.getApplicationContext())
        // 每条用例都从"直连 + 内置六条"起步；内存先改，界面立刻跟上
        app.setUpdateNetwork(UpdateNetwork())
        vm = SettingsViewModel(app)
        val context = ApplicationProvider.getApplicationContext<App>()
        compose.setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                    UpdateControls(context, app, vm)
                }
            }
        }
    }

    @Test
    fun theBuiltInMirrorsAndTheDirectSwitchAreOnThePage() {
        compose.onNodeWithText("允许直连 GitHub").assertIsDisplayed()
        for (name in listOf("gh-proxy.com", "ghfast.top", "ghproxy.net", "bgithub.xyz",
            "gitclone.com", "github.akams.cn")) {
            compose.onNodeWithText(name).assertExists()
        }
        // 两条默认禁用的镜像各有一行"未启用"，其余四条是"未测速"
        compose.onAllNodesWithText("未启用").assertCountEquals(2)
        compose.onAllNodesWithText("未测速").assertCountEquals(4)
    }

    @Test
    fun addingAMirrorGoesThroughTheTable() {
        compose.onNodeWithText("添加").performClick()
        compose.onNodeWithText("添加镜像").assertExists()

        compose.onAllNodes(hasSetTextAction())[0].performTextReplacement("我的镜像")
        compose.onAllNodes(hasSetTextAction())[1]
            .performTextReplacement("https://mirror.example/{url}")
        compose.onNodeWithText("保存").performClick()

        compose.onNodeWithText("我的镜像").assertExists()
        compose.onNodeWithText("https://mirror.example/{url}").assertExists()
    }

    @Test
    fun anInvalidTemplateShowsTheReasonAndBlocksSaving() {
        compose.onNodeWithText("添加").performClick()
        compose.onAllNodes(hasSetTextAction())[1].performTextReplacement("ftp://no-placeholder.example/")

        compose.onNodeWithText("模板里要有一个 {url} 或 {path}").assertExists()
        compose.onNodeWithText("保存").assertIsNotEnabled()
    }

    @Test
    fun deletingAndResettingKeepTheListInSync() {
        // 删掉第一条（gh-proxy）……
        compose.onAllNodesWithText("删除")[0].performClick()
        compose.onNodeWithText("https://gh-proxy.com/{url}").assertDoesNotExist()

        // ……再"恢复默认"把六条找回来
        compose.onNodeWithText("恢复默认").performClick()
        compose.onNodeWithText("https://gh-proxy.com/{url}").assertExists()
        compose.onAllNodesWithText("删除").assertCountEquals(UpdateMirrors.DEFAULTS.size)

        // 表和内存里的设置是同一份：界面上的恢复也写回了 App 的当前状态
        assertEquals(UpdateMirrors.DEFAULTS, app.updateNetwork.value.mirrors)
    }
}
