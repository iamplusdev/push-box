<template>
  <div v-loading="loading">
    <PageHeader title="概览" description="频道、设备与消息量的运行概况。">
      <template #actions>
        <el-button type="primary" :loading="loading" @click="fetchOverview">刷新</el-button>
      </template>
    </PageHeader>

    <LoadError
      v-if="loadError"
      :message="loadError"
      :loading="loading"
      @retry="fetchOverview"
    />
    <template v-else>
    <el-row :gutter="16" class="stat-row">
      <!-- 手机 2×2、窄屏两列、桌面四列：统计卡是纯数字，再窄就只剩两列还能读。
           每张卡都是去对应列表的入口——数字看完要能顺着点进去 -->
      <el-col :xs="12" :sm="12" :md="6">
        <router-link to="/channels" class="stat-link">
          <el-card shadow="hover" class="stat-card">
            <div class="stat-num">{{ stats.active_channels }}<span class="stat-sub">/ {{ stats.total_channels }}</span></div>
            <div class="stat-label">活跃频道 / 总数</div>
          </el-card>
        </router-link>
      </el-col>
      <el-col :xs="12" :sm="12" :md="6">
        <router-link to="/devices" class="stat-link">
          <el-card shadow="hover" class="stat-card">
            <div class="stat-num">{{ stats.active_devices }}<span class="stat-sub">/ {{ stats.total_devices }}</span></div>
            <div class="stat-label">在册设备 / 总数</div>
          </el-card>
        </router-link>
      </el-col>
      <el-col :xs="12" :sm="12" :md="6">
        <router-link to="/messages" class="stat-link">
          <el-card shadow="hover" class="stat-card">
            <div class="stat-num">{{ stats.messages_today }}</div>
            <div class="stat-label">今日消息</div>
          </el-card>
        </router-link>
      </el-col>
      <el-col :xs="12" :sm="12" :md="6">
        <router-link to="/messages" class="stat-link">
          <el-card shadow="hover" class="stat-card">
            <div class="stat-num">{{ stats.live_messages }}</div>
            <div class="stat-label">累计消息</div>
          </el-card>
        </router-link>
      </el-col>
    </el-row>

    <el-card shadow="never" class="chart-card">
      <template #header>
        <span>近 14 天消息量</span>
      </template>
      <div ref="chartEl" class="chart"></div>
      <el-empty
        v-if="!loading && trend.length === 0"
        :description="stats.total_channels === 0 ? '还没有频道：新建一个并接上投递地址，消息量就会出现在这里' : '近 14 天还没有消息'"
        :image-size="80"
      >
        <el-button v-if="stats.total_channels === 0" type="primary" @click="router.push('/channels')">
          去新建频道
        </el-button>
      </el-empty>
    </el-card>
    </template>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted, onBeforeUnmount, nextTick } from 'vue'
import { useRouter } from 'vue-router'
import * as echarts from 'echarts'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import { getOverview, type OverviewStats, type TrendPoint } from '@/api/messages'
import { describeRequestError } from '@/utils/request'

const router = useRouter()
const loading = ref(false)
const loadError = ref('')
const chartEl = ref<HTMLElement | null>(null)
let chart: echarts.ECharts | null = null

const stats = ref<OverviewStats>({
  total_channels: 0,
  active_channels: 0,
  total_devices: 0,
  active_devices: 0,
  live_messages: 0,
  messages_today: 0
})
const trend = ref<TrendPoint[]>([])

function renderChart() {
  if (!chartEl.value) return
  if (!chart) {
    chart = echarts.init(chartEl.value)
  }
  chart.setOption({
    tooltip: { trigger: 'axis' },
    grid: { left: 40, right: 20, top: 20, bottom: 30 },
    xAxis: {
      type: 'category',
      data: trend.value.map(t => t.day),
      axisLabel: { formatter: (v: string) => v.slice(5) }
    },
    yAxis: { type: 'value', minInterval: 1 },
    series: [{
      type: 'bar',
      data: trend.value.map(t => t.count),
      itemStyle: { color: '#0f7a4f', borderRadius: [3, 3, 0, 0] },
      barMaxWidth: 32
    }]
  })
}

function handleResize() {
  chart?.resize()
}

async function fetchOverview() {
  loading.value = true
  loadError.value = ''
  try {
    const res = await getOverview({ skipErrorToast: true })
    stats.value = res.stats
    trend.value = res.trend || []
    await nextTick()
    renderChart()
  } catch (e) {
    loadError.value = describeRequestError(e)
    // 错误行会把图表容器整个换掉；旧实例指向已脱离文档的节点，重试时必须重建
    chart?.dispose()
    chart = null
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  fetchOverview()
  window.addEventListener('resize', handleResize)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', handleResize)
  chart?.dispose()
  chart = null
})
</script>

<style scoped>
.stat-row {
  margin-bottom: 16px;
}

.stat-link {
  display: block;
  color: inherit;
  text-decoration: none;
}

.stat-card {
  text-align: center;
}

/* 统计数字原来 30px——规范只有六档，最大 20。数字仍靠字重与留白压住，不靠再大一号 */
.stat-num {
  font-size: var(--pb-font-h1);
  line-height: var(--pb-line-h1);
  font-weight: 600;
  color: var(--el-text-color-primary);
}

.stat-sub {
  font-size: var(--pb-font-small);
  font-weight: 400;
  color: var(--el-text-color-secondary);
  margin-left: 4px;
}

.stat-label {
  font-size: var(--pb-font-small);
  color: var(--el-text-color-secondary);
  margin-top: 4px;
}

.chart {
  height: 300px;
  width: 100%;
}
</style>
