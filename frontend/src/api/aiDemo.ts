import request, { type ApiResult } from './request'

export interface DemoChatMessage {
  role: 'user' | 'assistant'
  content: string
}

export interface DemoChatResult {
  reply: string
  extracted: Record<string, unknown> | null
}

/** 免登录 AI 体验对话（限流：单 IP 10 次/分、单访客 30 次/天，超限返回 429） */
export function demoChat(payload: {
  clientToken: string
  message: string
  history: DemoChatMessage[]
}) {
  return request.post('/ai-demo/chat', payload) as unknown as Promise<ApiResult<DemoChatResult>>
}

const TOKEN_KEY = 'cf.demo.clientToken'

/** 访客标识：本地生成并持久化，仅用于演示限流，与登录账号无关 */
export function getDemoClientToken(): string {
  let token = localStorage.getItem(TOKEN_KEY)
  if (!token) {
    token = `demo-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`
    localStorage.setItem(TOKEN_KEY, token)
  }
  return token
}
