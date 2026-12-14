-- 同 Space 设备单聊：文字走服务端，文件只留元数据（正文字节走设备间直连，不经过服务端）。
CREATE TABLE device_messages (
  seq         BIGINT AUTO_INCREMENT PRIMARY KEY,
  msg_id      VARCHAR(32) NOT NULL,
  group_id    VARCHAR(32) NOT NULL,
  from_device VARCHAR(32) NOT NULL,
  to_device   VARCHAR(32) NOT NULL,
  kind        VARCHAR(8) NOT NULL,
  body        TEXT,
  file_name   VARCHAR(255),
  file_size   BIGINT,
  file_mime   VARCHAR(128),
  file_sha256 CHAR(64),
  file_status VARCHAR(12) NOT NULL DEFAULT 'none',
  created_at  BIGINT NOT NULL,
  UNIQUE KEY uk_dm_msg (msg_id),
  KEY idx_dm_pair (group_id, from_device, to_device, seq),
  KEY idx_dm_to (group_id, to_device, seq)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
