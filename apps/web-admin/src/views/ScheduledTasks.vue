<template>
  <div>
    <PageHeader title="定时推送" description="按 cron 计划自动发送的消息；停用后不再触发，历史执行记录保留。">
      <template #actions>
        <el-select v-model="categoryFilter" placeholder="全部分类" clearable style="width: 160px">
          <el-option
            v-for="c in categoryOptions"
            :key="c"
            :label="c === UNSET ? '未分类' : c"
            :value="c"
          />
        </el-select>
        <el-select v-model="sortBy" style="width: 150px">
          <el-option label="按创建时间" value="created" />
          <el-option label="按下次触发" value="next" />
        </el-select>
        <el-input
          v-model="keyword"
          placeholder="搜索任务名 / 频道"
          clearable
          style="width: 240px"
        >
          <template #prefix>
            <el-icon><Search /></el-icon>
          </template>
        </el-input>
        <el-button type="primary" :loading="loading" @click="fetchTasks">刷新</el-button>
        <el-button type="primary" plain @click="openCreate">新建任务</el-button>
      </template>
    </PageHeader>

    <LoadError
      v-if="loadError"
      :message="loadError"
      :loading="loading"
      @retry="fetchTasks"
    />
    <el-table
      v-else
      v-loading="loading"
      :data="paged"
      stripe
      border
      style="width: 100%"
      row-class-name="clickable-row"
      @row-click="openEdit"
    >
      <el-table-column prop="name" label="任务名" min-width="140" show-overflow-tooltip />
      <el-table-column label="分类" width="120" show-overflow-tooltip>
        <template #default="{ row }">
          <span v-if="row.category">{{ row.category }}</span>
          <span v-else class="unset">未分类</span>
        </template>
      </el-table-column>
      <el-table-column label="目标频道" width="180">
        <template #default="{ row }">
          <router-link
            :to="`/channels/${row.channel_no}`"
            class="channel-link pb-mono"
            @click.stop
          >
            {{ row.channel_no }}
          </router-link>
          <span class="channel-name">{{ row.channel_name }}</span>
        </template>
      </el-table-column>
      <el-table-column label="cron" width="160">
        <template #default="{ row }">
          <el-tooltip
            :content="row.cron_expr"
            placement="top"
            :disabled="!isMultiCron(row.cron_expr)"
          >
            <span class="pb-mono">{{ cronSummary(row.cron_expr) }}</span>
          </el-tooltip>
        </template>
      </el-table-column>
      <el-table-column prop="timezone" label="时区" width="150" show-overflow-tooltip />
      <el-table-column label="正文预览" min-width="160">
        <template #default="{ row }">
          <div class="pb-clamp2" :title="row.content_head">{{ row.content_head }}</div>
        </template>
      </el-table-column>
      <el-table-column label="级别" width="80" align="center">
        <template #default="{ row }">
          <el-tag :type="levelTagType(row.level || 'info')" size="small">
            {{ levelLabel(row.level || 'info') }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="启用" width="80" align="center">
        <template #default="{ row }">
          <el-switch
            :model-value="row.enabled === 1"
            :loading="toggling === row.task_id"
            @click.stop
            @change="handleToggle(row, $event as boolean)"
          />
        </template>
      </el-table-column>
      <el-table-column label="下次触发" width="170">
        <template #default="{ row }">
          <el-tooltip
            :content="`本机时间 ${formatTime(row.next_fire_at)}`"
            placement="top"
            :disabled="row.enabled !== 1 || !row.next_fire_at"
          >
            <span class="pb-mono">{{
              row.enabled === 1 ? formatInZone(row.next_fire_at, row.timezone) : '-'
            }}</span>
          </el-tooltip>
          <div v-if="row.enabled === 1 && row.next_fire_at" class="until-hint">
            {{ untilText(row.next_fire_at) }}
          </div>
        </template>
      </el-table-column>
      <el-table-column label="上次执行" width="200" align="center">
        <template #default="{ row }">
          <template v-if="row.auto_paused">
            <el-tag type="warning" size="small" effect="plain">自动暂停</el-tag>
            <div class="paused-reason" :title="row.last_error">{{ row.last_error }}</div>
          </template>
          <el-tooltip v-else-if="row.last_error" :content="row.last_error" placement="top">
            <el-tag type="danger" size="small" effect="plain">失败</el-tag>
          </el-tooltip>
          <el-tag v-else-if="row.last_result === 'ok'" type="success" size="small" effect="plain">
            成功
          </el-tag>
          <el-tag v-else type="info" size="small" effect="plain">未触发</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="上次时间" width="170">
        <template #default="{ row }">
          <el-tooltip
            :content="`本机时间 ${formatTime(row.last_fire_at)}`"
            placement="top"
            :disabled="!row.last_fire_at"
          >
            <span class="pb-mono">{{ formatInZone(row.last_fire_at, row.timezone) }}</span>
          </el-tooltip>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="190" fixed="right">
        <template #default="{ row }">
          <el-button type="primary" link @click.stop="openEdit(row)">编辑</el-button>
          <el-dropdown trigger="click" @command="(cmd: string) => handleRowCommand(row, cmd)">
            <el-button link type="primary" class="row-more" @click.stop>更多</el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="run" :disabled="running === row.task_id">
                  立即执行一次
                </el-dropdown-item>
                <el-dropdown-item command="duplicate">另存副本</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
          <el-button type="danger" link @click.stop="handleDelete(row)">删除</el-button>
        </template>
      </el-table-column>
      <template #empty>
        <el-empty :description="tasks.length === 0 ? '暂无定时任务' : '没有符合筛选的定时任务'">
          <el-button v-if="tasks.length === 0" type="primary" @click="openCreate">
            新建第一条定时任务
          </el-button>
          <el-button v-else @click="clearFilters">清除筛选</el-button>
        </el-empty>
      </template>
    </el-table>

    <div class="table-footer" v-if="!loading && !loadError && tasks.length > 0">
      <span
        >共 {{ tasks.length }} 条定时任务<template v-if="keyword || categoryFilter"
          >，筛选后 {{ filtered.length }} 条</template
        ></span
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
      v-model="dialogVisible"
      :title="editingId ? '编辑定时任务' : '新建定时任务'"
      width="min(680px, 92vw)"
      :close-on-click-modal="false"
      :before-close="handleDialogClose"
      @closed="resetDraft"
    >
      <el-collapse v-model="jsonPanel" class="json-panel">
        <el-collapse-item name="json">
          <template #title>
            <span class="json-title">从 API JSON 回填</span>
            <span class="json-sub">只回显到表单，不会提交；凭据字段一律忽略</span>
          </template>
          <el-input
            v-model="jsonDraft"
            type="textarea"
            :rows="4"
            class="pb-mono"
            placeholder='{"channel":"32941977","sender_id":"…","title":"…","content":"…"}'
          />
          <div class="paste-actions">
            <el-button size="small" type="primary" plain @click="applyJson">识别并填入</el-button>
            <el-button size="small" @click="jsonDraft = ''">清空</el-button>
            <span class="paste-hint">
              认得的键：channel / sender_id / sender_avatar / sender_name / title / level / content / images；
              secret、type、msg_key、ts、nonce、sign、url 与其它键都忽略，cron 与时区不受影响
            </span>
          </div>
        </el-collapse-item>
      </el-collapse>

      <el-form :model="form" label-width="90px" class="task-form">
        <el-tabs v-model="formTab" class="form-tabs">
          <el-tab-pane name="basic">
            <template #label>
              <span class="tab-label">基本<span v-if="basicError.length" class="tab-dot" /></span>
            </template>
            <el-form-item label="任务名">
              <el-input v-model="form.name" maxlength="64" placeholder="例如：每日晨报" />
            </el-form-item>
            <el-form-item label="分类">
              <el-select
                v-model="form.category"
                placeholder="选已有分类，或直接输入新建一个"
                filterable
                allow-create
                default-first-option
                clearable
                style="width: 100%"
              >
                <el-option v-for="c in namedCategories" :key="c" :label="c" :value="c" />
              </el-select>
              <div class="field-hint">
                自由标签，32 字以内；留空的任务在上方筛选里选「未分类」能找到
              </div>
            </el-form-item>
            <el-form-item label="目标频道" required>
              <el-select v-model="form.channelNo" placeholder="选择频道" filterable style="width: 100%">
                <el-option
                  v-for="c in channels"
                  :key="c.channel_no"
                  :label="`${c.channel_no} · ${c.name}`"
                  :value="c.channel_no"
                />
              </el-select>
              <div v-if="channelsLoadError" class="field-hint field-hint-error">
                {{ channelsLoadError }}
                <el-button link type="primary" size="small" @click="fetchChannels">重试</el-button>
              </div>
              <div v-else-if="channels.length === 0" class="field-hint">
                还没有任何频道：先到「频道管理」新建一个，再回来选目标频道
              </div>
            </el-form-item>
            <el-form-item label="标题">
              <el-input v-model="form.title" maxlength="512" placeholder="可留空" />
            </el-form-item>
            <el-form-item label="级别">
              <el-radio-group v-model="form.level">
                <el-radio-button value="info">普通</el-radio-button>
                <el-radio-button value="warning">警告</el-radio-button>
                <el-radio-button value="error">错误</el-radio-button>
              </el-radio-group>
              <span class="hint">最终生效级别仍受频道上限截断</span>
            </el-form-item>
            <el-form-item label="启用">
              <el-switch v-model="form.enabled" :active-value="1" :inactive-value="0" />
            </el-form-item>
          </el-tab-pane>

          <el-tab-pane name="content">
            <template #label>
              <span class="tab-label">内容<span v-if="contentError.length" class="tab-dot" /></span>
            </template>
            <el-form-item label="正文" required>
              <el-input
                v-model="form.content"
                type="textarea"
                :rows="6"
                placeholder="到点按这条内容下发一条消息，与外部系统调 POST /message 等价"
              />
              <div class="variables">
                <div class="variables-head">
                  <span class="variables-title">可用变量</span>
                  <span class="variables-sub">点一下插入到正文末尾，悬停看说明</span>
                </div>
                <div v-for="group in variableGroups" :key="group.label" class="variable-group">
                  <span class="variable-group-label">{{ group.label }}</span>
                  <div class="variable-chips">
                    <el-tooltip
                      v-for="v in group.items"
                      :key="v.token"
                      :content="v.desc"
                      placement="top"
                    >
                      <el-tag size="small" class="variable-tag pb-mono" @click="insertVariable(v.token)">
                        {{ v.token }}
                      </el-tag>
                    </el-tooltip>
                  </div>
                </div>
              </div>
              <div class="field-hint">
                认不出的变量会原样留在正文里；渲染后超过频道 max_body_bytes 的任务存不下来
              </div>
            </el-form-item>
            <el-form-item label="图片外链">
              <div class="images">
                <div v-for="(url, index) in form.images" :key="index" class="image-item">
                  <div class="image-row">
                    <div
                      v-if="thumbVisible(url)"
                      class="image-thumb"
                      title="图片地址可达时显示缩略图；加载不了就收起"
                    >
                      <img
                        :src="url.trim()"
                        alt=""
                        loading="lazy"
                        referrerpolicy="no-referrer"
                        @error="markThumbBroken(url)"
                      />
                    </div>
                    <el-input :model-value="url" :placeholder="IMAGE_URL_HINT"
                      @update:model-value="setImage(index, $event)" />
                    <el-button @click="removeImage(index)">移除</el-button>
                  </div>
                  <div v-if="imageError(url)" class="row-error">{{ imageError(url) }}</div>
                </div>
                <el-button
                  v-if="form.images.length < maxImages"
                  link
                  type="primary"
                  @click="addImage"
                >
                  + 添加图片（最多 {{ maxImages }} 条）
                </el-button>
              </div>
            </el-form-item>
          </el-tab-pane>

          <el-tab-pane name="schedule">
            <template #label>
              <span class="tab-label">计划<span v-if="scheduleError.length" class="tab-dot" /></span>
            </template>
            <el-form-item label="快捷添加">
              <div class="quick-add">
                <el-radio-group v-model="quickKind" size="small">
                  <el-radio-button value="daily">每天</el-radio-button>
                  <el-radio-button value="workday">工作日</el-radio-button>
                  <el-radio-button value="weekly">每周</el-radio-button>
                  <el-radio-button value="monthly">每月</el-radio-button>
                  <el-radio-button value="hourly">每小时</el-radio-button>
                  <el-radio-button value="minutes">每 N 分钟</el-radio-button>
                </el-radio-group>
                <div class="quick-controls">
                  <el-select
                    v-if="quickKind === 'weekly'"
                    v-model="quickWeekday"
                    style="width: 96px"
                  >
                    <el-option
                      v-for="d in weekdayOptions"
                      :key="d.value"
                      :label="d.label"
                      :value="d.value"
                    />
                  </el-select>
                  <el-select v-if="quickKind === 'monthly'" v-model="quickDay" style="width: 112px">
                    <el-option v-for="d in dayOptions" :key="d" :label="`${d} 号`" :value="d" />
                  </el-select>
                  <el-select v-if="quickKind === 'minutes'" v-model="quickEvery" style="width: 122px">
                    <el-option
                      v-for="n in everyOptions"
                      :key="n"
                      :label="n === 1 ? '每分钟' : `每 ${n} 分钟`"
                      :value="n"
                    />
                  </el-select>
                  <el-time-picker
                    v-if="quickNeedsTime"
                    v-model="quickTime"
                    format="HH:mm"
                    value-format="HH:mm"
                    :clearable="false"
                    placeholder="09:00"
                    style="width: 120px"
                  />
                  <el-button type="primary" plain @click="applyQuickCron">加入计划</el-button>
                </div>
                <div class="quick-preview">
                  <span>生成</span>
                  <code class="pb-mono">{{ quickCron }}</code>
                  <span class="quick-summary">{{ quickSummary }}</span>
                </div>
                <div v-if="quickHint" class="quick-hint">{{ quickHint }}</div>
                <div class="field-hint">
                  选好频率和时间，点「加入计划」就会生成 cron；「工作日 + 周末」两种作息就再选一次加入。
                </div>
              </div>
            </el-form-item>
            <el-form-item label="cron" required>
              <div class="cron-rows">
                <div v-for="(_, index) in cronRows" :key="index" class="cron-row-wrap">
                  <div class="cron-row">
                    <el-input v-model="cronRows[index]" placeholder="0 0 9 * * *" />
                    <span v-if="rowNextFire(cronRows[index])" class="cron-row-next">
                      下次 {{ rowNextFire(cronRows[index]) }}
                    </span>
                    <el-button
                      link
                      type="danger"
                      :disabled="cronRows.length <= 1"
                      @click="removeCronRow(index)"
                    >
                      删除
                    </el-button>
                  </div>
                  <div v-if="cronLineError(cronRows[index])" class="row-error">
                    {{ cronLineError(cronRows[index]) }}
                  </div>
                </div>
                <el-button
                  v-if="cronRows.length < MAX_CRONS"
                  link
                  type="primary"
                  @click="addCronRow"
                >
                  + 添加一条（最多 {{ MAX_CRONS }} 条，触发取最近的一次）
                </el-button>
              </div>
              <div class="hint">
                每行一条，需要 6 段（秒 分 时 日 月 周），Spring 不认 5 段 unix cron。
                秒字段必须写 0：扫描每 15 秒一轮、同一分钟只投一条，秒级规则会被并成每分钟一条。
                上面快捷添加已经替你写好，这里适合直接改或粘贴；每条的下次触发点「预览」会标在对应行上
              </div>
            </el-form-item>
            <el-form-item label="时区">
              <el-select
                v-model="form.timezone"
                placeholder="Asia/Shanghai"
                filterable
                allow-create
                default-first-option
                style="width: 100%"
              >
                <el-option
                  v-for="z in timezoneOptions"
                  :key="z.value"
                  :label="z.label"
                  :value="z.value"
                />
              </el-select>
              <div v-if="!timezoneValid" class="row-error">
                时区不合法：请填 IANA 时区名，例如 Asia/Shanghai、UTC
              </div>
              <div class="field-hint">
                cron 的「每天 09:00」和正文里的时间变量都按这个时区算；可以直接输入任意 IANA 时区名。
                正文里写 ${timezone:其他区域} 不会生效——定时任务只认这里选的时区
              </div>
            </el-form-item>
          </el-tab-pane>

          <el-tab-pane name="sender">
            <template #label>
              <span class="tab-label">发送者<span v-if="senderError.length" class="tab-dot" /></span>
            </template>
            <el-form-item label="发送者">
              <el-input v-model="form.senderName" maxlength="64" placeholder="显示名，可留空" />
            </el-form-item>
            <el-form-item label="发送者 ID">
              <el-input v-model="form.senderId" maxlength="64" placeholder="留空按 scheduled 发送" />
              <div class="field-hint">
                客户端按它把消息归到同一个发送者会话；与外部系统调 <code>POST /message</code> 的 sender_id 是同一个字段
              </div>
            </el-form-item>
            <el-form-item label="发送者头像">
              <el-input v-model="form.senderAvatar" maxlength="1024" :placeholder="AVATAR_URL_HINT" />
              <div class="field-hint">
                只收 http(s) 图片地址，触发时由服务端转存；<code>data:</code> 内联头像超过列宽 1024，先传到图床再填
              </div>
            </el-form-item>
          </el-tab-pane>
        </el-tabs>
      </el-form>
      <template #footer>
        <div class="dialog-footer">
          <div>
            <el-button :loading="previewLoading" @click="handlePreview">预览</el-button>
            <el-button :loading="testing" @click="handlePushTest">推送测试</el-button>
          </div>
          <div>
            <el-button @click="requestCloseDialog">取消</el-button>
            <el-button type="primary" :loading="saving" @click="handleSave">保存</el-button>
          </div>
        </div>
      </template>
    </el-dialog>

    <el-dialog v-model="previewVisible" title="消息预览" width="min(560px, 92vw)" append-to-body>
      <div v-if="preview" class="preview">
        <div class="preview-meta">
          <el-tag size="small" type="info" effect="plain">{{ preview.timezone }}</el-tag>
          <span>最近一次触发 {{ formatInZone(preview.next_fire_at, preview.timezone) }}</span>
          <span :class="['preview-bytes', { 'over-limit': preview.over_limit }]">
            {{ preview.bytes }} / {{ preview.max_body_bytes }} 字节
          </span>
        </div>
        <div v-if="preview.next_fires && preview.next_fires.length > 1" class="preview-next">
          <div v-for="fire in preview.next_fires" :key="fire.cron" class="preview-next-row">
            <code class="pb-mono">{{ fire.cron }}</code>
            <span>{{ formatInZone(fire.next_fire_at, preview.timezone) }}</span>
          </div>
        </div>
        <el-alert
          v-if="preview.over_limit"
          type="error"
          :closable="false"
          show-icon
          title="渲染后超过该频道的 max_body_bytes，保存会被拒绝"
        />
        <div class="preview-bubble">
          <div class="preview-sender">
            <el-tag size="small" :type="levelTagType(effectiveLevel)" effect="plain">
              {{ levelLabel(effectiveLevel) }}
            </el-tag>
            <span v-if="levelCapped" class="preview-level-note">受频道上限截断</span>
            <span>{{ form.senderName || '（未填发送者）' }}</span>
            <span class="preview-sender-id pb-mono">sender_id：{{ form.senderId || 'scheduled' }}</span>
          </div>
          <div v-if="form.title" class="preview-title">{{ form.title }}</div>
          <div class="preview-content">{{ preview.content || '（正文为空）' }}</div>
          <div v-if="previewImages.length" class="preview-images">
            <div v-for="(url, index) in previewImages" :key="index" class="preview-image">
              <img :src="url" alt="" loading="lazy" referrerpolicy="no-referrer" />
            </div>
          </div>
        </div>
        <div class="field-hint preview-hint">
          ${now} 按预览这一刻渲染，${scheduled_at} 按所有规则里最近的那一次渲染；到点真正发出时这两个值会变。
        </div>
      </div>
      <template #footer>
        <el-button @click="previewVisible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, watch, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Search } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import {
  getScheduledTasks,
  getScheduledTask,
  createScheduledTask,
  updateScheduledTask,
  setScheduledTaskEnabled,
  runScheduledTask,
  deleteScheduledTask,
  previewScheduledTask,
  testScheduledTask
} from '@/api/scheduledTasks'
import type { ScheduledTaskInput, ScheduledTaskPreview } from '@/api/scheduledTasks'
import { getChannels } from '@/api/channels'
import type { Channel, ScheduledTask } from '@/api/types'
import { formatInZone, formatTime, levelLabel, levelTagType } from '@/utils/format'
import { describeRequestError } from '@/utils/request'

