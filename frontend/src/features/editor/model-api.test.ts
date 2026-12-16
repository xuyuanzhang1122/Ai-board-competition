import { describe, expect, it, vi } from 'vitest'

import { modelApi } from './model-api'

vi.mock('@/shared/api/client', () => ({
  default: {
    defaults: { baseURL: '/api' },
    delete: vi.fn(),
    get: vi.fn(),
    post: vi.fn(),
    put: vi.fn(),
  },
}))

describe('model api', () => {
  it('fetches models by type', async () => {
    const client = (await import('@/shared/api/client')).default
    const models = [
      {
        code: 'deepseek-flash',
        enabled: 1,
        id: 1,
        name: 'DeepSeek Flash',
        provider: 'DeepSeek',
        type: 'LANGUAGE',
      },
    ]
    vi.mocked(client.get).mockResolvedValueOnce(models)

    const result = await modelApi.getModels('LANGUAGE')

    expect(client.get).toHaveBeenCalledWith('/ai-models', {
      params: { type: 'LANGUAGE' },
    })
    expect(result).toEqual(models)
  })

  it('keeps newly discovered upstream text models without a fixed code whitelist', async () => {
    const client = (await import('@/shared/api/client')).default
    const models = [{ id: 20, code: 'mimo-v2.6-flash', name: 'mimo-v2.6-flash', type: 'LANGUAGE', provider: 'MiMo', enabled: 1 }]
    vi.mocked(client.get).mockResolvedValueOnce(models)
    expect(await modelApi.getModels('LANGUAGE')).toEqual(models)
  })

  it('filters stale text catalog rows without inventing an available fallback', async () => {
    const client = (await import('@/shared/api/client')).default
    vi.mocked(client.get).mockResolvedValueOnce([
      {
        code: 'gemini-3.5-flash',
        provider: 'Geeknow',
        enabled: 1,
        type: 'LANGUAGE',
      },
      {
        code: 'deepseek-flash',
        provider: 'DeepSeek',
        enabled: 0,
        type: 'LANGUAGE',
      },
      {
        code: 'deepseek-v4-pro',
        provider: 'Geeknow',
        enabled: 1,
        type: 'LANGUAGE',
      },
    ])
    expect(await modelApi.getModels('LANGUAGE')).toEqual([])
  })

  it('returns only verified enabled image and video models', async () => {
    const client = (await import('@/shared/api/client')).default
    vi.mocked(client.get).mockResolvedValueOnce([
      { id: 1, code: 'agnes-image-2.5-flash', name: 'Agnes 图片 2.5 Flash', type: 'IMAGE', provider: 'Agnes', enabled: 1 },
      { id: 2, code: 'cogview-3-flash', name: '智谱 CogView-3-Flash（备用）', type: 'IMAGE', provider: 'Zhipu', enabled: 1 },
      { id: 3, code: 'jimeng-4.5', name: 'Old', type: 'IMAGE', provider: 'JiMeng', enabled: 1 },
    ])
    const imageModels = await modelApi.getModels('IMAGE')
    expect(imageModels.map((m) => m.code)).toEqual(['agnes-image-2.5-flash', 'cogview-3-flash'])

    vi.mocked(client.get).mockResolvedValueOnce([
      { id: 4, code: 'agnes-video-2.5-flash', name: 'Agnes 视频 2.5 Flash', type: 'VIDEO', provider: 'Agnes', enabled: 1 },
      { id: 5, code: 'cogvideox-flash', name: '智谱 CogVideoX-Flash（备用）', type: 'VIDEO', provider: 'Zhipu', enabled: 1 },
      { id: 6, code: 'sora-2', name: 'Old', type: 'VIDEO', provider: 'OpenAI', enabled: 1 },
    ])
    const videoModels = await modelApi.getModels('VIDEO')
    expect(videoModels.map((m) => m.code)).toEqual(['agnes-video-2.5-flash', 'cogvideox-flash'])
  })
})
