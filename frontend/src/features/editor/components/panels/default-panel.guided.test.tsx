// @vitest-environment happy-dom
import { act, type ReactNode } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, describe, expect, it, vi } from 'vitest'

vi.mock('@lobehub/ui', () => ({
  Button: ({
    children,
    disabled,
    onClick,
  }: {
    children?: ReactNode
    disabled?: boolean
    onClick?: () => void
  }) => (
    <button disabled={disabled} type="button" onClick={onClick}>
      {children}
    </button>
  ),
  Empty: ({ description }: { description?: string }) => <div>{description}</div>,
  Input: ({
    placeholder,
    value,
    onChange,
  }: {
    placeholder?: string
    value?: string
    onChange?: (event: { target: { value: string } }) => void
  }) => <input placeholder={placeholder} value={value} onChange={onChange} />,
  Modal: ({ children, open }: { children?: ReactNode; open?: boolean }) => (open ? <div>{children}</div> : null),
  Segmented: ({
    options,
    value,
    onChange,
  }: {
    options: Array<{ label: string; value: string }>
    value: string
    onChange: (value: string) => void
  }) => (
    <div>
      {options.map((opt) => (
        <button
          aria-pressed={opt.value === value}
          key={opt.value}
          type="button"
          onClick={() => onChange(opt.value)}
        >
          {opt.label}
        </button>
      ))}
    </div>
  ),
  Select: () => null,
}))

import { useModelConfigStore } from '../../model-config-store'
import { useProjectStore } from '../../project-store'
import { useEditorStore } from '../../store'
import { DefaultPanel } from './DefaultPanel'

