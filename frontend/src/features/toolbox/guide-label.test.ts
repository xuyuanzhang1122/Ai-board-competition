import { describe, expect, it } from 'vitest'

import { guideLabel } from './guide-label'

describe('guide labels', () => {
  it('shows prepared titles instead of raw step tokens', () => {
    expect(guideLabel('guide:topic:qi-jiguang')).toBe('戚继光·蓬莱练兵')
    expect(guideLabel('guide:image')).toBe('生成这个标题的画面')
    expect(guideLabel('帮我写一段旁白')).toBe('帮我写一段旁白')
  })
})