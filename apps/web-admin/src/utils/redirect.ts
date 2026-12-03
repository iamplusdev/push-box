/**
 * 401 后跳回登录页时会把原地址塞进 ?redirect=。这个参数来自地址栏，等于用户可控输入：
 * 只放行单个 / 开头的站内路径，挡掉 //evil.com 这类协议相对跳转，也不允许绕回登录页本身。
 */
export function safeInternalPath(raw: unknown, fallback = '/dashboard'): string {
  if (typeof raw !== 'string') return fallback
  if (!raw.startsWith('/') || raw.startsWith('//')) return fallback
  if (raw === '/login' || raw.startsWith('/login?') || raw.startsWith('/login#')) return fallback
  return raw
}
