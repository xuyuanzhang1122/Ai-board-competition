// @vitest-environment happy-dom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'

import { GuideBoard } from './GuideBoard'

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
})

describe('GuideBoard without a text model', () => {
  it('keeps image and video actions enabled while disabling text-only steps', () => {
    const onChoose = vi.fn()
    container = document.createElement('div')
    document.body.append(container)
    root = createRoot(container)

    act(() => {
      root!.render(
        <MemoryRouter>
          <GuideBoard
            busy={false}
            hasTextModel={false}
            messages={[]}
            modelSelect={<select aria-label="选择文字模型" disabled value=""><option value="">暂无可用文字模型</option></select>}
            options={[
              { token: 'guide:direction:1', label: '采用方向 1' },
              { token: 'guide:image', label: '生成这个标题的画面' },
              { token: 'guide:video', label: '生成这个标题的短视频' },
            ]}
            phase="IDLE"
            topic={{
              id: 'eight-immortals',
              title: '八仙过海',
              kind: '民间传说',
              summary: '各显本领',
              materials: '资料',
            }}
            onChoose={onChoose}
          />
        </MemoryRouter>,
      )
    })

    const buttons = Array.from(container.querySelectorAll('button'))
    const directionBtn = buttons.find((b) => b.textContent?.includes('采用方向 1'))
    const imageBtn = buttons.find((b) => b.textContent?.includes('生成这个标题的画面'))
    const videoBtn = buttons.find((b) => b.textContent?.includes('生成这个标题的短视频'))

    expect(directionBtn?.disabled).toBe(true)
    expect(imageBtn?.disabled).toBe(false)
    expect(videoBtn?.disabled).toBe(false)
    expect(container.textContent).not.toContain('智谱密钥未配置')

    act(() => {
      imageBtn!.click()
    })
    expect(onChoose).toHaveBeenCalledWith('guide:image')
  })
})