const PAGE_SIZE = 20

const loading = ref(false)
const loadError = ref('')
const saving = ref(false)
const tasks = ref<ScheduledTask[]>([])
const channels = ref<Channel[]>([])
const channelsLoadError = ref('')
const keyword = ref('')
const categoryFilter = ref('')
/** 默认保持服务端的"新任务在前"；切到 next 时把停用任务沉底。 */
const sortBy = ref<'created' | 'next'>('created')
const page = ref(1)
const toggling = ref('')
const running = ref('')
const dialogVisible = ref(false)
const editingId = ref('')
/** 表单四个分组：字段多到一屏放不下，攒在一个滚动表单里找「时区」要来回滚。 */
type FormTab = 'basic' | 'content' | 'schedule' | 'sender'
const formTab = ref<FormTab>('basic')
/** 折叠的 JSON 区默认收起：它是旁路入口，不该占着表单最上面的位置。 */
const jsonPanel = ref<string[]>([])
const previewVisible = ref(false)
const previewLoading = ref(false)
const testing = ref(false)
const preview = ref<ScheduledTaskPreview | null>(null)

/**
 * 筛选下拉里"未分类"用的哨兵值。不能用空串当它的 value：el-select 里空串等于没选，
 * 选中后显示的是 placeholder，看不出自己到底筛的是哪一档。
 */
