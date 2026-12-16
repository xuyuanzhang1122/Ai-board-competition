import { describe, expect, it, vi } from 'vitest'

import type { ChatMessage, ChatSession } from './api'
import { createChatStore } from './store'

vi.mock('@/shared/store/user', () => ({ useUserStore: {} }))
vi.mock('./api', () => ({ toolboxApi: {} }))
const session: ChatSession = { id: 7, title: 'test', createdAt: '', updatedAt: '' }
const message = (id: number, role: 'USER' | 'ASSISTANT'): ChatMessage => ({
  id,
  role,
  type: 'TEXT',
  content: 'saved',
  model: 'catalog-model',
  jobId: 3,
  status: 'PENDING',
  resultUrl: null,
  errorMessage: null,
  createdAt: '',
})
function setup() {
  const api = {
    getSessions: vi.fn().mockResolvedValue([session]),
    createSession: vi.fn().mockResolvedValue(session),
    getSession: vi.fn().mockResolvedValue({ session, messages: [] }),
    sendMessage: vi.fn().mockResolvedValue({
      userMessage: message(1, 'USER'),
      assistantMessage: message(2, 'ASSISTANT'),
      jobId: 3,
    }),
    cancelMessage: vi.fn(),
    deleteSession: vi.fn(),
    exportStoryboard: vi.fn(),
    guide: vi.fn().mockResolvedValue({ enabled: true, topics: [] }),
  }
  return { api, store: createChatStore(api, () => 'one-request-id') }
}
describe('server-owned conversation state', () => {
  it('retains the same request after unclear acceptance and only retries explicitly', async () => {
    const { api, store } = setup()
    await store.getState().open(7)
    api.sendMessage.mockRejectedValueOnce(new Error('network lost'))
    await store.getState().send('hello', 'catalog-model')
    expect(store.getState().pending?.command.clientRequestId).toBe('one-request-id')
    expect(api.sendMessage).toHaveBeenCalledTimes(1)
    await store.getState().retry()
    expect(api.sendMessage.mock.calls[0]).toEqual(api.sendMessage.mock.calls[1])
    expect(store.getState().pending).toBeNull()
    expect(store.getState().messages.map((m) => m.id)).toEqual([1, 2])
  })
  it('ignores an old session response after switching and never cancels server work', async () => {
    const { api, store } = setup()
    let finish!: (value: unknown) => void
    api.getSession.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          finish = resolve
        }),
    )
    const first = store.getState().open(7)
    await store.getState().open(null)
    finish({ session, messages: [message(1, 'USER')] })
    await first
    expect(store.getState().messages).toEqual([])
    expect(store.getState().activeId).toBeNull()
    expect(api.cancelMessage).not.toHaveBeenCalled()
  })
  it('sends drawing wording as text so the server can choose the reply', async () => {
    const { api, store } = setup()
    await store.getState().open(7)
    await store.getState().send('画一张蓬莱海岸', 'catalog-model')
    expect(api.sendMessage).toHaveBeenCalledWith(
      7,
      expect.objectContaining({ type: 'TEXT', content: '画一张蓬莱海岸' }),
    )
  })
  it('allows guided topic and media tokens without a text model while still requiring a model for free text', async () => {
    const { api, store } = setup()
    await store.getState().open(7)
    expect(await store.getState().send('普通自由输入', '')).toBe(false)
    expect(api.sendMessage).not.toHaveBeenCalled()
    expect(await store.getState().send('guide:topic:eight-immortals', '')).toBe(true)
    expect(api.sendMessage).toHaveBeenCalledWith(
      7,
      expect.objectContaining({ content: 'guide:topic:eight-immortals', model: '' }),
    )
    expect(await store.getState().send('guide:image', '')).toBe(true)
    expect(api.sendMessage).toHaveBeenCalledWith(
      7,
      expect.objectContaining({ content: 'guide:image', model: '' }),
    )
  })
})

