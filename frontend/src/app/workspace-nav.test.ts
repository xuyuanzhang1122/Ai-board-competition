import { describe, expect, it } from 'vitest'

import { FEATURE_FLAGS } from '@/shared/constants/features'

import { WORKSPACE_NAV } from './workspace-nav'

describe('workspace navigation', () => {
  it('keeps the conversation on the toolbox flag and drops the retired entries', () => {
    expect(WORKSPACE_NAV.map((item) => item.label)).toEqual([
      '首页',
      '文字对话与历史',
      '钱包',
      '充值',
      '邀请',
    ])
    expect(WORKSPACE_NAV.map((item) => item.to)).not.toContain('/brainstorm')
    expect(WORKSPACE_NAV.map((item) => item.to)).not.toContain('/creation')
    expect(WORKSPACE_NAV.find((item) => item.to === '/toolbox')?.key).toBe('toolbox')
    expect(FEATURE_FLAGS.toolbox).toBe(true)
    expect(FEATURE_FLAGS.creation).toBe(true)
  })
})
