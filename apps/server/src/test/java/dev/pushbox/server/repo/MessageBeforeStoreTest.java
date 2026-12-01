package dev.pushbox.server.repo;

import static org.assertj.core.api.Assertions.assertThat;

import com.mybatisflex.core.row.Db;
import com.mybatisflex.core.row.Row;
import dev.pushbox.core.id.Ulid;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * §5.2 向上补历史的落库语义：seq 倒序取最近一页、频道与发送者收窄进 SQL、墓碑与别的组不混进来。
 * 这几条只有真 MySQL 测得出来（DESC LIMIT 与多条件 WHERE 的组合），本地无库时整类跳过。
 */
@EnabledIf("dev.pushbox.server.test.TestConfig#databaseReady")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MessageBeforeStoreTest {

  private static final String CHANNEL = "CNVBEF01";
  private static final String OTHER_CHANNEL = "CNVBEF02";
  private static final String GROUP = "cnvbefore-group";
  private static final String OTHER_GROUP = "cnvbefore-other";
  private static final String SENDER = "bot-a";
  private static final String OTHER_SENDER = "bot-b";

  @Autowired
  private PbStore store;

  private final List<String> ids = new ArrayList<>();

  @AfterEach
  void cleanUp() {
    Db.updateBySql("DELETE FROM messages WHERE group_id IN (?, ?)", GROUP, OTHER_GROUP);
    ids.clear();
  }

  @Test
  @DisplayName("① 倒序取离游标最近的 limit 条；频道、发送者、分组三个方向都没被顺手带进来")
  void returnsTheNearestRowsOfOneConversation() {
    String a = message(CHANNEL, SENDER, GROUP, "历史 甲");
    String b = message(CHANNEL, SENDER, GROUP, "历史 乙");
    String c = message(CHANNEL, SENDER, GROUP, "历史 丙");
    message(CHANNEL, OTHER_SENDER, GROUP, "别人的会话");
    message(OTHER_CHANNEL, SENDER, GROUP, "别的频道");
    message(CHANNEL, SENDER, OTHER_GROUP, "别的分组");

    long cursor = seqOf(c) + 1;
    List<Row> page = store.listMessagesBefore(GROUP, cursor, CHANNEL, SENDER, 2, null);

    assertThat(page).hasSize(2);
    assertThat(page).extracting(row -> row.getString("msg_id")).containsExactly(c, b);
    assertThat(page.get(0).getLong("seq")).isGreaterThan(page.get(1).getLong("seq"));

    List<Row> all = store.listMessagesBefore(GROUP, cursor, CHANNEL, SENDER, 10, null);
    assertThat(all).extracting(row -> row.getString("msg_id")).containsExactly(c, b, a);
  }

  @Test
  @DisplayName("② 游标是开区间：seq 等于游标的那条不重复回来，再往前翻不会原地打转")
  void theCursorItselfIsExcluded() {
    String a = message(CHANNEL, SENDER, GROUP, "历史 甲");
    String b = message(CHANNEL, SENDER, GROUP, "历史 乙");

    long cursor = seqOf(b);
    List<Row> page = store.listMessagesBefore(GROUP, cursor, CHANNEL, SENDER, 10, null);

    assertThat(page).extracting(row -> row.getString("msg_id")).containsExactly(a);
  }

  @Test
  @DisplayName("③ 墓碑不进补历史：这一条路要的是能画出来的旧消息，不是让别的端也删掉")
  void tombstonesAreNotHistory() {
    String gone = message(CHANNEL, SENDER, GROUP, "已删除");
    String live = message(CHANNEL, SENDER, GROUP, "还在");
    store.tombstoneMessage(gone, GROUP, System.currentTimeMillis());

    List<Row> page = store.listMessagesBefore(GROUP, Long.MAX_VALUE, CHANNEL, SENDER, 10, null);

    assertThat(page).extracting(row -> row.getString("msg_id")).containsExactly(live);
  }

  @Test
  @DisplayName("④ 订阅范围照旧生效：空集合一条不给，含本频道的集合照常回")
  void honorsTheReadScope() {
    String a = message(CHANNEL, SENDER, GROUP, "历史 甲");
    long cursor = Long.MAX_VALUE;

    assertThat(store.listMessagesBefore(GROUP, cursor, null, null, 10, java.util.Set.of()))
        .isEmpty();
    assertThat(store.listMessagesBefore(GROUP, cursor, null, null, 10, java.util.Set.of(CHANNEL)))
        .extracting(row -> row.getString("msg_id")).contains(a);
  }

  private long seqOf(String msgId) {
    Row row = Db.selectOneBySql("SELECT seq FROM messages WHERE msg_id = ?", msgId);
    assertThat(row).isNotNull();
    return row.getLong("seq");
  }

  private String message(String channelNo, String senderId, String groupId, String body) {
    String msgId = Ulid.next();
    store.insertMessage(msgId, channelNo, groupId, senderId, "text", null, body, body, null, "info",
        "none", System.currentTimeMillis(), null);
    ids.add(msgId);
    return msgId;
  }
}
