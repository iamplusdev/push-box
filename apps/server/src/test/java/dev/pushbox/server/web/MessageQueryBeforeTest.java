package dev.pushbox.server.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.mybatisflex.core.row.Row;
import dev.pushbox.core.api.HistoryPage;
import dev.pushbox.server.push.FrameAssembler;
import dev.pushbox.server.push.PushRegistry;
import dev.pushbox.server.repo.PbStore;
import dev.pushbox.server.service.ChannelService;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * 7 天窗口滚到顶那条向上补历史（§5.2 {@code GET /api/v1/messages/before}）：
 * 游标必填、多取一条判 has_more、回给客户端的顺序是正序——这三条错了，界面上分别是
 * "翻到顶什么也没有""永远还有下一页""整页历史倒着贴上去"。
 */
class MessageQueryBeforeTest {

  private final PbStore store = mock(PbStore.class);
  private final DeviceGuard guard = mock(DeviceGuard.class);
  private final ChannelService channels = mock(ChannelService.class);
  private final MessageQueryController controller = new MessageQueryController(store, guard,
      new FrameAssembler(store), mock(PushRegistry.class), channels);

  private final MockHttpServletRequest http = new MockHttpServletRequest();

  /** seal 在真机上要 X25519 密钥对，而这一层要断的是"封进去的那份页长什么样"，所以桩里把 payload 留一手。 */
  private Object payload;

  @Test
  @DisplayName("① before_seq 缺省或非正：400，一个库都不查")
  void refusesAMissingCursor() {
    ApiException missing = catchThrowableOfType(() -> controller.before(http, 0L, null, null, 20),
        ApiException.class);
    ApiException negative = catchThrowableOfType(() -> controller.before(http, -3, null, null, 20),
        ApiException.class);

    assertThat(missing.status()).isEqualTo(400);
    assertThat(missing.toError().error()).isEqualTo("invalid_param");
    assertThat(negative.status()).isEqualTo(400);
    verify(store, never()).listMessagesBefore(any(), anyLong(), any(), any(), anyInt(), any());
  }

  @Test
  @DisplayName("② 多取一条判 has_more；回客户端的是离游标最近的 limit 条，且按时间正序")
  void returnsTheNearestPageInChronologicalOrder() {
    authenticate(Set.of("CH1"));
    when(store.listMessagesBefore("grp_1", 106L, "CH1", "bot", 11, Set.of("CH1")))
        .thenReturn(descending(105, 11));
    when(store.latestSeq()).thenReturn(999L);

    controller.before(http, 106L, " CH1 ", "bot ", 10);
    HistoryPage page = (HistoryPage) payload;

    // 105..95 里最老的这条被多取出来当"还有下一页"的证据，不交给客户端
    assertThat(page.hasMore()).isTrue();
    assertThat(page.messages()).hasSize(10);
    assertThat(page.messages().stream().map(HistoryPage.HistoryItem::seq))
        .containsExactly(96L, 97L, 98L, 99L, 100L, 101L, 102L, 103L, 104L, 105L);
    assertThat(page.latestSeq()).isEqualTo(999L);
    // 这一条路补的是"能画出来的旧消息"，没有 tombstone 语义
    assertThat(page.tombstones()).isEmpty();
  }

  @Test
  @DisplayName("③ 正好取完最后一页：has_more=false，客户端才知道到头了")
  void theLastPageSaysThereIsNothingAbove() {
    authenticate(Set.of("CH1"));
    when(store.listMessagesBefore(any(), anyLong(), any(), any(), anyInt(), any()))
        .thenReturn(descending(105, 10));
    when(store.latestSeq()).thenReturn(999L);

    controller.before(http, 106L, "CH1", "bot", 10);
    HistoryPage page = (HistoryPage) payload;

    assertThat(page.hasMore()).isFalse();
    assertThat(page.messages()).hasSize(10);
    assertThat(page.messages().get(0).seq()).isEqualTo(96L);
  }

  @Test
  @DisplayName("④ 空白频道/发送者当没传：不限会话的补历史不该被一个空串收窄成空结果")
  void blankFiltersMeanNoNarrowing() {
    authenticate(null);
    when(store.listMessagesBefore(eq("grp_1"), eq(106L), isNull(), isNull(), eq(21), isNull()))
        .thenReturn(List.of());
    when(store.latestSeq()).thenReturn(999L);

    controller.before(http, 106L, "   ", "", 20);

    verify(store).listMessagesBefore("grp_1", 106L, null, null, 21, null);
  }

  @Test
  @DisplayName("⑤ 设备开了只收已接入：补历史同样按订阅范围收窄")
  void honorsTheSubscriptionScope() {
    authenticate(Set.of("CH1"));
    when(store.listMessagesBefore("grp_1", 50L, null, null, 6, Set.of("CH1")))
        .thenReturn(List.of());
    when(store.latestSeq()).thenReturn(60L);

    controller.before(http, 50L, null, null, 5);

    verify(channels).readScope(any());
  }

  private void authenticate(Set<String> scope) {
    when(guard.require(http, null)).thenReturn(new DeviceGuard.Authenticated(new Row(), "grp_1",
        "dev_1"));
    when(guard.seal(any(), any())).thenAnswer(invocation -> {
      payload = invocation.getArgument(1);
      return java.util.Map.of("ok", true);
    });
    when(channels.readScope(any())).thenReturn(scope);
  }

  /** 与 {@code ORDER BY seq DESC LIMIT n} 过来的行同序：从游标往下一条一条排。 */
  private static List<Row> descending(long fromExclusive, int count) {
    List<Row> rows = new ArrayList<>(count);
    for (long seq = fromExclusive; rows.size() < count; seq--) {
      Row row = new Row();
      row.set("seq", seq);
      row.set("msg_id", "m_" + seq);
      row.set("channel_no", "CH1");
      row.set("sender_id", "bot");
      row.set("msg_type", "text");
      row.set("body", "历史 " + seq);
      row.set("summary", "历史 " + seq);
      row.set("level", "info");
      row.set("media_status", "none");
      row.set("created_at", seq * 1000);
      rows.add(row);
    }
    return rows;
  }
}
