import type { StoryboardShotVO } from '@/shared/types/api'

export type PreviewMediaType = 'empty' | 'image' | 'video'

export interface PreviewSlide {
  imageDurationMs: number
  isPreset: boolean
  mediaType: PreviewMediaType
  mediaUrl: string | null
  scriptText: string
  shotId: number
  shotNo: number
}

export const DEFAULT_IMAGE_SLIDE_DURATION_MS = 3000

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
      if (shot.video.currentUrl) {
        return {
          imageDurationMs: DEFAULT_IMAGE_SLIDE_DURATION_MS,
          isPreset: isPresetUrlOrLabel(shot.video.currentUrl),
          mediaType: 'video',
          mediaUrl: shot.video.currentUrl,
          scriptText: shot.scriptText,
          shotId: shot.id,
          shotNo: shot.shotNo,
        }
      }
      if (shot.shotImage.currentUrl) {
        return {
          imageDurationMs: DEFAULT_IMAGE_SLIDE_DURATION_MS,
          isPreset: isPresetUrlOrLabel(shot.shotImage.currentUrl),
          mediaType: 'image',
          mediaUrl: shot.shotImage.currentUrl,
          scriptText: shot.scriptText,
          shotId: shot.id,
          shotNo: shot.shotNo,
        }
      }
      if (shot.scene?.thumbnailUrl) {
        return {
          imageDurationMs: DEFAULT_IMAGE_SLIDE_DURATION_MS,
          isPreset: isPresetUrlOrLabel(shot.scene.thumbnailUrl, shot.scene.sceneName),
          mediaType: 'image',
          mediaUrl: shot.scene.thumbnailUrl,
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
