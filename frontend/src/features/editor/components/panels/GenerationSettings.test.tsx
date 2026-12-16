import { renderToStaticMarkup } from 'react-dom/server'
import { describe, expect, it } from 'vitest'

import {
  calculateGenerationPopoverPosition,
  isInsideGenerationSettingsTarget,
} from './generation-settings-position'
import { GenerationSettings } from './GenerationSettings'

describe('single asset model settings', () => {
  it('keeps an accessible settings entry and pending capability visible without inventing models', () => {
    const html = renderToStaticMarkup(
      <GenerationSettings pending summary="尚无可用模型">
        <label>
          模型
          <select disabled>
            <option>待接入</option>
          </select>
        </label>
      </GenerationSettings>,
    )
    expect(html).toContain('模型与参数设置')
    expect(html).toContain('待接入')
    expect(html).toContain('尚无可用模型')
    expect(html).toContain('<details')
    expect(html).toContain('渠道')
    expect(html).toContain('未接入')
  })

  it('opens to the left of the side panel when viewport space permits', () => {
    const position = calculateGenerationPopoverPosition(
      { bottom: 760, left: 1120, right: 1240, top: 724, width: 120 },
      { bottom: 800, left: 1080, right: 1440, top: 56, width: 360 },
      1440,
      800,
    )
    expect(position.placement).toBe('left')
    expect(position.width).toBe(320)
    expect(position.left).toBe(1080 - 320 - 12)
    expect(position.bottom).toBe(40)
  })

  it('falls back to opening above the trigger on narrow viewports', () => {
    const position = calculateGenerationPopoverPosition(
      { bottom: 680, left: 160, right: 280, top: 644, width: 120 },
      { bottom: 720, left: 80, right: 390, top: 400, width: 310 },
      400,
      720,
    )
    expect(position.placement).toBe('above')
    expect(position.left).toBeGreaterThanOrEqual(12)
    expect(position.bottom).toBe(720 - 644 + 8)
  })

  it('treats clicks inside portaled antd Select dropdowns as inside the popover', () => {
    const originalNode = globalThis.Node
    const originalElement = globalThis.Element
    class FakeNode {
      contains(other: unknown) {
        return other === this
      }
    }
    class FakeElement extends FakeNode {
      private selectorMatch: string | null
      constructor(selectorMatch: string | null = null) {
        super()
        this.selectorMatch = selectorMatch
      }
      closest(selector: string) {
        return this.selectorMatch === selector ? this : null
      }
    }
    globalThis.Node = FakeNode as unknown as typeof Node
    globalThis.Element = FakeElement as unknown as typeof Element
    try {
      const details = new FakeElement() as unknown as HTMLElement
      const popover = new FakeElement() as unknown as HTMLElement
      const selectOption = new FakeElement('.ant-select-dropdown') as unknown as EventTarget
      const outside = new FakeElement() as unknown as EventTarget

      expect(isInsideGenerationSettingsTarget(selectOption, details, popover)).toBe(true)
      expect(isInsideGenerationSettingsTarget(popover as unknown as EventTarget, details, popover)).toBe(true)
      expect(isInsideGenerationSettingsTarget(outside, details, popover)).toBe(false)
    } finally {
      globalThis.Node = originalNode
      globalThis.Element = originalElement
    }
  })
})
