import { Link } from 'react-router-dom'
import type { ReactNode } from 'react'

import type { ChatMessage, GuideAssetIntro, GuideOption, GuideTopic } from './api'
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

type TextSection = 'direction' | 'script' | 'board'

interface SectionTurn {
  assistant: ChatMessage
  userToken: string | null
}

function classifyTurn(userToken: string | null, assistant: ChatMessage): TextSection | null {
  if (assistant.type !== 'TEXT') return null
  if (userToken) {
    if (userToken.startsWith('guide:topic:')) return 'direction'
    if (userToken.startsWith('guide:direction:')) return 'script'
    if (userToken === 'guide:script' || userToken.startsWith('guide:partial:')) return 'board'
    if (userToken.startsWith('guide:')) return null
  }
  const text = assistant.content || ''
  if (text.includes('分镜已更新') || text.includes('正在生成结构化分镜') || text.includes('重写镜头')) {
    return 'board'
  }
  if (text.includes('剧本已写好') || text.includes('写剧本') && !text.includes('确认前不会写剧本')) {
    return 'script'
  }
  if (text.includes('已整理出以下方向') || text.includes('故事方向') || text.includes('已选定标题')) {
    return 'direction'
  }
  return null
}

function sectionState(messages: ChatMessage[], target: TextSection, defaultRetryToken: string | null) {
  const turns: SectionTurn[] = []
  let lastUserToken: string | null = null
  for (const item of messages) {
    if (item.role === 'USER') {
      const trimmed = item.content.trim()
      lastUserToken = trimmed.startsWith('guide:') ? trimmed : null
      continue
    }
    const token = lastUserToken
    lastUserToken = null
    if (classifyTurn(token, item) === target) {
      turns.push({ assistant: item, userToken: token })
    }
  }
  const latestTurn = turns.at(-1) ?? null
  const latestSucceeded = [...turns].reverse().find((t) => t.assistant.status === 'SUCCEEDED')?.assistant ?? null
  const failed = latestTurn && latestTurn.assistant.status === 'FAILED' ? latestTurn : null
  const pending =
    latestTurn && (latestTurn.assistant.status === 'PENDING' || latestTurn.assistant.status === 'RUNNING')
      ? latestTurn
      : null
  const retryToken = failed?.userToken ?? defaultRetryToken
  return { failed, latestSucceeded, pending, retryToken }
}

function needsTextModel(token: string): boolean {
  return token.startsWith('guide:direction:') || token === 'guide:script' || token.startsWith('guide:partial:')
}

