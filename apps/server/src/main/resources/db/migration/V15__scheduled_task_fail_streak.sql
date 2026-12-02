-- 连续失败计数：成功归零，达到 pb.scheduled.max-failures（默认 5）时自动停用。
-- 一条坏任务（例如频道额度用尽）不该每 15 秒刷一行失败日志，也不该悄悄停掉却不说原因——
-- 停用原因写在 last_error 里，管理台列表直接展示。

ALTER TABLE scheduled_tasks
  ADD COLUMN fail_streak INT NOT NULL DEFAULT 0
    COMMENT '连续失败次数；成功归零，重新启用也归零';