vi.mock('../../api', () => ({
  assetApi: {},
  characterApi: {
    getCharacterCategories: vi.fn().mockResolvedValue([]),
    getLibraryCharacters: vi.fn().mockResolvedValue([]),
  },
  generationApi: {},
  guidedBackupApi: {
    apply: vi.fn().mockResolvedValue({
      appliedCharacters: 1,
      appliedProps: 1,
      appliedScenes: 1,
      appliedShotImages: 1,
      appliedShotVideos: 1,
      appliedUrls: {},
      label: '预生成/历史结果',
      scope: 'ALL',
      topicId: 'eight-immortals',
    }),
    getAvailability: vi.fn().mockResolvedValue({
      assetCount: 19,
      available: true,
      label: '预生成/历史结果',
      shotImageCount: 4,
      shotVideoCount: 1,
      title: '八仙过海',
      topicId: 'eight-immortals',
    }),
  },
  jobApi: {},
  propApi: {
    getLibraryProps: vi.fn().mockResolvedValue([]),
    getPropCategories: vi.fn().mockResolvedValue([]),
  },
  sceneApi: {
    getLibraryScenes: vi.fn().mockResolvedValue([]),
    getSceneCategories: vi.fn().mockResolvedValue([]),
  },
  shotApi: {},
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
  useProjectStore.setState({ currentProject: null })
  useEditorStore.getState().reset()
})

describe('DefaultPanel guided asset generation', () => {
  it('shows guided batch and per-asset generate buttons, labels preset scenes, and hides free create controls', async () => {
    const batchGenerateCharacters = vi.fn().mockResolvedValue({ jobId: 101, status: 'PENDING', totalItems: 1 })
    const batchGenerateProps = vi.fn().mockResolvedValue({ jobId: 102, status: 'PENDING', totalItems: 1 })
    const batchGenerateScenes = vi.fn().mockResolvedValue({ jobId: 103, status: 'PENDING', totalItems: 2 })
    const generateCharacterImage = vi.fn().mockResolvedValue({ jobId: 104, status: 'PENDING', totalItems: 1 })
    const generateSceneImage = vi.fn().mockResolvedValue({ jobId: 105, status: 'PENDING', totalItems: 1 })

    useProjectStore.setState({
      currentProject: {
        aspectRatio: '16:9',
        createdAt: '2026-12-15T10:00:00',
        eraSetting: null,
        folderId: null,
        guided: true,
        id: 7,
        name: '戚继光·蓬莱练兵',
        styleCode: '',
        updatedAt: '2026-12-15T10:00:00',
      },
    })
    useModelConfigStore.setState({
      characterImageModel: 'agnes-image-2.5-flash',
      sceneImageModel: 'agnes-image-2.5-flash',
    })
    useEditorStore.setState({
      activeJobs: [],
      batchGenerateCharacters,
      batchGenerateProps,
      batchGenerateScenes,
      characters: [
        {
          createdAt: '2026-12-15T10:00:00',
          displayName: '戚继光',
          finalDescription: '身披明代铠甲的年轻将领',
          id: 11,
          isActive: true,
          libraryCharacterId: null,
          libraryCharacterName: undefined,
          overrideDescription: '身披明代铠甲的年轻将领',
          thumbnailUrl: null,
        },
      ],
      generateCharacterImage,
      generateSceneImage,
      projectId: 7,
      props: [
        {
          createdAt: '2026-12-15T10:00:00',
          description: '明军水师藤牌',
          displayName: '藤牌',
          id: 21,
          libraryPropId: 0,
          name: '藤牌',
          thumbnailUrl: null,
        },
      ],
      scenes: [
        {
          createdAt: '2026-12-15T10:00:00',
          displayName: '蓬莱水城校场',
          finalDescription: '晨雾海风中的海防校场',
          id: 31,
          librarySceneId: null,
          librarySceneName: '',
          overrideDescription: '晨雾海风中的海防校场',
          projectId: 7,
          thumbnailUrl: null,
        },
        {
          createdAt: '2026-12-15T10:00:00',
          displayName: '历史参考海岸（预生成/历史结果）',
          finalDescription: '海岸风景',
          id: 32,
          librarySceneId: null,
          librarySceneName: '',
          overrideDescription: '海岸风景 [参考图来源：预生成/历史结果]',
          projectId: 7,
          thumbnailUrl: '/uploads/preset-qi.png',
        },
      ],
    })

    container = document.createElement('div')
    document.body.append(container)
    root = createRoot(container)

    await act(async () => {
      root!.render(<DefaultPanel activeTab="characters" />)
    })

    // Free creation & library buttons are hidden in guided mode
    expect(container.textContent).not.toContain('创建角色')
    expect(container.textContent).not.toContain('从库添加')

    // One-click batch generate button is visible and submits missing characters, props, and scenes
    const batchButton = Array.from(container.querySelectorAll('button')).find((b) =>
      b.textContent?.includes('一键生成角色、道具与场景形象'),
    )
    expect(batchButton).toBeTruthy()
    await act(async () => {
      batchButton!.click()
    })
    expect(batchGenerateCharacters).toHaveBeenCalledWith(
      expect.objectContaining({ mode: 'MISSING', targetIds: [11] }),
    )
    expect(batchGenerateProps).toHaveBeenCalledWith(
      expect.objectContaining({ mode: 'MISSING', targetIds: [21] }),
    )
    expect(batchGenerateScenes).toHaveBeenCalledWith(
      expect.objectContaining({ mode: 'ALL', targetIds: [31, 32] }),
    )

    // Per-character guided generate button
    const charGenBtn = Array.from(container.querySelectorAll('button')).find(
      (b) => b.textContent?.trim() === '按介绍生成形象',
    )
    expect(charGenBtn).toBeTruthy()
    await act(async () => {
      charGenBtn!.click()
    })
    expect(generateCharacterImage).toHaveBeenCalledWith(11, {
      aspectRatio: '1:1',
      model: 'agnes-image-2.5-flash',
    })

    // Click the 场景 tab to verify preset badge and 「按介绍生成背景」
    const scenesTabBtn = Array.from(container.querySelectorAll('button')).find(
      (b) => b.textContent?.trim() === '场景',
    )
    expect(scenesTabBtn).toBeTruthy()
    await act(async () => {
      scenesTabBtn!.click()
    })
    expect(container.textContent).toContain('预生成/历史结果')
    const sceneGenBtn = Array.from(container.querySelectorAll('button')).find(
      (b) => b.textContent?.trim() === '按介绍生成背景',
    )
    expect(sceneGenBtn).toBeTruthy()
    await act(async () => {
      sceneGenBtn!.click()
    })
    expect(generateSceneImage).toHaveBeenCalledWith(31, {
      aspectRatio: '16:9',
      model: 'agnes-image-2.5-flash',
    })
  })
})
