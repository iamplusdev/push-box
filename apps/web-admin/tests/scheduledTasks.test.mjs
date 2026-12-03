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
  // 预览里露的是截断后的最终级别，不再直接回显表单值
  assert.match(text, /levelLabel\(effectiveLevel\)/)
  const util = format()
  assert.match(util, /info: '普通'/)
  assert.match(util, /warning: '警告'/)
  assert.match(util, /error: '错误'/)
})

test('快捷添加按频率生成 cron，整分钟、秒字段恒为 0', () => {
  const text = page()
  // 新建任务那条默认 0 0 9 * * * 还没动过时直接替换，避免一键加出两条重复规则
  assert.match(text, /function applyQuickCron\(\)/)
  assert.match(text, /rows\[0\] === DEFAULT_CRON/)
  // 六种频率各生成一条，秒字段恒为 0：* * * * * * 会被 msg_key 并成每分钟一条，看着像每 15 秒
  assert.match(text, /return `0 \$\{m\} \$\{h\} \* \* \*`/)
  assert.match(text, /return `0 \$\{m\} \$\{h\} \* \* 1-5`/)
  assert.match(text, /return `0 \$\{m\} \$\{h\} \* \* \$\{quickWeekday\.value\}`/)
  assert.match(text, /return `0 \$\{m\} \$\{h\} \$\{quickDay\.value\} \* \*`/)
  assert.match(text, /return '0 0 \* \* \* \*'/)
  assert.match(text, /quickEvery\.value === 1 \? '0 \* \* \* \* \*' : `0 \*\/\$\{quickEvery\.value\} \* \* \* \*`/)
  // 人手写进来的秒级规则仍在保存/预览前被拦下
  assert.match(text, /function cronLineError\(line: string\)/)
  assert.match(text, /parts\[0\] !== '0'/)
  // 预览与保存两条路都走同一个校验入口（定义 1 处 + 调用 2 处）
  assert.equal((text.match(/validateBeforeSubmit\(\)/g) || []).length, 3)
})

test('推送测试按表单真实发送，不建任务、不拦 cron', () => {
  const text = page()
  assert.match(text, /testScheduledTask\(/)
  assert.match(text, /function handlePushTest\(\)/)
  assert.match(text, />推送测试<\/el-button>/)
  assert.match(text, /真实发送一条消息/)
  const api = read('src', 'api', 'scheduledTasks.ts')
  assert.match(api, /\/admin\/scheduled-tasks\/test/)
  // 推送测试的校验不看 scheduleError：cron 没填完也能先试发，服务端同样忽略 cron
  const body = (text.match(/function validateForPushTest\(\)[\s\S]*?\n\}/) || [''])[0]
  assert.ok(body, 'validateForPushTest 没有了')
  assert.doesNotMatch(body, /scheduleError/)
})

test('四组校验前移：Tab 红点、行内红字、时区预验', () => {
  const text = page()
  for (const name of ['basicError', 'contentError', 'scheduleError', 'senderError']) {
    assert.match(text, new RegExp(`\\b${name}\\.length`), `${name} 没有挂到 Tab 红点上`)
  }
  assert.match(text, /class="row-error"/)
  assert.match(text, /Intl\.DateTimeFormat\('en-US', \{ timeZone: zone \}\)/)
})

test('关闭编辑弹窗先做脏检查：X/ESC/取消都走 before-close', () => {
  const text = page()
  assert.match(text, /:before-close="handleDialogClose"/)
  assert.match(text, /function markClean\(\)/)
  assert.match(text, /const dirty = computed\(/)
  assert.match(text, /放弃修改/)
  assert.match(text, /@click="requestCloseDialog"/)
  // 三个入口（新建 / 编辑 / 另存副本）都要在填完初始值后打点，否则一打开就是"有未保存修改"
  assert.equal((text.match(/markClean\(\)/g) || []).length, 4)
})

test('图片外链行内缩略图：懒加载、失败收起、不替用户探测', () => {
  const text = page()
  assert.match(text, /loading="lazy"/)
  assert.match(text, /referrerpolicy="no-referrer"/)
  assert.match(text, /function markThumbBroken\(url: string\)/)
  assert.match(text, /brokenThumbs\.value\.has\(value\)/)
  // 不做 HEAD/预检：跨域 HEAD 会被 CORS 挡下，判断反而不准
  assert.doesNotMatch(text, /method:\s*'HEAD'|fetch\([^)]*HEAD/)
})

test('立即执行与另存副本：接口单列，副本默认停用', () => {
  const text = page()
  assert.match(text, /runScheduledTask\(row\.task_id\)/)
  assert.match(text, /command="run"/)
  assert.match(text, /command="duplicate"/)
  assert.match(text, /form\.value\.enabled = 0/)
  const api = read('src', 'api', 'scheduledTasks.ts')
  assert.match(api, /\/admin\/scheduled-tasks\/\$\{taskId\}\/run-once/)
})

test('连续失败自动暂停：列表直接露原因', () => {
  const text = page()
  assert.match(text, /row\.auto_paused/)
  assert.match(text, /class="paused-reason"/)
  assert.match(text, /自动暂停/)
  const types = read('src', 'api', 'types.ts')
  assert.match(types, /fail_streak\?: number/)
  assert.match(types, /auto_paused\?: boolean/)
})

test('预览带图片与截断后级别；空态有 CTA；可按下次触发排序', () => {
  const text = page()
  assert.match(text, /previewImages\.length/)
  assert.match(text, /channel_no === form\.value\.channelNo/)
  assert.match(text, /levelCapped/)
  assert.match(text, /新建第一条定时任务/)
  assert.match(text, /:description="tasks\.length === 0 \? '暂无定时任务' : '没有符合筛选的定时任务'"/)
  assert.match(text, /value="next"/)
  assert.match(text, /untilText\(row\.next_fire_at\)/)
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
