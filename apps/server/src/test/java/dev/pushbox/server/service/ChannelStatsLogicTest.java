package dev.pushbox.server.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.mybatisflex.core.row.Row;
import dev.pushbox.server.config.PbProperties;
import dev.pushbox.server.repo.PbStore;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 管理台频道表的两列：设备数与近 24h 消息数。统计走单独一条聚合查询，
 * 这里锁住"并回列表"和"查不到就写 0"，不用真库。
 */
class ChannelStatsLogicTest {

  @Test
  @DisplayName("列表合并设备数与近 24h 消息数")
  void listAllMergesBothCounters() {
    PbStore store = mock(PbStore.class);
    when(store.listAllChannels()).thenReturn(List.of(channelRow("12345678", "space-a")));
    when(store.adminChannelStats(1_000L))
        .thenReturn(Map.of("12345678", statsRow("12345678", 3L, 42L)));

    List<Map<String, Object>> list = new ChannelService(store, new PbProperties()).listAll(1_000L);

    assertThat(list).hasSize(1);
    assertThat(list.get(0))
        .containsEntry("group_id", "space-a")
        .containsEntry("device_count", 3L)
        .containsEntry("messages_24h", 42L);
  }

  @Test
  @DisplayName("统计里没有这个频道时两列都回 0，而不是缺键")
  void aChannelWithoutStatsStillHasBothKeys() {
    PbStore store = mock(PbStore.class);
    when(store.listAllChannels()).thenReturn(List.of(channelRow("87654321", "space-b")));
    when(store.adminChannelStats(1_000L)).thenReturn(Map.of());

    Map<String, Object> item =
        new ChannelService(store, new PbProperties()).listAll(1_000L).get(0);

    assertThat(item)
        .containsEntry("device_count", 0L)
        .containsEntry("messages_24h", 0L);
  }

  private static Row channelRow(String channelNo, String groupId) {
    Row row = new Row();
    row.put("channel_no", channelNo);
    row.put("group_id", groupId);
    row.put("max_level", "error");
    row.put("max_images", 4);
    return row;
  }

  private static Row statsRow(String channelNo, long deviceCount, long messages24h) {
    Row row = new Row();
    row.put("channel_no", channelNo);
    row.put("device_count", deviceCount);
    row.put("messages_24h", messages24h);
    return row;
  }
}
