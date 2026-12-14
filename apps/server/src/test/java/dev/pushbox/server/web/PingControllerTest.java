package dev.pushbox.server.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 客户端选路探活：响应必须能被识别，否则反代 Host 不匹配回的空 200 会被误当成直连可用。 */
class PingControllerTest {

  @Test
  @DisplayName("① 只回身份标记 ok/service，不带运行信息")
  void returnsIdentityMarkerOnly() {
    Map<String, Object> body = new PingController().ping();

    assertThat(body).containsOnlyKeys("ok", "service");
    assertThat(body).containsEntry("ok", true).containsEntry("service", "pushbox");
  }
}
