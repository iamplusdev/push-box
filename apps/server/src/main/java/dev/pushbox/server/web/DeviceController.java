package dev.pushbox.server.web;

import com.mybatisflex.core.row.Row;
import dev.pushbox.core.api.DeviceApi;
import dev.pushbox.core.id.Ulid;
import dev.pushbox.core.protocol.Frames;
import dev.pushbox.server.push.PushRegistry;
import dev.pushbox.server.repo.PbStore;
import dev.pushbox.server.service.ConfigNotifier;
import dev.pushbox.server.service.DeviceService;
import dev.pushbox.server.service.DirectEndpointRegistry;
import dev.pushbox.server.service.ServerKeys;
import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** §5.2 设备注册与恢复码加入；register/join 是开放接口（受 IP 限流），其余要设备签名。 */
@RestController
@RequestMapping("/api/v1/devices")
public class DeviceController {

  private static final int DIRECT_BODY_LIMIT = 8 * 1024;
  private static final int DM_BODY_LIMIT = 64 * 1024;
  private static final int MAX_TEXT_BYTES = 16 * 1024;
  private static final int MAX_HOSTS = 16;
  private static final long MAX_FILE_BYTES = 100L * 1024 * 1024 * 1024;
  private static final Pattern SHA256 = Pattern.compile("[0-9a-fA-F]{64}");
  private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");

  private final DeviceService devices;
  private final DeviceGuard guard;
  private final ServerKeys keys;
  private final PushRegistry registry;
  private final ConfigNotifier config;
  private final DirectEndpointRegistry direct;
  private final PbStore store;

  public DeviceController(DeviceService devices, DeviceGuard guard, ServerKeys keys,
      PushRegistry registry, ConfigNotifier config, DirectEndpointRegistry direct, PbStore store) {
    this.devices = devices;
    this.guard = guard;
    this.keys = keys;
    this.registry = registry;
    this.config = config;
    this.direct = direct;
    this.store = store;
  }

  /** 通用请求验证：IP 限流 + 大小限制（8KB），防止 OOM DoS。 */
  private <T> T validateAndParse(byte[] body, Class<T> type, HttpServletRequest http) {
    if (!guard.ipAllowed(http)) {
      throw ApiException.rateLimited(60);
    }
    if (body == null || body.length > 8192) {
      throw ApiException.invalidParam("请求体过大");
    }
    return RequestBodyJson.read(body, type);
  }

  @PostMapping("/register")
  public Map<String, Object> register(@RequestBody byte[] body, HttpServletRequest http) {
    DeviceApi.RegisterRequest request = validateAndParse(body, DeviceApi.RegisterRequest.class, http);
    return sealed(devices.register(request));
  }

  @PostMapping("/join")
  public Map<String, Object> join(@RequestBody byte[] body, HttpServletRequest http) {
    DeviceApi.JoinRequest request = validateAndParse(body, DeviceApi.JoinRequest.class, http);
    return sealed(devices.join(request));
  }

  @GetMapping
  public Map<String, Object> list(HttpServletRequest http) {
    DeviceGuard.Authenticated auth = guard.require(http, null);
    return guard.seal(auth.device(), devices.list(auth.groupId(), auth.deviceId()));
  }

  @DeleteMapping("/{deviceId}")
  public Map<String, Object> revoke(@PathVariable String deviceId, HttpServletRequest http) {
    DeviceGuard.Authenticated auth = guard.require(http, null);
    devices.revoke(auth.groupId(), deviceId);
    // 吊销即时生效：token 已作废，在线连接直接踢掉
    PushRegistry.Session session = registry.find(deviceId);
    if (session != null) {
      registry.close(session, "device_revoked");
    }
    // 其余在线端要即刻知道名单少了谁，不然"设备列表"要等下次进设置页才对得上
    config.device(auth.groupId(), Frames.R_DEVICE_REVOKED, deviceId);
    return guard.seal(auth.device(), Map.of("ok", true, "device_id", deviceId));
  }

  /** §14 恢复码轮换：旧码立即失效，新码仅此次返回明文。 */
  @PostMapping("/rotate-recovery-code")
  public Map<String, Object> rotateRecoveryCode(HttpServletRequest http) {
    DeviceGuard.Authenticated auth = guard.require(http, null);
    String newCode = devices.rotateRecoveryCode(auth.groupId());
    // 旧码作废这件事，同组其他端只有被通知才不会继续展示一个已经失效的恢复码
    config.group(auth.groupId(), Frames.R_RECOVERY_CODE_ROTATED);
    return guard.seal(auth.device(), Map.of("ok", true, "recovery_code", newCode));
  }

  // ---------- 同 Space 设备发现 / 单聊 ----------

  public record DirectRequest(int port, List<String> hosts) {}

  public record FilePayload(String name, Long size, String mime, String sha256) {}

  public record SendRequest(String kind, String body, FilePayload file) {}

  public record FileStatusRequest(String status) {}

