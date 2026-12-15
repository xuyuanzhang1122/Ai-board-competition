import './toolbox.css'
import './auth-binding'

import {
  BookOpen,
  ChevronDown,
  ChevronLeft,
  LoaderCircle,
  MessageSquare,
  PanelLeft,
  Search,
  Sparkles,
  SquarePen,
  Trash2,
  X,
} from 'lucide-react'
import { useEffect, useRef, useState } from 'react'
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom'
import { useStore } from 'zustand'

import { modelApi } from '@/features/editor/model-api'
import { useUserStore } from '@/shared/store/user'
import type { ModelVO } from '@/shared/types/api'

import { STORY_TOPICS } from '@/features/creation/topics'

import { toolboxApi, type GuideCatalog } from './api'
import { ChatComposer } from './components/ChatComposer'
import { ConversationMessage } from './components/ChatMessage'
import { getComposerError } from './composer-validation'
import { applyToolboxTitle } from './page-title'
import { chatStore, isActiveTask } from './store'
import { GuideBoard } from './GuideBoard'
import { BLANK_BRIEF, topicConversationPrompt } from './topic-prompts'

export function ToolboxPage() {
  useEffect(() => applyToolboxTitle(document), [])
  useEffect(() => {
    let mounted = true
    void toolboxApi.guide().then((value) => {
      if (mounted) setGuide(value)
    }).catch(() => {
      if (mounted) setGuide({ enabled: true, topics: [] })
    })
    return () => {
      mounted = false
    }
  }, [])
  const account = useUserStore((value) =>
    value.token && value.userId !== null ? String(value.userId) : null,
  )
  const state = useStore(chatStore)
  const [params, setParams] = useSearchParams()
  const navigate = useNavigate()
  const path = useParams<{ id: string }>()
  const sessionParam = params.get('session') || path.id
  const sessionId = sessionParam && /^\d+$/.test(sessionParam) ? Number(sessionParam) : null
  const [historyOpen, setHistoryOpen] = useState(false)
  const [search, setSearch] = useState('')
  const [content, setContent] = useState('')
  const [models, setModels] = useState<ModelVO[]>([])
  const [model, setModel] = useState('')
  const [modelAccount, setModelAccount] = useState<string | null>(null)
  const availableModels = modelAccount === account ? models : []
  const [modelError, setModelError] = useState('')
  const [creating, setCreating] = useState(false)
  const [modelReload, setModelReload] = useState(0)
  const [guide, setGuide] = useState<GuideCatalog | null>(null)
  const [pickedTopicId, setPickedTopicId] = useState<string | null>(null)
  const guided = !guide || guide.enabled
  const activeTopic = guide?.topics.find((item) => item.id === (state.workspace?.topicId || pickedTopicId)) ?? null
  const scrollRef = useRef<HTMLDivElement>(null)
  const pendingProjectNavRef = useRef(false)
  const hasMessages = state.messages.length > 0
  const activeTasks = state.messages.some(isActiveTask)
  useEffect(() => {
    if (pendingProjectNavRef.current && state.workspace?.projectId) {
      pendingProjectNavRef.current = false
      navigate(`/editor/${state.workspace.projectId}`)
    }
  }, [navigate, state.workspace?.projectId])
  useEffect(() => {
    chatStore.getState().bindAccount(account)
    setContent('')
    setCreating(false)
    setSearch('')
    if (account !== null) void chatStore.getState().list()
  }, [account])
  useEffect(() => {
    let mounted = true
    setModels([])
    setModel('')
    setModelAccount(null)
    if (account === null) return
    void modelApi
      .getModels('LANGUAGE')
      .then((items) => {
        if (!mounted) return
        const available = items.filter((item) => item.enabled === 1)
        setModelAccount(account)
        setModels(available)
        setModel((previous) =>
          available.some((item) => item.code === previous) ? previous : available[0]?.code || '',
        )
        setModelError('')
      })
      .catch(() => {
        if (mounted) {
          setModels([])
          setModel('')
          setModelAccount(null)
          setModelError('模型列表加载失败，请重试。')
        }
      })
    return () => {
      mounted = false
    }
  }, [modelReload, account])
  useEffect(() => {
    if (account === null) return
    if (chatStore.getState().activeId !== sessionId) void chatStore.getState().open(sessionId)
    let stopped = false
    let timer: ReturnType<typeof setTimeout>
    const poll = async () => {
      if (stopped) return
      await chatStore.getState().refresh()
      if (!stopped) timer = setTimeout(() => void poll(), 2000)
    }
    if (sessionId !== null) timer = setTimeout(() => void poll(), 2000)
    return () => {
      stopped = true
      clearTimeout(timer)
    }
  }, [sessionId, account])
  const lastMessage = state.messages.at(-1)
  useEffect(() => {
    const element = scrollRef.current
    if (element) element.scrollTop = element.scrollHeight
  }, [state.messages.length, lastMessage?.status, lastMessage?.content])
  const chooseSession = (id: number | null) => {
    navigate(id === null ? '/toolbox' : `/toolbox?session=${id}`)
    if (id === null) void chatStore.getState().open(null)
    setContent('')
    setHistoryOpen(false)
  }
  const guideStepNeedsTextModel = (token: string) =>
    token.startsWith('guide:direction:') || token === 'guide:script' || token.startsWith('guide:partial:')
  const send = async (draft = content) => {
    if (draft !== content) setContent(draft)
    const trimmed = draft.trim()
    if (trimmed === 'guide:project' && state.workspace?.projectId) {
      navigate(`/editor/${state.workspace.projectId}`)
      return
    }
    const isGuideDraft = guided && trimmed.startsWith('guide:')
    const needsTextModel = !isGuideDraft || guideStepNeedsTextModel(trimmed)
    const hasValidModel = Boolean(model) && !modelError && availableModels.some((item) => item.code === model)
    if (
      creating ||
      state.sending ||
      state.pending ||
      activeTasks ||
      !trimmed ||
      account === null ||
      state.account !== account ||
      !!getComposerError(draft) ||
      (needsTextModel && !hasValidModel)
    )
      return
    if (trimmed === 'guide:project') {
      pendingProjectNavRef.current = true
    }
    setCreating(true)
    try {
      const chosen = guide?.topics.find((item) => draft === `guide:topic:${item.id}`)
      if (chosen) setPickedTopicId(chosen.id)
      const id = await chatStore.getState().ensureSession(chosen?.title || (draft.startsWith('guide:') ? '指引创作' : draft))
      if (chatStore.getState().account !== account) return
      setParams({ session: String(id) }, { replace: sessionId === null })
      const accepted = await chatStore.getState().send(draft, hasValidModel ? model : '')
      if (accepted && chatStore.getState().activeId === id)
        setContent((previous) => (previous === draft ? '' : previous))
      const createdProjectId = chatStore.getState().workspace?.projectId
      if (trimmed === 'guide:project' && createdProjectId) {
        pendingProjectNavRef.current = false
        navigate(`/editor/${createdProjectId}`)
      }
    } catch (error) {
      if (trimmed === 'guide:project') pendingProjectNavRef.current = false
      if (chatStore.getState().account === account)
        chatStore.setState({
          error: error instanceof Error ? error.message : '创建会话失败，请重试',
        })
    } finally {
      if (chatStore.getState().account === account) setCreating(false)
    }
  }
  const downloadStoryboard = async () => {
    if (state.activeId === null) return
    try {
      const blob = await toolboxApi.exportStoryboard(state.activeId)
      const url = URL.createObjectURL(blob)
      const link = document.createElement('a')
      link.href = url
      link.download = `storyboard-${state.activeId}.xlsx`
      link.click()
      URL.revokeObjectURL(url)
    } catch (error) {
      chatStore.setState({ error: error instanceof Error ? error.message : '分镜表导出失败' })
    }
  }
  const modelSelect = (
    <label className="toolbox-model-select toolbox-guide-model-select">
      <select aria-label="选择文字模型" disabled={availableModels.length === 0} value={model} onChange={(event) => setModel(event.target.value)}>
        {availableModels.length === 0 && <option value="">暂无可用文字模型</option>}
        {availableModels.map((item) => <option key={item.code} value={item.code}>{item.name}</option>)}
      </select>
      <ChevronDown aria-hidden size={15} />
    </label>
  )
  const guideActions = (
    <div className="toolbox-stage-actions">
      <p>{state.workspace?.hint || '点选已准备的标题。演示不能自由输入、上传附件，或自行要求生成画面和视频。'}</p>
      <div>
        {(state.workspace?.options ?? []).map((option) => (
          <button
            disabled={creating || state.sending || activeTasks || (guideStepNeedsTextModel(option.token) && !model)}
            key={option.token}
            type="button"
            onClick={() => void send(option.token)}
          >
            {option.label}
          </button>
        ))}
        {state.workspace?.projectId ? <Link to={`/editor/${state.workspace.projectId}`}>打开分镜编辑器</Link> : null}
        {modelSelect}
      </div>
    </div>
  )
  const stageActions = !guided && state.workspace && state.workspace.phase !== 'IDLE' ? (
    <div className="toolbox-stage-actions">
      <p>{state.workspace.hint}</p>
      <div>
        {state.workspace.phase === 'AWAIT_DIRECTION' && ['确认方向 1', '确认方向 2', '确认方向 3'].map((label) => (
          <button key={label} type="button" onClick={() => setContent(label)}>{label}</button>
        ))}
        {state.workspace.phase === 'AWAIT_SCRIPT' && (
          <button type="button" onClick={() => setContent('确认剧本')}>确认剧本</button>
        )}
        {state.workspace.phase === 'AWAIT_BOARD' && (
          <>
            <button type="button" onClick={() => setContent('确认分镜')}>确认分镜</button>
            <button type="button" onClick={() => setContent('锁定镜头 1')}>锁定镜头 1</button>
            <button type="button" onClick={() => setContent('重生成镜头 1：')}>重生成镜头</button>
          </>
        )}
        {state.workspace.phase === 'READY' && (
          <>
            <button type="button" onClick={() => void downloadStoryboard()}>下载六 Sheet 分镜表</button>
            <button type="button" onClick={() => setContent('建立项目')}>建立项目</button>
            {state.workspace.projectId ? <Link to={`/editor/${state.workspace.projectId}`}>打开分镜编辑器</Link> : null}
          </>
        )}
      </div>
    </div>
  ) : null
  const composer = (
    <ChatComposer
      busy={creating || state.sending}
      content={content}
      key={JSON.stringify([account, sessionId])}
      locked={
        activeTasks || !!state.pending || state.loading || !!modelError || state.account !== account
      }
      model={model}
      models={availableModels}
      onContentChange={setContent}
      onModelChange={setModel}
      onSend={() => void send()}
    />
  )
  const pendingHere = state.pending?.sessionId === state.activeId
  return (
    <div className="toolbox-app">
      {historyOpen && (
        <>
          <button
            aria-label="关闭会话历史"
            className="toolbox-history-scrim"
            onClick={() => setHistoryOpen(false)}
          />
          <aside aria-label="会话列表" className="toolbox-history" id="toolbox-session-history">
            <div className="toolbox-history-heading">
              <strong>你的对话</strong>
              <button aria-label="收起会话历史" onClick={() => setHistoryOpen(false)}>
                <ChevronLeft size={19} />
              </button>
            </div>
            <button className="toolbox-new-chat" onClick={() => chooseSession(null)}>
              <SquarePen size={17} />
              新对话
            </button>
            <label className="toolbox-history-search">
              <Search size={16} />
              <input
                aria-label="搜索会话"
                placeholder="搜索对话"
                value={search}
                onChange={(event) => setSearch(event.target.value)}
              />
            </label>
            <div className="toolbox-session-list">
              {state.sessions
                .filter((item) => item.title.toLowerCase().includes(search.toLowerCase()))
                .map((item) => (
                  <div
                    className={`toolbox-session ${state.activeId === item.id ? 'is-active' : ''}`}
                    key={item.id}
                  >
                    <button className="toolbox-session-open" onClick={() => chooseSession(item.id)}>
                      <MessageSquare size={16} />
                      <span>{item.title || '新对话'}</span>
                    </button>
                    <button
                      aria-label={`删除会话：${item.title}`}
                      className="toolbox-session-delete"
                      onClick={() => {
                        void state.remove(item.id).then(() => {
                          if (sessionId === item.id && chatStore.getState().activeId === null)
                            chooseSession(null)
                        })
                      }}
                    >
                      <Trash2 size={15} />
                    </button>
                  </div>
                ))}
              {state.sessions.length === 0 && <p>你的对话将保存在这里</p>}
            </div>
            <p className="toolbox-history-brand">
              你的不对我的队
              <br />
              2026 山东省首届大学生 AI 大模型创新传播大赛
            </p>
          </aside>
        </>
      )}
      <div className="toolbox-main">
        <header className="toolbox-header">
          <Link to="/home">
            创作工具箱
            <ChevronDown size={15} />
          </Link>
          <span>
            {state.sessions.find((item) => item.id === state.activeId)?.title || '新对话'}
          </span>
          <div aria-label="会话操作" className="toolbox-header-actions" role="group">
            <button aria-label="新对话" title="新对话" type="button" onClick={() => chooseSession(null)}>
              <SquarePen aria-hidden size={18} />
            </button>
            <button
              aria-controls={historyOpen ? 'toolbox-session-history' : undefined}
              aria-expanded={historyOpen}
              aria-label="会话历史"
              title="会话历史"
              type="button"
              onClick={() => setHistoryOpen((value) => !value)}
            >
              <PanelLeft aria-hidden size={18} />
            </button>
          </div>
        </header>
        {(state.error || (state.pending && !state.sending) || modelError) && (
          <div className="toolbox-notice" role="alert">
            <span>
              {state.error ||
                (state.pending ? '有一条消息尚未确认受理，请用原请求重试。' : modelError)}
            </span>
            {state.pending && (
              <button
                disabled={state.sending}
                onClick={() => {
                  if (!pendingHere) chooseSession(state.pending!.sessionId)
                  void state.retry().then((accepted) => {
                    if (accepted && chatStore.getState().account === account) setContent('')
                  })
                }}
              >
                {state.sending ? (
                  <span aria-label="正在确认" className="toolbox-thinking-dot" role="status" />
                ) : (
                  '重试原请求'
                )}
              </button>
            )}
            {modelError && (
              <button onClick={() => setModelReload((value) => value + 1)}>重新加载模型</button>
            )}
            {state.error && !state.pending && (
              <button aria-label="关闭提示" onClick={state.clearError}>
                <X size={15} />
              </button>
            )}
          </div>
        )}
        {state.loading ? (
          <div className="toolbox-loading" role="status">
            <LoaderCircle className="toolbox-spinner" size={21} />
            正在加载对话…
          </div>
        ) : guided && (activeTopic || hasMessages) ? (
          <GuideBoard
            assets={state.workspace?.assets ?? []}
            busy={creating || state.sending || activeTasks}
            hasTextModel={Boolean(model) && !modelError && availableModels.some((item) => item.code === model)}
            messages={state.messages}
            modelSelect={modelSelect}
            options={state.workspace?.options ?? []}
            phase={state.workspace?.phase}
            projectId={state.workspace?.projectId}
            topic={activeTopic}
            onCancel={(id) => void state.cancel(id)}
            onChoose={(token) => void send(token)}
          />
        ) : hasMessages ? (
          <>
            <div className="toolbox-scroll" ref={scrollRef}>
              <div className="toolbox-conversation">
                {state.messages.map((item) => (
                  <ConversationMessage
                    key={item.id}
                    message={item}
                    onCancel={(id) => void state.cancel(id)}
                  />
                ))}
              </div>
            </div>
            <footer className="toolbox-footer">
              <p className="toolbox-disclaimer">AI 生成内容可能有误，请核实重要信息。画面和短视频只跟随已选标题的引导步骤。</p>
              {guided ? guideActions : stageActions}
              {guided ? null : composer}
              <p className="toolbox-competition-note">
                本版本仅供参赛展示与评审使用，非正式商业版本
              </p>
            </footer>
          </>
        ) : (
          <section className="toolbox-empty">
            <div className="toolbox-empty-content">
              <h1>{guided ? '点选一个已准备的标题' : '今天想聊点什么？'}</h1>
              <p className="toolbox-empty-lead">
                {guided
                  ? '决赛演示按标题往下走：方向、剧本、分镜、锁定或重生成、导出、建项目，以及这个标题的画面和短视频。不能自由输入或上传附件。'
                  : '一条消息即可写旁白、整理方向或提出画面。受众、渠道和目标可以留空。'}
              </p>
              {guided ? modelSelect : composer}
              <div className="toolbox-suggestions">
                <p>{guided ? '已准备的标题' : '烟台题材'}</p>
                {(guided ? guide?.topics ?? [] : STORY_TOPICS.map((topic) => ({ id: topic.id, title: topic.title, summary: topic.summary, kind: topic.kind }))).map((topic) => (
                  <button
                    disabled={guided && (creating || state.sending)}
                    key={topic.id}
                    type="button"
                    onClick={() => void send(guided ? `guide:topic:${topic.id}` : topicConversationPrompt(topic as (typeof STORY_TOPICS)[number]))}
                  >
                    <BookOpen size={18} />
                    <span><strong>{topic.title}</strong>{topic.summary}</span>
                  </button>
                ))}
                {!guided && (
                  <>
                    <button type="button" onClick={() => setContent(BLANK_BRIEF)}>
                      <Sparkles size={18} />
                      <span><strong>选填简报</strong>受众、渠道和目标可以留空</span>
                    </button>
                    <button type="button" onClick={() => setContent('帮我写一段旁白')}>
                      <MessageSquare size={18} />
                      <span><strong>写一段旁白</strong>只生成文字，不会出图</span>
                    </button>
                  </>
                )}
              </div>
            </div>
            <p className="toolbox-empty-brand">
              你的不对我的队 · 2026 山东省首届大学生 AI 大模型创新传播大赛
              <br />
              <span>本版本仅供参赛展示与评审使用，非正式商业版本</span>
            </p>
          </section>
        )}
      </div>
    </div>
  )
}
