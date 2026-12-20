<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  LOCAL_MOCK_JOB_URL,
  PLATFORM_BOSS,
  PLATFORM_LOCAL_MOCK,
  RPA_ACTIVE_STATUSES,
  RPA_STATUS_LABELS,
  cancelTask,
  confirmTask,
  createTask,
  getLogs,
  getTask,
  isMockPlatform,
  listTasks,
  pauseTask,
  regenerateMessage,
  resumeTask,
  startTask,
  type RpaLogItem,
  type RpaTaskItem,
  type RpaTaskStatus,
} from '@/api/rpa'
import { getJob, listJobs, type JobSummary } from '@/api/jobs'
import { listResumeVersions, listResumes, type ResumeSummary, type ResumeVersionSummary } from '@/api/resume'

const router = useRouter()

// ---------------- 创建任务 ----------------
const createVisible = ref(false)
const creating = ref(false)
const jobs = ref<JobSummary[]>([])
const resumes = ref<ResumeSummary[]>([])
const versions = ref<ResumeVersionSummary[]>([])
const createForm = reactive({
  platform: PLATFORM_BOSS,
  jobId: null as number | null,
  resumeId: null as number | null,
  resumeVersionId: null as number | null,
  jobUrl: '',
  applyMessage: '',
})

/** LOCAL_MOCK 固定地址只读，BOSS 仍按岗位外部链接预填 */
const isMockForm = computed(() => isMockPlatform(createForm.platform))

function platformLabel(platform: string | null | undefined): string {
  return isMockPlatform(platform) ? 'LOCAL_MOCK 本地模拟' : 'BOSS 直聘'
}

// ---------------- 任务列表 ----------------
const tasks = ref<RpaTaskItem[]>([])
const total = ref(0)
const page = ref(1)
const size = 10
const listLoading = ref(false)

// ---------------- 任务详情 ----------------
const selectedId = ref<number | null>(null)
const detail = ref<RpaTaskItem | null>(null)
const readJobInfo = ref<Record<string, unknown> | null>(null)
const logs = ref<RpaLogItem[]>([])
const detailLoading = ref(false)
const actionLoading = ref(false)
const regenerating = ref(false)

let pollTimer: ReturnType<typeof setInterval> | null = null

const STEP_ORDER = [
  'CREATED',
  'OPEN_PAGE',
  'WAIT_LOGIN',
  'READ_JOB',
  'FILL_FORM',
  'UPLOAD_RESUME',
  'WAIT_CONFIRM',
  'SUBMIT',
  'DONE',
] as const

const STEP_LABELS: Record<string, string> = {
  CREATED: '任务创建',
  OPEN_PAGE: '打开岗位页',
  WAIT_LOGIN: '等待登录',
  READ_JOB: '读取岗位信息',
  FILL_FORM: '填写投递信息',
  UPLOAD_RESUME: '上传简历',
  WAIT_CONFIRM: '等待用户确认',
  SUBMIT: '提交投递',
  DONE: '完成',
}

function errorMessage(error: unknown, fallback: string): string {
  const err = error as { response?: { data?: { message?: string } } }
  return err.response?.data?.message || fallback
}

function formatTime(value: string | null): string {
  if (!value) return '-'
  return value.replace('T', ' ').slice(0, 19)
}

function statusLabel(status: string): string {
  return RPA_STATUS_LABELS[status as RpaTaskStatus] ?? status
}

function statusTagType(status: string): 'success' | 'warning' | 'danger' | 'info' | 'primary' {
  switch (status) {
    case 'SUBMITTED':
      return 'success'
    case 'FAILED':
      return 'danger'
    case 'WAITING_CONFIRM':
    case 'WAITING_LOGIN':
      return 'warning'
    case 'CANCELLED':
    case 'PENDING':
    case 'PAUSED':
      return 'info'
    default:
      return 'primary'
  }
}

const isActive = computed(() => {
  if (!detail.value) return false
  return RPA_ACTIVE_STATUSES.includes(detail.value.status)
})

const activeStepIndex = computed(() => {
  const step = detail.value?.currentStep ?? 'CREATED'
  const index = STEP_ORDER.indexOf(step as (typeof STEP_ORDER)[number])
  return index < 0 ? 0 : index
})

