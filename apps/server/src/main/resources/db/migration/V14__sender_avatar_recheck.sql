-- §4.5 头像复用的复核。之前的复用条件只有"来源 URL 没变且已经有键"，但第三方图床的 URL 常年不变、
-- 内容却会换（同一个 /avatar.png 背后换了一张脸），结果头像永远停在第一次转存的那张。下面三列补上复核：
--   avatar_sha256     = 桶里那张图（归一化之后的字节）的 sha256，重抓回来比对它就知道内容变没变；
--                       同时它就是读接口的 ETag，字节没变时客户端不必重新下载。
--   avatar_checked_at = 最近一次确认"内容没变"或"刚重新写了一次"的时间，复用判定按它算复核窗口
--                       （pb.media.avatar-recheck，默认 10 分钟）。
--   avatar_source_sha = 当初落库那一份的来源指纹（内联图的 sha256）；URL 来源没有指纹，留 NULL。
--                       内联图入库时 senders.avatar_url 已被改写成新指纹，不能再拿它判断"换没换图"。
-- 历史行三列都是 NULL：下一次遇到就重抓一次再补上，属于一次性的升级成本。
ALTER TABLE senders ADD COLUMN avatar_checked_at BIGINT NULL AFTER enc_mode;
ALTER TABLE senders ADD COLUMN avatar_sha256 CHAR(64) NULL AFTER avatar_checked_at;
ALTER TABLE senders ADD COLUMN avatar_source_sha CHAR(64) NULL AFTER avatar_sha256;
