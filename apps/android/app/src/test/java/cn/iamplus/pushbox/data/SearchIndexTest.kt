package cn.iamplus.pushbox.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 倒排的切词规则。中文的 bigram 语义（"天气"要能在"今天天气不错"里命中、
 * "好天气"不能命中）已经在 sqlite3 上单独实测过触发器和 MATCH 的行为；
 * JVM 这里只管"切得对不对、什么时候该退回 LIKE"。
 */
class SearchIndexTest {

    @Test
    fun chineseRunsBecomeOverlappingBigrams() {
        assertEquals(setOf("今天", "天天", "天气", "气不", "不错"),
            SearchIndex.gramsOf("今天天气不错").split(' ').toSet())
    }

    @Test
    fun asciiIsLowercasedSoInfixQueriesWork() {
        assertEquals(setOf("he", "el", "ll", "lo"),
            SearchIndex.gramsOf("Hello").split(' ').toSet())
    }

    @Test
    fun singleCharacterRunsStayWhole() {
        assertEquals(setOf("a", "5"), SearchIndex.gramsOf("a 5").split(' ').toSet())
    }

    @Test
    fun punctuationSplitsRuns() {
        assertEquals(setOf("ab", "cd"), SearchIndex.gramsOf("ab，cd").split(' ').toSet())
    }

    @Test
    fun duplicateGramsAreIndexedOnce() {
        assertEquals(listOf("aa"), SearchIndex.gramsOf("aaaa").split(' '))
    }

    @Test
    fun matchQuotesEveryGramAndEscapesToLikeWhenSingleChar() {
        assertEquals("\"天气\"", SearchIndex.matchOf("天气"))
        assertEquals("\"今天\" \"天气\"", SearchIndex.matchOf("今天 天气"))
        assertNull("单字查询索引里没有 token，必须退回 LIKE", SearchIndex.matchOf("天"))
        assertNull("混了单字片段也退回 LIKE", SearchIndex.matchOf("ab c"))
        assertNull(SearchIndex.matchOf("  "))
        assertNull(SearchIndex.matchOf("%"))
        assertNull(SearchIndex.matchOf(null))
    }

    @Test
    fun messageGramsCoverTitleSummaryAndBody() {
        val row = MessageRow(
            msgId = "m1", seq = 1, channelNo = "c", senderId = "s", msgType = "text",
            title = "警告", summary = "磁盘", body = "容量不足", level = "warning",
            linkUrl = null, mediaStatus = null, createdAt = 1,
        )
        val grams = SearchIndex.gramsOf(row).split(' ').toSet()
        assertTrue(grams.contains("警告"))
        assertTrue(grams.contains("磁盘"))
        assertTrue(grams.contains("容量"))
    }
}

/**
 * 索引的落地一半是 SQL（Room 看不到 messages_fts，只能 RawQuery），JVM 里跑不了；
 * 这里钉住四处接缝：迁移与 onCreate 共用同一份建表 SQL、查询先 MATCH 后 LIKE、
 * 写入路径都算出索引串、单字查询确实回退到 LIKE。
 */
class SearchIndexSourceTest {

    private fun sourceOf(relative: String): String =
        listOf(File(relative), File("app", relative)).firstOrNull { it.isFile }?.readText()
            ?: error("找不到 $relative（工作目录 ${File(".").absolutePath}）")

    private val app = sourceOf("src/main/java/cn/iamplus/pushbox/App.kt")
    private val db = sourceOf("src/main/java/cn/iamplus/pushbox/data/PushBoxDatabase.kt")
    private val vm = sourceOf("src/main/java/cn/iamplus/pushbox/ui/screens/MessagesViewModel.kt")

    @Test
    fun migrationAndFreshInstallShareOneCreationPath() {
        assertTrue(app.contains("messages_fts USING fts4("))
        assertTrue(app.contains("notindexed=msg_id"))
        assertTrue(app.contains("tokenize=unicode61"))
        assertTrue("新装库也要建倒排表", app.contains("override fun onCreate(db: SupportSQLiteDatabase)"))
        assertTrue(app.contains("MIGRATION_7_8"))
        assertTrue(db.contains("version = 8"))
    }

    @Test
    fun searchPrefersTheIndexAndVerifiesWithLike() {
        assertTrue("搜索 SQL 必须先 MATCH",
            db.contains("@RawQuery(observedEntities = [MessageRow::class])"))
        assertTrue("MATCH 与 LIKE 校验必须在同一条 SQL 里",
            SEARCH_MESSAGES_SQL.contains("messages_fts MATCH ?") &&
                SEARCH_MESSAGES_SQL.contains("body LIKE '%' || ? || '%'") &&
                SEARCH_MESSAGES_SQL.contains("ORDER BY created_at ASC, seq ASC"))
        assertTrue(vm.contains("SearchIndex.matchOf(q)"))
        assertTrue("拿不到 MATCH 表达式时退回 LIKE", vm.contains("app.dao.messagesFlow(channelNo, senderId, q)"))
        assertTrue(vm.contains("app.dao.messagesSearch("))
    }

    @Test
    fun writePathsKeepTheIndexInSync() {
        assertTrue("入库时算索引串", db.contains("searchGrams = SearchIndex.gramsOf(message)"))
        assertTrue("全文回捞后重算索引串", db.contains("search_grams = :grams"))
        assertTrue(app.contains("backfillSearchIndex()"))
    }
}