const stepsProcessStatus = computed(() => {
  if (!detail.value) return 'process'
  if (detail.value.status === 'FAILED') return 'error'
  if (detail.value.status === 'SUBMITTED') return 'success'
  return 'process'
})

// ---------------- 创建 ----------------
async function openCreate(): Promise<void> {
  createVisible.value = true
  if (jobs.value.length === 0) {
    try {
      const res = await listJobs({ page: 1, size: 100 })
      jobs.value = res.data.items
    } catch (error) {
      ElMessage.error(errorMessage(error, '岗位列表加载失败'))
    }
  }
  if (resumes.value.length === 0) {
    try {
      resumes.value = (await listResumes()).data
    } catch (error) {
      ElMessage.error(errorMessage(error, '简历列表加载失败'))
    }
  }
}

/** 切换平台：LOCAL_MOCK 固定地址并默认选中演示岗位；BOSS 清空后按岗位外部链接预填 */
function onPlatformChange(platform: string): void {
  if (isMockPlatform(platform)) {
    createForm.jobUrl = LOCAL_MOCK_JOB_URL
    const demo = jobs.value.find((job) => (job.company ?? '').includes('模拟'))
    if (demo && !jobs.value.some((job) => job.id === createForm.jobId)) {
      createForm.jobId = demo.id
    }
    return
  }
  createForm.jobUrl = ''
}

async function onJobChange(jobId: number | null): Promise<void> {
  if (isMockForm.value) {
    createForm.jobUrl = LOCAL_MOCK_JOB_URL
    return
  }
  createForm.jobUrl = ''
  if (!jobId) return
  try {
    const res = await getJob(jobId)
    if (res.data.externalUrl) {
      createForm.jobUrl = res.data.externalUrl
    }
  } catch {
    // 外部链接仅用于预填，获取失败不阻断创建
  }
}

async function onResumeChange(resumeId: number | null): Promise<void> {
  createForm.resumeVersionId = null
  versions.value = []
  if (!resumeId) return
  try {
    versions.value = (await listResumeVersions(resumeId)).data
    const current = resumes.value.find((r) => r.id === resumeId)
    if (current?.currentVersionId) {
      createForm.resumeVersionId = current.currentVersionId
    }
  } catch (error) {
    ElMessage.error(errorMessage(error, '简历版本加载失败'))
  }
}

async function submitCreate(): Promise<void> {
  if (!createForm.jobId) {
    ElMessage.warning('请选择岗位')
    return
  }
  if (!createForm.resumeVersionId) {
    ElMessage.warning('请选择简历版本')
    return
  }
  if (isMockForm.value) {
    createForm.jobUrl = LOCAL_MOCK_JOB_URL
  } else if (!/^https?:\/\/(www\.)?zhipin\.com\//.test(createForm.jobUrl.trim())) {
    ElMessage.warning('请填写 BOSS 直聘（zhipin.com）岗位链接')
    return
  }
  creating.value = true
  try {
    const res = await createTask({
      jobId: createForm.jobId,
      resumeVersionId: createForm.resumeVersionId,
      targetPlatform: createForm.platform,
      jobUrl: createForm.jobUrl.trim(),
      applyMessage: createForm.applyMessage.trim() || undefined,
    })
    ElMessage.success(
      isMockForm.value
        ? '模拟投递任务已创建（LOCAL_MOCK 本地模拟环境，仅演示用）'
        : '任务已创建，可点击启动开始执行',
    )
    createVisible.value = false
    await loadTasks()
    void selectTask(res.data.id)
  } catch (error) {
    ElMessage.error(errorMessage(error, '任务创建失败'))
  } finally {
    creating.value = false
  }
}

// ---------------- 列表与详情 ----------------
async function loadTasks(): Promise<void> {
  listLoading.value = true
  try {
    const res = await listTasks({ page: page.value, size })
    tasks.value = res.data.items
    total.value = res.data.total
  } catch (error) {
    ElMessage.error(errorMessage(error, '任务列表加载失败'))
  } finally {
    listLoading.value = false
  }
}

