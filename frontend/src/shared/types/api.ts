// ============== Common Types ==============

export interface Result<T> {
  code: number
  message: string
  data: T
  timestamp: number
}

export interface PageResult<T> {
  records: T[]
  total: number
  size: number
  current: number
  pages: number
}

// ============== User & Auth ==============

export interface UserVO {
  userId: number
  nickname: string
  avatarUrl: string | null
  status: number
  balance: number
  createdAt: string
  phone?: string  // 登录时返回，profile接口不返回
}

export interface UpdateProfileRequest {
  nickname?: string
  avatarUrl?: string
}

// 登录响应（后端返回扁平结构）
export interface LoginResponse {
  token: string
  userId: number
  nickname: string
  avatarUrl: string | null
  balance: number
}

export interface SendCodeRequest {
  phone: string
}

export interface LoginRequest {
  phone: string
  code: string
  inviteCode?: string
}

export interface UsernameLoginRequest {
  username: string
  password: string
}

// ============== Project & Folder ==============

export interface ProjectVO {
  id: number
  name: string
  folderId: number | null
  aspectRatio: string
  styleCode: string
  eraSetting: string | null
  createdAt: string
  updatedAt: string
  // Additional fields that may be returned by backend
  description?: string
  coverUrl?: string
  guided?: boolean
  shotCount?: number
  title?: string  // Alias for name for compatibility
}

export interface ProjectCreateRequest {
  name: string
  folderId?: number
  aspectRatio: '16:9' | '9:16' | '21:9'
  styleCode: string
  eraSetting?: string
  rawText?: string
}

// Aliases for convenience
export type CreateProjectDTO = ProjectCreateRequest
export type UpdateProjectDTO = Partial<ProjectCreateRequest>
export type CreateFolderDTO = { name: string }
export type UpdateFolderDTO = { name: string }

export interface FolderVO {
  id: number
  name: string
  createdAt: string
  coverUrl?: string
  projectCount?: number
}

// ============== Style Preset ==============

export interface StylePresetVO {
  id: number
  code: string
  name: string
  thumbnailUrl: string | null
  promptPrefix: string | null
  sortOrder: number
  enabled: number  // 1=enabled, 0=disabled
  createdAt: string
}

// ============== Storyboard ==============

export interface StoryboardShotVO {
  id: number
  shotNo: number
  scriptText: string
  characters: BoundCharacterVO[]
  scene: BoundSceneVO | null
  props: BoundPropVO[]
  shotImage: AssetStatusVO
  video: AssetStatusVO
  createdAt: string
  updatedAt: string
}

export interface BoundCharacterVO {
  bindingId: number
  characterId: number
  characterName: string
  thumbnailUrl: string | null
}

export interface BoundSceneVO {
  bindingId: number
  sceneId: number
  sceneName: string
  thumbnailUrl: string | null
}

export interface AssetStatusVO {
  assetId: number | null
  currentVersionId: number | null
  currentUrl: string | null
  errorMessage?: string | null
  sourceLabel?: string | null
  status: 'NONE' | 'GENERATING' | 'READY' | 'FAILED'
  totalVersions: number
}

export type GuidedBackupScope =
  | 'ALL'
  | 'ASSETS'
  | 'CHARACTER'
  | 'PROP'
  | 'SCENE'
  | 'SHOT_IMAGE'
  | 'SHOT_VIDEO'

export interface GuidedBackupAvailabilityVO {
  assetCount: number
  available: boolean
  label: string
  shotImageCount: number
  shotVideoCount: number
  title: string
  topicId: string | null
}

export interface GuidedBackupApplyRequest {
  scope?: GuidedBackupScope
  targetId?: number | null
}

export interface GuidedBackupApplyResultVO {
  appliedCharacters: number
  appliedProps: number
  appliedScenes: number
  appliedShotImages: number
  appliedShotVideos: number
  appliedUrls: Record<string, string>
  label: string
  message?: string | null
  scope: string
  topicId: string
}

// ============== Character ==============

export interface CharacterLibraryVO {
  id: number
  categoryId: number | null
  name: string
  description: string
  thumbnailUrl: string | null
  createdAt: string
}

export interface ProjectCharacterVO {
  id: number
  projectId?: number
  libraryCharacterId: number | null
  libraryCharacterName?: string
  displayName: string
  name?: string  // 别名，兼容旧代码
  finalDescription?: string
  description?: string  // 别名，兼容旧代码
  overrideDescription?: string
  thumbnailUrl: string | null
  isActive?: boolean
  createdAt: string
}

export interface CharacterCategoryVO {
  id: number
  name: string
  createdAt: string
}

// Character Library CRUD DTOs
export interface CreateCharacterLibraryDTO {
  name: string
  categoryId?: number
  description?: string
}