  /**
   * 直连监听地址上报：客户端绑定本地端口后把候选地址交给服务端，同 Space 的其他设备
   * 在设备列表里拿到它。签名请求保证地址确实由这台设备登记；服务端不做连通性探测。
   */
  @PostMapping("/direct")
  public Map<String, Object> registerDirect(@RequestBody byte[] body, HttpServletRequest http) {
    requireBodySize(body, DIRECT_BODY_LIMIT);
    DeviceGuard.Authenticated auth = guard.require(http, body);
    DirectRequest request = RequestBodyJson.read(body, DirectRequest.class);
    if (request.port() <= 0 || request.port() > 65535) {
      throw ApiException.invalidParam("port 必须在 1..65535");
    }
    List<String> hosts = new ArrayList<>();
    if (request.hosts() != null) {
      for (String raw : request.hosts()) {
        String host = raw == null ? "" : raw.trim();
        if (host.isEmpty()) continue;
        if (!isLiteralHost(host)) {
          throw ApiException.invalidParam("hosts 只接受 IPv4/IPv6 字面地址");
        }
        if (!hosts.contains(host)) hosts.add(host);
        if (hosts.size() >= MAX_HOSTS) break;
      }
    }
    if (hosts.isEmpty()) {
      throw ApiException.invalidParam("hosts 不能为空");
    }
    direct.put(auth.deviceId(), request.port(), hosts);
    return guard.seal(auth.device(), Map.of("ok", true, "port", request.port(), "hosts", hosts));
  }

  @GetMapping("/{deviceId}/messages")
  public Map<String, Object> history(@PathVariable String deviceId, HttpServletRequest http,
      @RequestParam(name = "after_seq", defaultValue = "0") long afterSeq,
      @RequestParam(name = "limit", defaultValue = "200") int limit) {
    DeviceGuard.Authenticated auth = guard.require(http, null);
    requirePeer(auth, deviceId, false);
    int cap = Math.max(1, Math.min(limit, 200));
    List<Row> rows = store.listDeviceMessages(auth.groupId(), auth.deviceId(), deviceId,
        Math.max(0L, afterSeq), cap);
    List<Frames.DeviceMessage> messages = new ArrayList<>();
    for (Row row : rows) messages.add(toFrame(row));
    Map<String, Object> resp = new LinkedHashMap<>();
    resp.put("ok", true);
    resp.put("messages", messages);
    resp.put("latest_seq", store.latestDeviceMessageSeq(auth.groupId(), auth.deviceId(), deviceId));
    return guard.seal(auth.device(), resp);
  }

  /**
   * 单聊消息落库并即时推给对方。文件只登记元数据：bytes 走设备间直连，服务端既不中转也不兜底。
   * delivered=false 表示对方当前离线，对方上线后打开会话会从历史里补到这条。
   */
  @PostMapping("/{deviceId}/messages")
  public Map<String, Object> send(@PathVariable String deviceId, HttpServletRequest http,
      @RequestBody byte[] body) {
    requireBodySize(body, DM_BODY_LIMIT);
    DeviceGuard.Authenticated auth = guard.require(http, body);
    requirePeer(auth, deviceId, true);
    SendRequest request = RequestBodyJson.read(body, SendRequest.class);
    String kind = request.kind() == null ? "text" : request.kind().trim().toLowerCase();
    String text = request.body();
    String fileName = null;
    Long fileSize = null;
    String fileMime = null;
    String fileSha = null;
    String fileStatus = "none";
    if ("text".equals(kind)) {
      if (text == null || text.isBlank()) {
        throw ApiException.invalidParam("文字消息不能为空");
      }
      if (text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_TEXT_BYTES) {
        throw ApiException.invalidParam("文字消息过长");
      }
      text = text.trim();
    } else if ("file".equals(kind)) {
      FilePayload file = request.file();
      if (file == null) throw ApiException.invalidParam("文件消息缺少 file");
      fileName = sanitizeFileName(file.name());
      fileSize = file.size();
      if (fileSize == null || fileSize < 0 || fileSize > MAX_FILE_BYTES) {
        throw ApiException.invalidParam("file.size 越界");
      }
      fileMime = trimTo(file.mime(), 128);
      if (file.sha256() == null || !SHA256.matcher(file.sha256()).matches()) {
        throw ApiException.invalidParam("file.sha256 必须是 64 位十六进制");
      }
      fileSha = file.sha256().toLowerCase();
      fileStatus = "pending";
      text = text == null || text.isBlank() ? null : text.trim();
    } else {
      throw ApiException.invalidParam("kind 只支持 text/file");
    }

    String msgId = "dm_" + Ulid.next();
    long now = System.currentTimeMillis();
    store.insertDeviceMessage(msgId, auth.groupId(), auth.deviceId(), deviceId, kind, text,
        fileName, fileSize, fileMime, fileSha, fileStatus, now);
    Row row = store.findDeviceMessage(auth.groupId(), msgId);
    if (row == null) throw ApiException.invalidParam("消息写入失败");
    Frames.DeviceMessage frame = toFrame(row);
    PushRegistry.Session recipient = registry.find(deviceId);
    boolean delivered = recipient != null && registry.send(recipient, frame);
    Map<String, Object> resp = new LinkedHashMap<>();
    resp.put("ok", true);
    resp.put("message", frame);
    resp.put("delivered", delivered);
    return guard.seal(auth.device(), resp);
  }

