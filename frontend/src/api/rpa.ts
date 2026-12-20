import request, { type ApiResult } from './request'

/** 与后端 RpaTaskStatus 保持一致，状态只能由后端流转，前端不自行推断 */
export type RpaTaskStatus =
  | 'PENDING'
  | 'STARTING'
  | 'WAITING_LOGIN'
  | 'FILLING'
  | 'WAITING_CONFIRM'
  | 'PAUSED'
  | 'SUBMITTED'
  | 'FAILED'
  | 'CANCELLED'

export interface RpaTaskItem {
  id: number
  jobId: number
  jobCompany: string | null
  jobPosition: string
  resumeVersionId: number
  versionNumber: number | null
  targetPlatform: string
  jobUrl: string
  applyMessage: string | null
  status: RpaTaskStatus
  currentStep: string | null
  failureReason: string | null
  applicationId: number | null
  createdAt: string | null
  startedAt: string | null
  finishedAt: string | null
  updatedAt: string | null
}

export interface RpaTaskDetail {
  task: RpaTaskItem
  /** 执行过程中浏览器实时读取到的岗位信息（无活动会话时为 null） */
  readJobInfo: Record<string, unknown> | null
}

export interface RpaTaskPage {
  items: RpaTaskItem[]
  total: number
  page: number
  size: number
}

export interface RpaLogItem {
  id: number
  step: string
  level: string
  message: string
  createdAt: string | null
}

export interface RpaConfirmResult {
  result: 'SUCCESS' | 'UNKNOWN'
  task: RpaTaskItem
}

export interface CreateRpaTaskPayload {
  jobId: number
  resumeVersionId: number
  targetPlatform: string
  jobUrl: string
  applyMessage?: string
}

/** 平台标识：与后端 adapter.platform() 保持一致 */
export const PLATFORM_BOSS = 'BOSS_ZHIPIN'
export const PLATFORM_LOCAL_MOCK = 'LOCAL_MOCK'

/** LOCAL_MOCK 固定入口（与后端 LocalMockAdapter.FIXED_JOB_URL 一致，不允许用户改写） */
export const LOCAL_MOCK_JOB_URL = 'http://localhost:5173/mock-recruitment/job/1'

/** 是否为本地模拟平台：用于任务标识、文案与成功提示的区分 */
export function isMockPlatform(platform: string | null | undefined): boolean {
  return platform === PLATFORM_LOCAL_MOCK
}

export const RPA_STATUS_LABELS: Record<RpaTaskStatus, string> = {
  PENDING: '待启动',
  STARTING: '启动中',
  WAITING_LOGIN: '等待登录',
  FILLING: '自动填写中',
  WAITING_CONFIRM: '待确认提交',
  PAUSED: '已暂停',
  SUBMITTED: '投递成功',
  FAILED: '执行失败',
  CANCELLED: '已取消',
}

/** 活动态：需要 2s 轮询 detail + logs 的状态 */
export const RPA_ACTIVE_STATUSES: RpaTaskStatus[] = [
  'STARTING',
  'WAITING_LOGIN',
  'FILLING',
  'WAITING_CONFIRM',
]

export function createTask(payload: CreateRpaTaskPayload) {
  return request.post('/rpa/tasks', payload) as unknown as Promise<ApiResult<RpaTaskItem>>
}

export function listTasks(params: { page?: number; size?: number; status?: string } = {}) {
  return request.get('/rpa/tasks', { params }) as unknown as Promise<ApiResult<RpaTaskPage>>
}

export function getTask(id: number) {
  return request.get(`/rpa/tasks/${id}`) as unknown as Promise<ApiResult<RpaTaskDetail>>
}

export function startTask(id: number) {
  return request.post(`/rpa/tasks/${id}/start`) as unknown as Promise<ApiResult<RpaTaskItem>>
}

export function pauseTask(id: number) {
  return request.post(`/rpa/tasks/${id}/pause`) as unknown as Promise<ApiResult<RpaTaskItem>>
}

export function resumeTask(id: number) {
  return request.post(`/rpa/tasks/${id}/resume`) as unknown as Promise<ApiResult<RpaTaskItem>>
}

export function cancelTask(id: number) {
  return request.post(`/rpa/tasks/${id}/cancel`) as unknown as Promise<ApiResult<RpaTaskItem>>
}

export function confirmTask(id: number, action: 'SUBMIT' = 'SUBMIT') {
  return request.post(`/rpa/tasks/${id}/confirm`, { action }) as unknown as Promise<
    ApiResult<RpaConfirmResult>
  >
}

export function getLogs(id: number, afterId = 0, limit = 100) {
  return request.get(`/rpa/tasks/${id}/logs`, { params: { afterId, limit } }) as unknown as Promise<
    ApiResult<RpaLogItem[]>
  >
}

export function regenerateMessage(id: number) {
  return request.post(`/rpa/tasks/${id}/message`) as unknown as Promise<ApiResult<RpaTaskItem>>
}
