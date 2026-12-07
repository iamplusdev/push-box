package dev.pushbox.server.media;

import static org.assertj.core.api.Assertions.assertThat;

import com.mybatisflex.core.row.Db;
import com.mybatisflex.core.row.Row;
import dev.pushbox.core.crypto.B64;
import dev.pushbox.core.crypto.Ed25519;
import dev.pushbox.core.crypto.Hashes;
import dev.pushbox.core.crypto.SignatureTargets;
import dev.pushbox.core.crypto.X25519;
import dev.pushbox.core.id.Ulid;
import dev.pushbox.server.config.PbProperties;
import dev.pushbox.server.repo.PbStore;
import dev.pushbox.server.service.AbuseControlService;
import dev.pushbox.server.web.MediaController;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * §4.5 头像复用的复核：第三方图床的 URL 常年不变、内容却会换，只按"来源没变"复用会让头像永远停在
 * 第一张。这里验三件事：复核窗口内不出网；窗口过了重抓、内容没变只推核对时间；内容变了才覆盖写。
 * 顺带验读接口的 ETag：库里记着 sha256，客户端带着 If-None-Match 回来就不必再取字节。
 *
 * <p>门是 {@code databaseReady}：抓取走注入的 transport，对象走 {@link MediaObjects} 的本地目录，
 * 整条链路不出网，开发机上也照跑。
 */
