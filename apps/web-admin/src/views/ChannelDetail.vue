<template>
  <div v-loading="loading">
    <PageHeader title="频道详情" description="这一条频道的治理参数与已加入的设备。">
      <template #actions>
        <el-button @click="$router.back()">返回</el-button>
      </template>
    </PageHeader>

    <LoadError
      v-if="loadError"
      :message="loadError"
      :loading="loading"
      @retry="fetchDetail"
    />
    <template v-else>
    <el-descriptions v-if="channel" :column="2" border>
      <el-descriptions-item label="频道号码">
        <div class="copy-row">
          <el-input :model-value="channel.channel_no" readonly size="small" class="copy-input pb-mono" />
          <CopyButton :text="channel.channel_no" label="频道号码" />
        </div>
      </el-descriptions-item>
      <el-descriptions-item label="名称">{{ channel.name || '-' }}</el-descriptions-item>
      <el-descriptions-item label="所属空间"><span class="pb-mono">{{ channel.group_id }}</span></el-descriptions-item>
      <el-descriptions-item label="创建时间"><span class="pb-mono">{{ formatTime(channel.created_at) }}</span></el-descriptions-item>
      <el-descriptions-item label="级别上限">
        <el-tag :type="levelTagType(channel.max_level)" size="small">{{ levelLabel(channel.max_level) }}</el-tag>
      </el-descriptions-item>
      <el-descriptions-item label="图片上限">{{ channel.max_images }}</el-descriptions-item>
      <el-descriptions-item label="限速（条/分）">{{ channel.rate_limit }}</el-descriptions-item>
      <el-descriptions-item label="单条体上限">{{ formatBytes(channel.max_body_bytes) }}</el-descriptions-item>
      <el-descriptions-item label="严格鉴权">{{ formatFlag(channel.strict_auth, '开启', '关闭') }}</el-descriptions-item>
      <el-descriptions-item label="免打扰">
        <el-tag v-if="channel.muted" type="danger" size="small" effect="plain">已免打扰</el-tag>
        <el-tag v-else type="success" size="small" effect="plain">正常</el-tag>
      </el-descriptions-item>
      <el-descriptions-item label="发送者白名单">{{ formatFlag(channel.sender_whitelist_mode, '仅白名单', '所有人') }}</el-descriptions-item>
      <el-descriptions-item label="每日消息额度">{{ formatQuota(channel.daily_msg_limit) }}</el-descriptions-item>
      <el-descriptions-item label="每日图片额度">{{ formatQuota(channel.daily_image_limit) }}</el-descriptions-item>
      <el-descriptions-item label="每日字节额度">{{ formatBytes(channel.daily_bytes_limit, true) }}</el-descriptions-item>
    </el-descriptions>

    <h3 class="section-title">已加入设备</h3>
    <el-table :data="devices" stripe border style="width: 100%">
      <el-table-column label="设备 ID" min-width="260">
        <template #default="{ row }">
          <div class="id-cell">
            <span class="id-text pb-mono" :title="row.device_id">{{ row.device_id }}</span>
            <CopyButton :text="row.device_id" label="设备 ID" />
          </div>
        </template>
      </el-table-column>
      <el-table-column prop="name" label="名称" min-width="120" show-overflow-tooltip />
      <el-table-column prop="platform" label="平台" width="100" />
      <el-table-column label="最近在线" width="170">
        <template #default="{ row }">
          <span class="pb-mono">{{ formatTime(row.last_seen_at) }}</span>
        </template>
      </el-table-column>
      <template #empty>
        <el-empty description="暂无设备加入" />
      </template>
    </el-table>
    </template>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import CopyButton from '@/components/CopyButton.vue'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import { getChannelDetail } from '@/api/channels'
import { describeRequestError } from '@/utils/request'
import type { Channel, Device } from '@/api/types'
import { formatTime, formatBytes, formatQuota, formatFlag, levelLabel, levelTagType } from '@/utils/format'

const route = useRoute()
const loading = ref(false)
const loadError = ref('')
const channel = ref<Channel | null>(null)
const devices = ref<Device[]>([])

async function fetchDetail() {
  loading.value = true
  loadError.value = ''
  channel.value = null
  try {
    const res: any = await getChannelDetail(String(route.params.channelNo), { skipErrorToast: true })
    channel.value = res.channel
    devices.value = res.devices || []
  } catch (e) {
    loadError.value = describeRequestError(e)
  } finally {
    loading.value = false
  }
}

onMounted(fetchDetail)
</script>

<style scoped>
.section-title {
  margin: 24px 0 12px;
  font-size: var(--pb-font-body);
  line-height: var(--pb-line-body);
}

/* 频道号码要能被整段拿走：只读输入框 + 一键复制，不是让人在表格里拖选 */
.copy-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.copy-input {
  width: 180px;
}

.id-cell {
  display: flex;
  align-items: center;
  gap: 4px;
  min-width: 0;
}

.id-text {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
