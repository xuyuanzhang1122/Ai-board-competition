import { Button, InputNumber, Modal, Select } from '@lobehub/ui'
import { useState } from 'react'
import {
  CheckSquare,
  Images,
  Shuffle,
  Video,
  X,
} from 'lucide-react'

import { getModelAspectRatios } from '@/features/toolbox/constants/toolbox-models'

import { useModelConfigStore } from '../../model-config-store'
import { useEditorStore } from '../../store'
import type { BatchAspectRatio, BatchScopeShot } from './batch-operation-state'
import { splitBusyTargets, summarizeBatchScope } from './batch-operation-state'
import { useBatchOperation } from './useBatchOperation'

export function BatchOperationBar() {
  const shots = useEditorStore((state) => state.shots)
  const selectedShotIds = useEditorStore((state) => state.selectedShotIds)
  const hasSelection = useEditorStore((state) => state.hasSelection)
  const selectAll = useEditorStore((state) => state.selectAll)
  const deselectAll = useEditorStore((state) => state.deselectAll)
  const invertSelection = useEditorStore((state) => state.invertSelection)
  const batchGenerateShots = useEditorStore((state) => state.batchGenerateShots)
  const batchGenerateVideos = useEditorStore((state) => state.batchGenerateVideos)
  const fetchShots = useEditorStore((state) => state.fetchShots)
  const shotImageModel = useModelConfigStore((state) => state.shotImageModel)
  const videoModel = useModelConfigStore((state) => state.videoModel)

  const [frozenShots, setFrozenShots] = useState<BatchScopeShot[]>([])
  const [conflictNote, setConflictNote] = useState<string | null>(null)
  const batch = useBatchOperation({
    batchGenerateShots,
    batchGenerateVideos,
    fetchShots,
    onSuccess: deselectAll,
    resolveModel: (type) => {
      const config = useModelConfigStore.getState()
      return type === 'image' ? config.shotImageModel : config.videoModel
    },
  })

  if (!hasSelection) return null

  const handleInvert = () => {
    invertSelection()
  }

  const closeBatch = () => {
    setConflictNote(null)
    batch.close()
  }

  const openBatch = (type: 'image' | 'video') => {
    const model = type === 'image' ? shotImageModel : videoModel
    const ratios = getModelAspectRatios(type === 'image' ? 'IMAGE' : 'VIDEO', model)
    setConflictNote(null)
    setFrozenShots(shots
      .filter((shot) => selectedShotIds.has(shot.id))
      .map((shot) => ({
        id: shot.id,
        imageStatus: shot.shotImage.status,
        shotNo: shot.shotNo,
        videoStatus: shot.video.status,
      })))
    batch.open(type, (ratios.includes('16:9') ? '16:9' : ratios[0]) as BatchAspectRatio)
  }
  const scope = summarizeBatchScope(
    frozenShots,
    batch.state,
    batch.state.type === 'image' ? shotImageModel : videoModel,
  )

  const confirmButtonText = batch.state.submitting
    ? `生成中… ${batch.state.seconds}s`
    : '确认生成'
  const cancelButtonText = batch.state.submitting ? '后台运行' : '取消'
  const modalTitle = batch.state.type === 'image' ? '批量生成分镜图' : '批量生成视频'
  const modeDescription = {
    ALL: {
      label: '全部生成',
      sub: batch.state.type === 'image'
        ? '为所有选中的分镜重新生成图片'
        : '为所有选中的分镜重新生成视频',
    },
    MISSING: {
      label: '缺失生成',
      sub: batch.state.type === 'image'
        ? '仅为未生成分镜图的选中分镜生成图片'
        : '仅为未生成视频的选中分镜生成视频',
    },
  }
  const maxCount = batch.state.type === 'image' ? 4 : 3
  const countHint = batch.state.type === 'image'
    ? '建议 1–4 张，生成多张可供选择最佳效果'
    : '建议 1–3 个，生成多个可供选择最佳效果'

  return (
    <>
      <div className="absolute bottom-4 left-1/2 z-40 max-w-[calc(100%-24px)] -translate-x-1/2 rounded-xl border border-slate-200 bg-white px-5 py-3 shadow-2xl">
        <div className="flex flex-wrap items-center gap-3">
          <div className="flex items-center gap-2 rounded-lg border border-slate-200 bg-slate-50 px-3 py-2 text-sm font-semibold text-slate-700">
            <CheckSquare className="size-4" />
            已选中 {selectedShotIds.size} 条
          </div>

          <div className="h-6 w-px bg-slate-200" />

          <Button icon={CheckSquare} size="small" onClick={selectAll}>
            全选
          </Button>
          <Button icon={Shuffle} size="small" onClick={handleInvert}>
            反选
          </Button>

          <div className="h-6 w-px bg-slate-200" />

          <Button
            icon={Images}
            size="small"
            onClick={() => openBatch('image')}
          >
            批量生成分镜图
          </Button>
          <Button
            icon={Video}
            size="small"
            onClick={() => openBatch('video')}
          >
            批量生成视频
          </Button>

          <div className="h-6 w-px bg-slate-200" />

          <Button icon={X} size="small" type="text" onClick={deselectAll}>
            取消选择
          </Button>
        </div>
      </div>

      {batch.state.open ? (
        <Modal
          centered
          open
          maskClosable={!batch.state.submitting}
          title={modalTitle}
          width={520}
          footer={
            <div className="flex justify-end gap-2">
              <Button onClick={closeBatch}>
                {cancelButtonText}
              </Button>
              <Button
                disabled={batch.state.submitting || scope.pendingCount === 0}
                loading={batch.state.submitting}
                type="primary"
                onClick={() => {
                  const live = shots
                    .filter((shot) => scope.frozenIds.includes(shot.id))
                    .map((shot) => ({
                      id: shot.id,
                      imageStatus: shot.shotImage.status,
                      shotNo: shot.shotNo,
                      videoStatus: shot.video.status,
                    }))
                  const { busy, idle } = splitBusyTargets(live, batch.state.type, scope.frozenIds)
                  if (busy.length > 0) {
                    const numbers = live.filter((shot) => busy.includes(shot.id)).map((shot) => shot.shotNo)
                    setConflictNote(`镜号 ${numbers.join('、')} 正在生成，本次不重复提交。`)
                  } else {
                    setConflictNote(null)
                  }
                  if (idle.length === 0) return
                  void batch.submit(idle)
                }}
              >
                {confirmButtonText}
              </Button>
            </div>
          }
          onCancel={closeBatch}
        >
          <div className="space-y-5 py-1">
            <div className="rounded-lg border border-slate-200 bg-slate-50 px-3 py-2 text-sm leading-6 text-slate-700">
              <p>勾选范围：镜号 {scope.scopeLabel}</p>
              <p>去重后镜头：{scope.uniqueCount} 条。打开确认框时已冻结，之后改勾选不会改变这次提交。</p>
              <p>本次预计生成：{scope.pendingCount} 条。缺失生成会跳过已完成和生成中的镜头。</p>
              <p>模型：{scope.modelLabel}</p>
              <p>参数：{scope.parameterLabel}</p>
              <p>预算：{scope.budgetLabel}</p>
              {scope.pendingCount === 0 ? (
                <p>当前模式下没有待生成镜头，可切换为“全部生成”或调整勾选。</p>
              ) : null}
              {conflictNote ? <p>{conflictNote}</p> : null}
            </div>
            <div>
              <label className="mb-2 block text-sm font-medium text-slate-700">画面比例</label>
              <Select
                className="w-full"
                disabled={batch.state.submitting}
                options={(() => {
                  const listed = getModelAspectRatios(
                    batch.state.type === 'image' ? 'IMAGE' : 'VIDEO',
                    batch.state.type === 'image' ? shotImageModel : videoModel,
                  )
                  const ratios = listed.length > 0 ? listed : [batch.state.aspectRatio]
                  return ratios.map((ratio) => ({ label: ratio, value: ratio }))
                })()}
                value={batch.state.aspectRatio}
                onChange={(value) => batch.setAspectRatio(String(value) as BatchAspectRatio)}
              />
            </div>

            <div>
              <label className="mb-2 block text-sm font-medium text-slate-700">生成模式</label>
              <div className="batch-mode-choices">
                {(['MISSING', 'ALL'] as const).map((mode) => (
                  <Button
                    block
                    key={mode}
                    type={batch.state.mode === mode ? 'primary' : 'default'}
                    onClick={() => batch.setMode(mode)}
                  >
                    <span className="block text-sm font-medium">{modeDescription[mode].label}</span>
                    <span className="block text-xs font-normal opacity-80">
                      {modeDescription[mode].sub}
                    </span>
                  </Button>
                ))}
              </div>
            </div>

            <div>
              <label className="mb-2 block text-sm font-medium text-slate-700">
                每条分镜生成数量
              </label>
              <InputNumber
                className="w-full"
                disabled={batch.state.submitting}
                max={maxCount}
                min={1}
                precision={0}
                value={batch.state.count}
                onChange={(value) => batch.setCount(Number(value))}
              />
              <p className="mt-1.5 text-xs text-slate-400">{countHint}</p>
            </div>

            {batch.state.error ? (
              <p className="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-sm text-red-600">
                {batch.state.error}
              </p>
            ) : null}
          </div>
        </Modal>
      ) : null}
    </>
  )
}
