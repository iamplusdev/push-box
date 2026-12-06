<template>
  <div>
    <PageHeader title="消息记录" description="按时间范围查看历史消息，可再按频道与类型收窄。" />

    <el-form :model="form" inline class="search-form" @submit.prevent="handleSearch">
      <el-form-item label="时间范围">
        <el-select v-model="form.range" style="width: 130px">
          <el-option label="今天" value="today" />
          <el-option label="昨天" value="yesterday" />
          <el-option label="近 24 小时" value="last24h" />
          <el-option label="近 7 天" value="last7d" />
          <el-option label="自定义日期" value="custom" />
        </el-select>
      </el-form-item>
      <el-form-item v-if="form.range === 'custom'" label="日期">
        <el-date-picker
          v-model="form.days"
          type="daterange"
          value-format="YYYY-MM-DD"
          range-separator="至"
          start-placeholder="开始日期"
          end-placeholder="结束日期"
          style="width: 250px"
        />
      </el-form-item>
      <el-form-item label="频道号">
        <el-input v-model="form.channel_no" placeholder="8 位，可选" clearable style="width: 130px" />
      </el-form-item>
      <el-form-item label="类型">
        <el-select v-model="form.type" placeholder="全部类型" clearable style="width: 130px">
          <el-option
            v-for="t in TYPE_OPTIONS"
            :key="t.value"
            :label="t.label"
            :value="t.value"
          />
        </el-select>
      </el-form-item>
      <el-form-item>
        <el-button type="primary" :loading="loading" @click="handleSearch">查看</el-button>
        <el-button @click="handleReset">重置</el-button>
      </el-form-item>
    </el-form>

    <LoadError
      v-if="loadError"
      :message="loadError"
      :loading="loading"
      @retry="handleSearch"
    />
    <el-table v-else v-loading="loading" :data="messages" stripe border style="width: 100%">
      <el-table-column type="expand">
        <template #default="{ row }">
          <div class="msg-detail">
            <div class="detail-line"><span class="k">msg_id</span><span class="pb-mono">{{ row.msg_id }}</span></div>
            <div class="detail-line"><span class="k">seq</span><span class="pb-mono">{{ row.seq }}</span></div>
            <div class="detail-line"><span class="k">发送者</span>{{ row.sender_name || '-' }}（<span class="pb-mono">{{ row.sender_id }}</span>）</div>
            <div class="detail-line"><span class="k">所属空间</span><span class="pb-mono">{{ row.group_id }}</span></div>
            <div class="detail-line"><span class="k">媒体状态</span>{{ row.media_status }}</div>
            <div class="detail-body">{{ row.body }}</div>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="时间" width="170">
        <template #default="{ row }">
          <span class="pb-mono">{{ formatTime(row.created_at) }}</span>
        </template>
      </el-table-column>
      <el-table-column label="频道" min-width="180" show-overflow-tooltip>
        <template #default="{ row }">
          <router-link :to="`/channels/${row.channel_no}`" class="channel-link pb-mono">{{ row.channel_no }}</router-link>
          <span class="chan-name">{{ row.channel_name || '' }}</span>
        </template>
      </el-table-column>
      <el-table-column prop="sender_name" label="发送者" min-width="120" show-overflow-tooltip />
      <el-table-column prop="msg_type" label="类型" width="90" />
      <el-table-column label="级别" width="80" align="center">
        <template #default="{ row }">
          <el-tag :type="levelTagType(row.level || '')" size="small">{{ levelLabel(row.level) || '-' }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="内容" min-width="240">
        <template #default="{ row }">
          <div class="pb-clamp2" :title="row.title || row.summary || row.body">
            {{ row.title || row.summary || row.body }}
          </div>
        </template>
      </el-table-column>
      <template #empty>
        <el-empty :description="emptyDescription" />
      </template>
    </el-table>

    <div class="table-footer" v-if="searched && !loadError && messages.length">
      <span>
        {{ windowLabel }} 共 {{ messages.length }} 条<template v-if="hasMore">（还有更早的）</template>
      </span>
      <el-button v-if="hasMore" size="small" :loading="loadingMore" @click="loadOlder">加载更早</el-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, watch, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import { listMessages, type MessageRow } from '@/api/messages'
import { describeRequestError } from '@/utils/request'
import { formatTime, levelLabel, levelTagType } from '@/utils/format'

const PAGE_LIMIT = 200

const loading = ref(false)
const loadingMore = ref(false)
const searched = ref(false)
const loadError = ref('')
const messages = ref<MessageRow[]>([])
const hasMore = ref(false)
const windowLabel = ref('')

type RangeKey = 'today' | 'yesterday' | 'last24h' | 'last7d' | 'custom'

const form = reactive({
  range: 'today' as RangeKey,
  days: [] as string[],
  channel_no: '',
  type: ''
})

/** 与服务端约定的 msg_type；图片走 media_* 字段，不占类型。 */
const TYPE_OPTIONS = [
  { value: 'text', label: '文本' },
  { value: 'markdown', label: 'Markdown' },
  { value: 'link', label: '链接' },
  { value: 'file', label: '文件' }
]

/** 点"查看"那一刻定下的窗口：翻页时沿用它，别让"近 24 小时"随着时间悄悄移动。 */
let currentWindow: { since: number; until: number } | null = null

function localMidnight(offsetDays: number): number {
  const d = new Date()
  return new Date(d.getFullYear(), d.getMonth(), d.getDate() + offsetDays).getTime()
}

function resolveWindow(): { since: number; until: number; label: string } | null {
  const DAY = 86_400_000
  const now = Date.now()
  switch (form.range) {
    case 'today':
      return { since: localMidnight(0), until: localMidnight(1), label: '今天' }
    case 'yesterday':
      return { since: localMidnight(-1), until: localMidnight(0), label: '昨天' }
    case 'last24h':
      return { since: now - DAY, until: now + 1, label: '近 24 小时' }
    case 'last7d':
      return { since: now - 7 * DAY, until: now + 1, label: '近 7 天' }
    case 'custom': {
      if (form.days.length !== 2) return null
      const [y1, m1, d1] = form.days[0].split('-').map(Number)
      const [y2, m2, d2] = form.days[1].split('-').map(Number)
      return {
        since: new Date(y1, m1 - 1, d1).getTime(),
        until: new Date(y2, m2 - 1, d2 + 1).getTime(),
        label: `${form.days[0]} 至 ${form.days[1]}`
      }
    }
  }
}

// 频道表「近 24h 消息」带 channel_no 进来：频道号先填好，用户只选时间范围
const route = useRoute()
watch(
  () => route.query.channel_no,
  (channelNo) => {
    form.channel_no = typeof channelNo === 'string' ? channelNo : ''
    if (searched.value) handleSearch()
  },
  { immediate: true }
)

onMounted(handleSearch)

const emptyDescription = computed(() => {
  if (searched.value) return '这个时间范围里没有消息'
  if (form.channel_no) return `已限定频道 ${form.channel_no}，选好时间范围后查看`
  return '选好时间范围后查看'
})

function filters() {
  return {
    channel_no: form.channel_no.trim() || undefined,
    type: form.type.trim() || undefined
  }
}

async function handleSearch() {
  const win = resolveWindow()
  if (!win) {
    ElMessage.warning('请选择日期范围')
    return
  }
  currentWindow = { since: win.since, until: win.until }
  windowLabel.value = win.label
  loading.value = true
  loadError.value = ''
  try {
    const res = await listMessages({
      since: win.since,
      until: win.until,
      ...filters(),
      limit: PAGE_LIMIT
    }, { skipErrorToast: true })
    messages.value = res.messages || []
    hasMore.value = messages.value.length >= PAGE_LIMIT
    searched.value = true
  } catch (e) {
    loadError.value = describeRequestError(e)
    messages.value = []
    hasMore.value = false
    searched.value = false
  } finally {
    loading.value = false
  }
}

/** 翻页游标是上一页最后一条的 seq（服务端按 seq 严格递减），不拿时间戳做边界，同毫秒也不会漏。 */
async function loadOlder() {
  if (!currentWindow || !messages.value.length) return
  loadingMore.value = true
  try {
    const res = await listMessages({
      since: currentWindow.since,
      until: currentWindow.until,
      before: messages.value[messages.value.length - 1].seq,
      ...filters(),
      limit: PAGE_LIMIT
    }, { skipErrorToast: true })
    const rows = res.messages || []
    messages.value = messages.value.concat(rows)
    hasMore.value = rows.length >= PAGE_LIMIT
  } catch (e) {
    ElMessage.error(describeRequestError(e))
  } finally {
    loadingMore.value = false
  }
}

function handleReset() {
  form.range = 'today'
  form.days = []
  form.channel_no = ''
  form.type = ''
  messages.value = []
  searched.value = false
  loadError.value = ''
  hasMore.value = false
  handleSearch()
}
</script>

<style scoped>
.search-form {
  margin-bottom: 8px;
}

.channel-link {
  color: var(--el-color-primary);
  text-decoration: none;
}

.chan-name {
  margin-left: 8px;
  color: var(--el-text-color-secondary);
  font-size: var(--pb-font-label);
}

.table-footer {
  margin-top: 12px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  font-size: var(--pb-font-label);
  line-height: var(--pb-line-label);
  color: var(--el-text-color-secondary);
}

.msg-detail {
  padding: 8px 24px;
  font-size: var(--pb-font-small);
  color: var(--el-text-color-primary);
}

.detail-line {
  margin-bottom: 4px;
}

.detail-line .k {
  display: inline-block;
  width: 80px;
  color: var(--el-text-color-secondary);
}

.detail-body {
  margin-top: 8px;
  padding: 10px 12px;
  background: #f5f7fa;
  border-radius: 4px;
  white-space: pre-wrap;
  word-break: break-word;
}
</style>
