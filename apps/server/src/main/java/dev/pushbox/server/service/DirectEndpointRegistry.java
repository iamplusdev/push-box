package dev.pushbox.server.service;

import dev.pushbox.core.api.DeviceApi;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;

/**
 * 设备直连地址簿：只活在内存里，进程重启即清空——地址属于"这台设备这次运行"，不是身份的一部分。
 * 注册走设备签名请求，读取只随设备列表下发给同 Space 的设备；服务端不探测这些地址。
 */
@Service
public class DirectEndpointRegistry {

  private final Map<String, DeviceApi.DirectEndpoint> byDevice = new ConcurrentHashMap<>();

  public void put(String deviceId, int port, List<String> hosts) {
    byDevice.put(deviceId, new DeviceApi.DirectEndpoint(port, List.copyOf(hosts),
        System.currentTimeMillis()));
  }

  public DeviceApi.DirectEndpoint get(String deviceId) {
    return byDevice.get(deviceId);
  }

  public void remove(String deviceId) {
    byDevice.remove(deviceId);
  }
}