describe('reload and server refresh', () => {
  it('restores only the unresolved command after reload, never client-owned conversation history', async () => {
    const { api } = setup()
    const records = new Map<string, string>()
    const storage = {
      getItem: (key: string) => records.get(key) || null,
      setItem: (key: string, value: string) => {
        records.set(key, value)
      },
      removeItem: (key: string) => {
        records.delete(key)
      },
    }
    const first = createChatStore(api, () => 'survives-reload', storage)
    first.getState().bindAccount('reload-owner')
    await first.getState().open(7)
    api.sendMessage.mockRejectedValueOnce(new Error('closed before acceptance'))
    await first.getState().send('hello', 'catalog-model')
    const reopened = createChatStore(api, () => 'must-not-be-used', storage)
    reopened.getState().bindAccount('reload-owner')
    expect(reopened.getState().messages).toEqual([])
    expect(reopened.getState().pending?.command.clientRequestId).toBe('survives-reload')
    await reopened.getState().open(7)
    await reopened.getState().retry()
    expect(api.sendMessage.mock.calls[1]?.[1].clientRequestId).toBe('survives-reload')
    expect(records.size).toBe(0)
  })
  it('replaces observed task status and result with authoritative server messages', async () => {
    const { api, store } = setup()
    await store.getState().open(7)
    await store.getState().send('hello', 'catalog-model')
    api.getSession.mockResolvedValue({
      session,
      messages: [
        message(1, 'USER'),
        { ...message(2, 'ASSISTANT'), status: 'SUCCEEDED', content: 'Server result' },
      ],
    })
    await store.getState().refresh()
    expect(store.getState().messages[1]?.content).toBe('Server result')
    expect(store.getState().messages[1]?.status).toBe('SUCCEEDED')
  })
  it('does not let an earlier poll erase a newly accepted message', async () => {
    const { api, store } = setup()
    await store.getState().open(7)
    let finish!: (value: unknown) => void
    api.getSession.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          finish = resolve
        }),
    )
    const oldPoll = store.getState().refresh()
    await store.getState().send('hello', 'catalog-model')
    finish({ session, messages: [] })
    await oldPoll
    expect(store.getState().messages.map((item) => item.id)).toEqual([1, 2])
  })
})

describe('session lifecycle guards', () => {
  it('coalesces concurrent first sends into one session creation', async () => {
    const { api, store } = setup()
    const [first, second] = await Promise.all([
      store.getState().ensureSession('hello'),
      store.getState().ensureSession('hello'),
    ])
    expect(first).toBe(second)
    expect(api.createSession).toHaveBeenCalledTimes(1)
  })
  it('keeps an unresolved request session available for reconciliation', async () => {
    const { api, store } = setup()
    await store.getState().open(7)
    api.sendMessage.mockRejectedValueOnce(new Error('network'))
    await store.getState().send('hello', 'catalog-model')
    await store.getState().remove(7)
    expect(api.deleteSession).not.toHaveBeenCalled()
    expect(store.getState().pending?.sessionId).toBe(7)
  })
})

describe('definitive rejection and uncertain acceptance', () => {
  it.each([40000, 40001, 40002, 40003, 40004, 40005, 40006, 50004])(
    'releases a definitively rejected command (%i) for editing and a new send',
    async (code) => {
      const { api } = setup()
      let request = 0
      const store = createChatStore(api, () => `request-${++request}`)
      await store.getState().open(7)
      api.sendMessage.mockRejectedValueOnce(Object.assign(new Error('模型或参数不可用'), { code }))
      expect(await store.getState().send('keep this draft', 'invalid-model')).toBe(false)
      expect(store.getState().pending).toBeNull()
      expect(store.getState().error).toContain('模型或参数不可用')
      await store.getState().refresh()
      expect(store.getState().error).toContain('模型或参数不可用')
      expect(await store.getState().send('corrected draft', 'catalog-model')).toBe(true)
      expect(api.sendMessage.mock.calls[1]?.[1].clientRequestId).toBe('request-2')
    },
  )
  it('keeps an unknown server failure eligible for the same request retry', async () => {
    const { api, store } = setup()
    await store.getState().open(7)
    api.sendMessage.mockRejectedValueOnce(
      Object.assign(new Error('unknown server error'), { code: 50000 }),
    )
    expect(await store.getState().send('hello', 'catalog-model')).toBe(false)
    expect(store.getState().pending?.command.clientRequestId).toBe('one-request-id')
  })
})

