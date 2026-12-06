/* 频道页的口径守卫：新建入口曾在界面上缺失，只能靠 curl 建频道。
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

const page = () => read('src', 'views', 'Channels.vue')
const api = () => read('src', 'api', 'channels.ts')

test('频道页提供新建入口，不再依赖 curl', () => {
  const text = page()
  assert.match(text, /@click="openCreate">新建频道<\/el-button>/)
  assert.match(text, /createChannel\(\{/)
  const client = api()
  assert.match(client, /url: '\/admin\/channels'/)
  assert.match(client, /method: 'POST'/)
})

test('空间下拉从设备行去重，提交用 groupId 而不是散落的字符串', () => {
  const text = page()
  assert.match(text, /const spaceOptions = computed/)
  assert.match(text, /counts\.set\(d\.group_id/)
  assert.match(text, /groupId: createForm\.groupId/)
  // 空间名没有字典表，必须明确告诉用户它从哪来
  assert.match(text, /空间由设备注册时创建/)
})

test('密钥只在创建结果里出现一次，并提示丢失需重置', () => {
  const text = page()
  assert.match(text, /密钥只显示这一次/)
  assert.match(text, /secretChannel\.secret/)
  assert.match(text, /CopyButton :text="secretChannel\.secret"/)
  // 列表请求里不该顺手把 secret 塞进表单默认值
  assert.doesNotMatch(text, /secret: ''/)
})

test('重置密钥有入口，且真的调到服务端的 rotate-secret', () => {
  const text = page()
  assert.match(text, /@click\.stop="handleRotate\(row\)">重置密钥/)
  assert.match(text, /rotateChannelSecret\(row\.channel_no\)/)
  assert.match(text, /旧密钥已立即失效/)
  const client = api()
  assert.match(client, /rotateChannelSecret/)
  assert.match(client, /\/admin\/channels\/\$\{channelNo\}\/rotate-secret/)
  assert.match(client, /method: 'POST'/)
})