  /** 文件直连的终态回写：发送端在传完/放弃后更新，接收端在线时收到同一条消息的更新帧。 */
  @PostMapping("/{deviceId}/messages/{msgId}/file-status")
  public Map<String, Object> fileStatus(@PathVariable String deviceId, @PathVariable String msgId,
      HttpServletRequest http, @RequestBody byte[] body) {
    requireBodySize(body, 4096);
    DeviceGuard.Authenticated auth = guard.require(http, body);
    requirePeer(auth, deviceId, true);
    FileStatusRequest request = RequestBodyJson.read(body, FileStatusRequest.class);
    String status = request.status() == null ? "" : request.status().trim().toLowerCase();
    if (!status.equals("pending") && !status.equals("sent") && !status.equals("failed")) {
      throw ApiException.invalidParam("status 只支持 pending/sent/failed");
    }
    int updated = store.updateDeviceMessageFileStatus(auth.groupId(), msgId, auth.deviceId(), status);
    if (updated == 0) throw ApiException.notFound("message");
    Row row = store.findDeviceMessage(auth.groupId(), msgId);
    Frames.DeviceMessage frame = toFrame(row);
    PushRegistry.Session recipient = registry.find(deviceId);
    if (recipient != null) registry.send(recipient, frame);
    return guard.seal(auth.device(), Map.of("ok", true, "message", frame));
  }

  private void requirePeer(DeviceGuard.Authenticated auth, String deviceId, boolean mustBeActive) {
    Row peer = devices.byId(deviceId);
    if (peer == null || !auth.groupId().equals(peer.getString("group_id"))) {
      throw ApiException.notFound("device");
    }
    if (auth.deviceId().equals(deviceId)) {
      throw ApiException.invalidParam("不能给自己发设备消息");
    }
    if (mustBeActive && peer.getLong("revoked_at") != null) {
      throw ApiException.invalidParam("设备已吊销");
    }
  }

  private static Frames.DeviceMessage toFrame(Row row) {
    return Frames.DeviceMessage.of(row.getLong("seq"), row.getString("msg_id"),
        row.getString("from_device"), row.getString("to_device"), row.getString("kind"),
        row.getString("body"), row.getString("file_name"), row.getLong("file_size"),
        row.getString("file_mime"), row.getString("file_sha256"), row.getString("file_status"),
        row.getLong("created_at"));
  }

  private static void requireBodySize(byte[] body, int max) {
    if (body == null || body.length == 0) {
      throw ApiException.invalidParam("请求体不能为空");
    }
    if (body.length > max) {
      throw ApiException.invalidParam("请求体过大");
    }
  }

  private static String sanitizeFileName(String raw) {
    String name = raw == null ? "" : raw.trim();
    if (name.isEmpty()) throw ApiException.invalidParam("file.name 不能为空");
    name = name.replace('\\', '/');
    int slash = name.lastIndexOf('/');
    if (slash >= 0) name = name.substring(slash + 1);
    name = name.replaceAll("[\\p{Cntrl}]", "");
    if (name.isEmpty() || name.equals(".") || name.equals("..")) {
      throw ApiException.invalidParam("file.name 不合法");
    }
    return trimTo(name, 255);
  }

  private static String trimTo(String value, int max) {
    if (value == null) return null;
    String trimmed = value.trim();
    return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
  }

  /** 只接受字面地址：带冒号按 IPv6 解析，点分四段按 IPv4 校验。不收主机名，避免服务端做 DNS。 */
  private static boolean isLiteralHost(String host) {
    if (host.length() > 64) return false;
    try {
      if (host.indexOf(':') >= 0) {
        if (!host.matches("[0-9a-fA-F:.]+")) return false;
        InetAddress.getByName(host);
        return true;
      }
      if (!IPV4.matcher(host).matches()) return false;
      for (String part : host.split("\\.")) {
        if (Integer.parseInt(part) > 255) return false;
      }
      InetAddress.getByName(host);
      return true;
    } catch (Exception e) {
      return false;
    }
  }

  /** token 与恢复码等价于账号口令，所以连 register/join 的响应也走 §4.3 密封盒。 */
  private Map<String, Object> sealed(DeviceService.Registration r) {
    DeviceApi.RegisterResponse response = new DeviceApi.RegisterResponse(r.deviceId(), r.groupId(),
        r.token(), r.recoveryCode(), keys.fingerprint());
    return guard.seal(devices.byId(r.deviceId()), response);
  }
}
