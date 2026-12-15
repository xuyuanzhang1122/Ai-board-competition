// @vitest-environment happy-dom
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, describe, expect, it, vi } from 'vitest'

import { useProjectStore } from '../../project-store'
import { useEditorStore } from '../../store'
import { ShotImageGeneratePanel } from './ShotImageGeneratePanel'
import { VideoGeneratePanel } from './VideoGeneratePanel'

vi.mock('@/shared/components/ModelProviderIcon', () => ({
  modelOptionLabel: (model: { name?: string; code: string }) => model.name || model.code,
}))

vi.mock('@lobehub/ui', () => ({
  Button: ({ children, disabled, onClick }: { children?: React.ReactNode; disabled?: boolean; onClick?: () => void }) => (
    <button disabled={disabled} type="button" onClick={onClick}>{children}</button>
  ),
  Empty: ({ description }: { description?: string }) => <div>{description}</div>,
  Select: ({ disabled, options, value, onChange }: { disabled?: boolean; options?: Array<{ label: string; value: string | number }>; value?: string | number; onChange?: (v: string) => void }) => (
    <select disabled={disabled} value={value ?? ''} onChange={(e) => onChange?.(e.target.value)}>
      {(options ?? []).map((opt) => (
        <option key={String(opt.value)} value={opt.value}>{String(opt.label)}</option>
      ))}
    </select>
  ),
}))

vi.mock('../../useAvailableModels', () => ({
  useAvailableModels: (type: string) => ({
    error: null,
    loading: false,
    models:
      type === 'IMAGE'
        ? [{ code: 'agnes-image-2.5-flash', enabled: 1, id: 1, name: 'Agnes 图片 2.5 Flash', provider: 'Agnes', type: 'IMAGE' }]
        : [{ code: 'agnes-video-2.5-flash', enabled: 1, id: 2, name: 'Agnes 视频 2.5 Flash', provider: 'Agnes', type: 'VIDEO' }],
  }),
}))

const reactActEnvironment = globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT?: boolean }
reactActEnvironment.IS_REACT_ACT_ENVIRONMENT = true

let root: Root | null = null
let container: HTMLDivElement | null = null

afterEach(() => {
  if (root) {
    act(() => root!.unmount())
    root = null
  }
  container?.remove()
  container = null
  useProjectStore.getState().setCurrentProject(null)
  useEditorStore.getState().reset()
})

describe('guided protection inside editor generate panels', () => {
  it('shows read-only prepared prompt and disables upload buttons for guided projects', () => {
    useProjectStore.getState().setCurrentProject({
      aspectRatio: '16:9',
      createdAt: '2026-12-15T10:00:00',
      eraSetting: null,
      folderId: null,
      guided: true,
      id: 99,
      name: '八仙过海',
      styleCode: 'cinematic',
      updatedAt: '2026-12-15T10:00:00',
    })
    useEditorStore.setState({
      projectId: 99,
      shots: [
        {
          characters: [],
          createdAt: '2026-12-15T10:00:00',
          id: 501,
          props: [],
          scene: { bindingId: 1, sceneId: 10, sceneName: '蓬莱海岸（预生成/历史结果）', thumbnailUrl: '/uploads/preset.png' },
          scriptText: '工笔重彩国风：八仙齐聚蓬莱海岸',
          shotImage: { assetId: null, currentUrl: null, currentVersionId: null, status: 'NONE', totalVersions: 0 },
          shotNo: 1,
          updatedAt: '2026-12-15T10:00:00',
          video: { assetId: null, currentUrl: null, currentVersionId: null, status: 'NONE', totalVersions: 0 },
        },
      ],
    })

    const queryClient = new QueryClient()
    container = document.createElement('div')
    document.body.append(container)
    root = createRoot(container)

    act(() => {
      root!.render(
        <QueryClientProvider client={queryClient}>
          <ShotImageGeneratePanel shotId={501} shotNo={1} onClose={() => {}} />
        </QueryClientProvider>,
      )
    })

    const imagePromptBox = container.querySelector('[data-testid="guided-shot-prompt"]')
    expect(imagePromptBox?.className).toContain('guided-prompt-card')
    expect(imagePromptBox?.className).not.toContain('bg-sky-50')
    expect(imagePromptBox?.textContent).toContain('引导演示：使用已准备好的画面描述')
    expect(imagePromptBox?.textContent).toContain('工笔重彩国风：八仙齐聚蓬莱海岸')
    const buttons = Array.from(container.querySelectorAll('button'))
    const uploadRefBtn = buttons.find((b) => b.textContent?.includes('上传参考图'))
    const localImgBtn = buttons.find((b) => b.textContent?.includes('本地图片'))
    expect(uploadRefBtn?.disabled).toBe(true)
    expect(localImgBtn?.disabled).toBe(true)

    act(() => {
      root!.render(
        <QueryClientProvider client={queryClient}>
          <VideoGeneratePanel shotId={501} shotNo={1} onClose={() => {}} />
        </QueryClientProvider>,
      )
    })

    const videoPromptBox = container.querySelector('[data-testid="guided-video-prompt"]')
    expect(videoPromptBox?.className).toContain('guided-prompt-card')
    expect(videoPromptBox?.className).not.toContain('bg-sky-50')
    expect(videoPromptBox?.textContent).toContain('引导演示：使用已准备好的画面描述')
    expect(videoPromptBox?.textContent).toContain('工笔重彩国风：八仙齐聚蓬莱海岸')
  })

  it('displays the real failure reason for a failed video shot in VideoGeneratePanel', () => {
    useProjectStore.getState().setCurrentProject({
      aspectRatio: '16:9',
      createdAt: '2026-12-15T10:00:00',
      eraSetting: null,
      folderId: null,
      guided: true,
      id: 99,
      name: '八仙过海',
      styleCode: '',
      updatedAt: '2026-12-15T10:00:00',
    })
    useEditorStore.setState({
      projectId: 99,
      shots: [
        {
          characters: [],
          createdAt: '2026-12-15T10:00:00',
          id: 502,
          props: [],
          scene: { bindingId: 1, sceneId: 10, sceneName: '蓬莱海岸', thumbnailUrl: '/uploads/preset.png' },
          scriptText: '工笔重彩国风：八仙齐聚蓬莱海岸',
          shotImage: { assetId: null, currentUrl: null, currentVersionId: null, status: 'NONE', totalVersions: 0 },
          shotNo: 2,
          updatedAt: '2026-12-15T10:00:00',
          video: {
            assetId: null,
            currentUrl: null,
            currentVersionId: null,
            errorMessage: '上游视频接口返回 429 限流',
            status: 'FAILED',
            totalVersions: 0,
          },
        },
      ],
    })

    const queryClient = new QueryClient()
    container = document.createElement('div')
    document.body.append(container)
    root = createRoot(container)

    act(() => {
      root!.render(
        <QueryClientProvider client={queryClient}>
          <VideoGeneratePanel shotId={502} shotNo={2} onClose={() => {}} />
        </QueryClientProvider>,
      )
    })

    const errorAlert = container.querySelector('[data-testid="video-generate-error"]')
    expect(errorAlert?.textContent).toContain('上游视频接口返回 429 限流')
  })
})
