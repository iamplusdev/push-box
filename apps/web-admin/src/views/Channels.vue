<template>
  <div>
    <PageHeader title="频道管理" description="频道是消息的入口：第三方凭频道号与密钥投递，加入的设备接收。">
      <template #actions>
        <el-input
          v-model="keyword"
          placeholder="搜索号码 / 名称 / 空间"
          clearable
          style="width: 100%; max-width: 260px"
        >
          <template #prefix>
            <el-icon><Search /></el-icon>
          </template>
        </el-input>
        <el-button :loading="loading" @click="fetchChannels">刷新</el-button>
        <el-button type="primary" @click="openCreate">新建频道</el-button>
      </template>
    </PageHeader>

    <LoadError
      v-if="loadError"
      :message="loadError"
      :loading="loading"
      @retry="fetchChannels"
    />
    <el-table
      v-else
      v-loading="loading"
      :data="paged"
      stripe
      border
      style="width: 100%"
      row-class-name="clickable-row"
      @row-click="handleRowClick"
    >
      <el-table-column prop="channel_no" label="频道号码" width="130">
        <template #default="{ row }">
          <router-link
            :to="`/channels/${row.channel_no}`"
            class="channel-link pb-mono"
            @click.stop
          >
            {{ row.channel_no }}
          </router-link>
        </template>
      </el-table-column>
      <el-table-column prop="name" label="名称" min-width="150" show-overflow-tooltip />
      <el-table-column label="所属空间" width="180" show-overflow-tooltip>
        <template #default="{ row }">
          <span class="pb-mono">{{ row.group_id }}</span>
        </template>
      </el-table-column>
      <el-table-column label="级别上限" width="100" align="center">
        <template #default="{ row }">
          <el-tag :type="levelTagType(row.max_level)" size="small">{{ levelLabel(row.max_level) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="设备数" width="90" align="center">
        <template #default="{ row }">
          <span class="pb-mono">{{ row.device_count ?? 0 }}</span>
        </template>
      </el-table-column>
      <el-table-column label="近 24h 消息" width="110" align="center">
        <template #default="{ row }">
          <router-link
            :to="`/messages?channel_no=${row.channel_no}`"
            class="msg-link pb-mono"
            title="到消息记录里按日期查看这个频道"
            @click.stop
          >
            {{ row.messages_24h ?? 0 }}
          </router-link>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="90" align="center">
        <template #default="{ row }">
          <el-tag v-if="row.muted" type="danger" size="small" effect="plain">已免打扰</el-tag>
          <el-tag v-else type="success" size="small" effect="plain">正常</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="创建时间" width="170">
        <template #default="{ row }">
          <span class="pb-mono">{{ formatTime(row.created_at) }}</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="170" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click.stop="handleRotate(row)">重置密钥</el-button>
          <el-button type="danger" link @click.stop="handleDelete(row)">删除</el-button>
        </template>
      </el-table-column>
      <template #empty>
        <el-empty description="暂无频道" />
      </template>
    </el-table>

    <div class="table-footer" v-if="!loading && !loadError && channels.length > 0">
      <span
        >共 {{ channels.length }} 个频道<template v-if="keyword">，筛选后 {{ filtered.length }} 个</template></span
      >
      <el-pagination
        v-model:current-page="page"
        :page-size="PAGE_SIZE"
        :total="filtered.length"
        layout="prev, pager, next"
        background
        hide-on-single-page
      />
    </div>

    <el-dialog
      v-model="createVisible"
      title="新建频道"
      width="480px"
      :close-on-click-modal="false"
      @closed="resetCreate"
    >
      <el-alert
        v-if="devicesLoadError"
        type="error"
        :closable="false"
        show-icon
        title="空间列表加载失败，暂时无法选所属空间"
      >
        <div class="load-error-body">
          <span>{{ devicesLoadError }}</span>
          <el-button link type="primary" @click="fetchDevices">重试</el-button>
        </div>
      </el-alert>
      <el-alert
        v-else-if="devicesLoaded && !spaceOptions.length"
        type="warning"
        :closable="false"
        show-icon
        title="还没有设备注册过"
        description="先在 Android 或 Windows 客户端创建空间（首次注册设备），频道才能建在它下面，否则任何设备都查不到。"
      />
      <el-form v-loading="devicesLoading" label-width="88px" @submit.prevent>
        <el-form-item label="所属空间" required>
          <el-select
            v-model="createForm.groupId"
            filterable
            placeholder="选择设备所在的空间"
            style="width: 100%"
            :disabled="!!devicesLoadError || !spaceOptions.length"
          >
            <el-option
              v-for="space in spaceOptions"
              :key="space.groupId"
              :label="space.groupId"
              :value="space.groupId"
            >
              <span class="pb-mono">{{ space.groupId }}</span>
              <span class="space-count">{{ space.deviceCount }} 台设备</span>
            </el-option>
          </el-select>
          <div class="form-hint">空间由设备注册时创建；建错空间的话，设备侧永远看不到这个频道。</div>
        </el-form-item>
        <el-form-item label="频道名称">
          <el-input v-model="createForm.name" maxlength="64" placeholder="可留空，只显示频道号" />
        </el-form-item>
        <el-form-item label="级别上限">
          <el-select v-model="createForm.maxLevel" style="width: 100%">
            <el-option label="普通" value="info" />
            <el-option label="警告" value="warning" />
            <el-option label="错误" value="error" />
          </el-select>
          <div class="form-hint">消息级别超过上限时按上限截断显示，不会拒收。</div>
        </el-form-item>
        <el-form-item label="图片上限">
          <el-input-number v-model="createForm.maxImages" :min="0" :max="16" />
          <div class="form-hint">0 表示这个频道不收图片。</div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button
          type="primary"
          :loading="creating"
          :disabled="!!devicesLoadError || (devicesLoaded && !spaceOptions.length)"
          @click="submitCreate"
        >
          创建
        </el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="secretVisible"
      :title="secretTitle"
      width="520px"
      :close-on-click-modal="false"
    >
      <el-alert
        type="warning"
        :closable="false"
        show-icon
        title="密钥只显示这一次"
        :description="secretHint"
      />
      <el-descriptions v-if="secretChannel" :column="1" border class="result-desc">
        <el-descriptions-item label="频道号码">
          <div class="copy-row">
            <span class="pb-mono">{{ secretChannel.channel_no }}</span>
            <CopyButton :text="secretChannel.channel_no" label="频道号码" />
          </div>
        </el-descriptions-item>
        <el-descriptions-item label="频道密钥">
          <div class="copy-row">
            <span class="pb-mono secret-text">{{ secretChannel.secret }}</span>
            <CopyButton :text="secretChannel.secret" label="频道密钥" />
          </div>
        </el-descriptions-item>
      </el-descriptions>
      <template #footer>
        <el-button type="primary" @click="secretVisible = false">我已保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, watch, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Search } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import CopyButton from '@/components/CopyButton.vue'
import { getChannels, createChannel, deleteChannel, rotateChannelSecret } from '@/api/channels'
import { getDevices } from '@/api/devices'
import { describeRequestError } from '@/utils/request'
import type { Channel, Device } from '@/api/types'
import { formatTime, levelLabel, levelTagType } from '@/utils/format'

const PAGE_SIZE = 20

const route = useRoute()
const router = useRouter()

const loading = ref(false)
const channels = ref<Channel[]>([])
const loadError = ref('')
// 从设备页点「所属空间」过来时带上 keyword，落地即筛出该空间的频道
const keyword = ref(typeof route.query.keyword === 'string' ? route.query.keyword : '')
const page = ref(1)

const filtered = computed(() => {
  const k = keyword.value.trim().toLowerCase()
  if (!k) return channels.value
  return channels.value.filter(
    c =>
      c.channel_no.toLowerCase().includes(k) ||
      (c.name || '').toLowerCase().includes(k) ||
      (c.group_id || '').toLowerCase().includes(k)
  )
})

// 前端分页只切展示用的那一页；筛选或删除让结果变短时把页码夹回有效范围
const paged = computed(() => {
  const start = (page.value - 1) * PAGE_SIZE
  return filtered.value.slice(start, start + PAGE_SIZE)
})

watch(keyword, () => {
  page.value = 1
})

// 从设备页带着空间进来看一次；再从菜单回频道页时把筛选清掉
watch(
  () => route.query.keyword,
  kw => {
    keyword.value = typeof kw === 'string' ? kw : ''
  }
)

watch(
  () => filtered.value.length,
  len => {
    const maxPage = Math.max(1, Math.ceil(len / PAGE_SIZE))
    if (page.value > maxPage) page.value = maxPage
  }
)

/** 整行点进详情；删除与「近 24h」链接各自拦住冒泡，免得一次点击走两条路。 */
function handleRowClick(row: Channel) {
  router.push(`/channels/${row.channel_no}`)
}

async function fetchChannels() {
  loading.value = true
  loadError.value = ''
  try {
    const res: any = await getChannels({ skipErrorToast: true })
    channels.value = res.channels || []
  } catch (e) {
    loadError.value = describeRequestError(e)
  } finally {
    loading.value = false
  }
}

async function handleDelete(row: Channel) {
  try {
    await ElMessageBox.confirm(
      `确定删除频道 ${row.channel_no}（${row.name}）吗？删除后入站即刻 403，历史消息仍保留。`,
      '删除确认',
      { type: 'warning', confirmButtonType: 'danger', confirmButtonText: '删除' }
    )
    await deleteChannel(row.channel_no)
    ElMessage.success('已删除')
    fetchChannels()
  } catch (e) {
    // 用户取消或请求失败
  }
}

/** 重置密钥是安全动作：旧密钥立刻作废，确认框里说清"正在用它的程序会 401"。 */
async function handleRotate(row: Channel) {
  try {
    await ElMessageBox.confirm(
      `确定重置频道 ${row.channel_no}（${row.name || row.channel_no}）的密钥吗？旧密钥立即失效，正在用它投递的程序会收到 401。`,
      '重置密钥',
      { type: 'warning', confirmButtonType: 'danger', confirmButtonText: '重置' }
    )
  } catch {
    return // 用户取消
  }
  try {
    const res: any = await rotateChannelSecret(row.channel_no)
    secretMode.value = 'rotate'
    secretChannel.value = { channel_no: res.channel_no, secret: res.secret, name: res.name || '' }
    secretVisible.value = true
  } catch {
    // 拦截器已提示错误，页面保持原样
  }
}

// ---------- 新建频道 ----------

const createVisible = ref(false)
const creating = ref(false)
const devices = ref<Device[]>([])
const devicesLoading = ref(false)
const devicesLoaded = ref(false)
const devicesLoadError = ref('')
const createForm = reactive({ groupId: '', name: '', maxLevel: 'error', maxImages: 4 })
// 创建和重置共用同一个"只显示一次"的结果弹窗，文案随来源切换
const secretVisible = ref(false)
const secretMode = ref<'create' | 'rotate'>('create')
const secretChannel = ref<{ channel_no: string; secret: string; name: string } | null>(null)
const secretTitle = computed(() => (secretMode.value === 'create' ? '频道已创建' : '密钥已重置'))
const secretHint = computed(() =>
  secretMode.value === 'create'
    ? '关闭后无法再次查看；丢失只能重置密钥，旧密钥会立即失效。'
    : '旧密钥已立即失效，正在用它的程序会收到 401，请改用新密钥；关闭后无法再次查看。'
)

/** 空间没有名字表，只能从设备行里去重；顺手数一下每个空间有几台设备。 */
const spaceOptions = computed(() => {
  const counts = new Map<string, number>()
  for (const d of devices.value) {
    if (!d.group_id) continue
    counts.set(d.group_id, (counts.get(d.group_id) || 0) + 1)
  }
  return [...counts.entries()].map(([groupId, deviceCount]) => ({ groupId, deviceCount }))
})

async function fetchDevices() {
  devicesLoading.value = true
  devicesLoadError.value = ''
  try {
    const res: any = await getDevices({ skipErrorToast: true })
    devices.value = res.devices || []
    devicesLoaded.value = true
  } catch (e) {
    devicesLoadError.value = describeRequestError(e)
  } finally {
    devicesLoading.value = false
  }
}

async function openCreate() {
  resetCreate()
  createVisible.value = true
  await fetchDevices()
  // 只有一个空间时直接选上，少一次点击
  if (!createForm.groupId && spaceOptions.value.length === 1) {
    createForm.groupId = spaceOptions.value[0].groupId
  }
}

function resetCreate() {
  createForm.groupId = ''
  createForm.name = ''
  createForm.maxLevel = 'error'
  createForm.maxImages = 4
}

async function submitCreate() {
  if (!createForm.groupId) {
    ElMessage.warning('请选择频道所在的空间')
    return
  }
  creating.value = true
  try {
    const res: any = await createChannel({
      groupId: createForm.groupId,
      name: createForm.name.trim(),
      maxLevel: createForm.maxLevel,
      maxImages: createForm.maxImages
    })
    secretMode.value = 'create'
    secretChannel.value = {
      channel_no: res.channel_no,
      secret: res.secret,
      name: res.name || ''
    }
    createVisible.value = false
    secretVisible.value = true
    fetchChannels()
  } catch (e) {
    // 拦截器已提示错误，表单保持打开
  } finally {
    creating.value = false
  }
}

onMounted(fetchChannels)
</script>

<style scoped>
.channel-link,
.msg-link {
  color: var(--el-color-primary);
  text-decoration: none;
}

:deep(.clickable-row) {
  cursor: pointer;
}

.table-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 12px;
  font-size: var(--pb-font-label);
  line-height: var(--pb-line-label);
  color: var(--el-text-color-secondary);
}

.form-hint {
  margin-top: 4px;
  font-size: var(--pb-font-label);
  line-height: var(--pb-line-label);
  color: var(--el-text-color-secondary);
}

.load-error-body {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  font-size: var(--pb-font-small);
}

.space-count {
  float: right;
  margin-left: 12px;
  font-size: var(--pb-font-label);
  color: var(--el-text-color-secondary);
}

.result-desc {
  margin-top: 16px;
}

.copy-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.secret-text {
  word-break: break-all;
}
</style>