const UNSET = '__unset__'

const DEFAULT_CRON = '0 0 9 * * *'

const emptyForm = (): ScheduledTaskInput => ({
  channelNo: '',
  name: '',
  title: '',
  content: '',
  level: 'info',
  senderName: '',
  senderId: '',
  senderAvatar: '',
  images: [],
  cronExpr: DEFAULT_CRON,
  enabled: 1,
  category: '',
  timezone: 'Asia/Shanghai'
})
const form = ref<ScheduledTaskInput>(emptyForm())

/**
 * 粘贴进来的 API JSON 只做回显：留在组件内存里，不提交、不落 localStorage、不写日志
 * （那段 JSON 里有 secret）。对话框一关就清掉。
 */
const jsonDraft = ref('')

/** 与服务端 MAX_CRONS 一致：多到这程度已经是在写调度表，不是在配一条消息了。 */
const MAX_CRONS = 8
/** cron 在表单里是一行一条，提交时才拼成换行串；form.cronExpr 只做载荷字段。 */
const cronRows = ref<string[]>([DEFAULT_CRON])
/** 上一次预览算出的每条规则的下次触发，用来贴回对应行；规则或时区一改就作废。 */
const cronNextFires = ref<Record<string, number>>({})

watch([cronRows, () => form.value.timezone], () => {
  cronNextFires.value = {}
}, { deep: true })

