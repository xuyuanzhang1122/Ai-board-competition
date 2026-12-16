import { create, type StoreApi, type UseBoundStore } from 'zustand'

import {
  DEFAULT_IMAGE_MODEL,
  DEFAULT_VIDEO_MODEL,
  VERIFIED_IMAGE_MODELS,
  VERIFIED_VIDEO_MODELS,
} from '@/features/toolbox/constants/toolbox-models'
import { normalizeTextPreference } from '@/shared/constants/text-models'

export interface ModelConfigData {
  characterImageModel: string
  languageModel: string
  sceneImageModel: string
  shotImageModel: string
  videoModel: string
}

export interface ModelConfigActions {
  resetToDefault: () => void
  updateConfig: (config: Partial<ModelConfigData>) => void
}

export type ModelConfigStore = ModelConfigData & ModelConfigActions
export type ModelConfigStoreHook = UseBoundStore<StoreApi<ModelConfigStore>>

const STORAGE_KEY = 'competition_model_config_v2'

// 文本需从当前可用目录主动选择；图片/视频默认使用已核验的 Agnes 模型（可切换至智谱备用）。
export const DEFAULT_MODEL_CONFIG: ModelConfigData = {
  characterImageModel: DEFAULT_IMAGE_MODEL,
  languageModel: '',
  sceneImageModel: DEFAULT_IMAGE_MODEL,
  shotImageModel: DEFAULT_IMAGE_MODEL,
  videoModel: DEFAULT_VIDEO_MODEL,
}

const normalizeImagePreference = (value?: string): string => {
  const trimmed = value?.trim()
  return trimmed && (VERIFIED_IMAGE_MODELS as readonly string[]).includes(trimmed)
    ? trimmed
    : DEFAULT_IMAGE_MODEL
}

const normalizeVideoPreference = (value?: string): string => {
  const trimmed = value?.trim()
  return trimmed && (VERIFIED_VIDEO_MODELS as readonly string[]).includes(trimmed)
    ? trimmed
    : DEFAULT_VIDEO_MODEL
}

const normalizeConfig = (config: Partial<ModelConfigData>): ModelConfigData => ({
  characterImageModel: normalizeImagePreference(config.characterImageModel),
  languageModel: normalizeTextPreference(config.languageModel),
  sceneImageModel: normalizeImagePreference(config.sceneImageModel),
  shotImageModel: normalizeImagePreference(config.shotImageModel),
  videoModel: normalizeVideoPreference(config.videoModel),
})

const loadConfig = (): ModelConfigData => {
  if (typeof localStorage === 'undefined') return { ...DEFAULT_MODEL_CONFIG }
  try {
    const stored = localStorage.getItem(STORAGE_KEY)
    if (stored) {
      const parsed = JSON.parse(stored) as Partial<ModelConfigData>
      return normalizeConfig(parsed)
    }
  } catch {
    // Ignore malformed local storage and fall back to defaults.
  }
  return { ...DEFAULT_MODEL_CONFIG }
}

const saveConfig = (config: ModelConfigData) => {
  if (typeof localStorage === 'undefined') return
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(config))
  } catch {
    // Ignore unavailable or exhausted local storage.
  }
}

export const createModelConfigStore = (
  initialOverrides: Partial<ModelConfigData> = {},
): ModelConfigStoreHook =>
  create<ModelConfigStore>((set) => ({
    ...normalizeConfig({ ...loadConfig(), ...initialOverrides }),

    resetToDefault() {
      set(() => {
        saveConfig({ ...DEFAULT_MODEL_CONFIG })
        return { ...DEFAULT_MODEL_CONFIG }
      })
    },

    updateConfig(config) {
      set((state) => {
        const next = normalizeConfig({ ...state, ...config })
        saveConfig(next)
        return next
      })
    },
  }))

export const useModelConfigStore = createModelConfigStore()
