import { Box, ChevronDown, Settings } from 'lucide-react'
import { type ReactNode, useCallback, useEffect, useRef, useState } from 'react'
import { createPortal } from 'react-dom'

import {
  calculateGenerationPopoverPosition,
  type GenerationPopoverAnchor,
  isInsideGenerationSettingsTarget,
} from './generation-settings-position'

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
  const [anchor, setAnchor] = useState<GenerationPopoverAnchor | null>(null)
  const detailsRef = useRef<HTMLDetailsElement>(null)
  const popoverRef = useRef<HTMLDivElement>(null)

  const updateAnchor = useCallback(() => {
    const details = detailsRef.current
    if (!details?.open) {
      setAnchor(null)
      return
    }
    const rect = details.querySelector('summary')?.getBoundingClientRect()
    const panel = details.closest('.editor-side-panel')?.getBoundingClientRect() ?? null
    if (!rect) return
    setAnchor(
      calculateGenerationPopoverPosition(rect, panel, window.innerWidth, window.innerHeight),
    )
  }, [])

  useEffect(() => {
    if (!anchor) return
    const details = detailsRef.current
    const sidePanel = details?.closest('.editor-side-panel')
    const closeIfOutside = (event: PointerEvent) => {
      if (
        details &&
        !isInsideGenerationSettingsTarget(event.target, details, popoverRef.current)
      ) {
        details.open = false
      }
    }
    const closeOnEscape = (event: KeyboardEvent) => {
      if (event.key === 'Escape' && details) {
        details.open = false
        details.querySelector('summary')?.focus()
      }
    }
    document.addEventListener('pointerdown', closeIfOutside)
    document.addEventListener('keydown', closeOnEscape)
    window.addEventListener('resize', updateAnchor)
    sidePanel?.addEventListener('scroll', updateAnchor, { passive: true })
    return () => {
      document.removeEventListener('pointerdown', closeIfOutside)
      document.removeEventListener('keydown', closeOnEscape)
      window.removeEventListener('resize', updateAnchor)
      sidePanel?.removeEventListener('scroll', updateAnchor)
    }
  }, [anchor, updateAnchor])

  const popoverNode = (
    <div
      className="generation-settings-popover"
      ref={popoverRef}
      style={
        anchor
          ? {
              bottom: anchor.bottom,
              left: anchor.left,
              maxHeight: anchor.maxHeight,
              overflow: 'auto',
              position: 'fixed',
              width: anchor.width,
              zIndex: 850,
            }
          : undefined
      }
    >
      <h4>模型与参数设置</h4>
      {children}
      <p>渠道：{pending ? '未接入' : '官方接口'}</p>
      <p>费用：{pending ? '待接入后确认' : '以已核验模型配置为准'}</p>
    </div>
  )

  return (
    <div className="generation-settings">
      <p className="generation-summary">
        {summary}
        {pending ? ' · 待接入' : ''}
      </p>
      <details
        ref={detailsRef}
        onToggle={updateAnchor}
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
        {anchor && typeof document !== 'undefined'
          ? createPortal(popoverNode, document.body)
          : popoverNode}
      </details>
    </div>
  )
}