type QuickKind = 'daily' | 'workday' | 'weekly' | 'monthly' | 'hourly' | 'minutes'
const quickKind = ref<QuickKind>('daily')
const quickTime = ref('09:00')
/** 周一 = 1 … 周六 = 6，周日 = 0：Spring cron 的 0/7 都是周日，这里统一写 0。 */
const quickWeekday = ref(1)
const quickDay = ref(1)
const quickEvery = ref(5)

const weekdayOptions = [
  { value: 1, label: '周一' },
  { value: 2, label: '周二' },
  { value: 3, label: '周三' },
  { value: 4, label: '周四' },
  { value: 5, label: '周五' },
  { value: 6, label: '周六' },
  { value: 0, label: '周日' }
]
const dayOptions = Array.from({ length: 31 }, (_, i) => i + 1)
const everyOptions = [1, 5, 10, 15, 20, 30]

const quickNeedsTime = computed(() => quickKind.value !== 'hourly' && quickKind.value !== 'minutes')

function pad2(n: number) {
  return String(n).padStart(2, '0')
}

const quickClock = computed(() => {
  const [h, m] = (quickTime.value || '09:00').split(':').map(v => Number.parseInt(v, 10))
  return {
    h: Number.isFinite(h) && h >= 0 && h <= 23 ? h : 9,
    m: Number.isFinite(m) && m >= 0 && m <= 59 ? m : 0
  }
})

const quickCron = computed(() => {
  const { h, m } = quickClock.value
  switch (quickKind.value) {
    case 'daily':
      return `0 ${m} ${h} * * *`
    case 'workday':
      return `0 ${m} ${h} * * 1-5`
    case 'weekly':
      return `0 ${m} ${h} * * ${quickWeekday.value}`
    case 'monthly':
      return `0 ${m} ${h} ${quickDay.value} * *`
    case 'hourly':
      return '0 0 * * * *'
    case 'minutes':
      return quickEvery.value === 1 ? '0 * * * * *' : `0 */${quickEvery.value} * * * *`
  }
})

const quickSummary = computed(() => {
  const time = `${pad2(quickClock.value.h)}:${pad2(quickClock.value.m)}`
  switch (quickKind.value) {
    case 'daily':
      return `每天 ${time}`
    case 'workday':
      return `工作日 ${time}`
    case 'weekly':
      return `每周${(weekdayOptions.find(d => d.value === quickWeekday.value)?.label || '周一').slice(1)} ${time}`
    case 'monthly':
      return `每月 ${quickDay.value} 号 ${time}`
    case 'hourly':
      return '每小时整点'
    case 'minutes':
      return quickEvery.value === 1 ? '每分钟' : `每 ${quickEvery.value} 分钟`
  }
})

const quickHint = computed(() => {
  if (quickKind.value === 'monthly' && quickDay.value > 28) {
    return '29–31 号在短月会跳过，例如 2 月没有 31 号'
  }
  if (quickKind.value === 'minutes' && quickEvery.value === 1) {
    return '每分钟都发一条；正文长、频道多时要留意限流'
  }
  return ''
})

/** 列表里多行 cron 只露第一条 + 条数，完整内容走 tooltip。 */
function isMultiCron(expr: string) {
  return (expr || '').split(/\r?\n/).filter(line => line.trim()).length > 1
}

function cronSummary(expr: string) {
  const lines = (expr || '').split(/\r?\n/).map(line => line.trim()).filter(Boolean)
  if (lines.length === 0) return ''
  return lines.length === 1 ? lines[0] : `${lines[0]} 等 ${lines.length} 条`
}

function addCronRow() {
  if (cronRows.value.length < MAX_CRONS) {
    cronRows.value.push('')
  }
}

function removeCronRow(index: number) {
  if (cronRows.value.length > 1) {
    cronRows.value.splice(index, 1)
  }
}

/**
 * 快捷添加：用"频率 + 时间"拼出 cron，不想碰表达式的用户选两下就能排好。
 * 默认那条 09:00 还没动过时直接替换，避免新建任务一上来就多出两条重复规则；
 * 已有自定义规则时按"再加一条"处理，工作日 + 周末这种组合就是点两次出来的。
 */
function applyQuickCron() {
  const cron = quickCron.value
  const rows = cronRows.value.map(line => line.trim()).filter(Boolean)
  if (rows.length === 1 && rows[0] === DEFAULT_CRON) {
    cronRows.value = [cron]
    ElMessage.success(`计划已设为「${quickSummary.value}」`)
    return
  }
  if (rows.includes(cron)) {
    ElMessage.info('这条规则已经在计划里了')
    return
  }
  if (cronRows.value.length >= MAX_CRONS) {
    ElMessage.warning(`最多 ${MAX_CRONS} 条 cron`)
    return
  }
  if (cronRows.value.length === 1 && !cronRows.value[0].trim()) {
    cronRows.value = [cron]
  } else {
    cronRows.value.push(cron)
  }
  ElMessage.success(`已加入「${quickSummary.value}」`)
}

/** 提交/预览前把行收口成换行串；空行不算一条。 */
function collectCrons(): string[] {
  return cronRows.value.map(line => line.trim()).filter(Boolean)
}

/**
 * 秒字段只收 0：扫描每 15 秒一轮，且同一分钟共用一个 msg_key——
 * 秒步长写法（例如每 30 秒）看着更密，实际会被幂等并成每分钟一条。与其静默变味，不如在保存前说清。
 */
function cronLineError(line: string): string {
  const parts = line.trim().split(/\s+/)
  if (parts.length !== 6) return '需要 6 段：秒 分 时 日 月 周'
  if (parts[0] !== '0') {
    return '秒字段必须写 0：调度器 15 秒扫一次、同一分钟只投一条，秒级规则会被合并；每分钟请用 0 * * * * *'
  }
  return ''
}

/** 与调度器同一把尺子：只收 http(s)，最长 1024（与 sender_avatar 列宽一致）。 */
function isValidHttpUrl(url: string): boolean {
  return url.length <= 1024 && /^https?:\/\/\S+$/i.test(url)
}

/** 图片行的即时错误；空行不算错——它只是还没填，提交时会被过滤掉。 */
function imageError(url: string): string {
  const value = (url || '').trim()
  if (!value) return ''
  return isValidHttpUrl(value) ? '' : '只收 1024 字符内的 http(s) 地址'
}

/**
 * 缩略图只做"尽力而为"：外链能不能取到只有浏览器知道，这里不做 HEAD 探测——
 * 跨域 HEAD 多半被 CORS 挡下，判断反而更不准；也避免让服务端替用户去抓任意地址。
 */
const brokenThumbs = ref<Set<string>>(new Set())

function thumbVisible(url: string): boolean {
  const value = (url || '').trim()
  return isValidHttpUrl(value) && !brokenThumbs.value.has(value)
}

function markThumbBroken(url: string) {
  const value = (url || '').trim()
  if (!value) return
  brokenThumbs.value = new Set(brokenThumbs.value).add(value)
}

/** 空时区按默认值处理（服务端落到 Asia/Shanghai），所以空串算合法。 */
const timezoneValid = computed(() => {
  const zone = (form.value.timezone || '').trim()
  if (!zone) return true
  try {
    new Intl.DateTimeFormat('en-US', { timeZone: zone })
    return true
  } catch (e) {
    return false
  }
})

/** 四组即时校验：Tab 上的红点、行内红字、保存前的统一拦截都读这一份。 */
const basicError = computed(() => {
  const out: string[] = []
  const category = (form.value.category || '').trim()
  if (category.length > 32) out.push(`分类不能超过 32 字，现在是 ${category.length} 字`)
  if (!form.value.channelNo) out.push('请选择目标频道')
  return out
})

