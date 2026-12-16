import { useCallback, useEffect, useState } from 'react'

import { notify } from '@/shared/feedback/feedback'
import type {
  GuidedBackupApplyResultVO,
  GuidedBackupAvailabilityVO,
  GuidedBackupScope,
} from '@/shared/types/api'

import { guidedBackupApi } from './api'
import { useProjectStore } from './project-store'
import { useEditorStore } from './store'

const UNAVAILABLE: GuidedBackupAvailabilityVO = {
  assetCount: 0,
  available: false,
  label: '预生成/历史结果',
  shotImageCount: 0,
  shotVideoCount: 0,
  title: '',
  topicId: null,
}

const availabilityCache = new Map<number, GuidedBackupAvailabilityVO>()

export function resetGuidedBackupCache() {
  availabilityCache.clear()
}

export function useGuidedBackup(projectId: number | null) {
  const isGuided = useProjectStore((state) => Boolean(state.currentProject?.guided))
  const [availability, setAvailability] = useState<GuidedBackupAvailabilityVO>(() =>
    projectId && isGuided ? (availabilityCache.get(projectId) ?? UNAVAILABLE) : UNAVAILABLE,
  )
  const [applying, setApplying] = useState(false)

  useEffect(() => {
    if (!projectId || !isGuided) {
      setAvailability(UNAVAILABLE)
      return
    }
    const cached = availabilityCache.get(projectId)
    if (cached) {
      setAvailability(cached)
      return
    }
    let cancelled = false
    const loader = guidedBackupApi?.getAvailability
    if (typeof loader !== 'function') {
      setAvailability(UNAVAILABLE)
      return
    }
    loader(projectId)
      .then((res) => {
        if (cancelled) return
        const next = res ?? UNAVAILABLE
        availabilityCache.set(projectId, next)
        setAvailability(next)
      })
      .catch(() => {
        if (!cancelled) {
          setAvailability(UNAVAILABLE)
        }
      })
    return () => {
      cancelled = true
    }
  }, [isGuided, projectId])

  const applyBackup = useCallback(
    async (
      scope: GuidedBackupScope = 'ALL',
      targetId?: number | null,
    ): Promise<GuidedBackupApplyResultVO | null> => {
      if (!projectId || !isGuided || !availability.available || applying) {
        return null
      }
      setApplying(true)
      try {
        const result = await guidedBackupApi.apply(projectId, {
          scope,
          targetId: targetId ?? null,
        })
        const store = useEditorStore.getState()
        await Promise.all([
          store.fetchCharacters(),
          store.fetchProps(),
          store.fetchScenes(),
          store.fetchShots(),
        ])
        if (result.message) {
          notify.info(result.message)
        } else {
          notify.success(`已套用本地备选方案（${result.label || '预生成/历史结果'}）`)
        }
        return result
      } catch (error) {
        notify.error(error instanceof Error ? error.message : '套用本地备选方案失败')
        return null
      } finally {
        setApplying(false)
      }
    },
    [applying, availability.available, isGuided, projectId],
  )

  return {
    applying,
    applyBackup,
    availability,
    available: isGuided && availability.available,
    isGuided,
  }
}

/**
 * 追踪某项生成是否已超过等待阈值（如图片 45s、视频 90s）。
 */
export function usePendingTimeout(isPending: boolean, timeoutMs: number): boolean {
  const [timedOut, setTimedOut] = useState(false)

  useEffect(() => {
    if (!isPending) {
      setTimedOut(false)
      return
    }
    const timer = window.setTimeout(() => {
      setTimedOut(true)
    }, timeoutMs)
    return () => window.clearTimeout(timer)
  }, [isPending, timeoutMs])

  return isPending && timedOut
}
