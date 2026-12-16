import { ImageOff } from 'lucide-react'
import { createPortal } from 'react-dom'

import { calculateHoverPosition, type HoverPreviewState } from './hover-preview'

interface AssetHoverPreviewProps extends Omit<HoverPreviewState, 'key'> {
  maxWidth?: number
  placement?: 'cursor' | 'fixed'
  variant?: 'compact' | 'detail'
}

export function AssetHoverPreview({
  description,
  imageUrl,
  maxWidth,
  name,
  placement = 'cursor',
  variant = 'compact',
  visible,
  x,
  y,
}: AssetHoverPreviewProps) {
  if (!visible || typeof document === 'undefined') return null

  const compact = variant === 'compact'
  const detailCap = maxWidth ? Math.min(760, maxWidth) : 760
  const width = compact ? 240 : Math.min(detailCap, Math.max(280, window.innerWidth - 24))
  const estimatedHeight = compact ? 220 : Math.min(560, Math.max(240, window.innerHeight - 24))
  const { left, top } = calculateHoverPosition({
    estimatedHeight,
    offset: placement === 'fixed' ? 0 : 16,
    viewportHeight: window.innerHeight,
    viewportWidth: window.innerWidth,
    width,
    x,
    y,
  })

  return createPortal(
    <aside
      aria-label={`${name}预览`}
      className="pointer-events-none fixed z-[1000] max-h-[calc(100vh-24px)] overflow-hidden rounded-xl border border-[#454950] bg-[#24272c] text-[#e8edf3] shadow-2xl"
      style={{ left, top, width }}
    >
      <div className={compact ? 'p-2' : 'grid grid-cols-[minmax(0,1.35fr)_minmax(200px,0.65fr)] gap-3 p-3'}>
        <div
          className={`${compact ? 'h-36' : 'h-[min(500px,calc(100vh-72px))]'} flex items-center justify-center overflow-hidden rounded-lg bg-[#1b1e22]`}
        >
          {imageUrl ? (
            <img alt={name} className="size-full object-contain" src={imageUrl} />
          ) : (
            <ImageOff aria-hidden className="size-12 text-slate-300" />
          )}
        </div>
        <div className={compact ? 'px-3 py-3 text-center' : 'max-h-[min(500px,calc(100vh-72px))] min-w-0 overflow-y-auto p-2'}>
          <h4 className="text-sm font-semibold leading-6 text-[#e8edf3]">
            {compact ? name : `名称：${name}`}
          </h4>
          {!compact ? (
            <p className="mt-2 whitespace-pre-wrap break-words text-sm leading-6 text-[#c5d0dc]">
              {description || '暂无简介'}
            </p>
          ) : null}
        </div>
      </div>
    </aside>,
    document.body,
  )
}
