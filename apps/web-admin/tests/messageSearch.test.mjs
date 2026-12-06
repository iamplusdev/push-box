/* 消息记录页的口径守卫：时间范围预设、按 seq 游标翻页、自定义日期。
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

const page = () => read('src', 'views', 'MessageSearch.vue')
const api = () => read('src', 'api', 'messages.ts')

test('时间范围五档齐备，只有自定义才出日期选择器', () => {
  const text = page()
  for (const value of ['today', 'yesterday', 'last24h', 'last7d', 'custom']) {
    assert.match(text, new RegExp(`value="${value}"`))
  }
  assert.match(text, /v-if="form\.range === 'custom'"/)
  assert.match(text, /type="daterange"/)
})

test('翻页用 seq 游标，不拿时间戳做边界', () => {
  const text = page()
  assert.match(text, /before: messages\.value\[messages\.value\.length - 1\]\.seq/)
  assert.match(text, /加载更早/)
  assert.match(api(), /before\?: number/)
})

test('相对时间窗口在点查看时定格，翻页不随时间漂移', () => {
  const text = page()
  assert.match(text, /currentWindow = \{ since: win\.since, until: win\.until \}/)
  assert.match(text, /since: currentWindow\.since/)
  assert.match(text, /until: currentWindow\.until/)
})
