import { Button, Modal, Segmented } from '@lobehub/ui'
import { Sparkles } from 'lucide-react'
import type { ComponentType } from 'react'
import { useEffect, useMemo, useRef, useState } from 'react'

import { notify } from '@/shared/feedback/feedback'

import {
  GUIDED_BACKUP_FALLBACK_NOTICE,
  GUIDED_IMAGE_TIMEOUT_MS,
} from '../../guided-backup'
import { useModelConfigStore } from '../../model-config-store'
import { usePanelManagerStore } from '../../panel-manager-store'
import { useProjectStore } from '../../project-store'
import { useEditorStore } from '../../store'
import { useGuidedBackup, usePendingTimeout } from '../../useGuidedBackup'
import {
  CharacterLibraryModal,
  PropLibraryModal,
  SceneLibraryModal,
} from '../library-modal'
import { CharacterTab } from './CharacterTab'
import {
  createAssetEditPanelData,
  type DefaultPanelAsset,
  type DefaultPanelAssetType,
  type DefaultPanelTab,
  isPresetReferenceAsset,
  useDefaultPanelAssets,
} from './default-panel-assets'
import { PropTab } from './PropTab'
import { SceneTab } from './SceneTab'

export interface ControlledLibraryModalProps {
  onAdded: () => void
  onClose: () => void
  open: boolean
  projectId: number
}

export type LibraryModalComponents = Partial<
  Record<DefaultPanelAssetType, ComponentType<ControlledLibraryModalProps>>
>

export interface DefaultPanelProps {
  activeTab?: DefaultPanelTab
  libraryModalComponents?: LibraryModalComponents
}

const TAB_OPTIONS = [
  { label: '角色', value: 'characters' },
  { label: '场景', value: 'scenes' },
  { label: '道具', value: 'props' },
]

const ASSET_LABELS: Record<DefaultPanelAssetType, string> = {
  character: '角色',
  prop: '道具',
  scene: '场景',
}

const DEFAULT_LIBRARY_MODALS: Required<LibraryModalComponents> = {
  character: CharacterLibraryModal,
  prop: PropLibraryModal,
  scene: SceneLibraryModal,
}

interface LibraryModalPlaceholderProps extends ControlledLibraryModalProps {
  assetType: DefaultPanelAssetType
}

function LibraryModalPlaceholder({
  assetType,
  onClose,
  open,
}: LibraryModalPlaceholderProps) {
  const label = ASSET_LABELS[assetType]
  return (
    <Modal
      centered
      footer={<Button onClick={onClose}>关闭</Button>}
      open={open}
      title={`${label}库`}
      onCancel={onClose}
    >
      <p className="py-8 text-center text-sm text-slate-500">
        {label}库暂未接入；当前入口已按受控 Modal 契约预留。
      </p>
    </Modal>
  )
}

