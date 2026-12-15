import { Link } from 'react-router-dom'
import type { ReactNode } from 'react'

import type { ChatMessage, GuideOption, GuideTopic } from './api'
import { guideLabel } from './guide-label'

const STEPS = ['选题', '方向', '剧本', '分镜', '画面与视频', '导出'] as const

function stepIndex(phase: string | undefined, hasMedia: boolean, hasTopic: boolean): number {
  if (!hasTopic && (!phase || phase === 'IDLE')) return 0
  if (hasMedia && (!phase || phase === 'IDLE' || phase === 'AWAIT_DIRECTION' || phase === 'OUTLINE_RUNNING')) return 4
  if (!phase || phase === 'IDLE') return 1
  switch (phase) {
    case 'OUTLINE_RUNNING':
    case 'AWAIT_DIRECTION':
      return 1
    case 'SCRIPT_RUNNING':
    case 'AWAIT_SCRIPT':
      return 2
    case 'BOARD_RUNNING':
    case 'PARTIAL_RUNNING':
    case 'AWAIT_BOARD':
      return 3
    case 'READY':
      return 5
    default:
      return 0
  }
}

function latest(messages: ChatMessage[], includes: string): string {
  const found = [...messages].reverse().find((item) => item.role === 'ASSISTANT' && item.content.includes(includes))
  return found?.content ?? ''
}

export function GuideBoard({
  busy,
  messages,
  modelSelect,
  onChoose,
  options,
  phase,
  projectId,
  topic,
}: {
  busy: boolean
  messages: ChatMessage[]
  modelSelect: ReactNode
  onChoose: (token: string) => void
  options: GuideOption[]
  phase?: string
  projectId?: number | null
  topic: GuideTopic | null
}) {
  const image = [...messages].reverse().find((item) => item.type === 'IMAGE' && item.role === 'ASSISTANT')
  const video = [...messages].reverse().find((item) => item.type === 'VIDEO' && item.role === 'ASSISTANT')
  const direction = latest(messages, '方向')
  const script = latest(messages, '剧本')
  const board = latest(messages, '分镜')
  const current = stepIndex(phase, Boolean(image?.resultUrl || video?.resultUrl), Boolean(topic))
  return (
    <div className="toolbox-guide">
      <ol aria-label="创作步骤" className="toolbox-steps">
        {STEPS.map((label, index) => (
          <li aria-current={index === current ? 'step' : undefined} key={label}>
            <span>{index + 1}</span>
            {label}
          </li>
        ))}
      </ol>
      <div className="toolbox-guide-doc">
        <section>
          <h2>1 · 已准备的资料</h2>
          <p className="toolbox-guide-note">这是标题里已经写好的资料，不是模型刚刚生成的方向或剧本。</p>
          {topic ? (
            <>
              <h3>{topic.title}</h3>
              <p>{topic.kind} · {topic.summary}</p>
              <pre>{topic.materials}</pre>
            </>
          ) : (
            <p>先点选一个标题。</p>
          )}
        </section>
        <section>
          <h2>2 · 故事方向</h2>
          {direction ? <pre>{direction}</pre> : <p>文字模型还没有返回方向。配置文字模型密钥后，点选标题会在这里写出 2 到 3 个方向。现在还没有方向正文，所以不要把下一步当成已经生成。</p>}
        </section>
        <section>
          <h2>3 · 剧本</h2>
          {script ? <pre>{script}</pre> : <p>确认方向之后，剧本会写在这里。当前还没有剧本。</p>}
        </section>
        <section>
          <h2>4 · 分镜</h2>
          {board ? <pre>{board}</pre> : <p>确认剧本之后，分镜会写在这里。当前还没有分镜。</p>}
        </section>
        <section>
          <h2>5 · 画面与短视频</h2>
          <div className="toolbox-media-slot">
            <h3>画面</h3>
            {image?.resultUrl ? (
              <>
                <p>{image.content}</p>
                <img alt={image.content || '画面结果'} src={image.resultUrl} />
              </>
            ) : (
              <p>没有画面。智谱密钥未配置，这个标题也没有已保存的预生成素材。这里不会用色块冒充结果。</p>
            )}
          </div>
          <div className="toolbox-media-slot">
            <h3>短视频</h3>
            {video?.resultUrl ? (
              <>
                <p>{video.content}</p>
                <video controls src={video.resultUrl} />
              </>
            ) : (
              <p>{video?.content || '没有短视频。智谱密钥未配置，这个标题也没有已保存的预生成素材。'}</p>
            )}
          </div>
        </section>
      </div>
      <div className="toolbox-next">
        <p>下一步{current < STEPS.length ? `：${STEPS[current]}` : ''}</p>
        <div>
          {options.map((option) => (
            <button disabled={busy} key={option.token} type="button" onClick={() => onChoose(option.token)}>
              {option.label || guideLabel(option.token)}
            </button>
          ))}
          {projectId ? <Link to={`/editor/${projectId}`}>打开分镜编辑器</Link> : null}
          {modelSelect}
        </div>
      </div>
    </div>
  )
}