const contentError = computed(() => {
  const out: string[] = []
  if (!form.value.content.trim()) out.push('正文不能为空')
  const urls = form.value.images.map(url => url.trim()).filter(Boolean)
  for (let i = 0; i < urls.length; i++) {
    if (!isValidHttpUrl(urls[i])) out.push(`第 ${i + 1} 张图片只收 1024 字符内的 http(s) 地址`)
  }
  if (urls.length > maxImages.value) out.push(`图片最多 ${maxImages.value} 张`)
  return out
})

const scheduleError = computed(() => {
  const out: string[] = []
  if (collectCrons().length === 0) out.push('cron 表达式必填')
  for (let i = 0; i < cronRows.value.length; i++) {
    const line = cronRows.value[i].trim()
    if (!line) continue
    const message = cronLineError(line)
    if (message) out.push(`第 ${i + 1} 条 cron：${message}`)
  }
  if (!timezoneValid.value) out.push('时区不合法：请填 IANA 时区名，例如 Asia/Shanghai、UTC')
  return out
})

const senderError = computed(() => {
  const avatar = (form.value.senderAvatar || '').trim()
  if (avatar && !isValidHttpUrl(avatar)) {
    return ['发送者头像只收 1024 字符内的 http(s) 地址']
  }
  return []
})

/** 预览与保存共用：先把人送到第一处出错的 Tab，再报那一条。 */
function validateBeforeSubmit(): boolean {
  const groups: [FormTab, string[]][] = [
    ['basic', basicError.value],
    ['content', contentError.value],
    ['schedule', scheduleError.value],
    ['sender', senderError.value]
  ]
  const first = groups.find(([, errors]) => errors.length > 0)
  if (!first) return true
  focusTab(first[0])
  ElMessage.warning(first[1][0])
  return false
}

/**
 * 推送测试只关心消息本身：频道、正文、图片、发送者、时区；cron 不参与校验——
 * 规则没写完也可以先真实发一条看看客户端收到的样子。服务端同样忽略 cron。
 */
function validateForPushTest(): boolean {
  const groups: [FormTab, string[]][] = [
    ['basic', basicError.value],
    ['content', contentError.value],
    ['sender', senderError.value]
  ]
  const first = groups.find(([, errors]) => errors.length > 0)
  if (first) {
    focusTab(first[0])
    ElMessage.warning(first[1][0])
    return false
  }
  if (!timezoneValid.value) {
    focusTab('schedule')
    ElMessage.warning('时区不合法：请填 IANA 时区名，例如 Asia/Shanghai、UTC')
    return false
  }
  return true
}

function rowNextFire(cron: string) {
  const at = cronNextFires.value[cron.trim()]
  return at ? formatInZone(at, form.value.timezone || 'Asia/Shanghai') : ''
}

/** 常用时区；下拉可过滤也可直接输入，所以这里只是"顺手"的候选，不是白名单。 */
const timezoneOptions = [
  { value: 'Asia/Shanghai', label: 'Asia/Shanghai（北京时间）' },
  { value: 'Asia/Hong_Kong', label: 'Asia/Hong_Kong' },
  { value: 'Asia/Singapore', label: 'Asia/Singapore' },
  { value: 'Asia/Tokyo', label: 'Asia/Tokyo' },
  { value: 'UTC', label: 'UTC' },
  { value: 'Europe/London', label: 'Europe/London' },
  { value: 'Europe/Berlin', label: 'Europe/Berlin' },
  { value: 'America/New_York', label: 'America/New_York' },
  { value: 'America/Los_Angeles', label: 'America/Los_Angeles' },
  { value: 'Australia/Sydney', label: 'Australia/Sydney' }
]

/** 正文里能用的占位符。与 packages/core 的 Templates 一一对应，改动时两边要一起改。 */
const variableGroups = [
  {
    label: '时间',
    items: [
      { token: '${now}', desc: '当前时间，2026-10-24 09:00:00' },
      { token: '${now:yyyy-MM-dd}', desc: '自定义格式，Java DateTimeFormatter 写法' },
      { token: '${date}', desc: '当天日期，2026-10-24' },
      { token: '${time}', desc: '时:分，09:00' },
      { token: '${weekday}', desc: '星期几，如 星期六' },
      { token: '${timestamp}', desc: '毫秒时间戳' },
      { token: '${scheduled_at}', desc: '计划触发时刻，与 ${now} 可能相差几十秒' },
      { token: '${timezone}', desc: '任务时区' }
    ]
  },
  {
    label: '任务/频道',
    items: [
      { token: '${task_name}', desc: '任务名' },
      { token: '${channel_no}', desc: '频道号' },
      { token: '${channel_name}', desc: '频道名' },
      { token: '${sender_name}', desc: '发送者显示名' },
      { token: '${host}', desc: '服务端主机名' },
      { token: '${version}', desc: '服务端版本号' }
    ]
  }
]

/** 插到正文末尾；光标定位到末尾再插入，符合"写到一半想起来补个时间"的用法。 */
function insertVariable(token: string) {
  form.value.content = (form.value.content || '') + token
}

// 从脚本里绑定而不是写成模板静态属性：vue-tsc 3.3 下，v-for 作用域内的静态属性值一旦含
// "//"（比如这个 https://），该 v-for 的别名就会解析成 "Cannot find name"。
const IMAGE_URL_HINT = 'https://… 的图片地址'
const AVATAR_URL_HINT = 'https://… 的头像图片地址'

/** 只是回显用的白名单：JSON 里其余键（含 secret 这类凭据）一概不读。 */
function asText(value: unknown): string {
  if (typeof value === 'string') return value
  if (typeof value === 'number') return String(value)
  return ''
}

/** 关窗或换任务时把旁路那份 JSON 与视图状态一起复位：下次打开永远落在「基本」。 */
function resetDraft() {
  jsonDraft.value = ''
  jsonPanel.value = []
  formTab.value = 'basic'
  quickKind.value = 'daily'
  quickTime.value = '09:00'
  quickWeekday.value = 1
  quickDay.value = 1
  quickEvery.value = 5
}

/** 打开表单那一刻的快照；用户改动过就与它不等，关窗前要再问一句。 */
const cleanSnapshot = ref('')

function formSnapshot(): string {
  return JSON.stringify({ form: form.value, cronRows: cronRows.value })
}

function markClean() {
  cleanSnapshot.value = formSnapshot()
}

const dirty = computed(() => dialogVisible.value && formSnapshot() !== cleanSnapshot.value)

function requestCloseDialog() {
  handleDialogClose(() => {
    dialogVisible.value = false
  })
}

async function handleDialogClose(done: () => void) {
  if (!dirty.value) {
    done()
    return
  }
  try {
    await ElMessageBox.confirm('表单里有未保存的修改，关闭后会丢失。', '放弃修改？', {
      type: 'warning',
      confirmButtonText: '放弃修改',
      cancelButtonText: '继续编辑'
    })
    done()
  } catch (e) {
    // 继续编辑：什么都不做，对话框保持打开
  }
}

/** 校验没过时先把人送到出错的那一组，否则提示闪一下、字段还躺在看不见的 Tab 里。 */
function focusTab(tab: FormTab) {
  formTab.value = tab
}

/** JSON 键 → 它落在哪一组；填完直接把表单翻到那一页，省得自己去点。 */
const TAB_OF_KEY: Record<string, FormTab> = {
  channel: 'basic',
  title: 'basic',
  level: 'basic',
  content: 'content',
  images: 'content',
  sender_id: 'sender',
  sender_name: 'sender',
  sender_avatar: 'sender'
}

/**
 * 把粘贴的 JSON 回填到表单：只覆盖 JSON 里真有的键，cron 与时区永远不动。
 * 频道按 channel_no 精确匹配（JSON 里的 channel 就是外部系统用的那个频道号）。
 */
