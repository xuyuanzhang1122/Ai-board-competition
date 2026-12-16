import type { AssetStatusVO } from '@/shared/types/api'

export type AssetClickIntent = 'generate' | 'none' | 'versions'

export const ASSET_STATUS_PRESENTATION = {
  FAILED: {
    borderClass: 'border-rose-400/70',
    label: '生成失败',
    textClass: 'text-rose-400',
  },
  GENERATING: {
    borderClass: 'border-sky-400/70',
    label: '生成中',
    textClass: 'text-sky-400',
  },
  NONE: {
    borderClass: 'border-slate-600',
    label: '待生成',
    textClass: 'text-slate-400',
  },
  READY: {
    borderClass: 'border-emerald-400/60',
    label: '已完成',
    textClass: 'text-emerald-400',
  },
} satisfies Record<AssetStatusVO['status'], Record<string, string>>

export const getAssetClickIntent = (asset: AssetStatusVO): AssetClickIntent => {
  if (asset.status === 'READY') return 'versions'
  if (asset.status === 'NONE' || asset.status === 'FAILED') return 'generate'
  return 'none'
}

export const canRegenerateAsset = (asset: AssetStatusVO) =>
  asset.status === 'READY' || asset.status === 'FAILED'

