export const GUIDED_BACKUP_LABEL = '预生成/历史结果'

export const GUIDED_BACKUP_FALLBACK_NOTICE =
  '受限于预算和网络波动，照片视频生成时间可能过长或失败，您可以选择本地备选方案'

export const GUIDED_IMAGE_TIMEOUT_MS = 45_000
export const GUIDED_VIDEO_TIMEOUT_MS = 90_000

const BACKUP_URL_MARKER = 'guided_backup_'
const BACKUP_PARAMS_MARKER = 'GUIDED_BACKUP'

export function isGuidedBackupUrl(url?: string | null): boolean {
  return Boolean(url && url.includes(BACKUP_URL_MARKER))
}

export function isGuidedBackupParamsJson(paramsJson?: string | null): boolean {
  return Boolean(paramsJson && paramsJson.includes(BACKUP_PARAMS_MARKER))
}

export function getGuidedBackupLabel(input: {
  paramsJson?: string | null
  sourceLabel?: string | null
  url?: string | null
}): string | null {
  if (input.sourceLabel && input.sourceLabel.trim()) {
    return input.sourceLabel.trim()
  }
  if (isGuidedBackupParamsJson(input.paramsJson) || isGuidedBackupUrl(input.url)) {
    return GUIDED_BACKUP_LABEL
  }
  return null
}
