package dev.pushbox.server.web;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 客户端选路探活：只回身份标记，不碰库也不暴露运行信息。
 *
 * <p>客户端用它判断 IPv6 直连入口是否真的到达本服务，因此响应内容必须可识别——
 * 反向代理在 Host 不匹配时会回空 200，只看状态码会把空响应当成通则。
 */
@RestController
public class PingController {

  @GetMapping("/api/v1/ping")
  public Map<String, Object> ping() {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("ok", true);
    body.put("service", "pushbox");
    return body;
  }
}
