import { Button, Modal } from '@lobehub/ui'
import { ChevronLeft, ChevronRight, Film, Pause, Play } from 'lucide-react'
import { useEffect, useMemo, useRef, useState } from 'react'

import type { StoryboardShotVO } from '@/shared/types/api'

import {
  buildPreviewPlaylist,
  nextSlideIndex,
  prevSlideIndex,
} from './preview-player-logic'

export interface PreviewPlayerModalProps {
  onClose: () => void
  open: boolean
  projectName?: string
  shots: StoryboardShotVO[]
}

export function PreviewPlayerModal({
  onClose,
  open,
  projectName,
  shots,
}: PreviewPlayerModalProps) {
  const playlist = useMemo(() => buildPreviewPlaylist(shots), [shots])
  const [currentIndex, setCurrentIndex] = useState(0)
  const [autoplay, setAutoplay] = useState(true)
  const videoRef = useRef<HTMLVideoElement | null>(null)

  const safeIndex = playlist.length === 0 ? 0 : Math.min(currentIndex, playlist.length - 1)
  const currentSlide = playlist[safeIndex] ?? null

  useEffect(() => {
    if (!open || !currentSlide || currentSlide.mediaType !== 'video') return
    const videoEl = videoRef.current
    if (!videoEl) return
    if (autoplay) {
      const playPromise = videoEl.play?.()
      if (playPromise && typeof playPromise.catch === 'function') {
        playPromise.catch(() => {})
      }
    } else {
      videoEl.pause?.()
    }
  }, [autoplay, currentSlide, open])

  useEffect(() => {
    if (!open) return
    // eslint-disable-next-line @eslint-react/hooks-extra/no-direct-set-state-in-use-effect
    setCurrentIndex(0)
    // eslint-disable-next-line @eslint-react/hooks-extra/no-direct-set-state-in-use-effect
    setAutoplay(true)
  }, [open])

  useEffect(() => {
    if (!open || !autoplay || !currentSlide) return
    if (currentSlide.mediaType === 'video') return
    if (safeIndex >= playlist.length - 1) return

    const durationMs = currentSlide.mediaType === 'image' ? currentSlide.imageDurationMs : 2000
    const timer = setTimeout(() => {
      setCurrentIndex((prev) => nextSlideIndex(prev, playlist.length))
    }, durationMs)
    return () => clearTimeout(timer)
  }, [autoplay, currentSlide, open, playlist.length, safeIndex])

  const handleVideoEnded = () => {
    if (!autoplay) return
    if (safeIndex < playlist.length - 1) {
      setCurrentIndex((prev) => nextSlideIndex(prev, playlist.length))
    } else {
      setAutoplay(false)
    }
  }

  return (
    <Modal
      centered
      footer={null}
      open={open}
      title={projectName ? `预览成片 · ${projectName}` : '预览成片'}
      width={820}
      onCancel={onClose}
    >
      {playlist.length === 0 || !currentSlide ? (
        <div className="flex flex-col items-center justify-center py-12 text-slate-400">
          <Film className="mb-3 size-10" />
          <p className="text-sm">当前项目暂无可预览的分镜</p>
        </div>
      ) : (
        <div className="space-y-4">
          <div className="relative flex aspect-video items-center justify-center overflow-hidden rounded-xl bg-slate-950">
            {currentSlide.mediaType === 'video' && currentSlide.mediaUrl ? (
              <video
                autoPlay={autoplay}
                className="size-full object-contain"
                controls
                key={`video-${currentSlide.shotId}-${currentSlide.mediaUrl}`}
                playsInline
                poster={currentSlide.posterUrl ?? undefined}
                preload="metadata"
                ref={videoRef}
                src={currentSlide.mediaUrl}
                onEnded={handleVideoEnded}
              />
            ) : currentSlide.mediaType === 'image' && currentSlide.mediaUrl ? (
              <img
                alt={`分镜 #${currentSlide.shotNo}`}
                className="size-full object-contain"
                src={currentSlide.mediaUrl}
              />
            ) : (
              <div className="text-center text-slate-400">
                <Film className="mx-auto mb-2 size-10" />
                <p className="text-sm">分镜 #{currentSlide.shotNo} 尚未生成画面或视频</p>
              </div>
            )}

            <div className="absolute left-3 top-3 flex items-center gap-2">
              <span className="rounded-md bg-slate-900/80 px-2.5 py-1 text-xs font-medium text-white">
                分镜 #{currentSlide.shotNo} · {currentSlide.mediaType === 'video' ? '视频' : currentSlide.mediaType === 'image' ? '画面（3秒）' : '待生成'}
              </span>
              {currentSlide.isPreset ? (
                <span className="rounded-md bg-amber-500/90 px-2.5 py-1 text-xs font-medium text-white">
                  预生成/历史结果
                </span>
              ) : null}
            </div>
          </div>

          <div
            aria-label="分镜进度条"
            className="flex items-center gap-1.5"
            role="tablist"
          >
            {playlist.map((slide, index) => {
              const active = index === safeIndex
              const completed = index < safeIndex
              return (
                <button
                  aria-selected={active}
                  className={`flex-1 rounded-md px-2 py-1.5 text-xs font-medium transition-colors ${
                    active
                      ? 'bg-sky-600 text-white'
                      : completed
                        ? 'bg-sky-100 text-sky-800 hover:bg-sky-200'
                        : 'bg-slate-100 text-slate-600 hover:bg-slate-200'
                  }`}
                  key={slide.shotId}
                  role="tab"
                  type="button"
                  onClick={() => setCurrentIndex(index)}
                >
                  #{slide.shotNo}
                </button>
              )
            })}
          </div>

          <div className="rounded-lg border border-slate-200 bg-slate-50 px-3 py-2 text-xs leading-5 text-slate-700">
            <p className="line-clamp-3 whitespace-pre-wrap">{currentSlide.scriptText || '暂无分镜描述'}</p>
          </div>

          <div className="flex items-center justify-between">
            <span className="text-xs text-slate-500">
              第 {safeIndex + 1} / {playlist.length} 镜
            </span>
            <div className="flex items-center gap-2">
              <Button
                disabled={safeIndex <= 0}
                icon={ChevronLeft}
                size="small"
                onClick={() => setCurrentIndex((prev) => prevSlideIndex(prev, playlist.length))}
              >
                上一镜
              </Button>
              <Button
                icon={autoplay ? Pause : Play}
                size="small"
                type="primary"
                onClick={() => setAutoplay((prev) => !prev)}
              >
                {autoplay ? '暂停连播' : '自动连播'}
              </Button>
              <Button
                disabled={safeIndex >= playlist.length - 1}
                icon={ChevronRight}
                size="small"
                onClick={() => setCurrentIndex((prev) => nextSlideIndex(prev, playlist.length))}
              >
                下一镜
              </Button>
            </div>
          </div>
        </div>
      )}
    </Modal>
  )
}
