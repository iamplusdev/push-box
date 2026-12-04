<template>
  <div>
    <PageHeader title="消息记录" description="按发送日期查看历史消息，可再按频道与类型收窄。" />

    <el-form :model="form" inline class="search-form" @submit.prevent="handleSearch">
      <el-form-item label="发送日期">
        <el-date-picker
          v-model="form.day"
          type="date"
          placeholder="选择发送日期"
          value-format="YYYY-MM-DD"
          clearable
          style="width: 150px"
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
      {{ form.day }} 共 {{ messages.length }} 条（上限 {{ form.limit }}）
      <span v-if="messages.length >= form.limit" class="truncate-hint">
        结果已截断：可填频道号或选类型收窄范围
      </span>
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

const loading = ref(false)
const searched = ref(false)
const loadError = ref('')
const messages = ref<MessageRow[]>([])

function localToday(): string {
  const d = new Date()
  const mm = String(d.getMonth() + 1).padStart(2, '0')
  const dd = String(d.getDate()).padStart(2, '0')
  return `${d.getFullYear()}-${mm}-${dd}`
}

const form = reactive({
  day: localToday(),
  channel_no: '',
  type: '',
  limit: 200
})

/** 与服务端约定的 msg_type；图片走 media_* 字段，不占类型。 */
const TYPE_OPTIONS = [
  { value: 'text', label: '文本' },
  { value: 'markdown', label: 'Markdown' },
  { value: 'link', label: '链接' },
  { value: 'file', label: '文件' }
]

// 清掉日期就没有查询条件了：把上一次的结果收起来，别让"今天的数据"停在空日期下面
watch(
  () => form.day,
  day => {
    if (!day) {
      messages.value = []
      searched.value = false
      loadError.value = ''
    }
  }
)

// 频道表「近 24h 消息」带 channel_no 进来：频道号先填好，用户只选日期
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
  if (searched.value) return '这一天没有消息'
  if (form.channel_no) return `已限定频道 ${form.channel_no}，选择日期后查看`
  return '选择发送日期后查看'
})

async function handleSearch() {
  if (!form.day) {
    ElMessage.warning('请选择发送日期')
    return
  }
  const [y, m, d] = form.day.split('-').map(Number)
  // 本地自然日的 [00:00, 次日 00:00)，与服务端 created_at 同一毫秒口径
  const since = new Date(y, m - 1, d).getTime()
  const until = new Date(y, m - 1, d + 1).getTime()
  loading.value = true
  loadError.value = ''
  try {
    const res = await listMessages({
      since,
      until,
      channel_no: form.channel_no.trim() || undefined,
      type: form.type.trim() || undefined,
      limit: form.limit
    }, { skipErrorToast: true })
    messages.value = res.messages || []
    searched.value = true
  } catch (e) {
    loadError.value = describeRequestError(e)
    messages.value = []
    searched.value = false
  } finally {
    loading.value = false
  }
}

function handleReset() {
  form.day = localToday()
  form.channel_no = ''
  form.type = ''
  messages.value = []
  searched.value = false
  loadError.value = ''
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
  font-size: var(--pb-font-label);
  line-height: var(--pb-line-label);
  color: var(--el-text-color-secondary);
}

.truncate-hint {
  margin-left: 8px;
  color: var(--el-color-warning);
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
