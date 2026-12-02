package cn.iamplus.pushbox.data

/**
 * §7.4 会话内搜索的 bigram 倒排。
 *
 * 消息以中文为主，而 FTS 自带的 unicode61 会把一整段连续汉字切成一个 token：
 * 正文"今天天气不错"只索引出这一个长词，搜"天气"命中不了。这里自己切——
 * 连续字母/数字的每一段按 2 字滑窗切成 bigram（单字段落原样保留 1 个字），
 * 用空格拼成 FTS 的索引串（见 [gramsOf]）；查询同样切，全部 bigram 一起 AND。
 *
 * bigram 的 AND 只说明"这些两字片段都出现过"，不保证连续（"今天…天气"也会同时命中
 * "今天"和"天气"），所以倒排只用来缩小候选，命中后仍由 [SearchIndex] 的调用方
 * 在候选行上做一次 LIKE 校验——那时扫的已经不是全表。
 *
 * 单字查询不建索引：索引里只有 bigram，这类查询交给 LIKE 退回旧语义（见 [matchOf]）。
 */
internal object SearchIndex {

    /** 长正文只索引前这么多字符：一条超长邮件不该把索引表撑到正文的好几倍。 */
    private const val MAX_INDEXED_CHARS = 8192

    /** 一条消息的索引串：标题、摘要、正文都进（全文回捞后正文换了会重算）。 */
    fun gramsOf(message: MessageRow): String =
        gramsOf(listOfNotNull(message.title, message.summary, message.body).joinToString("\n"))

    /**
     * 文本 → 空格分隔的 bigram 串。大小写按字符折叠；标点、空白、emoji 都是分隔符。
     * 同一片段只留一份：索引串是给 FTS 的，重复对命中没有帮助。
     */
    fun gramsOf(text: String?): String {
        if (text.isNullOrEmpty()) return ""
        val out = LinkedHashSet<String>()
        val run = StringBuilder()
        fun flush() {
            if (run.isEmpty()) return
            if (run.length == 1) {
                out.add(run.toString())
            } else {
                for (i in 0 until run.length - 1) out.add(run.substring(i, i + 2))
            }
            run.setLength(0)
        }
        val limit = minOf(text.length, MAX_INDEXED_CHARS)
        for (i in 0 until limit) {
            val c = text[i].lowercaseChar()
            if (c.isLetterOrDigit()) run.append(c) else flush()
        }
        flush()
        return out.joinToString(" ")
    }

    /**
     * 查询 → FTS MATCH 表达式（每个片段加引号，空格即 AND）。
     * 返回 null 表示这条查询不走倒排：没有任何可索引字符，或出现单字片段——
     * 索引里没有单字 token，硬查只会得到空结果，交给 LIKE 才是旧版语义。
     */
    fun matchOf(query: String?): String? {
        val grams = gramsOf(query).split(' ').filter { it.isNotEmpty() }
        if (grams.isEmpty() || grams.any { it.length == 1 }) return null
        return grams.joinToString(" ") { "\"$it\"" }
    }
}

/**
 * 会话内搜索的 SQL：先由 messages_fts 的 bigram 倒排缩小候选，再用 LIKE 校验连续性。
 * messages_fts 不是 Room 实体（由迁移与 onCreate 回调手工建），所以只能走 RawQuery；
 * 参数顺序：channelNo、senderId、match、q×3。
 */
internal const val SEARCH_MESSAGES_SQL =
    "SELECT * FROM messages WHERE channel_no = ? AND sender_id = ? " +
        "AND msg_id IN (SELECT msg_id FROM messages_fts WHERE messages_fts MATCH ?) " +
        "AND (body LIKE '%' || ? || '%' OR summary LIKE '%' || ? || '%' " +
        "OR title LIKE '%' || ? || '%') " +
        "ORDER BY created_at ASC, seq ASC"
