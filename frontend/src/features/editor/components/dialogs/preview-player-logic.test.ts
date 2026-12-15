import { describe, expect, it } from 'vitest'

import type { StoryboardShotVO } from '@/shared/types/api'

import {
  buildPreviewPlaylist,
  DEFAULT_IMAGE_SLIDE_DURATION_MS,
  nextSlideIndex,
  prevSlideIndex,
} from './preview-player-logic'

function shot(partial: Partial<StoryboardShotVO> & { id: number; shotNo: number }): StoryboardShotVO {
  return {
    characters: [],
    createdAt: '2026-12-15T10:00:00',
    props: [],
    scene: null,
    scriptText: `镜头 ${partial.shotNo} 描述`,
    shotImage: { assetId: null, currentUrl: null, currentVersionId: null, status: 'NONE', totalVersions: 0 },
    updatedAt: '2026-12-15T10:00:00',
    video: { assetId: null, currentUrl: null, currentVersionId: null, status: 'NONE', totalVersions: 0 },
    ...partial,
  }
}

describe('preview player logic', () => {
  it('orders shots by shotNo, prefers video over 3s image, and labels preset media', () => {
    const playlist = buildPreviewPlaylist([
      shot({
        id: 2,
        shotNo: 2,
        shotImage: { assetId: 2, currentUrl: '/uploads/shot-2.png', currentVersionId: 1, status: 'READY', totalVersions: 1 },
      }),
      shot({
        id: 1,
        shotNo: 1,
        shotImage: { assetId: 1, currentUrl: '/uploads/shot-1.png', currentVersionId: 1, status: 'READY', totalVersions: 1 },
        video: { assetId: 10, currentUrl: '/uploads/shot-1.mp4', currentVersionId: 1, status: 'READY', totalVersions: 1 },
      }),
      shot({
        id: 3,
        shotNo: 3,
        scene: { bindingId: 1, sceneId: 5, sceneName: '蓬莱海岸（预生成/历史结果）', thumbnailUrl: '/uploads/preset-eight.png' },
      }),
      shot({ id: 4, shotNo: 4 }),
    ])

    expect(playlist.map((s) => s.shotNo)).toEqual([1, 2, 3, 4])
    expect(playlist[0]).toMatchObject({ mediaType: 'video', mediaUrl: '/uploads/shot-1.mp4', isPreset: false })
    expect(playlist[1]).toMatchObject({
      mediaType: 'image',
      mediaUrl: '/uploads/shot-2.png',
      imageDurationMs: DEFAULT_IMAGE_SLIDE_DURATION_MS,
      isPreset: false,
    })
    expect(playlist[2]).toMatchObject({
      mediaType: 'image',
      mediaUrl: '/uploads/preset-eight.png',
      isPreset: true,
    })
    expect(playlist[3]).toMatchObject({ mediaType: 'empty', mediaUrl: null, isPreset: false })
  })

  it('clamps prev and next slide indices safely', () => {
    expect(prevSlideIndex(0, 3)).toBe(0)
    expect(prevSlideIndex(2, 3)).toBe(1)
    expect(nextSlideIndex(0, 3)).toBe(1)
    expect(nextSlideIndex(2, 3)).toBe(2)
    expect(nextSlideIndex(0, 0)).toBe(0)
  })
})
