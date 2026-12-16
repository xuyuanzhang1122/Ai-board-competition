// @vitest-environment happy-dom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import type { StoryboardShotVO } from '@/shared/types/api'

import { PreviewPlayerModal } from './PreviewPlayerModal'

vi.mock('@lobehub/ui', () => ({
  Button: ({
    children,
    disabled,
    onClick,
  }: {
    children?: React.ReactNode
    disabled?: boolean
    onClick?: () => void
  }) => (
    <button disabled={disabled} type="button" onClick={onClick}>
      {children}
    </button>
  ),
  Modal: ({
    children,
    open,
    title,
  }: {
    children?: React.ReactNode
    open?: boolean
    title?: React.ReactNode
  }) => (open ? <div role="dialog"><h2>{title}</h2>{children}</div> : null),
}))

const reactActEnvironment = globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT?: boolean }
reactActEnvironment.IS_REACT_ACT_ENVIRONMENT = true

let root: Root | null = null
let container: HTMLDivElement | null = null

function makeShot(partial: Partial<StoryboardShotVO> & { id: number; shotNo: number }): StoryboardShotVO {
  return {
    characters: [],
    createdAt: '2026-12-15T10:00:00',
    props: [],
    scene: null,
    scriptText: `镜头 ${partial.shotNo} 画面描述`,
    shotImage: { assetId: null, currentUrl: null, currentVersionId: null, status: 'NONE', totalVersions: 0 },
    updatedAt: '2026-12-15T10:00:00',
    video: { assetId: null, currentUrl: null, currentVersionId: null, status: 'NONE', totalVersions: 0 },
    ...partial,
  }
}

beforeEach(() => {
  vi.useFakeTimers()
})

afterEach(() => {
  vi.useRealTimers()
  if (root) {
    act(() => root!.unmount())
    root = null
  }
  container?.remove()
  container = null
})

describe('PreviewPlayerModal', () => {
  it('plays local /uploads video slides and advances through 3s local /uploads image slides', () => {
    const shots: StoryboardShotVO[] = [
      makeShot({
        id: 101,
        shotNo: 1,
        shotImage: {
          assetId: 1,
          currentUrl: '/uploads/assets/2026/12/15/shot1.png',
          currentVersionId: 1,
          status: 'READY',
          totalVersions: 1,
        },
        video: {
          assetId: 11,
          currentUrl: '/uploads/assets/2026/12/15/shot1.mp4',
          currentVersionId: 1,
          status: 'READY',
          totalVersions: 1,
        },
      }),
      makeShot({
        id: 102,
        shotNo: 2,
        shotImage: {
          assetId: 2,
          currentUrl: '/uploads/assets/2026/12/15/shot2.png',
          currentVersionId: 1,
          status: 'READY',
          totalVersions: 1,
        },
      }),
      makeShot({
        id: 103,
        shotNo: 3,
        scene: {
          bindingId: 1,
          sceneId: 5,
          sceneName: '蓬莱海岸',
          thumbnailUrl: '/uploads/assets/2026/12/15/scene3.png',
        },
      }),
    ]

    container = document.createElement('div')
    document.body.append(container)
    root = createRoot(container)

    act(() => {
      root!.render(<PreviewPlayerModal open projectName="八仙过海" shots={shots} onClose={() => {}} />)
    })

    // Slide 1: video with local /uploads URL + poster
    const videoEl = container.querySelector('video')
    expect(videoEl).not.toBeNull()
    expect(videoEl?.getAttribute('src')).toBe('/uploads/assets/2026/12/15/shot1.mp4')
    expect(videoEl?.getAttribute('poster')).toBe('/uploads/assets/2026/12/15/shot1.png')

    // Ending the video advances to slide 2 (local /uploads image, 3s timer)
    act(() => {
      videoEl?.dispatchEvent(new Event('ended'))
    })

    const imgSlide2 = container.querySelector('img')
    expect(imgSlide2).not.toBeNull()
    expect(imgSlide2?.getAttribute('src')).toBe('/uploads/assets/2026/12/15/shot2.png')
    expect(container.textContent).toContain('画面（3秒）')

    // After 2999ms, still on slide 2; at 3000ms, advances to slide 3
    act(() => {
      vi.advanceTimersByTime(2999)
    })
    expect(container.querySelector('img')?.getAttribute('src')).toBe('/uploads/assets/2026/12/15/shot2.png')

    act(() => {
      vi.advanceTimersByTime(1)
    })
    expect(container.querySelector('img')?.getAttribute('src')).toBe('/uploads/assets/2026/12/15/scene3.png')
  })
})