describe('account boundaries', () => {
  it('clears account A history and pending and loads account B independently', async () => {
    const { api, store } = setup()
    store.getState().bindAccount('A')
    await store.getState().open(7)
    api.sendMessage.mockRejectedValueOnce(new Error('network'))
    await store.getState().send('private A draft', 'catalog-model')
    store.getState().bindAccount('B')
    expect(store.getState()).toMatchObject({
      messages: [],
      sessions: [],
      pending: null,
      activeId: null,
      sending: false,
    })
    await store.getState().open(7)
    expect(api.getSession).toHaveBeenCalledTimes(2)
    store.getState().bindAccount(null)
    expect(store.getState().messages).toEqual([])
  })
  it.each(['list', 'open', 'send'] as const)(
    'ignores account A in-flight %s response after B signs in',
    async (operation) => {
      const { api, store } = setup()
      store.getState().bindAccount('A')
      await store.getState().open(7)
      let finish!: (value: unknown) => void
      const deferred = new Promise((resolve) => {
        finish = resolve
      })
      if (operation === 'list') api.getSessions.mockReturnValueOnce(deferred)
      if (operation === 'open') api.getSession.mockReturnValueOnce(deferred)
      if (operation === 'send') api.sendMessage.mockReturnValueOnce(deferred)
      const running =
        operation === 'list'
          ? store.getState().list()
          : operation === 'open'
            ? store.getState().open(7)
            : store.getState().send('A secret', 'catalog-model')
      store.getState().bindAccount('B')
      finish(
        operation === 'list'
          ? [session]
          : operation === 'open'
            ? { session, messages: [message(1, 'USER')] }
            : {
                userMessage: message(1, 'USER'),
                assistantMessage: message(2, 'ASSISTANT'),
                jobId: 3,
              },
      )
      await running
      expect(store.getState()).toMatchObject({
        account: 'B',
        messages: [],
        sessions: [],
        activeId: null,
        pending: null,
        sending: false,
      })
    },
  )
  it('restores pending commands only for the owning account', async () => {
    const { api } = setup()
    const records = new Map<string, string>()
    const storage = {
      getItem: (key: string) => records.get(key) || null,
      setItem: (key: string, value: string) => {
        records.set(key, value)
      },
      removeItem: (key: string) => {
        records.delete(key)
      },
    }
    const store = createChatStore(api, () => 'A-request', storage)
    store.getState().bindAccount('A')
    await store.getState().open(7)
    api.sendMessage.mockRejectedValueOnce(new Error('network'))
    await store.getState().send('A secret', 'catalog-model')
    store.getState().bindAccount('B')
    expect(store.getState().pending).toBeNull()
    store.getState().bindAccount('A')
    expect(store.getState().pending?.command.clientRequestId).toBe('A-request')
    expect([...records.keys()]).toEqual(['competition-toolbox-pending-request:A'])
  })
})

describe('task updates during observation', () => {
  it('does not let an old session cancellation invalidate the new session load', async () => {
    const { api, store } = setup()
    await store.getState().open(7)
    let finishCancel!: (value: unknown) => void
    let finishOpen!: (value: unknown) => void
    api.cancelMessage.mockReturnValueOnce(
      new Promise((resolve) => {
        finishCancel = resolve
      }),
    )
    const cancel = store.getState().cancel(2)
    api.getSession.mockReturnValueOnce(
      new Promise((resolve) => {
        finishOpen = resolve
      }),
    )
    const opening = store.getState().open(9)
    finishCancel({ ...message(2, 'ASSISTANT'), status: 'CANCELED' })
    await cancel
    finishOpen({ session: { ...session, id: 9 }, messages: [message(4, 'USER')] })
    await opening
    expect(store.getState().loading).toBe(false)
    expect(store.getState().messages[0]?.id).toBe(4)
  })
  it('finishes loading and preserves older history when acceptance arrives during open', async () => {
    const { api, store } = setup()
    let finish!: (value: unknown) => void
    api.getSession.mockReturnValueOnce(
      new Promise((resolve) => {
        finish = resolve
      }),
    )
    const opening = store.getState().open(7)
    await store.getState().send('new turn', 'catalog-model')
    finish({ session, messages: [message(10, 'USER')] })
    await opening
    expect(store.getState().loading).toBe(false)
    expect(store.getState().messages.map((item) => item.id)).toEqual([10, 1, 2])
  })
})