export function GuideBoard({
  assets = [],
  busy,
  hasTextModel = true,
  messages,
  modelSelect,
  onCancel,
  onChoose,
  options,
  phase,
  projectId,
  topic,
}: {
  assets?: GuideAssetIntro[]
  busy: boolean
  hasTextModel?: boolean
  messages: ChatMessage[]
  modelSelect: ReactNode
  onCancel?: (id: number) => void
  onChoose: (token: string) => void
  options: GuideOption[]
  phase?: string
  projectId?: number | null
  topic: GuideTopic | null
}) {
  const image = [...messages].reverse().find((item) => item.type === 'IMAGE' && item.role === 'ASSISTANT')
  const video = [...messages].reverse().find((item) => item.type === 'VIDEO' && item.role === 'ASSISTANT')
  const direction = sectionState(messages, 'direction', topic ? `guide:topic:${topic.id}` : null)
  const script = sectionState(messages, 'script', 'guide:direction:1')
  const board = sectionState(messages, 'board', 'guide:script')
  const current = stepIndex(phase, Boolean(image?.resultUrl || video?.resultUrl), Boolean(topic))
  const assetGroups = [
    { items: assets.filter((item) => item.type === 'CHARACTER'), label: '角色介绍' },
    { items: assets.filter((item) => item.type === 'PROP'), label: '道具介绍' },
    { items: assets.filter((item) => item.type === 'SCENE'), label: '场景介绍' },
  ].filter((group) => group.items.length > 0)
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
      {phase === 'READY' && assetGroups.length > 0 ? (
        <section
          aria-label="角色、道具与场景介绍"
          className="toolbox-guide-assets"
          style={{
            padding: '14px 18px',
            borderRadius: '12px',
            border: '1px solid #cbd5e1',
            background: '#f8fafc',
            marginBottom: '12px',
          }}
        >
          <h2 style={{ margin: '0 0 6px', fontSize: '15px', fontWeight: 600 }}>角色、道具与场景介绍</h2>
          <p style={{ margin: '0 0 12px', fontSize: '13px', color: '#475569' }}>
            以下设定来自已确认的分镜脚本，导入分镜编辑页后将直接用于逐项生成角色形象、道具与场景背景。
          </p>
          <div style={{ display: 'grid', gap: '10px' }}>
            {assetGroups.map((group) => (
              <div key={group.label}>
                <h3 style={{ margin: '0 0 6px', fontSize: '13px', fontWeight: 600, color: '#0f172a' }}>
                  {group.label}
                </h3>
                <ul style={{ margin: 0, paddingLeft: '18px', display: 'grid', gap: '4px', fontSize: '13px' }}>
                  {group.items.map((item) => (
                    <li key={item.id || `${item.type}-${item.name}`}>
                      <strong>{item.name}</strong>：{item.description}
                    </li>
                  ))}
                </ul>
              </div>
            ))}
          </div>
        </section>
      ) : null}
      {phase === 'READY' ? (
        <div
          className="toolbox-handoff-banner"
          role="region"
          aria-label="分镜已就绪，导入分镜编辑页"
          style={{
            display: 'flex',
            flexWrap: 'wrap',
            alignItems: 'center',
            justifyContent: 'space-between',
            gap: '12px',
            padding: '14px 18px',
            borderRadius: '12px',
            border: '1px solid #0ea5e9',
            background: '#f0f9ff',
            marginBottom: '12px',
          }}
        >
          <div>
            <strong>分镜已确认就绪</strong>
            <p style={{ margin: '4px 0 0', fontSize: '13px' }}>
              一键导入分镜脚本、画面提示词、角色场景与参考图，进入分镜编辑页逐镜生成画面与视频。
            </p>
          </div>
          <div style={{ display: 'flex', alignItems: 'center', gap: '10px' }}>
            {projectId ? (
              <Link
                to={`/editor/${projectId}`}
                style={{
                  padding: '8px 16px',
                  borderRadius: '8px',
                  background: '#0284c7',
                  color: '#ffffff',
                  fontWeight: 600,
                  textDecoration: 'none',
                }}
              >
                导入分镜编辑页
              </Link>
            ) : (
              <button
                disabled={busy}
                type="button"
                style={{
                  padding: '8px 16px',
                  borderRadius: '8px',
                  background: '#0284c7',
                  color: '#ffffff',
                  fontWeight: 600,
                  border: 'none',
                  cursor: busy ? 'not-allowed' : 'pointer',
                }}
                onClick={() => onChoose('guide:project')}
              >
                导入分镜编辑页
              </button>
            )}
          </div>
        </div>
      ) : null}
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
          {direction.latestSucceeded ? <pre>{direction.latestSucceeded.content}</pre> : null}
          {direction.failed ? (
            <div className="toolbox-guide-error" role="alert">
              <p>这一步没有生成成功：{direction.failed.assistant.errorMessage || '模型没有给出方向，可以重试'}</p>
              {direction.retryToken ? (
                <button
                  disabled={busy || !hasTextModel}
                  type="button"
                  onClick={() => onChoose(direction.retryToken!)}
                >
                  重试
                </button>
              ) : null}
            </div>
          ) : direction.pending ? (
            <>
              <p>{direction.pending.assistant.content}</p>
              {onCancel ? (
                <button type="button" onClick={() => onCancel(direction.pending!.assistant.id)}>取消生成</button>
              ) : null}
            </>
          ) : !direction.latestSucceeded ? (
            <p>文字模型还没有返回方向。配置文字模型密钥后，点选标题会在这里写出 2 到 3 个方向。现在还没有方向正文，所以不要把下一步当成已经生成。</p>
          ) : null}
        </section>
        <section>
          <h2>3 · 剧本</h2>
          {script.latestSucceeded ? <pre>{script.latestSucceeded.content}</pre> : null}
          {script.failed ? (
            <div className="toolbox-guide-error" role="alert">
              <p>这一步没有生成成功：{script.failed.assistant.errorMessage || '剧本没有生成成功，可以重试'}</p>
              {script.retryToken ? (
                <button
                  disabled={busy || !hasTextModel}
                  type="button"
                  onClick={() => onChoose(script.retryToken!)}
                >
                  重试
                </button>
              ) : null}
            </div>
          ) : script.pending ? (
            <>
              <p>{script.pending.assistant.content}</p>
              {onCancel ? (
                <button type="button" onClick={() => onCancel(script.pending!.assistant.id)}>取消生成</button>
              ) : null}
            </>
          ) : !script.latestSucceeded ? (
            <p>确认方向之后，剧本会写在这里。当前还没有剧本。</p>
          ) : null}
        </section>
        <section>
          <h2>4 · 分镜</h2>
          {board.latestSucceeded ? <pre>{board.latestSucceeded.content}</pre> : null}
          {board.failed ? (
            <div className="toolbox-guide-error" role="alert">
              <p>这一步没有生成成功：{board.failed.assistant.errorMessage || '分镜没有生成成功，可以重试'}</p>
              {board.retryToken ? (
                <button
                  disabled={busy || !hasTextModel}
                  type="button"
                  onClick={() => onChoose(board.retryToken!)}
                >
                  重试
                </button>
              ) : null}
            </div>
          ) : board.pending ? (
            <>
              <p>{board.pending.assistant.content}</p>
              {onCancel ? (
                <button type="button" onClick={() => onCancel(board.pending!.assistant.id)}>取消生成</button>
              ) : null}
            </>
          ) : !board.latestSucceeded ? (
            <p>确认剧本之后，分镜会写在这里。当前还没有分镜。</p>
          ) : null}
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
              <>
                <p>{image?.content || '还没有生成画面。点击下方「生成这个标题的画面」开始生成，这里不会用色块冒充结果。'}</p>
                {onCancel && image && (image.status === 'PENDING' || image.status === 'RUNNING') && (
                  <button type="button" onClick={() => onCancel(image.id)}>取消生成</button>
                )}
              </>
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
              <>
                <p>{video?.content || '还没有生成短视频。点击下方「生成这个标题的短视频」开始生成。'}</p>
                {onCancel && video && (video.status === 'PENDING' || video.status === 'RUNNING') && (
                  <button type="button" onClick={() => onCancel(video.id)}>取消生成</button>
                )}
              </>
            )}
          </div>
        </section>
      </div>
      <div className="toolbox-next">
        <p>下一步{current < STEPS.length ? `：${STEPS[current]}` : ''}</p>
        <div>
          {options.map((option) => (
            <button
              disabled={busy || (!hasTextModel && needsTextModel(option.token))}
              key={option.token}
              type="button"
              onClick={() => onChoose(option.token)}
            >
              {option.label || guideLabel(option.token)}
            </button>
          ))}
          {projectId ? <Link to={`/editor/${projectId}`}>打开分镜编辑页</Link> : null}
          {modelSelect}
        </div>
      </div>
    </div>
  )
}
