/* 401 后回到原页的口径守卫：曾经是"一律回概览"，频道详情看到一半被踢出去就得重新点回去。
 *
 * 跑法：`npm test`（node --test，不引依赖）。
 */
import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { dirname, join } from 'node:path'

const root = join(dirname(fileURLToPath(import.meta.url)), '..')
const read = (...parts) => readFileSync(join(root, ...parts), 'utf8')

test('路由守卫把原地址带进登录页，登录后按 redirect 回去', () => {
  assert.match(read('src', 'router', 'index.ts'),
    /return \{ path: '\/login', query: \{ redirect: to\.fullPath \} \}/)
  const login = read('src', 'views', 'Login.vue')
  assert.match(login, /router\.replace\(safeInternalPath\(route\.query\.redirect\)\)/)
})

test('401 清掉 store 里的登录态，而不是只删 localStorage', () => {
  const request = read('src', 'utils', 'request.ts')
  assert.match(request, /useAuthStore\(\)\.logout\(\)/)
  assert.match(request, /query: \{ redirect: current\.fullPath \}/)
})

test('redirect 只放行站内路径，协议相对地址回概览', () => {
  const text = read('src', 'utils', 'redirect.ts')
  assert.match(text, /raw\.startsWith\('\/'\)/)
  assert.match(text, /raw\.startsWith\('\/\/'\)/)
  assert.match(text, /raw === '\/login'/)
})