async function selectTask(id: number): Promise<void> {
  selectedId.value = id
  detailLoading.value = true
  logs.value = []
  try {
    const res = await getTask(id)
    detail.value = res.data.task
    readJobInfo.value = res.data.readJobInfo
    logs.value = (await getLogs(id)).data
  } catch (error) {
    ElMessage.error(errorMessage(error, '任务详情加载失败'))
  } finally {
    detailLoading.value = false
  }
  syncPolling()
}

async function pollOnce(): Promise<void> {
  if (!selectedId.value || !isActive.value || document.hidden) return
  try {
    const lastId = logs.value.length ? logs.value[logs.value.length - 1].id : 0
    const [detailRes, logsRes] = await Promise.all([getTask(selectedId.value), getLogs(selectedId.value, lastId)])
    detail.value = detailRes.data.task
    readJobInfo.value = detailRes.data.readJobInfo
    if (logsRes.data.length) {
      logs.value = [...logs.value, ...logsRes.data]
    }
    if (!isActive.value) {
      stopPolling()
      void loadTasks()
    }
  } catch {
    // 轮询失败不打扰用户，下一轮自动重试
  }
}

function syncPolling(): void {
  stopPolling()
  if (isActive.value) {
    pollTimer = setInterval(() => void pollOnce(), 2000)
  }
}

