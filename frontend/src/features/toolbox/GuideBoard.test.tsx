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

describe('GuideBoard failure and retry states', () => {
  const topic = {
    id: 'eight-immortals',
    title: '八仙过海',
    kind: '民间传说',
    summary: '各显本领',
    materials: '资料',
  }

  function msg(partial: Partial<import('./api').ChatMessage> & { id: number; role: 'USER' | 'ASSISTANT'; content: string }): import('./api').ChatMessage {
    return {
      createdAt: '2026-12-15T10:00:00',
      errorMessage: null,
      jobId: null,
      model: 'deepseek-flash',
      resultUrl: null,
      status: 'SUCCEEDED',
      type: 'TEXT',
      ...partial,
    }
  }

  it('shows failure block with retry instead of stale pending text when outline fails, and does not bleed into script', () => {
    const onChoose = vi.fn()
    container = document.createElement('div')
    document.body.append(container)
    root = createRoot(container)

    act(() => {
      root!.render(
        <MemoryRouter>
          <GuideBoard
            busy={false}
            hasTextModel={true}
            messages={[
              msg({ id: 1, role: 'USER', content: 'guide:topic:eight-immortals' }),
              msg({
                id: 2,
                role: 'ASSISTANT',
                status: 'FAILED',
                content: '没有命中已审核知识。正在整理 2–3 个故事方向。请点选下一步里的方向，确认前不会写剧本。',
                errorMessage: '模型没有给出方向（要求补充资料），可以重试',
              }),
            ]}
            modelSelect={<select aria-label="选择文字模型" value="deepseek-flash"><option value="deepseek-flash">deepseek-flash</option></select>}
            options={[]}
            phase="IDLE"
            topic={topic}
            onChoose={onChoose}
          />
        </MemoryRouter>,
      )
    })

    const sections = Array.from(container.querySelectorAll('.toolbox-guide-doc > section'))
    const directionSection = sections[1]
    const scriptSection = sections[2]

    expect(directionSection.textContent).toContain('这一步没有生成成功：模型没有给出方向（要求补充资料），可以重试')
    expect(directionSection.textContent).not.toContain('正在整理 2–3 个故事方向')
    expect(scriptSection.textContent).toContain('当前还没有剧本')
    expect(scriptSection.textContent).not.toContain('正在整理 2–3 个故事方向')

    const retryBtn = directionSection.querySelector('button')
    expect(retryBtn?.textContent).toBe('重试')
    act(() => {
      retryBtn!.click()
    })
    expect(onChoose).toHaveBeenCalledWith('guide:topic:eight-immortals')
  })

  it('retries failed script and storyboard steps with their exact guide tokens while preserving earlier succeeded content', () => {
    const onChoose = vi.fn()
    container = document.createElement('div')
    document.body.append(container)
    root = createRoot(container)

    act(() => {
      root!.render(
        <MemoryRouter>
          <GuideBoard
            busy={false}
            hasTextModel={true}
            messages={[
              msg({ id: 1, role: 'USER', content: 'guide:topic:qi-jiguang' }),
              msg({ id: 2, role: 'ASSISTANT', status: 'SUCCEEDED', content: '已整理出以下方向。\n1. 海岸练兵' }),
              msg({ id: 3, role: 'USER', content: 'guide:direction:2' }),
              msg({ id: 4, role: 'ASSISTANT', status: 'FAILED', content: '正在写剧本', errorMessage: '上游超时' }),
              msg({ id: 5, role: 'USER', content: 'guide:script' }),
              msg({ id: 6, role: 'ASSISTANT', status: 'SUCCEEDED', content: '分镜已更新。\n1. shot1 海岸' }),
              msg({ id: 7, role: 'USER', content: 'guide:partial:1' }),
              msg({ id: 8, role: 'ASSISTANT', status: 'FAILED', content: '正在重写镜头 1', errorMessage: '分镜 JSON 无效' }),
            ]}
            modelSelect={<select aria-label="选择文字模型" value="deepseek-flash"><option value="deepseek-flash">deepseek-flash</option></select>}
            options={[]}
            phase="AWAIT_BOARD"
            topic={{ ...topic, id: 'qi-jiguang', title: '戚继光·蓬莱练兵' }}
            onChoose={onChoose}
          />
        </MemoryRouter>,
      )
    })

    const sections = Array.from(container.querySelectorAll('.toolbox-guide-doc > section'))
    const directionSection = sections[1]
    const scriptSection = sections[2]
    const boardSection = sections[3]

    expect(directionSection.querySelector('pre')?.textContent).toContain('海岸练兵')
    expect(scriptSection.textContent).toContain('这一步没有生成成功：上游超时')
    expect(boardSection.querySelector('pre')?.textContent).toContain('shot1 海岸')
    expect(boardSection.textContent).toContain('这一步没有生成成功：分镜 JSON 无效')

    const scriptRetry = scriptSection.querySelector('button')
    const boardRetry = boardSection.querySelector('button')
    act(() => {
      scriptRetry!.click()
      boardRetry!.click()
    })
    expect(onChoose).toHaveBeenNthCalledWith(1, 'guide:direction:2')
    expect(onChoose).toHaveBeenNthCalledWith(2, 'guide:partial:1')
  })

  it('shows prominent READY handoff banner button and editor link', () => {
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
            modelSelect={null}
            options={[{ token: 'guide:project', label: '导入分镜编辑页' }]}
            phase="READY"
            projectId={null}
            topic={topic}
            onChoose={onChoose}
          />
        </MemoryRouter>,
      )
    })

    const banner = container.querySelector('.toolbox-handoff-banner')
    expect(banner?.textContent).toContain('分镜已确认就绪')
    const bannerBtn = banner?.querySelector('button')
    expect(bannerBtn?.textContent).toBe('导入分镜编辑页')
    act(() => {
      bannerBtn!.click()
    })
    expect(onChoose).toHaveBeenCalledWith('guide:project')

    // When projectId exists, banner and next-bar expose direct links to /editor/<id>
    act(() => {
      root!.render(
        <MemoryRouter>
          <GuideBoard
            busy={false}
            hasTextModel={false}
            messages={[]}
            modelSelect={null}
            options={[{ token: 'guide:project', label: '导入分镜编辑页' }]}
            phase="READY"
            projectId={42}
            topic={topic}
            onChoose={onChoose}
          />
        </MemoryRouter>,
      )
    })

    const links = Array.from(container.querySelectorAll('a'))
    expect(links.some((a) => a.getAttribute('href') === '/editor/42')).toBe(true)
  })

  it('renders read-only character, prop, and scene introductions in READY phase before the handoff banner', () => {
    const onChoose = vi.fn()
    container = document.createElement('div')
    document.body.append(container)
    root = createRoot(container)

    act(() => {
      root!.render(
        <MemoryRouter>
          <GuideBoard
            assets={[
              { id: 'C1', type: 'CHARACTER', name: '苏轼', description: '北宋文人，身着青袍头戴东坡巾' },
              { id: 'P1', type: 'PROP', name: '毛笔诗卷', description: '临海挥毫所用的狼毫与宣纸' },
              { id: 'S1', type: 'SCENE', name: '登州蓬莱阁高台', description: '临海高台，远处海市云雾缭绕' },
            ]}
            busy={false}
            hasTextModel={true}
            messages={[]}
            modelSelect={null}
            options={[{ token: 'guide:project', label: '导入分镜编辑页' }]}
            phase="READY"
            projectId={null}
            topic={{ id: 'su-shi', title: '苏轼·登州海市', kind: '诗意改编', summary: '登州海市', materials: '资料' }}
            onChoose={onChoose}
          />
        </MemoryRouter>,
      )
    })

    const introSection = container.querySelector('.toolbox-guide-assets')
    expect(introSection).not.toBeNull()
    expect(introSection?.textContent).toContain('角色、道具与场景介绍')
    expect(introSection?.textContent).toContain('苏轼：北宋文人，身着青袍头戴东坡巾')
    expect(introSection?.textContent).toContain('毛笔诗卷：临海挥毫所用的狼毫与宣纸')
    expect(introSection?.textContent).toContain('登州蓬莱阁高台：临海高台，远处海市云雾缭绕')
    // Read-only: no free-typing inputs inside the introduction section
    expect(introSection?.querySelectorAll('input, textarea').length).toBe(0)
  })
})
