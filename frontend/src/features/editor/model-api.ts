import {
  VERIFIED_IMAGE_MODELS,
  VERIFIED_VIDEO_MODELS,
} from '@/features/toolbox/constants/toolbox-models'
import api from '@/shared/api/client'
import { isAvailableOfficialTextModel } from '@/shared/constants/text-models'
import type { ModelType, ModelVO } from '@/shared/types/api'

const isVerifiedMediaModel = (type: 'IMAGE' | 'VIDEO', model: ModelVO): boolean => {
  if (model.enabled !== 1) return false
  const allowed: readonly string[] = type === 'IMAGE' ? VERIFIED_IMAGE_MODELS : VERIFIED_VIDEO_MODELS
  return allowed.includes(model.code)
}

export const modelApi = {
  async getModels(type: ModelType): Promise<ModelVO[]> {
    const models = await api.get<never, ModelVO[]>('/ai-models', { params: { type } })
    if (type === 'LANGUAGE') return models.filter(isAvailableOfficialTextModel)
    return models.filter((model) => isVerifiedMediaModel(type, model))
  },
}
