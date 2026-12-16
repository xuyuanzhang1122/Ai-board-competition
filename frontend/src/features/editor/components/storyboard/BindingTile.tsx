import { ActionIcon } from '@lobehub/ui'
import { ImageOff, X } from 'lucide-react'

import { GUIDED_BACKUP_LABEL, isGuidedBackupUrl } from '../../guided-backup'
import { AssetHoverPreview } from './AssetHoverPreview'
import { useHoverPreview } from './useHoverPreview'

interface BindingTileProps {
  badge?: string
  description?: string | null
  imageUrl?: string | null
  name: string
  onClick: () => void
  onRemove?: () => void
  previewKey: string
  previewVariant?: 'compact' | 'detail'
}

export function BindingTile({
  badge,
  description,
  imageUrl,
  name,
  onClick,
  onRemove,
  previewKey,
  previewVariant = 'compact',
}: BindingTileProps) {
  const { hidePreview, movePreview, preview, showPreview } = useHoverPreview()
  const pending = preview.key === previewKey && !preview.visible
  const { key: _previewKey, ...previewProps } = preview
  const effectiveBadge = badge || (isGuidedBackupUrl(imageUrl) ? GUIDED_BACKUP_LABEL : undefined)

  return (
    <div
      className="group/tile relative aspect-square min-w-0"
      onMouseLeave={hidePreview}
      onMouseMove={movePreview}
      onMouseEnter={(event) =>
        showPreview(event, { description, imageUrl, key: previewKey, name })
      }
    >
      <button
        className="flex size-full items-center justify-center overflow-hidden rounded-lg border border-slate-200 bg-slate-50 transition hover:border-slate-300 hover:bg-slate-100"
        title={name}
        type="button"
        onClick={() => {
          hidePreview()
          onClick()
        }}
      >
        {imageUrl ? (
          <img
            alt={name}
            className="size-full object-cover transition-transform group-hover/tile:scale-105"
            decoding="async"
            loading="lazy"
            src={imageUrl}
          />
        ) : (
          <ImageOff aria-hidden className="size-5 text-slate-300" />
        )}
        {effectiveBadge ? (
          <span
            className="pointer-events-none absolute bottom-0.5 left-0.5 max-w-[92%] truncate rounded bg-amber-900/85 px-1 py-0.5 text-[9px] font-medium leading-none text-amber-50"
            data-testid="binding-tile-backup-badge"
            title={effectiveBadge}
          >
            {effectiveBadge}
          </span>
        ) : null}
        {pending ? <span className="asset-thumb-wiper absolute inset-0" /> : null}
      </button>
      {onRemove ? (
        <ActionIcon
          className="!absolute right-0.5 top-0.5 opacity-0 transition-opacity group-hover/tile:opacity-100"
          color="red"
          icon={X}
          size="small"
          title={`移除${name}`}
          variant="filled"
          onClick={(event) => {
            event.stopPropagation()
            onRemove()
          }}
        />
      ) : null}
      <AssetHoverPreview {...previewProps} variant={previewVariant} />
    </div>
  )
}
