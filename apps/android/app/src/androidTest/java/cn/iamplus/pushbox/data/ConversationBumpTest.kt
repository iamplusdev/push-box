package cn.iamplus.pushbox.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 会话行的"先 UPDATE、0 行命中再补插"必须与原 UPSERT 同语义：新行带未读与序，
 * 老行累加未读但保留置顶/静音/锁屏私密与本地改名，旧帧不回退 last_seq。
 * 原 UPSERT 在 Android 8–10 的 SQLite 上编不过，这条用例就是在 API 29 模拟器上真跑一遍。
 */
@RunWith(AndroidJUnit4::class)
class ConversationBumpTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(context, PushBoxDatabase::class.java).build()
    private val dao = db.dao()

    @After
    fun tearDown() = db.close()

    @Test
    fun firstMessageCreatesTheRowAndTheSecondBumpsIt() = runBlocking {
        dao.bumpConversation(CHANNEL, SENDER, "阿青", 5, 1_000, "第一句", unreadDelta = 1)
        val first = row()
        assertEquals(1, first.unreadCount)
        assertEquals(5L, first.lastSeq)
        assertEquals(1_000L, first.lastMsgAt)
        assertEquals("第一句", first.lastSummary)

        dao.bumpConversation(CHANNEL, SENDER, "阿青", 7, 2_000, "第二句", unreadDelta = 1)
        val second = row()
        assertEquals(2, second.unreadCount)
        assertEquals(7L, second.lastSeq)
        assertEquals("第二句", second.lastSummary)
    }

    @Test
    fun aReadMessageCreatesTheRowWithoutABadge() = runBlocking {
        dao.bumpConversation(CHANNEL, SENDER, "阿青", 3, 500, "正开着会话", unreadDelta = 0)
        val row = row()
        assertEquals(0, row.unreadCount)
        assertEquals(3L, row.lastSeq)
    }

    @Test
    fun outOfOrderFramesKeepTheLargestSeqAndTheLocalFlags() = runBlocking {
        dao.insertConversation(ConversationRow(channelNo = CHANNEL, senderId = SENDER, name = "阿青",
            customName = "我自己起的", pinned = true, muted = true, lockPrivate = true))

        dao.bumpConversation(CHANNEL, SENDER, "服务端新名字", 9, 3_000, "第九句", unreadDelta = 1)
        // 补发帧总是后到：未读照加，但 last_seq 不往回走；摘要与时间沿用原 UPSERT 的覆盖语义
        dao.bumpConversation(CHANNEL, SENDER, "服务端新名字", 4, 1_500, "旧帧", unreadDelta = 1)

        val row = row()
        assertEquals(9L, row.lastSeq)
        assertEquals(2, row.unreadCount)
        assertEquals("服务端新名字", row.name)
        assertEquals("我自己起的", row.customName)
        assertEquals("旧帧", row.lastSummary)
        assertTrue(row.pinned)
        assertTrue(row.muted)
        assertTrue(row.lockPrivate)
    }

    private suspend fun row(): ConversationRow =
        dao.conversation(CHANNEL, SENDER) ?: error("会话行应当已存在")

    private companion object {
        const val CHANNEL = "99999991"
        const val SENDER = "bump-测试"
    }
}