async function applyJson() {
  const raw = jsonDraft.value.trim()
  if (!raw) {
    ElMessage.warning('先粘贴一段 JSON')
    return
  }
  let data: any
  try {
    data = JSON.parse(raw)
  } catch (e) {
    ElMessage.error('这不是合法的 JSON，检查一下引号与逗号')
    return
  }
  if (!data || typeof data !== 'object' || Array.isArray(data)) {
    ElMessage.error('需要粘贴一个 JSON 对象，而不是数组或裸值')
    return
  }
  const filled: string[] = []
  if (data.channel !== undefined && data.channel !== null) {
    if (channels.value.length === 0) {
      await fetchChannels()
    }
    const channelNo = asText(data.channel).trim()
    if (channelNo && channels.value.some(c => c.channel_no === channelNo)) {
      form.value.channelNo = channelNo
      filled.push('channel')
    } else {
      ElMessage.warning(`JSON 里的频道 ${channelNo || '（空）'} 不在当前列表里，目标频道保持原值`)
    }
  }
  if (data.sender_id !== undefined) {
    form.value.senderId = asText(data.sender_id).trim()
    filled.push('sender_id')
  }
  if (data.sender_avatar !== undefined) {
    const avatar = asText(data.sender_avatar).trim()
    if (!avatar) {
      form.value.senderAvatar = ''
      filled.push('sender_avatar')
    } else if (avatar.length <= 1024 && /^https?:\/\/\S+$/i.test(avatar)) {
      form.value.senderAvatar = avatar
      filled.push('sender_avatar')
    } else {
      ElMessage.warning('sender_avatar 只收 1024 字符内的 http(s) 地址，这一项已跳过')
    }
  }
  if (data.sender_name !== undefined) {
    form.value.senderName = asText(data.sender_name).trim()
    filled.push('sender_name')
  }
  if (data.title !== undefined) {
    form.value.title = asText(data.title)
    filled.push('title')
  }
  if (data.level !== undefined) {
    const level = asText(data.level).trim().toLowerCase()
    if (level === 'info' || level === 'warning' || level === 'error') {
      form.value.level = level
      filled.push('level')
    } else {
      ElMessage.warning(`级别 ${asText(data.level) || '（空）'} 不认识（只有 info/warning/error），这一项已跳过`)
    }
  }
  if (data.content !== undefined) {
    form.value.content = asText(data.content)
    filled.push('content')
  }
  if (data.images !== undefined) {
    if (Array.isArray(data.images)) {
      form.value.images = (data.images as unknown[]).map(asText).map((url: string) => url.trim()).filter(Boolean)
      filled.push('images')
    } else {
      ElMessage.warning('images 不是数组，这一项已跳过')
    }
  }
  if (filled.length === 0) {
    ElMessage.warning('没认出任何可填的键；cron 与时区也不会被这段 JSON 改动')
    return
  }
  ElMessage.success(`已填入 ${filled.join('、')}；cron 与时区未动`)
  formTab.value = TAB_OF_KEY[filled[0]] || 'basic'
  jsonPanel.value = []
}

/** 图片条数上限跟所选频道的 max_images 走，服务端在触发时还会再判一次。 */
const maxImages = computed(() => {
  const channel = channels.value.find(c => c.channel_no === form.value.channelNo)
  return channel?.max_images || 4
})

/** 列表里已经用过的分类，去重排序；没建过字典表，所以候选值只能从现有任务里现取。 */
const namedCategories = computed(() =>
  [...new Set(tasks.value.map(t => (t.category || '').trim()).filter(c => c))]
    .sort((a, b) => a.localeCompare(b, 'zh-Hans-CN'))
)

/** 筛选下拉的选项：有任务没分类时才多挂一节「未分类」，否则那一档筛出来永远是空的。 */
const categoryOptions = computed(() => {
  const hasUnset = tasks.value.some(t => !(t.category || '').trim())
  return hasUnset ? [...namedCategories.value, UNSET] : namedCategories.value
})

const filtered = computed(() => {
  let out = tasks.value
  if (categoryFilter.value) {
    out = out.filter(t =>
      categoryFilter.value === UNSET
        ? !(t.category || '').trim()
        : (t.category || '').trim() === categoryFilter.value
    )
  }
  const k = keyword.value.trim().toLowerCase()
  if (k) {
    out = out.filter(
      t =>
        (t.name || '').toLowerCase().includes(k) ||
        t.channel_no.toLowerCase().includes(k) ||
        (t.channel_name || '').toLowerCase().includes(k)
    )
  }
  if (sortBy.value === 'next') {
    out = [...out].sort((a, b) => {
      // 停用的任务没有"下次"，排在启用任务之后，彼此仍按创建顺序
      const av = a.enabled === 1 ? a.next_fire_at : Number.MAX_SAFE_INTEGER
      const bv = b.enabled === 1 ? b.next_fire_at : Number.MAX_SAFE_INTEGER
      return av - bv
    })
  }
  return out
})

function clearFilters() {
  keyword.value = ''
  categoryFilter.value = ''
}

/** 列表里的粗略倒计时：只做粗粒度提示，精确时刻仍以那一行的任务时区时间为准。 */
function untilText(ts: number): string {
  const diff = ts - Date.now()
  if (diff <= 0) return '即将触发'
  const minutes = Math.round(diff / 60_000)
  if (minutes < 60) return `约 ${minutes} 分钟后`
  const hours = Math.round(minutes / 60)
  if (hours < 48) return `约 ${hours} 小时后`
  return `约 ${Math.round(hours / 24)} 天后`
}

const LEVEL_RANK: Record<string, number> = { info: 0, warning: 1, error: 2 }

/** 预览里露最终生效级别：频道上限会截断，标签只写请求值会与真正发出的消息对不上。 */
const effectiveLevel = computed(() => {
  const requested = (form.value.level || 'info').toLowerCase()
  const cap = (
    channels.value.find(c => c.channel_no === form.value.channelNo)?.max_level || ''
  ).toLowerCase()
  if (!(cap in LEVEL_RANK)) return requested
  return LEVEL_RANK[requested] > LEVEL_RANK[cap] ? cap : requested
})

const levelCapped = computed(() => effectiveLevel.value !== (form.value.level || 'info').toLowerCase())

/** 预览气泡里补上图片：正文之外最容易被忽略的就是"到底带了几张图"。 */
const previewImages = computed(() =>
  form.value.images.map(url => url.trim()).filter(url => isValidHttpUrl(url)).slice(0, maxImages.value)
)

// 前端分页只切展示用的那一页；改筛选或删任务让结果变短时把页码夹回有效范围
const paged = computed(() => {
  const start = (page.value - 1) * PAGE_SIZE
  return filtered.value.slice(start, start + PAGE_SIZE)
})

watch([keyword, categoryFilter, sortBy], () => {
  page.value = 1
})

watch(
  () => filtered.value.length,
  len => {
    const maxPage = Math.max(1, Math.ceil(len / PAGE_SIZE))
    if (page.value > maxPage) page.value = maxPage
  }
)

async function fetchTasks() {
  loading.value = true
  loadError.value = ''
  try {
    const res: any = await getScheduledTasks({ skipErrorToast: true })
    tasks.value = res.tasks || []
  } catch (e) {
    loadError.value = describeRequestError(e)
  } finally {
    loading.value = false
  }
}

async function fetchChannels() {
  channelsLoadError.value = ''
  try {
    const res: any = await getChannels({ skipErrorToast: true })
    channels.value = res.channels || []
  } catch (e) {
    channelsLoadError.value = describeRequestError(e)
  }
}

function openCreate() {
  editingId.value = ''
  form.value = emptyForm()
  cronRows.value = [DEFAULT_CRON]
  resetDraft()
  markClean()
  dialogVisible.value = true
  // 频道可能在别处被删掉；打开表单时重拉一次，免得下拉里留着一条点了就 404 的旧值
  fetchChannels()
}

