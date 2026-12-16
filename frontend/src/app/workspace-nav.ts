import type { FeatureKey } from '@/shared/constants/features'

export interface WorkspaceNavItem {
  key: FeatureKey
  label: string
  to: string
}

/** `toolbox` stays on the conversation entry. Brainstorm used to share that flag; it is no longer a nav item. */
export const WORKSPACE_NAV: readonly WorkspaceNavItem[] = [
  { key: 'home', label: '首页', to: '/home' },
  { key: 'toolbox', label: '文字对话与历史', to: '/toolbox' },
  { key: 'wallet', label: '钱包', to: '/wallet' },
  { key: 'recharge', label: '充值', to: '/recharge' },
  { key: 'invite', label: '邀请', to: '/invite' },
]