@EnabledIf("dev.pushbox.server.test.TestConfig#databaseReady")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AvatarRecheckTest {

  private static final String CHANNEL = "AVRCK001";
  private static final String GROUP = "avrck-group";
  private static final String SENDER = "recheck-sender";
  private static final String URL = "https://localhost/avatar.png";
  private static final byte[] PNG_1PX = Base64.getDecoder()
      .decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");
  private static final SecureRandom RANDOM = new SecureRandom();

  @Autowired
  private PbStore store;
  @Autowired
  private MediaObjects objects;
  @Autowired
  private AbuseControlService abuse;
  @Autowired
  private MediaController controller;

  private final List<String> keys = new ArrayList<>();
  private String deviceId;
  private String deviceToken;
  private Ed25519.KeyPair sign;

  @BeforeEach
  void seed() {
    cleanUp();
    Db.insertBySql("INSERT IGNORE INTO `groups` (group_id, group_secret_hash, created_at)"
        + " VALUES (?,?,?)", GROUP, "avrck-secret-hash", System.currentTimeMillis());
    store.insertChannel(CHANNEL, "0".repeat(64), GROUP, "头像复核测试频道", "error", 4,
        System.currentTimeMillis());
    sign = Ed25519.generate();
    X25519.KeyPair enc = X25519.generate();
    deviceId = "dev_" + Ulid.next();
    deviceToken = B64.enc(randomBytes(32));
    store.insertDevice(deviceId, GROUP, B64.enc(sign.publicKey()), B64.enc(enc.publicKey()),
        "头像复核测试机", "android", deviceToken, System.currentTimeMillis());
  }

  @AfterEach
  void cleanUp() {
    for (String key : keys) {
      objects.delete(key);
    }
    keys.clear();
    Db.updateBySql("DELETE FROM media_objects WHERE group_id = ?", GROUP);
    Db.updateBySql("DELETE FROM messages WHERE group_id = ?", GROUP);
    Db.updateBySql("DELETE FROM senders WHERE channel_no = ?", CHANNEL);
    Db.updateBySql("DELETE FROM channels WHERE channel_no = ?", CHANNEL);
    Db.updateBySql("DELETE FROM devices WHERE group_id = ?", GROUP);
    Db.updateBySql("DELETE FROM `groups` WHERE group_id = ?", GROUP);
  }

  @Test
  @DisplayName("① 首次转存记下 sha256 与核对时间；复核窗口内的同来源请求一次都不出网")
  void firstStoreRecordsFingerprintAndWindowSuppressesRefetch() {
    byte[] png = png(64, 64);
    AtomicInteger gets = new AtomicInteger();
    MediaFetchService svc = service(Duration.ofMinutes(10), gets, () -> png);
    String key = track();
    seedSender(URL);

    try {
      assertThat(svc.storeAvatar(CHANNEL, SENDER, AvatarSource.parse(URL))).isEqualTo(key);
      assertThat(gets.get()).isEqualTo(1);
      Row row = store.findSenderAvatar(CHANNEL, SENDER);
      assertThat(row.getString("avatar_sha256")).isEqualTo(Hashes.sha256Hex(png));
      assertThat(row.getLong("avatar_checked_at")).isPositive();

      assertThat(svc.storeAvatar(CHANNEL, SENDER, AvatarSource.parse(URL))).isEqualTo(key);
      assertThat(gets.get()).as("窗口内的复用不该再抓一次").isEqualTo(1);
    } finally {
      svc.shutdown();
    }
  }

  @Test
  @DisplayName("② 窗口过期但内容没变：重抓一次，只推核对时间，键与桶里字节都不动")
  void staleWindowRefetchesButUnchangedContentOnlyTouchesTimestamp() {
    byte[] png = png(64, 64);
    AtomicInteger gets = new AtomicInteger();
    MediaFetchService svc = service(Duration.ofMinutes(10), gets, () -> png);
    String key = track();
    seedSender(URL);

    try {
      assertThat(svc.storeAvatar(CHANNEL, SENDER, AvatarSource.parse(URL))).isEqualTo(key);
      byte[] before = objects.load(key, null).body();
      long checkedBefore = store.findSenderAvatar(CHANNEL, SENDER).getLong("avatar_checked_at");

      expireCheckClock();

      assertThat(svc.storeAvatar(CHANNEL, SENDER, AvatarSource.parse(URL))).isEqualTo(key);
      assertThat(gets.get()).isEqualTo(2);
      assertThat(objects.load(key, null).body()).as("内容没变就不该重写对象").isEqualTo(before);
      assertThat(store.findSenderAvatar(CHANNEL, SENDER).getLong("avatar_checked_at"))
          .isGreaterThan(checkedBefore);
    } finally {
      svc.shutdown();
    }
  }

  @Test
  @DisplayName("③ 同一个 URL 背后换了图：覆盖写同一对象键，sha256 与读侧字节一起更新")
  void staleWindowWithChangedContentOverwrites() {
    byte[] first = png(64, 64);
    byte[] second = png(48, 48);
    AtomicInteger gets = new AtomicInteger();
    AtomicReference<byte[]> body = new AtomicReference<>(first);
    MediaFetchService svc = service(Duration.ofMinutes(10), gets, body::get);
    String key = track();
    seedSender(URL);

    try {
      assertThat(svc.storeAvatar(CHANNEL, SENDER, AvatarSource.parse(URL))).isEqualTo(key);
      byte[] before = objects.load(key, null).body();

      expireCheckClock();
      body.set(second);

      assertThat(svc.storeAvatar(CHANNEL, SENDER, AvatarSource.parse(URL))).isEqualTo(key);
      assertThat(gets.get()).isEqualTo(2);
      byte[] after = objects.load(key, null).body();
      assertThat(after).isNotEqualTo(before);
      assertThat(store.findSenderAvatar(CHANNEL, SENDER).getString("avatar_sha256"))
          .isEqualTo(Hashes.sha256Hex(after));
    } finally {
      svc.shutdown();
    }
  }

  @Test
  @DisplayName("④ 内联头像的来源就是内容指纹：核对时间归零也不必重抓")
  void inlineAvatarNeverRefetches() {
    AtomicInteger gets = new AtomicInteger();
    MediaFetchService svc = service(Duration.ZERO, gets, () -> PNG_1PX);
    String key = track();
    String source = "data:image/png;base64," + Base64.getEncoder().encodeToString(PNG_1PX);
    seedSender(source);

    try {
      assertThat(svc.storeAvatar(CHANNEL, SENDER, AvatarSource.parse(source))).isEqualTo(key);
      assertThat(gets.get()).isZero();
      expireCheckClock();
      assertThat(svc.storeAvatar(CHANNEL, SENDER, AvatarSource.parse(source))).isEqualTo(key);
      assertThat(gets.get()).as("内联图完全不出网").isZero();
      assertThat(store.findSenderAvatar(CHANNEL, SENDER).getString("avatar_key")).isEqualTo(key);
    } finally {
      svc.shutdown();
    }
  }

  @Test
  @DisplayName("⑤ 读接口带 ETag：If-None-Match 命中回 304，换了头像才回新字节")
  void readServesEtagAndNotModified() {
    AtomicInteger gets = new AtomicInteger();
    MediaFetchService svc = service(Duration.ofMinutes(10), gets, () -> PNG_1PX);
    String key = track();
    String inline = "data:image/png;base64," + Base64.getEncoder().encodeToString(PNG_1PX);
    seedSender(inline);

    try {
      svc.storeAvatar(CHANNEL, SENDER, AvatarSource.parse(inline));
      String token = MediaObjects.avatarToken(SENDER);
      String uri = "/api/v1/avatars/" + token;

      ResponseEntity<byte[]> first = controller.avatar(token, signed(uri));
      assertThat(first.getStatusCode().value()).isEqualTo(200);
      String etag = first.getHeaders().getETag();
      assertThat(etag).isEqualTo("\"" + Hashes.sha256Hex(PNG_1PX) + "\"");
      assertThat(first.getBody()).isEqualTo(PNG_1PX);

      MockHttpServletRequest conditional = signed(uri);
      conditional.addHeader("If-None-Match", etag);
      ResponseEntity<byte[]> unchanged = controller.avatar(token, conditional);
      assertThat(unchanged.getStatusCode().value()).isEqualTo(304);
      assertThat(unchanged.getBody()).isNull();

      // 换头像：同一个 token、新的内容指纹，旧 ETag 就不能再命中
      byte[] newer = png(32, 32);
      AvatarSource newSource =
          AvatarSource.parse("data:image/png;base64," + Base64.getEncoder().encodeToString(newer));
      store.upsertSender(CHANNEL, SENDER, "复核", newSource.source(), token,
          System.currentTimeMillis());
      svc.storeAvatar(CHANNEL, SENDER, newSource);

      MockHttpServletRequest stale = signed(uri);
      stale.addHeader("If-None-Match", etag);
      ResponseEntity<byte[]> changed = controller.avatar(token, stale);
      assertThat(changed.getStatusCode().value()).isEqualTo(200);
      assertThat(changed.getHeaders().getETag()).isNotEqualTo(etag);
      assertThat(changed.getBody()).isEqualTo(objects.load(key, null).body());
    } finally {
      svc.shutdown();
    }
  }

  @Test
  @DisplayName("⑥ 媒体读接口同样带 ETag：缩略图与原图是不同的表示，命中就不必再取字节")
  void mediaReadServesEtag() {
    byte[] png = png(64, 64);
    AtomicInteger gets = new AtomicInteger();
    MediaFetchService svc = service(Duration.ofMinutes(10), gets, () -> png);
    String msgId = Ulid.next();
    long now = System.currentTimeMillis();
    store.insertMessage(msgId, CHANNEL, GROUP, SENDER, "text", null, "带图正文", "摘要", null, "info",
        "pending", now, null);
    store.insertMedia(msgId, 0, URL, CHANNEL, GROUP, now);

    try {
      assertThat(svc.fetch(msgId)).isEqualTo("ready");
      String uri = "/api/v1/media/" + msgId + "/0";

      ResponseEntity<byte[]> first = controller.read(msgId, 0, "full", signed(uri));
      assertThat(first.getStatusCode().value()).isEqualTo(200);
      assertThat(first.getHeaders().getETag()).isEqualTo("\"" + Hashes.sha256Hex(png) + "\"");

      MockHttpServletRequest conditional = signed(uri);
      conditional.addHeader("If-None-Match", first.getHeaders().getETag());
      assertThat(controller.read(msgId, 0, "full", conditional).getStatusCode().value())
          .isEqualTo(304);
    } finally {
      svc.shutdown();
    }
  }

  @Test
  @DisplayName("⑦ 边缘节点重发同一个带签名的头像 GET：两发都是 200，不拿 409 replay 顶掉第一发")
  void duplicatedAvatarGetIsServedTwice() {
    MediaFetchService svc = service(Duration.ofMinutes(10), new AtomicInteger(), () -> PNG_1PX);
    String inline = "data:image/png;base64," + Base64.getEncoder().encodeToString(PNG_1PX);
    seedSender(inline);

    try {
      svc.storeAvatar(CHANNEL, SENDER, AvatarSource.parse(inline));
      String token = MediaObjects.avatarToken(SENDER);
      String uri = "/api/v1/avatars/" + token;
      long ts = System.currentTimeMillis();
      byte[] nonce = randomBytes(16);

      // 同一次客户端请求（同一 ts + nonce）在回源处到了两遍：这是重发，不是重放攻击
      ResponseEntity<byte[]> first = controller.avatar(token, signed(uri, ts, nonce));
      ResponseEntity<byte[]> resent = controller.avatar(token, signed(uri, ts, nonce));
      assertThat(first.getStatusCode().value()).isEqualTo(200);
      assertThat(resent.getStatusCode().value()).isEqualTo(200);
      assertThat(resent.getBody()).isEqualTo(PNG_1PX);
    } finally {
      svc.shutdown();
    }
  }

  private MediaFetchService service(Duration recheck, AtomicInteger gets,
      Supplier<byte[]> body) {
    PbProperties props = new PbProperties();
    props.getMedia().setAllowHosts(List.of("localhost"));
    props.getMedia().setAvatarRecheck(recheck);
    MediaFetchService svc = new MediaFetchService(store, objects, props, abuse);
    svc.transport = (target, config, maxBytes) -> {
      gets.incrementAndGet();
      return new MediaFetchService.Raw(200, null, "image/png", body.get());
    };
    return svc;
  }

  private String track() {
    String key = MediaObjects.avatarKey(CHANNEL, MediaObjects.avatarToken(SENDER));
    keys.add(key);
    return key;
  }

  private void seedSender(String avatarSource) {
    store.upsertSender(CHANNEL, SENDER, "复核", avatarSource, MediaObjects.avatarToken(SENDER),
        System.currentTimeMillis());
  }

  /** 把核对时间拨回窗口之外：等价于"距上次复核已经超过 avatar-recheck"。 */
  private void expireCheckClock() {
    Db.updateBySql("UPDATE senders SET avatar_checked_at = 0 WHERE channel_no = ? AND sender_id = ?",
        CHANNEL, SENDER);
  }

  private MockHttpServletRequest signed(String uri) {
    return signed(uri, System.currentTimeMillis(), randomBytes(16));
  }

  private MockHttpServletRequest signed(String uri, long ts, byte[] nonce) {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
    request.setRequestURI(uri);
    byte[] target = SignatureTargets.restAuth(deviceId, "GET", uri, null, new byte[0], ts, nonce);
    request.addHeader("Authorization", "Bearer " + deviceToken);
    request.addHeader("X-PB-Device", deviceId);
    request.addHeader("X-PB-Ts", String.valueOf(ts));
    request.addHeader("X-PB-Nonce", B64.enc(nonce));
    request.addHeader("X-PB-Sig", B64.enc(Ed25519.sign(sign.privateKey(), target)));
    return request;
  }

  private static byte[] randomBytes(int size) {
    byte[] bytes = new byte[size];
    RANDOM.nextBytes(bytes);
    return bytes;
  }

  /** 横向渐变：不同尺寸必然是不同的字节，用来模拟"同一个 URL 背后换了图"。 */
  private static byte[] png(int width, int height) {
    BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
    for (int x = 0; x < width; x++) {
      for (int y = 0; y < height; y++) {
        image.setRGB(x, y, 0xFF000000 | ((x * 255 / Math.max(1, width - 1)) << 16)
            | ((y * 255 / Math.max(1, height - 1)) << 8) | 0x40);
      }
    }
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try {
      assertThat(ImageIO.write(image, "png", out)).isTrue();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return out.toByteArray();
  }
}
