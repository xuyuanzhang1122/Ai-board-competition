import type { StoryboardShotVO } from '@/shared/types/api'

export type PreviewMediaType = 'empty' | 'image' | 'video'

export interface PreviewSlide {
  imageDurationMs: number
  isPreset: boolean
  mediaType: PreviewMediaType
  mediaUrl: string | null
  posterUrl?: string | null
  scriptText: string
  shotId: number
  shotNo: number
}

export const DEFAULT_IMAGE_SLIDE_DURATION_MS = 3000

const normalizeMediaUrl = (url: string | null | undefined): string | null => {
  if (!url) return null
  const trimmed = url.trim()
  return trimmed.length > 0 ? trimmed : null
}

const isPresetUrlOrLabel = (url: string | null | undefined, label?: string | null): boolean => {
  if (!url) return false
  if (label && label.includes('预生成/历史结果')) return true
  const lower = url.toLowerCase()
  return lower.includes('preset') || lower.includes('pre-generated')
}

export function buildPreviewPlaylist(shots: StoryboardShotVO[]): PreviewSlide[] {
  return [...shots]
    .sort((left, right) => left.shotNo - right.shotNo || left.id - right.id)
    .map((shot) => {
      const videoUrl = normalizeMediaUrl(shot.video.currentUrl)
      const shotImageUrl = normalizeMediaUrl(shot.shotImage.currentUrl)
      const sceneImageUrl = normalizeMediaUrl(shot.scene?.thumbnailUrl)

      if (videoUrl) {
        return {
          imageDurationMs: DEFAULT_IMAGE_SLIDE_DURATION_MS,
          isPreset: isPresetUrlOrLabel(videoUrl),
          mediaType: 'video',
          mediaUrl: videoUrl,
          posterUrl: shotImageUrl ?? sceneImageUrl,
          scriptText: shot.scriptText,
          shotId: shot.id,
          shotNo: shot.shotNo,
        }
      }
      if (shotImageUrl) {
        return {
          imageDurationMs: DEFAULT_IMAGE_SLIDE_DURATION_MS,
          isPreset: isPresetUrlOrLabel(shotImageUrl),
          mediaType: 'image',
          mediaUrl: shotImageUrl,
          scriptText: shot.scriptText,
          shotId: shot.id,
          shotNo: shot.shotNo,
        }
      }
      if (sceneImageUrl) {
        return {
          imageDurationMs: DEFAULT_IMAGE_SLIDE_DURATION_MS,
          isPreset: isPresetUrlOrLabel(sceneImageUrl, shot.scene?.sceneName),
          mediaType: 'image',
          mediaUrl: sceneImageUrl,
          scriptText: shot.scriptText,
          shotId: shot.id,
          shotNo: shot.shotNo,
        }
      }
      return {
        imageDurationMs: DEFAULT_IMAGE_SLIDE_DURATION_MS,
        isPreset: false,
        mediaType: 'empty',
        mediaUrl: null,
        scriptText: shot.scriptText,
        shotId: shot.id,
        shotNo: shot.shotNo,
      }
    })
}

export function nextSlideIndex(current: number, total: number): number {
  if (total <= 0) return 0
  return Math.min(total - 1, Math.max(0, current + 1))
}

export function prevSlideIndex(current: number, total: number): number {
  if (total <= 0) return 0
  return Math.max(0, Math.min(total - 1, current - 1))
}
