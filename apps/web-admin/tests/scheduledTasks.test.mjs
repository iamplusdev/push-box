/* 定时推送页的口径守卫：这些规则曾在多轮评审里反复被提，落成断言，改回去会红。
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

const page = () => read('src', 'views', 'ScheduledTasks.vue')
const format = () => read('src', 'utils', 'format.ts')

test('列表时间按任务时区显示，悬停才看本机时间', () => {
  const text = page()
  assert.match(text, /formatInZone\(row\.next_fire_at, row\.timezone\)/)
  assert.match(text, /formatInZone\(row\.last_fire_at, row\.timezone\)/)
  // 列表里不该再有直接拿本机时间当主显示的两种列
  assert.doesNotMatch(text, /formatTime\(row\.next_fire_at\)\s*\}\}/)
  assert.doesNotMatch(text, /formatTime\(row\.last_fire_at\)\s*\}\}/)
})

test('级别在界面上只露中文档位，wire 值留在提交层', () => {
  const text = page()
  assert.match(text, /<el-radio-button value="info">普通<\/el-radio-button>/)
  assert.match(text, /<el-radio-button value="warning">警告<\/el-radio-button>/)
  assert.match(text, /<el-radio-button value="error">错误<\/el-radio-button>/)
  assert.match(text, /levelLabel\(row\.level \|\| 'info'\)/)
  assert.match(text, /levelLabel\(form\.level \|\| 'info'\)/)
  const util = format()
  assert.match(util, /info: '普通'/)
  assert.match(util, /warning: '警告'/)
  assert.match(util, /error: '错误'/)
})

test('秒级 cron 在保存/预览前被拦下，每分钟预设落在整分钟', () => {
  const text = page()
  // 预设本身必须是整分钟触发；* * * * * * 会被 msg_key 并成每分钟一条，看着像每 15 秒
  assert.match(text, /\{ label: '每分钟', cron: '0 \* \* \* \* \*' \}/)
  assert.match(text, /function cronLineError\(line: string\)/)
  assert.match(text, /parts\[0\] !== '0'/)
  // 预览与保存两条路都要过这道闸
  assert.equal((text.match(/const cronError = firstCronError\(\)/g) || []).length, 2)
})

test('formatInZone 只有一份实现，落在 utils/format.ts', () => {
  const view = page()
  assert.match(view, /import \{[^}]*formatInZone[^}]*\} from '@\/utils\/format'/)
  assert.doesNotMatch(view, /function formatInZone\(/)
  const util = format()
  assert.match(util, /export function formatInZone\(/)
  assert.match(util, /timeZone: zone \|\| undefined/)
  assert.match(util, /hour12: false/)
})
