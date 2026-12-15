import { Box, ChevronDown, Settings } from 'lucide-react'
import { type ReactNode, useEffect, useRef, useState } from 'react'

/** Shared, keyboard-accessible model entry for every single-asset panel. */
export function GenerationSettings({
  children,
  pending,
  summary,
}: {
  children: ReactNode
  pending: boolean
  summary: string
}) {
  const [anchor, setAnchor] = useState<{ bottom: number; left: number; maxHeight: number; width: number } | null>(null)
  const detailsRef = useRef<HTMLDetailsElement>(null)
  useEffect(() => {
    if (!anchor) return
    const details = detailsRef.current
    const closeIfOutside = (event: PointerEvent) => {
      if (details && !details.contains(event.target as Node)) details.open = false
    }
    const closeOnEscape = (event: KeyboardEvent) => {
      if (event.key === 'Escape' && details) details.open = false
    }
    document.addEventListener('pointerdown', closeIfOutside)
    document.addEventListener('keydown', closeOnEscape)
    return () => {
      document.removeEventListener('pointerdown', closeIfOutside)
      document.removeEventListener('keydown', closeOnEscape)
    }
  }, [anchor])
  return (
    <div className="generation-settings">
      <p className="generation-summary">
        {summary}
        {pending ? ' · 待接入' : ''}
      </p>
      <details
        ref={detailsRef}
        onToggle={(event) => {
          const details = event.currentTarget
          if (!details.open) {
            setAnchor(null)
            return
          }
          const rect = details.querySelector('summary')?.getBoundingClientRect()
          const panel = details.closest('.editor-side-panel')?.getBoundingClientRect()
          if (!rect) return
          const width = Math.max(220, Math.min((panel?.width ?? 320) - 24, 340))
          const rightEdge = panel?.right ?? rect.right
          const left = Math.max(12, rightEdge - width - 12)
          const roomAbove = Math.max(160, rect.top - 16)
          setAnchor({
            bottom: window.innerHeight - rect.top + 8,
            left,
            maxHeight: roomAbove,
            width,
          })
        }}
        onKeyDown={(event) => {
          if (event.key === 'Escape') {
            event.currentTarget.open = false
            event.currentTarget.querySelector('summary')?.focus()
          }
        }}
      >
        <summary aria-label="模型与参数设置" title="模型与参数设置">
          <Box size={16} />
          <Settings size={16} />
          <span>模型设置</span>
          <ChevronDown size={14} />
        </summary>
        <div
          className="generation-settings-popover"
          style={anchor ? { position: 'fixed', bottom: anchor.bottom, left: anchor.left, width: anchor.width, maxHeight: anchor.maxHeight, overflow: 'auto', zIndex: 30 } : undefined}
        >
          <h4>模型与参数设置</h4>
          {children}
          <p>渠道：{pending ? '未接入' : '官方接口'}</p>
          <p>费用：{pending ? '待接入后确认' : '以已核验模型配置为准'}</p>
        </div>
      </details>
    </div>
  )
}