function stopPolling(): void {
  if (pollTimer) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

// ---------------- 操作 ----------------
async function runAction(action: () => Promise<unknown>, successTip?: string): Promise<void> {
  if (!detail.value) return
  actionLoading.value = true
  try {
    const res = (await action()) as { data: RpaTaskItem }
    detail.value = res.data
    if (successTip) ElMessage.success(successTip)
    await loadTasks()
  } catch (error) {
    ElMessage.error(errorMessage(error, '操作失败'))
  } finally {
    actionLoading.value = false
    syncPolling()
  }
}

function onStart(): void {
  if (!detail.value) return
  const id = detail.value.id
  void runAction(() => startTask(id), '已启动，浏览器将打开岗位页面，请在浏览器中完成登录')
}

function onPause(): void {
  if (!detail.value) return
  const id = detail.value.id
  void runAction(() => pauseTask(id), '已暂停，浏览器保持打开')
}

function onResume(): void {
  if (!detail.value) return
  const id = detail.value.id
  void runAction(() => resumeTask(id), '已继续执行')
}

async function onCancel(): Promise<void> {
  if (!detail.value) return
  try {
    await ElMessageBox.confirm('取消后浏览器会话将关闭，需要重新创建任务才能再次投递。', '取消任务', {
      type: 'warning',
      confirmButtonText: '取消任务',
      cancelButtonText: '再想想',
    })
  } catch {
    return
  }
  const id = detail.value.id
  void runAction(() => cancelTask(id), '任务已取消')
}

async function onConfirm(): Promise<void> {
  if (!detail.value) return
  try {
    await ElMessageBox.confirm(
      '请确认浏览器中填写的信息无误。系统将点击发送，并在检测到成功标识后写入投递记录。',
      '确认提交投递',
      { type: 'warning', confirmButtonText: '确认提交', cancelButtonText: '返回检查' },
    )
  } catch {
    return
  }
  actionLoading.value = true
  try {
    const res = await confirmTask(detail.value.id)
    detail.value = res.data.task
    if (res.data.result === 'SUCCESS') {
      ElMessage.success(
        isMockPlatform(detail.value.targetPlatform)
          ? '模拟投递完成：已写入演示投递记录（LOCAL_MOCK，非真实招聘平台投递）'
          : '投递成功，已写入投递记录',
      )
      void loadTasks()
    } else {
      ElMessage.warning('未检测到明确的提交成功标识，请在浏览器中确认后重试')
    }
  } catch (error) {
    ElMessage.error(errorMessage(error, '确认提交失败'))
  } finally {
    actionLoading.value = false
    syncPolling()
  }
}

async function onRegenerate(): Promise<void> {
  if (!detail.value) return
  regenerating.value = true
  try {
    const res = await regenerateMessage(detail.value.id)
    detail.value = res.data
    ElMessage.success('已基于已确认档案事实重新生成投递话术')
  } catch (error) {
    ElMessage.error(errorMessage(error, '话术生成失败'))
  } finally {
    regenerating.value = false
  }
}

function onPageChange(newPage: number): void {
  page.value = newPage
  void loadTasks()
}

function goApplication(): void {
  void router.push('/applications')
}

onMounted(() => {
  void loadTasks()
})

onBeforeUnmount(() => {
  stopPolling()
})
</script>

<template>
  <div class="rpa-page">
    <header class="page-head">
      <div>
        <p class="eyebrow">RPA APPLY</p>
        <h2>智能投递</h2>
        <p class="subtitle">
          浏览器自动打开岗位页并预填信息，登录与最终提交均由你本人确认；平台不保存任何招聘账号密码，不绕过验证码。
        </p>
      </div>
      <div class="head-actions">
        <el-button @click="loadTasks">刷新</el-button>
        <el-button type="primary" data-testid="rpa-create" @click="openCreate">新建投递任务</el-button>
      </div>
    </header>

    <div class="rpa-body">
      <el-card shadow="never" class="task-list-card">
        <template #header>
          <span class="card-title">投递任务</span>
        </template>
        <el-table
          v-loading="listLoading"
          :data="tasks"
          highlight-current-row
          empty-text="还没有智能投递任务，点击右上角创建"
          @current-change="(row: RpaTaskItem | null) => row && selectTask(row.id)"
        >
          <el-table-column label="岗位" min-width="180">
            <template #default="{ row }">
              <div class="job-cell">
                <span class="job-position">{{ row.jobPosition }}</span>
                <span class="job-company">
                  {{ row.jobCompany || '未注明公司' }}
                  <el-tag v-if="isMockPlatform(row.targetPlatform)" size="small" type="info" effect="plain">
                    LOCAL_MOCK 模拟
                  </el-tag>
                </span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="简历" width="80">
            <template #default="{ row }">v{{ row.versionNumber ?? '-' }}</template>
          </el-table-column>
          <el-table-column label="状态" width="110">
            <template #default="{ row }">
              <el-tag size="small" :type="statusTagType(row.status)" effect="plain">
                {{ statusLabel(row.status) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="创建时间" width="150">
            <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
          </el-table-column>
        </el-table>
        <div v-if="total > size" class="pagination-row">
          <el-pagination
            layout="prev, pager, next, total"
            :total="total"
            :page-size="size"
            :current-page="page"
            @current-change="onPageChange"
          />
        </div>
      </el-card>

      <el-card v-loading="detailLoading" shadow="never" class="task-detail-card">
        <template #header>
          <div class="detail-head">
            <span class="card-title">执行详情</span>
            <div v-if="detail" class="detail-actions">
              <el-button
                v-if="detail.status === 'PENDING'"
                type="primary"
                size="small"
                :loading="actionLoading"
                data-testid="rpa-start"
                @click="onStart"
              >
                启动
              </el-button>
              <el-button
                v-if="['STARTING', 'WAITING_LOGIN', 'FILLING'].includes(detail.status)"
                size="small"
                :loading="actionLoading"
                @click="onPause"
              >
                暂停
              </el-button>
              <el-button
                v-if="detail.status === 'PAUSED'"
                type="primary"
                size="small"
                :loading="actionLoading"
                @click="onResume"
              >
                继续
              </el-button>
              <el-button
                v-if="detail.status === 'WAITING_CONFIRM'"
                type="success"
                size="small"
                :loading="actionLoading"
                data-testid="rpa-confirm"
                @click="onConfirm"
              >
                确认提交
              </el-button>
              <el-button
                v-if="!['SUBMITTED', 'FAILED', 'CANCELLED'].includes(detail.status)"
                type="danger"
                plain
                size="small"
                :loading="actionLoading"
                @click="onCancel"
              >
                取消
              </el-button>
            </div>
          </div>
        </template>

        <el-empty v-if="!detail" description="选择左侧任务查看执行详情" :image-size="90" />

        <template v-else>
          <div class="detail-summary">
            <div>
              <h3 class="detail-position">{{ detail.jobPosition }}</h3>
              <p class="detail-company">
                {{ detail.jobCompany || '未注明公司' }} · {{ platformLabel(detail.targetPlatform) }} · 简历 v{{ detail.versionNumber ?? '-' }}
              </p>
            </div>
            <el-tag :type="statusTagType(detail.status)" effect="plain" size="large">
              {{ statusLabel(detail.status) }}
            </el-tag>
          </div>

          <el-alert
            v-if="detail.status === 'WAITING_LOGIN'"
            type="warning"
            :closable="false"
            title="请在打开的浏览器窗口中自行登录 BOSS 直聘，系统检测到登录后会自动继续"
            class="status-alert"
          />
          <el-alert
            v-else-if="detail.status === 'WAITING_CONFIRM'"
            type="warning"
            :closable="false"
            title="信息已预填完成，请在浏览器中核对后点击右上角「确认提交」"
            class="status-alert"
          />
          <el-alert
            v-else-if="detail.status === 'FAILED' && detail.failureReason"
            type="error"
            :closable="false"
            :title="detail.failureReason"
            class="status-alert"
          />
          <el-alert
            v-else-if="detail.status === 'SUBMITTED'"
            type="success"
            :closable="false"
            class="status-alert"
          >
            <template #title>
              {{ isMockPlatform(detail.targetPlatform)
                ? '模拟投递完成，已写入演示投递记录（LOCAL_MOCK 本地模拟环境，非真实招聘平台投递）'
                : '投递成功，已写入投递记录' }}
              <el-button
                v-if="detail.applicationId"
                link
                type="success"
                @click="goApplication"
              >
                查看投递记录 #{{ detail.applicationId }}
              </el-button>
            </template>
          </el-alert>

          <el-steps
            :active="activeStepIndex"
            :process-status="stepsProcessStatus"
            finish-status="success"
            align-center
            class="step-bar"
          >
            <el-step v-for="step in STEP_ORDER" :key="step" :title="STEP_LABELS[step]" />
          </el-steps>

          <template v-if="readJobInfo">
            <el-divider content-position="left">浏览器读取到的岗位信息</el-divider>
            <el-descriptions :column="2" size="small" border>
              <el-descriptions-item
                v-for="(value, key) in readJobInfo"
                :key="key"
                :label="String(key)"
              >
                {{ value }}
              </el-descriptions-item>
            </el-descriptions>
          </template>

          <el-divider content-position="left">
            投递话术
            <el-button
              v-if="['PENDING', 'PAUSED'].includes(detail.status)"
              link
              type="primary"
              size="small"
              :loading="regenerating"
              @click="onRegenerate"
            >
              重新生成
            </el-button>
          </el-divider>
          <p class="apply-message">{{ detail.applyMessage || '启动后将基于已确认档案事实生成' }}</p>

          <el-divider content-position="left">执行日志</el-divider>
          <div class="log-area" data-testid="rpa-logs">
            <el-empty v-if="!logs.length" description="暂无执行日志" :image-size="60" />
            <p v-for="entry in logs" :key="entry.id" class="log-line" :class="`log-${entry.level.toLowerCase()}`">
              <span class="log-time">{{ formatTime(entry.createdAt) }}</span>
              <span class="log-step">[{{ STEP_LABELS[entry.step] ?? entry.step }}]</span>
              {{ entry.message }}
            </p>
          </div>
        </template>
      </el-card>
    </div>

    <el-dialog v-model="createVisible" title="新建智能投递任务" width="560px">
      <el-form label-width="96px">
        <el-form-item label="目标平台">
          <el-select
            v-model="createForm.platform"
            class="full-width"
            data-testid="rpa-platform-select"
            @change="onPlatformChange"
          >
            <el-option :value="PLATFORM_BOSS" label="BOSS 直聘（真实平台，需自行登录）" />
            <el-option :value="PLATFORM_LOCAL_MOCK" label="LOCAL_MOCK（本地模拟招聘环境，演示用）" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="isMockForm" label="环境说明">
          <el-alert
            type="info"
            :closable="false"
            show-icon
            title="本地模拟招聘环境：页面为系统内置模拟页，投递结果写入演示投递记录，不代表真实招聘平台投递成功"
          />
        </el-form-item>
        <el-form-item label="岗位" required>
          <el-select
            v-model="createForm.jobId"
            filterable
            placeholder="从岗位中心选择"
            class="full-width"
            data-testid="rpa-job-select"
            @change="onJobChange"
          >
            <el-option
              v-for="job in jobs"
              :key="job.id"
              :label="`${job.position} · ${job.company || '未注明公司'}`"
              :value="job.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="岗位链接" required>
          <el-input
            v-model="createForm.jobUrl"
            :readonly="isMockForm"
            :placeholder="isMockForm ? 'LOCAL_MOCK 固定入口，无需填写' : 'https://www.zhipin.com/job_detail/...'"
            data-testid="rpa-job-url"
          />
        </el-form-item>
        <el-form-item label="简历" required>
          <el-select
            v-model="createForm.resumeId"
            placeholder="选择简历"
            class="full-width"
            @change="onResumeChange"
          >
            <el-option v-for="r in resumes" :key="r.id" :label="r.resumeName" :value="r.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="简历版本" required>
          <el-select v-model="createForm.resumeVersionId" placeholder="选择版本" class="full-width">
            <el-option
              v-for="v in versions"
              :key="v.versionId"
              :label="`v${v.versionNumber} · ${v.generationReason}`"
              :value="v.versionId"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="投递话术">
          <el-input
            v-model="createForm.applyMessage"
            type="textarea"
            :rows="4"
            maxlength="2000"
            show-word-limit
            placeholder="留空则由 AI 基于已确认档案事实生成"
          />
        </el-form-item>
        <p class="create-hint">
          {{ isMockForm
            ? 'LOCAL_MOCK 为本地模拟招聘环境，浏览器自动打开系统内置模拟页完成填写与上传，投递记录会标记为 RPA_LOCAL_MOCK。'
            : '启动后浏览器仅做信息预填，登录、验证码与最终发送均由你本人操作；平台不保存招聘账号密码。' }}
        </p>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="submitCreate">创建任务</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  margin-bottom: 16px;
}

.eyebrow {
  font-size: 12px;
  letter-spacing: 2px;
  color: var(--cf-primary);
  font-weight: 700;
  margin-bottom: 4px;
}

.page-head h2 {
  font-size: 22px;
}

.subtitle {
  margin-top: 6px;
  color: var(--cf-text-secondary);
  font-size: 13px;
  max-width: 640px;
}

.head-actions {
  display: flex;
  gap: 8px;
}

.rpa-body {
  display: grid;
  grid-template-columns: minmax(380px, 42%) 1fr;
  gap: 16px;
  align-items: start;
}

@media (max-width: 1023px) {
  .rpa-body {
    grid-template-columns: 1fr;
  }
}

.card-title {
  font-weight: 600;
}

.job-cell {
  display: flex;
  flex-direction: column;
}

.job-position {
  font-weight: 600;
}

.job-company {
  margin-top: 2px;
  font-size: 12px;
  color: var(--cf-text-secondary);
}

.pagination-row {
  margin-top: 16px;
  display: flex;
  justify-content: center;
}

.detail-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.detail-actions {
  display: flex;
  gap: 8px;
}

.detail-summary {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
}

.detail-position {
  font-size: 18px;
}

.detail-company {
  margin-top: 4px;
  font-size: 13px;
  color: var(--cf-text-secondary);
}

.status-alert {
  margin-top: 12px;
}

.step-bar {
  margin-top: 20px;
}

/* 9 个步骤在窄列下压缩字号，避免标题逐字断行 */
.step-bar :deep(.el-step__title) {
  font-size: 11px;
  line-height: 1.35;
  padding: 0 2px;
  white-space: nowrap;
}

.apply-message {
  font-size: 13px;
  line-height: 1.7;
  white-space: pre-wrap;
  background: var(--cf-bg, #f7f6f4);
  border: 1px solid var(--cf-border);
  border-radius: 8px;
  padding: 12px;
}

.log-area {
  max-height: 260px;
  overflow-y: auto;
  border: 1px solid var(--cf-border);
  border-radius: 8px;
  padding: 8px 12px;
  background: #fafafa;
}

.log-line {
  font-size: 12px;
  line-height: 1.9;
  color: var(--cf-text-secondary);
}

.log-line.log-warn {
  color: #b45309;
}

.log-line.log-error {
  color: #b91c1c;
}

.log-time {
  margin-right: 8px;
  color: var(--cf-text-secondary);
}

.log-step {
  margin-right: 6px;
  font-weight: 600;
}

.full-width {
  width: 100%;
}

.create-hint {
  margin: 0 0 0 96px;
  font-size: 12px;
  color: var(--cf-text-secondary);
  line-height: 1.6;
}
</style>
