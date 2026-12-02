export function formatTime(ts: number | null | undefined): string {
  if (!ts) return '-'
  return new Date(ts).toLocaleString('zh-CN')
}

/**
 * 按任务自己的时区显示时刻：标签写着 Asia/Tokyo，旁边再来一串本机时间就会互相打脸。
 * 时区名非法或运行环境不认时退回本机时间，列表不至于整列变 '-'。
 */
export function formatInZone(ts: number | null | undefined, zone: string | null | undefined): string {
  if (!ts) return '-'
  try {
    return new Intl.DateTimeFormat('zh-CN', {
      timeZone: zone || undefined,
      year: 'numeric', month: '2-digit', day: '2-digit',
      hour: '2-digit', minute: '2-digit', second: '2-digit',
      hour12: false
    }).format(new Date(ts))
  } catch (e) {
    return formatTime(ts)
  }
}

const LEVEL_LABELS: Record<string, string> = {
  info: '普通',
  warning: '警告',
  error: '错误'
}

/** 界面上只露中文档位；wire 值（info/warning/error）留在载荷与筛选条件里。 */
export function levelLabel(level: string | null | undefined): string {
  const key = (level || '').toLowerCase()
  return LEVEL_LABELS[key] || level || ''
}

/** 级别上限用颜色标签区分：error 红、warn 橙、info 绿。 */
export function levelTagType(level: string): 'success' | 'warning' | 'danger' | 'info' {
  switch ((level || '').toLowerCase()) {
    case 'error':
      return 'danger'
    case 'warning':
      return 'warning'
    case 'info':
      return 'success'
    default:
      return 'info'
  }
}

/** 每日额度：0 表示不限。 */
export function formatQuota(n: number | null | undefined): string {
  return !n ? '不限' : String(n)
}

/** 字节数转可读单位；用于 max_body_bytes 和 daily_bytes_limit。 */
export function formatBytes(n: number | null | undefined, unlimitedZero = false): string {
  if (!n) return unlimitedZero ? '不限' : '0 B'
  if (n < 1024) return `${n} B`
  if (n < 1024 * 1024) return `${(n / 1024).toFixed(0)} KB`
  return `${(n / 1024 / 1024).toFixed(1)} MB`
}

/** 0/1 治理位转可读文本。 */
export function formatFlag(n: number | null | undefined, on: string, off: string): string {
  return n ? on : off
}
