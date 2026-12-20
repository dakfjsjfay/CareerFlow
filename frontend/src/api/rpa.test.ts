import { describe, expect, it } from 'vitest'
import { LOCAL_MOCK_JOB_URL, PLATFORM_BOSS, PLATFORM_LOCAL_MOCK, isMockPlatform } from './rpa'

describe('rpa 平台常量', () => {
  it('LOCAL_MOCK 使用固定模拟页入口（与后端固定地址一致）', () => {
    expect(PLATFORM_LOCAL_MOCK).toBe('LOCAL_MOCK')
    expect(LOCAL_MOCK_JOB_URL).toBe('http://localhost:5173/mock-recruitment/job/1')
  })

  it('仅 LOCAL_MOCK 被判定为模拟平台，BOSS 不受影响', () => {
    expect(isMockPlatform(PLATFORM_LOCAL_MOCK)).toBe(true)
    expect(isMockPlatform(PLATFORM_BOSS)).toBe(false)
    expect(isMockPlatform(null)).toBe(false)
  })
})