/** 详情载荷 → 表单；编辑与另存副本共用，少一处映射就少一处漏字段。 */
function applyTaskToForm(task: any) {
  form.value = {
    channelNo: task.channel_no,
    name: task.name,
    category: task.category || '',
    title: task.title,
    content: task.content || '',
    level: task.level || 'info',
    senderName: task.sender_name,
    senderId: task.sender_id || '',
    senderAvatar: task.sender_avatar || '',
    images: task.images || [],
    cronExpr: task.cron_expr,
    enabled: task.enabled,
    timezone: task.timezone || 'Asia/Shanghai'
  }
  const lines = String(task.cron_expr || '').split(/\r?\n/).map((line: string) => line.trim()).filter(Boolean)
  cronRows.value = lines.length > 0 ? lines : [DEFAULT_CRON]
  resetDraft()
  markClean()
}

async function openEdit(row: ScheduledTask) {
  try {
    const res: any = await getScheduledTask(row.task_id)
    editingId.value = row.task_id
    applyTaskToForm(res.task)
    dialogVisible.value = true
    fetchChannels()
  } catch (e) {
    // 拦截器已提示错误
  }
}

/** 另存副本：内容整套照搬，名字加后缀、默认停用——避免一保存就多一份会触发的任务。 */
async function duplicateTask(row: ScheduledTask) {
  try {
    const res: any = await getScheduledTask(row.task_id)
    editingId.value = ''
    applyTaskToForm(res.task)
    const suffix = '（副本）'
    const base = (form.value.name || '').trim() || '定时任务'
    form.value.name = base.slice(0, 64 - suffix.length) + suffix
    form.value.enabled = 0
    markClean()
    dialogVisible.value = true
    fetchChannels()
  } catch (e) {
    // 拦截器已提示错误
  }
}

function handleRowCommand(row: ScheduledTask, command: string) {
  if (command === 'run') {
    handleRunOnce(row)
  } else if (command === 'duplicate') {
    duplicateTask(row)
  }
}

/**
 * 立即执行一次：只发这一条，不动计划。确认框里把"不影响下次触发"说在前面，
 * 否则运维点完会以为计划表被手动触发带偏了。
 */
async function handleRunOnce(row: ScheduledTask) {
  try {
    await ElMessageBox.confirm(
      `立即向频道「${row.channel_no}」发送一条「${row.name || row.task_id}」？这次发送不会改变既定的下次触发时间。`,
      '立即执行一次',
      { type: 'info', confirmButtonText: '发送' }
    )
  } catch (e) {
    return
  }
  running.value = row.task_id
  try {
    const res: any = await runScheduledTask(row.task_id)
    ElMessage.success(res?.msg_id ? `已发送，消息 ${res.msg_id}` : '已发送')
  } catch (e) {
    // 拦截器已提示错误
  } finally {
    running.value = ''
  }
}

function setImage(index: number, value: string | number) {
  form.value.images[index] = String(value)
}

function addImage() {
  if (form.value.images.length < maxImages.value) {
    form.value.images.push('')
  }
}

function removeImage(index: number) {
  form.value.images.splice(index, 1)
}

/**
 * 预览与保存都要以频道为参数，而频道可能已在别处删掉——那样服务端只会回一个
 * `404 {error:"not_found", hint:"channel"}`，在表单里看着像是"接口不存在"。
 * 这里先拿当前列表对一遍；下面两个 catch 里还有一道兜底，管"列表加载之后才被删"的情况。
 */
async function ensureChannel(): Promise<boolean> {
  if (!form.value.channelNo) {
    focusTab('basic')
    ElMessage.warning('请选择目标频道')
    return false
  }
  if (channels.value.some(c => c.channel_no === form.value.channelNo)) {
    return true
  }
  focusTab('basic')
  ElMessage.warning('所选频道已不存在（可能已被删除），已刷新频道列表，请重新选择')
  form.value.channelNo = ''
  await fetchChannels()
  return false
}

/** 服务端说这个频道不能用时（被删回 404、被归档回 invalid_param），清掉选择并刷新列表。 */
async function resetIfChannelGone(e: any): Promise<boolean> {
  const data = e?.response?.data
  const gone =
    (data?.error === 'not_found' && data?.hint === 'channel') ||
    (data?.error === 'invalid_param' && String(data?.hint || '').includes('归档'))
  if (!gone) {
    return false
  }
  focusTab('basic')
  form.value.channelNo = ''
  await fetchChannels()
  return true
}

async function handlePreview() {
  if (!(await ensureChannel())) {
    return
  }
  if (!validateBeforeSubmit()) {
    return
  }
  previewLoading.value = true
  try {
    // 渲染留在服务端：Java 的 DateTimeFormatter 语法前端复刻不出来，两边一定会长歪
    const res: any = await previewScheduledTask({
      ...form.value,
      cronExpr: collectCrons().join('\n'),
      images: form.value.images.filter(url => url.trim())
    })
    preview.value = res.preview
    // 每条规则的下次触发贴回对应行；服务端算的才是准的，前端不另算一套
    const fires: Record<string, number> = {}
    for (const fire of res.preview?.next_fires || []) {
      fires[fire.cron] = fire.next_fire_at
    }
    cronNextFires.value = fires
    previewVisible.value = true
  } catch (e) {
    await resetIfChannelGone(e)
  } finally {
    previewLoading.value = false
  }
}

/**
 * 推送测试：按当前表单真实投递一条，不建任务、不影响已有计划。
 * 先确认一次——这是一条会出现在订阅客户端上的消息，不是本地预览。
 */
async function handlePushTest() {
  if (!(await ensureChannel())) {
    return
  }
  if (!validateForPushTest()) {
    return
  }
  const channel = channels.value.find(c => c.channel_no === form.value.channelNo)
  const target = `${form.value.channelNo}${channel?.name ? ' · ' + channel.name : ''}`
  try {
    await ElMessageBox.confirm(
      `会立即向频道「${target}」真实发送一条消息，客户端会收到。不建任务，也不影响已有计划。`,
      '推送测试',
      { type: 'warning', confirmButtonText: '发送' }
    )
  } catch (e) {
    return
  }
  testing.value = true
  try {
    const res: any = await testScheduledTask({
      ...form.value,
      cronExpr: collectCrons().join('\n'),
      images: form.value.images.filter(url => url.trim())
    })
    ElMessage.success(res?.msg_id ? `已推送，消息 ${res.msg_id}` : '已推送')
  } catch (e) {
    await resetIfChannelGone(e)
  } finally {
    testing.value = false
  }
}

async function handleSave() {
  if (!(await ensureChannel())) {
    return
  }
  if (!validateBeforeSubmit()) {
    return
  }
  const crons = collectCrons()
  // 分类是 allow-create 的下拉，没有 maxlength 可挡，超长在上面的校验里拦过了
  const category = (form.value.category || '').trim()
  const payload: ScheduledTaskInput = {
    ...form.value,
    cronExpr: crons.join('\n'),
    category,
    timezone: (form.value.timezone || 'Asia/Shanghai').trim(),
    images: form.value.images.filter(url => url.trim())
  }
  saving.value = true
  try {
    if (editingId.value) {
      await updateScheduledTask(editingId.value, payload)
    } else {
      await createScheduledTask(payload)
    }
    ElMessage.success('已保存')
    dialogVisible.value = false
    fetchTasks()
  } catch (e) {
    await resetIfChannelGone(e)
  } finally {
    saving.value = false
  }
}

async function handleToggle(row: ScheduledTask, enabled: boolean) {
  toggling.value = row.task_id
  try {
    await setScheduledTaskEnabled(row.task_id, enabled)
    fetchTasks()
  } catch (e) {
    // 拦截器已提示错误，开关以列表结果为准
  } finally {
    toggling.value = ''
  }
}

async function handleDelete(row: ScheduledTask) {
  try {
    await ElMessageBox.confirm(
      `确定删除定时任务「${row.name || row.task_id}」吗？删除后不再触发，已发出的消息不受影响。`,
      '删除确认',
      { type: 'warning', confirmButtonType: 'danger', confirmButtonText: '删除' }
    )
    await deleteScheduledTask(row.task_id)
    ElMessage.success('已删除')
    fetchTasks()
  } catch (e) {
    // 用户取消或请求失败
  }
}

