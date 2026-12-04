package cn.iamplus.pushbox.ui.screens

import cn.iamplus.pushbox.data.MessageRow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessagesFlowTest {
    @Test
    fun loadingIsDistinctFromAnEmptyConversation() = runBlocking {
        val states = conversationMessages(flowOf<Long?>(null)) { flowOf(emptyList()) }.toList()
        assertEquals(2, states.size)
        assertNull(states.first().rows)
        assertEquals(emptyList<MessageRow>(), states.last().rows)
        assertNull(states.last().filterDay)
    }

    @Test
    fun switchingDayCancelsOldSubscriptionBeforePublishingItsRows() = runBlocking {
        withTimeout(5_000) {
            // 全量时间线是一条不结束的 Room 流，单日切片是一次完成的查询：
            // 切日期时必须先把旧订阅取消，否则两个日期的行会交替往同一个列表里灌。
            val inputs = Channel<Long?>(Channel.UNLIMITED)
            val states = Channel<ConversationMessages>(Channel.UNLIMITED)
            val cancelled = CompletableDeferred<Unit>()
            val job = launch {
                conversationMessages(inputs.receiveAsFlow()) { day ->
                    if (day == null) flow {
                        try {
                            emit(listOf(row("all")))
                            awaitCancellation()
                        } finally {
                            cancelled.complete(Unit)
                        }
                    } else flowOf(listOf(row("day")))
                }.collect { states.send(it) }
            }
            inputs.send(null)
            assertNull(states.receive().rows)
            assertEquals("all", states.receive().rows!!.single().msgId)
            inputs.send(5L)
            assertEquals(ConversationMessages(5L), states.receive())
            assertTrue(cancelled.isCompleted)
            assertEquals(ConversationMessages(5L, listOf(row("day"))), states.receive())
            job.cancelAndJoin()
        }
    }

    @Test
    fun switchingBackToTimelineReloadsAllRows() = runBlocking {
        val days = flow {
            emit(5L)
            yield()
            emit(null)
        }
        val states = conversationMessages(days) { day ->
            flowOf(listOf(row(day?.toString() ?: "all")))
        }.toList()
        assertEquals(ConversationMessages(null, listOf(row("all"))), states.last())
    }

    @Test
    fun closingTheScreenCancelsItsRoomSubscription() = runBlocking {
        withTimeout(5_000) {
            val subscribed = CompletableDeferred<Unit>()
            val cancelled = CompletableDeferred<Unit>()
            val job = launch(start = CoroutineStart.UNDISPATCHED) {
                conversationMessages(flowOf<Long?>(null)) {
                    flow<List<MessageRow>> {
                        try {
                            subscribed.complete(Unit)
                            awaitCancellation()
                        } finally {
                            cancelled.complete(Unit)
                        }
                    }
                }.collect {}
            }
            subscribed.await()
            job.cancelAndJoin()
            assertTrue(cancelled.isCompleted)
        }
    }

    @Test
    fun separateScreensDoNotShareDayOrRows() = runBlocking {
        val first = conversationMessages(flowOf<Long?>(3L)) {
            flowOf(listOf(row("first")))
        }.toList()
        val second = conversationMessages(flowOf<Long?>(null)) {
            flowOf(listOf(row("second")))
        }.toList()
        assertEquals(3L, first.last().filterDay)
        assertNull(second.last().filterDay)
        assertEquals("first", first.last().rows!!.single().msgId)
        assertEquals("second", second.last().rows!!.single().msgId)
    }

    private fun row(id: String) = MessageRow(
        msgId = id, seq = 1, channelNo = "channel", senderId = "sender",
        msgType = "text", title = null, summary = null, body = id, level = "info",
        linkUrl = null, mediaStatus = null, createdAt = 1,
    )
}
