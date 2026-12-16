import { Empty } from '@lobehub/ui'
import { LoaderCircle, type LucideIcon } from 'lucide-react'
import { useRef, useState } from 'react'

import { GUIDED_BACKUP_LABEL, isGuidedBackupUrl } from '../../guided-backup'
import { AssetHoverPreview } from '../storyboard/AssetHoverPreview'
import { useHoverPreview } from '../storyboard/useHoverPreview'
import { type DefaultPanelAsset, isPresetReferenceAsset } from './default-panel-data'

interface AssetGridProps<T extends DefaultPanelAsset> {
  assets: readonly T[]
  emptyDescription: string
  fallbackIcon: LucideIcon
  isGuided?: boolean
  onAssetClick: (asset: T) => void
  onGenerateAsset?: (asset: T) => void
}

export function AssetGrid<T extends DefaultPanelAsset>({
  assets,
  emptyDescription,
  fallbackIcon: FallbackIcon,
  isGuided = false,
  onAssetClick,
  onGenerateAsset,
}: AssetGridProps<T>) {
  const hover = useHoverPreview()
  const panelRef = useRef<HTMLDivElement>(null)
  const [previewMaxWidth, setPreviewMaxWidth] = useState(760)
  const { key: _previewKey, ...previewProps } = hover.preview

  const fixedPreviewLayout = () => {
    const panel = panelRef.current?.closest('aside') ?? panelRef.current
    const rect = panel?.getBoundingClientRect()
    const availableLeft = (rect?.left ?? window.innerWidth) - 24
    const maxWidth = Math.min(760, Math.max(280, availableLeft))
    return {
      maxWidth,
      x: Math.max(12, (rect?.left ?? window.innerWidth) - maxWidth - 12),
      y: Math.max(12, (rect?.top ?? 0) + 12),
    }
  }

  if (assets.length === 0) {
    return <Empty className="py-16" description={emptyDescription} />
  }

  return (
    <>
      <div className="grid grid-cols-3 gap-3 p-4" ref={panelRef}>
        {assets.map((asset) => {
          const hoverKey = `${asset.assetType}-${asset.id}`
          const pending = hover.preview.key === hoverKey && !hover.preview.visible
          const isPreset =
            (asset.assetType === 'scene' && isPresetReferenceAsset(asset)) ||
            isGuidedBackupUrl(asset.imageUrl)
          const generateLabel = asset.assetType === 'scene' ? '按介绍生成背景' : '按介绍生成形象'

          return (
            <div
              className={isGuided && onGenerateAsset ? 'guided-asset-card min-w-0' : 'min-w-0'}
              key={hoverKey}
            >
              <button
                className="group w-full min-w-0 cursor-pointer text-left"
                title={asset.name}
                type="button"
                onMouseLeave={hover.hidePreview}
                onClick={() => {
                  hover.hidePreview()
                  onAssetClick(asset)
                }}
                onMouseEnter={() => {
                  const { maxWidth, x, y } = fixedPreviewLayout()
                  setPreviewMaxWidth(maxWidth)
                  hover.showPreviewAt({
                    description: asset.description,
                    imageUrl: asset.imageUrl,
                    key: hoverKey,
                    name: asset.name,
                    x,
                    y,
                  })
                }}
                onMouseMove={() => {
                  const { maxWidth, x, y } = fixedPreviewLayout()
                  setPreviewMaxWidth(maxWidth)
                  hover.movePreviewTo(x, y)
                }}
              >
                <span className="relative flex aspect-square items-center justify-center overflow-hidden rounded-lg border border-slate-200 bg-slate-50 transition group-hover:border-slate-300 group-hover:shadow-sm">
                  {asset.imageUrl ? (
                    <img
                      alt={asset.name}
                      className="size-full object-cover transition-transform duration-300 group-hover:scale-105"
                      src={asset.imageUrl}
                    />
                  ) : (
                    <FallbackIcon aria-hidden className="size-7 text-slate-300" />
                  )}
                  {isPreset ? (
                    <span className="absolute bottom-1 left-1 rounded bg-amber-900/85 px-1.5 py-0.5 text-[10px] font-medium text-amber-50">
                      {GUIDED_BACKUP_LABEL}
                    </span>
                  ) : null}
                  {pending ? (
                    <span className="asset-thumb-wiper absolute inset-0" />
                  ) : null}
                  {asset.isGenerating ? (
                    <span className="absolute inset-0 flex flex-col items-center justify-center gap-1 bg-slate-900/45 text-white backdrop-blur-[1px]">
                      <LoaderCircle aria-hidden className="size-5 animate-spin" />
                      <span className="text-[11px] font-medium">生成中</span>
                    </span>
                  ) : null}
                  {asset.assetType === 'character' && asset.isActive ? (
                    <span
                      aria-label="主角"
                      className="absolute right-1.5 top-1.5 size-2.5 rounded-full border-2 border-white bg-emerald-400 shadow-sm"
                    />
                  ) : null}
                </span>
                <span className="mt-1.5 block truncate text-center text-xs font-medium text-slate-700">
                  {asset.name}
                </span>
              </button>
              {isGuided && onGenerateAsset ? (
                <button
                  className="guided-asset-generate-btn mt-1.5 w-full rounded px-1.5 py-1 text-[11px] font-medium transition disabled:cursor-not-allowed disabled:opacity-50"
                  disabled={asset.isGenerating}
                  title={`为「${asset.name}」${generateLabel}`}
                  type="button"
                  onClick={() => onGenerateAsset(asset)}
                >
                  {asset.isGenerating ? '生成中…' : generateLabel}
                </button>
              ) : null}
            </div>
          )
        })}
      </div>

      <AssetHoverPreview
        {...previewProps}
        maxWidth={previewMaxWidth}
        placement="fixed"
        variant="detail"
      />
    </>
  )
}