onMounted(() => {
  fetchTasks()
  fetchChannels()
})
</script>

<style scoped>
.channel-link {
  color: var(--el-color-primary);
  text-decoration: none;
}

:deep(.clickable-row) {
  cursor: pointer;
}

.channel-name {
  margin-left: 8px;
  color: var(--el-text-color-secondary);
  font-size: var(--pb-font-label);
}

.images {
  width: 100%;
}

.json-panel {
  margin-bottom: 4px;
  border-top: none;
  border-bottom: 1px solid var(--el-border-color-lighter);
}

.json-panel :deep(.el-collapse-item__header) {
  height: 40px;
  gap: 8px;
  border-bottom: none;
}

.json-panel :deep(.el-collapse-item__wrap) {
  border-bottom: none;
}

.json-panel :deep(.el-collapse-item__content) {
  padding-bottom: 12px;
}

.json-title {
  font-size: var(--pb-font-small);
  font-weight: 600;
  color: var(--el-text-color-regular);
}

.json-sub {
  margin-left: 8px;
  font-size: var(--pb-font-label);
  font-weight: normal;
  color: var(--el-text-color-secondary);
}

.task-form {
  padding-top: 4px;
}

/* 展开 JSON 区后整张表单会顶出视口、把「保存」挤出屏幕；这里给对话框身体封个顶，
   让内容自己滚，标题与底部按钮始终在场。选择器直接落在 body 上：el-dialog 的根是遮罩层，
   `.el-dialog` 那一层拿不到 scoped 的 data-v 标记。
   整个对话框只有这一层滚动——tab 内容原来另有一道 54vh 的内滚，
   两层滚轮嵌在一起时，指针停在哪一层决定滚谁，读表单的人得先"找滚动条" */
:deep(.el-dialog__body) {
  max-height: calc(100vh - 300px);
  overflow-y: auto;
  overflow-x: hidden;
}

.paste-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 8px;
}

.paste-hint {
  flex: 1 0 100%;
  min-width: 0;
  font-size: var(--pb-font-label);
  line-height: var(--pb-line-label);
  color: var(--el-text-color-secondary);
}

.image-item {
  margin-bottom: 8px;
}

.image-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.image-thumb {
  flex: none;
  width: 40px;
  height: 40px;
  overflow: hidden;
  background: #fafbfc;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 4px;
}

.image-thumb img {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.image-row :deep(.el-input) {
  flex: 1;
}

.cron-rows {
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.cron-row-wrap {
  width: 100%;
}

.cron-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.cron-row :deep(.el-input) {
  flex: 1;
}

.cron-row-next {
  flex-shrink: 0;
  font-size: var(--pb-font-label);
  color: var(--el-color-success);
}

.until-hint {
  margin-top: 2px;
  font-size: var(--pb-font-label);
  line-height: var(--pb-line-label);
  color: var(--el-text-color-secondary);
}

.quick-add {
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.quick-add :deep(.el-radio-group) {
  flex-wrap: wrap;
  row-gap: 6px;
}

.quick-controls {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.quick-preview {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 8px;
  font-size: var(--pb-font-label);
  color: var(--el-text-color-secondary);
}

.quick-preview code {
  color: var(--el-color-primary);
}

.quick-summary {
  color: var(--el-text-color-regular);
}

.quick-hint {
  font-size: var(--pb-font-label);
  line-height: var(--pb-line-label);
  color: var(--el-color-warning);
}

.hint {
  margin-left: 8px;
  font-size: var(--pb-font-label);
  color: var(--el-text-color-secondary);
}

.tab-label {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.tab-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--el-color-danger);
}

.row-error {
  margin-top: 4px;
  font-size: var(--pb-font-label);
  line-height: var(--pb-line-label);
  color: var(--el-color-danger);
}

.field-hint {
  font-size: var(--pb-font-label);
  line-height: var(--pb-line-label);
  color: var(--el-text-color-secondary);
}

.field-hint-error {
  color: var(--el-color-danger);
}

.variables {
  width: 100%;
  margin-top: 8px;
  padding: 10px 12px 12px;
  background: #fafbfc;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
}

.variables-head {
  display: flex;
  align-items: baseline;
  gap: 8px;
  margin-bottom: 8px;
}

.variables-title {
  font-size: var(--pb-font-label);
  font-weight: 600;
  color: var(--el-text-color-regular);
}

.variables-sub {
  font-size: var(--pb-font-label);
  color: var(--el-text-color-secondary);
}

.variable-group {
  display: flex;
  align-items: flex-start;
  gap: 10px;
}

.variable-group + .variable-group {
  margin-top: 8px;
  padding-top: 8px;
  border-top: 1px dashed var(--el-border-color-lighter);
}

.variable-group-label {
  flex: none;
  width: 56px;
  font-size: var(--pb-font-label);
  /* 这里是 el-form-item__content 里面，行高继承的是 Element 的 32px，不写就会比 20px 高的
     el-tag（size=small）低 6px。写 18px（--pb-line-small）后实测文字中心比 chip 高 1px；
     原来钉的是 line-height: 20px + padding-top: 2px（实测低 1px），对齐差不多，但 20 不在行高表里 */
  line-height: var(--pb-line-small);
  color: var(--el-text-color-secondary);
}

.variable-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.variable-tag {
  cursor: pointer;
  color: var(--el-color-primary);
  /* 品牌绿的同族浅底（与 colors.css 的 light-7/9 同值）：原来 #eef4ff 是 Element 蓝的浅底 */
  background: #e7f2ed;
  border-color: #b7d7ca;
}

.variable-tag:hover {
  background: #cfe4dc;
  border-color: var(--el-color-primary);
}

.unset {
  color: var(--el-text-color-secondary);
  font-size: var(--pb-font-label);
}

.paused-reason {
  max-width: 180px;
  margin-top: 2px;
  overflow: hidden;
  text-align: left;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--pb-font-label);
  line-height: var(--pb-line-label);
  color: var(--el-color-warning);
}

.table-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 12px;
  font-size: var(--pb-font-label);
  color: var(--el-text-color-secondary);
}

.dialog-footer {
  display: flex;
  justify-content: space-between;
}

.preview-meta {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;
  font-size: var(--pb-font-label);
  color: var(--el-text-color-regular);
}

.preview-bytes {
  margin-left: auto;
  font-variant-numeric: tabular-nums;
}

.preview-bytes.over-limit {
  color: var(--el-color-danger);
  font-weight: 600;
}

.preview-next {
  margin-bottom: 12px;
  padding: 8px 10px;
  background: #fafbfc;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  font-size: var(--pb-font-label);
  color: var(--el-text-color-regular);
}

.preview-next-row {
  display: flex;
  justify-content: space-between;
  gap: 12px;
}

.preview-next-row code {
  color: var(--el-color-primary);
}

.preview-bubble {
  margin-top: 12px;
  padding: 12px 14px;
  max-height: 320px;
  overflow: auto;
  background: #f5f7fa;
  border-radius: 8px;
}

.preview-sender {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
  font-size: var(--pb-font-label);
  color: var(--el-text-color-secondary);
}

.preview-sender-id {
  color: var(--el-text-color-secondary);
}

.preview-level-note {
  color: var(--el-color-warning);
}

.preview-images {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 8px;
}

.preview-image {
  width: 56px;
  height: 56px;
  overflow: hidden;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 4px;
}

.preview-image img {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.preview-title {
  margin-bottom: 6px;
  font-weight: 600;
}

/* 预览正文就是一条消息正文：15/23，与两端气泡同一档。
   原来写 14/1.6——六档之外的第七个数，也只在这一页出现过 */
.preview-content {
  font-size: var(--pb-font-body);
  line-height: var(--pb-line-body);
  white-space: pre-wrap;
  word-break: break-word;
}

.preview-hint {
  margin: 10px 0 0;
}
</style>
