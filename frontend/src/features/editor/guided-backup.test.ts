import { describe, expect, it } from 'vitest'

import {
  getGuidedBackupLabel,
  GUIDED_BACKUP_FALLBACK_NOTICE,
  GUIDED_BACKUP_LABEL,
  GUIDED_IMAGE_TIMEOUT_MS,
  GUIDED_VIDEO_TIMEOUT_MS,
  isGuidedBackupParamsJson,
  isGuidedBackupUrl,
} from './guided-backup'

describe('guided backup helpers', () => {
  it('uses exact fallback notice wording and expected timeouts', () => {
    expect(GUIDED_BACKUP_FALLBACK_NOTICE).toBe(
      '受限于预算和网络波动，照片视频生成时间可能过长或失败，您可以选择本地备选方案',
    )
    expect(GUIDED_BACKUP_LABEL).toBe('预生成/历史结果')
    expect(GUIDED_IMAGE_TIMEOUT_MS).toBe(45_000)
    expect(GUIDED_VIDEO_TIMEOUT_MS).toBe(90_000)
  })

  it('detects backup URLs and paramsJson accurately', () => {
    expect(isGuidedBackupUrl('/uploads/assets/2026/12/16/abc_guided_backup_eight-immortals_shot-01.jpg')).toBe(true)
    expect(isGuidedBackupUrl('/uploads/assets/2026/12/16/abc_ai_image_1.png')).toBe(false)
    expect(isGuidedBackupUrl(null)).toBe(false)

    expect(isGuidedBackupParamsJson('{"origin":"GUIDED_BACKUP","label":"预生成/历史结果"}')).toBe(true)
    expect(isGuidedBackupParamsJson('{"model":"agnes"}')).toBe(false)
    expect(isGuidedBackupParamsJson(undefined)).toBe(false)
  })

  it('resolves sourceLabel with priority over URL/paramsJson detection', () => {
    expect(getGuidedBackupLabel({ sourceLabel: '预生成/历史结果', url: '/a.png' })).toBe('预生成/历史结果')
    expect(getGuidedBackupLabel({ url: '/uploads/guided_backup_eight-immortals_shot-01.jpg' })).toBe('预生成/历史结果')
    expect(getGuidedBackupLabel({ paramsJson: '{"origin":"GUIDED_BACKUP"}' })).toBe('预生成/历史结果')
    expect(getGuidedBackupLabel({ paramsJson: '{"model":"agnes"}', url: '/uploads/normal.png' })).toBeNull()
  })
})