export function DefaultPanel({
  activeTab: initialActiveTab = 'characters',
  libraryModalComponents,
}: DefaultPanelProps) {
  const characters = useEditorStore((state) => state.characters)
  const activeJobs = useEditorStore((state) => state.activeJobs)
  const originalScript = useEditorStore((state) => state.originalScript)
  const projectId = useEditorStore((state) => state.projectId)
  const props = useEditorStore((state) => state.props)
  const scenes = useEditorStore((state) => state.scenes)
  const batchGenerateCharacters = useEditorStore((state) => state.batchGenerateCharacters)
  const batchGenerateProps = useEditorStore((state) => state.batchGenerateProps)
  const batchGenerateScenes = useEditorStore((state) => state.batchGenerateScenes)
  const generateCharacterImage = useEditorStore((state) => state.generateCharacterImage)
  const generatePropImage = useEditorStore((state) => state.generatePropImage)
  const generateSceneImage = useEditorStore((state) => state.generateSceneImage)
  const isGuided = useProjectStore((state) => Boolean(state.currentProject?.guided))
  const characterImageModel = useModelConfigStore((state) => state.characterImageModel)
  const sceneImageModel = useModelConfigStore((state) => state.sceneImageModel)
  const openPanel = usePanelManagerStore((state) => state.openPanel)

  const [activeTab, setActiveTab] = useState<DefaultPanelTab>(initialActiveTab)
  const [openLibrary, setOpenLibrary] = useState<DefaultPanelAssetType | null>(null)
  const [submittingBatch, setSubmittingBatch] = useState(false)
  const [hadAssetFailure, setHadAssetFailure] = useState(false)
  const prevGeneratingAssetKeysRef = useRef<Set<string>>(new Set())
  const backup = useGuidedBackup(projectId)
  const generatingAssetIds = useMemo(() => {
    const generating = {
      characters: new Set<number>(),
      props: new Set<number>(),
      scenes: new Set<number>(),
    }
    for (const job of activeJobs) {
      if (job.kind === 'character') {
        job.targetIds.forEach((id) => generating.characters.add(id))
      } else if (job.kind === 'scene') {
        job.targetIds.forEach((id) => generating.scenes.add(id))
      } else if (job.kind === 'prop') {
        job.targetIds.forEach((id) => generating.props.add(id))
      }
    }
    return generating
  }, [activeJobs])
  const assets = useDefaultPanelAssets({ characters, generatingAssetIds, props, scenes })

  const missingCharacterIds = useMemo(
    () => characters.filter((item) => !item.thumbnailUrl).map((item) => item.id),
    [characters],
  )
  const missingPropIds = useMemo(
    () => props.filter((item) => !item.thumbnailUrl).map((item) => item.id),
    [props],
  )
  const missingSceneIds = useMemo(
    () =>
      scenes
        .filter(
          (item) =>
            !item.thumbnailUrl ||
            isPresetReferenceAsset({
              description: item.finalDescription || item.overrideDescription,
              imageUrl: item.thumbnailUrl,
              name: item.displayName || item.librarySceneName,
            }),
        )
        .map((item) => item.id),
    [scenes],
  )
  const totalMissingAssets = missingCharacterIds.length + missingPropIds.length + missingSceneIds.length
  const anyAssetGenerating =
    generatingAssetIds.characters.size > 0 ||
    generatingAssetIds.props.size > 0 ||
    generatingAssetIds.scenes.size > 0

  const handleGenerateSingleAsset = async (asset: DefaultPanelAsset) => {
    if (!projectId) return
    const model =
      asset.assetType === 'scene'
        ? sceneImageModel || 'agnes-image-2.5-flash'
        : characterImageModel || 'agnes-image-2.5-flash'
    const aspectRatio = asset.assetType === 'scene' ? '16:9' : '1:1'
    try {
      if (asset.assetType === 'character') {
        await generateCharacterImage(asset.id, { aspectRatio, model })
      } else if (asset.assetType === 'prop') {
        await generatePropImage(asset.id, { aspectRatio, model })
      } else {
        await generateSceneImage(asset.id, { aspectRatio, model })
      }
    } catch {
      // Store already notifies the real failure reason.
    }
  }

  const handleBatchGenerateAllMissing = async () => {
    if (!projectId || totalMissingAssets === 0 || submittingBatch) return
    setSubmittingBatch(true)
    const charModel = characterImageModel || 'agnes-image-2.5-flash'
    const sceneModel = sceneImageModel || 'agnes-image-2.5-flash'
    let submitted = 0
    try {
      if (missingCharacterIds.length > 0) {
        await batchGenerateCharacters({
          aspectRatio: '1:1',
          countPerItem: 1,
          mode: 'MISSING',
          model: charModel,
          targetIds: missingCharacterIds,
        })
        submitted += missingCharacterIds.length
      }
      if (missingPropIds.length > 0) {
        await batchGenerateProps({
          aspectRatio: '1:1',
          countPerItem: 1,
          mode: 'MISSING',
          model: charModel,
          targetIds: missingPropIds,
        })
        submitted += missingPropIds.length
      }
      if (missingSceneIds.length > 0) {
        await batchGenerateScenes({
          aspectRatio: '16:9',
          countPerItem: 1,
          mode: 'ALL',
          model: sceneModel,
          targetIds: missingSceneIds,
        })
        submitted += missingSceneIds.length
      }
      if (submitted > 0) {
        setHadAssetFailure(false)
        notify.success(`已提交 ${submitted} 项形象与背景生成任务`)
      }
    } catch {
      setHadAssetFailure(true)
      // Store already displays the real error reason.
    } finally {
      setSubmittingBatch(false)
    }
  }

  const assetPendingTimedOut = usePendingTimeout(anyAssetGenerating, GUIDED_IMAGE_TIMEOUT_MS)
  const showBackupFallbackPrompt = backup.available && (assetPendingTimedOut || hadAssetFailure)

  // 检测后台角色/道具/场景任务结束但对应资产依然缺失图片（说明后台生成失败）
  useEffect(() => {
    const currentKeys = new Set<string>()
    generatingAssetIds.characters.forEach((id) => currentKeys.add(`character:${id}`))
    generatingAssetIds.props.forEach((id) => currentKeys.add(`prop:${id}`))
    generatingAssetIds.scenes.forEach((id) => currentKeys.add(`scene:${id}`))

    const prevKeys = prevGeneratingAssetKeysRef.current
    if (prevKeys.size > 0) {
      for (const key of prevKeys) {
        if (!currentKeys.has(key)) {
          const [kind, idStr] = key.split(':')
          const id = Number(idStr)
          const stillMissing =
            (kind === 'character' && missingCharacterIds.includes(id)) ||
            (kind === 'prop' && missingPropIds.includes(id)) ||
            (kind === 'scene' && missingSceneIds.includes(id))
          if (stillMissing) {
            setHadAssetFailure(true)
            break
          }
        }
      }
    }
    prevGeneratingAssetKeysRef.current = currentKeys
  }, [generatingAssetIds, missingCharacterIds, missingPropIds, missingSceneIds])

  const closeLibrary = () => setOpenLibrary(null)
  const openAssetEditor = (assetType: DefaultPanelAssetType) =>
    openPanel('asset-edit', { assetType })

  const commonTabProps = (tab: DefaultPanelTab) => ({
    categories: assets.categories[tab],
    isGuided,
    onCategoryChange: (categoryId: number | null) => assets.setCategory(tab, categoryId),
    onGenerateAsset: isGuided ? (asset: DefaultPanelAsset) => void handleGenerateSingleAsset(asset) : undefined,
    onOpenLibrary: () =>
      setOpenLibrary(tab === 'characters' ? 'character' : tab === 'scenes' ? 'scene' : 'prop'),
    onQueryChange: (query: string) => assets.setQuery(tab, query),
    query: assets.queries[tab],
    selectedCategoryId: assets.selectedCategories[tab],
  })

  const activeLibraryType = openLibrary
  const modalComponents = { ...DEFAULT_LIBRARY_MODALS, ...libraryModalComponents }
  const LibraryModal = activeLibraryType ? modalComponents[activeLibraryType] : undefined

  return (
    <div className="min-w-0 bg-white">
      {isGuided ? (
        <div className="guided-banner p-3" data-testid="guided-editor-banner">
          <p className="guided-banner-text mb-2 text-xs leading-5">
            {totalMissingAssets > 0
              ? `引导演示：待按介绍生成 角色 ${missingCharacterIds.length} · 道具 ${missingPropIds.length} · 场景 ${missingSceneIds.length}`
              : '引导演示：角色、道具与场景形象已全部就绪，可直接生成分镜图与视频。'}
          </p>
          <Button
            block
            disabled={totalMissingAssets === 0 || submittingBatch || anyAssetGenerating}
            icon={Sparkles}
            loading={submittingBatch || anyAssetGenerating}
            size="small"
            type="primary"
            onClick={() => void handleBatchGenerateAllMissing()}
          >
            一键生成角色、道具与场景形象
          </Button>
          {showBackupFallbackPrompt ? (
            <div
              className="guided-backup-alert mt-2.5 p-2.5 text-xs leading-5"
              data-testid="guided-backup-fallback-banner"
              role="alert"
            >
              <p className="mb-2">{GUIDED_BACKUP_FALLBACK_NOTICE}</p>
              <Button
                block
                disabled={backup.applying}
                loading={backup.applying}
                size="small"
                type="primary"
                onClick={() => {
                  setHadAssetFailure(false)
                  void backup.applyBackup('ALL')
                }}
              >
                使用本地备选方案
              </Button>
            </div>
          ) : null}
          {backup.available ? (
            <div className="mt-2 flex items-center justify-between gap-2 text-[11px]">
              <span className="text-slate-400">不想等待在线生成？</span>
              <button
                className="guided-backup-link cursor-pointer underline underline-offset-2 disabled:cursor-not-allowed disabled:opacity-50"
                data-testid="guided-backup-manual-link"
                disabled={backup.applying}
                type="button"
                onClick={() => {
                  setHadAssetFailure(false)
                  void backup.applyBackup('ALL')
                }}
              >
                {backup.applying ? '正在套用备选素材…' : '使用本地备选方案'}
              </button>
            </div>
          ) : null}
        </div>
      ) : null}
      <div className="border-b border-slate-200 p-3">
        <Segmented
          block
          options={TAB_OPTIONS}
          value={activeTab}
          onChange={(value) => {
            setActiveTab(value as DefaultPanelTab)
            usePanelManagerStore.getState().updatePanelData({ activeTab: value as DefaultPanelTab })
          }}
        />
      </div>

      {activeTab === 'characters' ? (
        <CharacterTab
          {...commonTabProps('characters')}
          assets={assets.filteredAssets.characters}
          onCreate={() => openAssetEditor('character')}
          onAssetClick={(asset) =>
            openPanel('asset-edit', createAssetEditPanelData(asset, originalScript))
          }
        />
      ) : null}
      {activeTab === 'scenes' ? (
        <SceneTab
          {...commonTabProps('scenes')}
          assets={assets.filteredAssets.scenes}
          onCreate={() => openAssetEditor('scene')}
          onAssetClick={(asset) =>
            openPanel('asset-edit', createAssetEditPanelData(asset, originalScript))
          }
        />
      ) : null}
      {activeTab === 'props' ? (
        <PropTab
          {...commonTabProps('props')}
          assets={assets.filteredAssets.props}
          onCreate={() => openAssetEditor('prop')}
          onAssetClick={(asset) =>
            openPanel('asset-edit', createAssetEditPanelData(asset, originalScript))
          }
        />
      ) : null}

      {activeLibraryType && projectId ? (
        LibraryModal ? (
          <LibraryModal
            open
            projectId={projectId}
            onAdded={closeLibrary}
            onClose={closeLibrary}
          />
        ) : (
          <LibraryModalPlaceholder
            open
            assetType={activeLibraryType}
            projectId={projectId}
            onAdded={closeLibrary}
            onClose={closeLibrary}
          />
        )
      ) : null}
    </div>
  )
}