export interface UpdateCharacterLibraryDTO {
  name?: string
  categoryId?: number | null
  description?: string
  thumbnailUrl?: string | null
}

export interface CreateCharacterCategoryDTO {
  name: string
}

export interface UpdateCharacterCategoryDTO {
  name: string
}

// Project Character DTOs
export interface CreateCharacterDTO {
  name: string
  description: string
  characterLibraryId?: number
}

export interface UpdateCharacterDTO {
  name?: string
  description?: string
  isActive?: boolean
  thumbnailUrl?: string | null
}

export interface GenerateCharacterDTO {
  prompt?: string
  aspectRatio?: '1:1' | '16:9' | '9:16' | '21:9'
  model?: string
}

// ============== Scene ==============

export interface SceneLibraryVO {
  id: number
  categoryId: number | null
  name: string
  description: string
  thumbnailUrl: string | null
  createdAt: string
}

export interface ProjectSceneVO {
  id: number
  projectId: number
  librarySceneId: number | null
  librarySceneName: string
  displayName: string
  finalDescription: string | null
  overrideDescription: string | null
  thumbnailUrl: string | null
  createdAt: string
}

export interface SceneCategoryVO {
  id: number
  name: string
  createdAt: string
}

// Scene Library CRUD DTOs
export interface CreateSceneLibraryDTO {
  categoryId?: number
  name: string
  description?: string
  thumbnailUrl?: string | null
}

export interface UpdateSceneLibraryDTO {
  categoryId?: number | null
  name?: string
  description?: string
  thumbnailUrl?: string | null
}

export interface CreateSceneCategoryDTO {
  name: string
}

export interface UpdateSceneCategoryDTO {
  name: string
}

// Project Scene DTOs
export interface CreateSceneDTO {
  name: string
  description: string
  sceneLibraryId?: number
}

export interface UpdateSceneDTO {
  name?: string
  description?: string
  isActive?: boolean
  thumbnailUrl?: string | null
}

export interface GenerateSceneDTO {
  prompt?: string
  aspectRatio?: '1:1' | '16:9' | '9:16' | '21:9'
  model?: string
}

// ============== Prop (道具) ==============

export interface PropLibraryVO {
  id: number
  categoryId: number | null
  categoryName: string | null
  name: string
  description: string | null
  thumbnailUrl: string | null
  referenceCount: number
  createdAt: string
  updatedAt: string
}

export interface ProjectPropVO {
  id: number
  libraryPropId: number
  displayName: string | null
  name: string
  description: string | null
  thumbnailUrl: string | null
  createdAt: string
}

export interface PropCategoryVO {
  id: number
  name: string
  sortOrder: number
  propCount: number
  createdAt: string
  updatedAt: string
}

export interface BoundPropVO {
  bindingId: number
  propId: number
  propName: string
  thumbnailUrl: string | null
}

// Prop Library CRUD DTOs
export interface CreatePropLibraryDTO {
  categoryId?: number
  name: string
  description?: string
  thumbnailUrl?: string | null
}

export interface UpdatePropLibraryDTO {
  categoryId?: number | null
  name?: string
  description?: string
  thumbnailUrl?: string | null
}

export interface CreatePropCategoryDTO {
  name: string
}

export interface UpdatePropCategoryDTO {
  name: string
}

// Project Prop DTOs
export interface CreatePropDTO {
  name: string
  description: string
  propLibraryId?: number
}

export interface UpdatePropDTO {
  displayName?: string
  overrideDescription?: string
  thumbnailUrl?: string | null
}

export interface AddPropToProjectDTO {
  libraryPropId?: number | null
  displayName?: string
  overrideDescription?: string
  thumbnailUrl?: string | null
}

export interface GeneratePropDTO {
  prompt?: string
  aspectRatio?: '1:1' | '16:9' | '9:16' | '21:9'
  model?: string
}

// ============== Asset ==============

export interface AssetVersionVO {
  id: number
  assetId: number
  versionNo: number
  source: 'AI' | 'UPLOAD' | 'IMPORT'
  provider: 'OSS' | 'MINIO'
  url: string
  objectKey: string | null
  prompt: string | null
  paramsJson: string | null
  status: 'READY' | 'FAILED'
  isCurrent: boolean
  createdBy: number | null
  createdAt: string
}

export interface SetCurrentVersionRequest {
  versionId: number
}

// ============== Job ==============

export interface JobVO {
  id: number
  projectId?: number
  projectName?: string
  jobType: string
  status: 'PENDING' | 'RUNNING' | 'GENERATING' | 'COMPLETED' | 'SUCCEEDED' | 'FAILED' | 'CANCELED'
  progress: number
  totalItems: number
  doneItems: number
  elapsedSeconds?: number
  startedAt?: string
  finishedAt?: string
  errorMessage: string | null
  resultUrl: string | null
  allImageUrls: string[] | null
  costPoints: number | null
  createdAt: string
  targetIds?: number[]
}

