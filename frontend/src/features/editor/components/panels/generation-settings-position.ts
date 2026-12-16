export interface GenerationPopoverRect {
  bottom: number
  left: number
  right: number
  top: number
  width: number
}

export interface GenerationPopoverAnchor {
  bottom: number
  left: number
  maxHeight: number
  placement: 'left' | 'above'
  width: number
}

/**
 * Prefer opening to the left of `.editor-side-panel` so the popover never covers
 * the asset description, reference image, or preview above it. Fall back to opening
 * above the trigger on narrow viewports where the left area cannot fit the popover.
 */
export function calculateGenerationPopoverPosition(
  triggerRect: GenerationPopoverRect,
  panelRect: GenerationPopoverRect | null,
  viewportWidth: number,
  viewportHeight: number,
): GenerationPopoverAnchor {
  const width = Math.min(320, Math.max(240, viewportWidth - 24))
  if (panelRect && panelRect.left >= width + 24) {
    const left = Math.max(12, panelRect.left - width - 12)
    const bottom = Math.max(12, Math.min(viewportHeight - triggerRect.bottom, viewportHeight - 180))
    const maxHeight = Math.max(180, viewportHeight - bottom - 16)
    return { bottom, left, maxHeight, placement: 'left', width }
  }
  const rightEdge = panelRect?.right ?? triggerRect.right
  const left = Math.max(12, Math.min(rightEdge - width - 12, viewportWidth - width - 12))
  const bottom = Math.max(12, viewportHeight - triggerRect.top + 8)
  const maxHeight = Math.max(160, triggerRect.top - 16)
  return { bottom, left, maxHeight, placement: 'above', width }
}

/** Returns true when a pointer target should keep the model settings popover open. */
export function isInsideGenerationSettingsTarget(
  target: EventTarget | null,
  details: HTMLElement | null,
  popover: HTMLElement | null,
): boolean {
  if (!(target instanceof Node)) return false
  if (details?.contains(target)) return true
  if (popover?.contains(target)) return true
  if (target instanceof Element && target.closest('.ant-select-dropdown')) return true
  return false
}