// ============== Generation ==============

export interface BatchGenerateRequest {
  targetIds: number[]
  mode: 'ALL' | 'MISSING'
  countPerItem: number
  duration?: number
  aspectRatio?: '1:1' | '16:9' | '9:16' | '21:9' | '4:3' | '3:4' | '3:2' | '2:3'
  model?: string
}

export interface BatchGenerateResponse {
  jobId: number
  status: 'PENDING' | 'RUNNING' | 'SUCCEEDED' | 'FAILED'
  totalItems: number
  message: string
}

// ============== Storyboard Import ==============

export interface ImportSummary {
  bindingsCreated: number
  charactersCreated: number
  imagesMatched: number
  imagesUploaded: number
  propsCreated: number
  scenesCreated: number
  shotsCreated: number
}

// ============== AI Models ==============

export type ModelType = 'LANGUAGE' | 'IMAGE' | 'VIDEO'

export interface ModelVO {
  code: string
  createdAt?: string
  enabled: number
  id: number
  name: string
  provider: string
  type: ModelType
}

// ============== Toolbox ==============

export interface ToolboxGenerateRequest {
  sessionId: number
  type: 'TEXT' | 'IMAGE' | 'VIDEO'
  prompt: string
  model?: string
  aspectRatio?: string
  duration?: number
  referenceImageUrl?: string
  /** 生成张数(1-4)，仅已验证支持多图的模型可用 */
  count?: number
  /** 图片质量档位: auto/low/standard/high，仅部分图片模型支持 */
  quality?: string
  /** 图片输出格式: png/jpeg/webp，仅部分图片模型支持 */
  outputFormat?: string
  /** 图片背景: auto/opaque/transparent，仅部分图片模型支持 */
  background?: string
}

export interface ToolboxGenerateResponse {
  jobId: number | null
  status: string
  type: string
  model: string
  text: string | null
  resultUrl: string | null
  aspectRatio: string | null
  costPoints: number | null
}

export interface ToolboxHistoryVO {
  id: number
  sessionId: number | null
  type: string
  model: string
  prompt: string
  aspectRatio: string | null
  text: string | null  // For TEXT type results
  resultUrl: string | null
  status: string
  costPoints: number
  createdAt: string
  expireAt: string
}

export interface ToolboxSessionVO {
  id: number
  title: string
  conversationsJson: string
  createdAt: string
  updatedAt: string
}

// ============== Invite ==============

export interface InviteCodeVO {
  id: number
  code: string
  rewardPoints: number
  inviterRewardPoints: number
  usedCount: number
  maxUses: number | null
  expireAt: string | null
  enabled: number
  createdAt: string
}

export interface InviteInfoVO {
  code: string
  inviteLink: string
  rewardPoints: number
  inviterRewardPoints: number
  usedCount: number
  maxUses: number | null
  totalInvited: number
  totalRewardsEarned: number
}

export interface InviteRecordVO {
  id: number
  inviteePhone: string
  inviteeNickname: string
  registeredAt: string
  rewardPoints: number
}

export interface InviteStatsVO {
  totalInvited: number
  totalRewardsEarned: number
}

// ============== Wallet ==============

export interface WalletVO {
  balance: number
  frozenBalance: number
}

export interface TransactionVO {
  id: number
  type: string
  amount: number
  balance: number
  description: string
  createdAt: string
}

// ============== Recharge & Payment ==============

export interface RechargeProductVO {
  id: number
  name: string
  points: number
  priceCents: number
  enabled: number
  sortOrder: number
  description?: string
}

export interface ExchangeRuleVO {
  id: number
  name: string
  pointsPerYuan: number  // 每1元兑换多少积分
  enabled: number
}

export interface CreateOrderRequest {
  productId?: number  // 充值商品ID (与amountCents二选一)
  amountCents?: number  // 自定义金额-分 (与productId二选一)
  clientIp?: string
}

export interface NativeOrderVO {
  orderNo: string
  codeUrl: string  // 二维码URL
  amountCents: number
  points: number
  expireAt: string
}

export interface OrderStatusVO {
  orderNo: string
  status: 'CREATED' | 'SUCCEEDED' | 'FAILED' | 'CANCELED'
  amountCents: number
  points: number
  paidAt: string | null
  createdAt: string
}

// ============== Prompt Template ==============

export interface PromptTemplateVO {
  id: number
  name: string
  content: string
  category: string
  createdAt: string
}

// ============== Export ==============

export interface ExportRequest {
  exportCharacters: boolean
  exportScenes: boolean
  exportShotImages: boolean
  exportVideos: boolean
  mode: 'CURRENT' | 'ALL'
}

export interface ExportResponse {
  jobId: number
  status: 'PENDING' | 'RUNNING' | 'COMPLETED' | 'FAILED'
  message: string
}
