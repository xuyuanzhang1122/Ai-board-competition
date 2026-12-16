package com.ym.ai_story_studio_server.provider;

import com.ym.ai_story_studio_server.common.ResultCode;
import com.ym.ai_story_studio_server.conversation.AgnesMediaClient;
import com.ym.ai_story_studio_server.conversation.GuideMediaProvider;
import com.ym.ai_story_studio_server.conversation.MediaProviderException;
import com.ym.ai_story_studio_server.conversation.ZhipuMediaClient;
import com.ym.ai_story_studio_server.exception.BusinessException;
import com.ym.ai_story_studio_server.service.StorageService;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Agnes AI (primary) + Zhipu (fallback) implementation of {@link ImageGenerationProvider}
 * and {@link VideoGenerationProvider} for the storyboard editor.
 *
 * <p>Keys come from AGNES_API_KEY / ZHIPU_API_KEY and never leave the underlying clients.
 * Video submission is non-blocking: {@link #createVideo} records a local tracking row in
 * {@code editor_video_tasks} and returns PENDING immediately; {@link #queryTaskStatus}
 * drives submission retries (503 video_queue_full / 429 / 5xx / network), polling
 * (>=10s apart, ~15 min deadline), and fallback to Zhipu on terminal Agnes failure.
 */
@Component
@Primary
public class AgnesZhipuMediaProvider implements ImageGenerationProvider, VideoGenerationProvider {
    private static final Logger log = LoggerFactory.getLogger(AgnesZhipuMediaProvider.class);

    static final Duration VIDEO_DEADLINE = Duration.ofMinutes(15);
    static final Duration FALLBACK_VIDEO_DEADLINE = Duration.ofMinutes(10);
    static final Duration MIN_POLL_INTERVAL = Duration.ofSeconds(10);
    static final Duration MAX_RETRY_BACKOFF = Duration.ofSeconds(60);

    private static final Set<String> SUPPORTED_RATIOS = Set.of(
            "16:9", "9:16", "1:1", "4:3", "3:4", "21:9", "3:2", "2:3", "2:1", "1:2"
    );

    public interface ContentDownloader {
        VideoContentResult download(String url);
    }

    private final JdbcTemplate db;
    private final StorageService storage;
    private final AgnesMediaClient agnes;
    private final ZhipuMediaClient zhipu;
    private final ContentDownloader downloader;
    private final Clock clock;

    @Autowired
    public AgnesZhipuMediaProvider(JdbcTemplate db,
                                   StorageService storage,
                                   @Value("${AGNES_API_KEY:}") String agnesKey,
                                   @Value("${ZHIPU_API_KEY:}") String zhipuKey) {
        this(db, storage, AgnesMediaClient.live(agnesKey), ZhipuMediaClient.live(zhipuKey),
                defaultDownloader(), Clock.systemUTC());
    }

    AgnesZhipuMediaProvider(JdbcTemplate db,
                            StorageService storage,
                            AgnesMediaClient agnes,
                            ZhipuMediaClient zhipu,
                            ContentDownloader downloader,
                            Clock clock) {
        this.db = db;
        this.storage = storage;
        this.agnes = agnes;
        this.zhipu = zhipu;
        this.downloader = downloader == null ? defaultDownloader() : downloader;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    // ==================== ImageGenerationProvider ====================

    @Override
    public String validateImageConfiguration(String model, String aspectRatio) {
        String resolvedModel = resolveImageModel(model);
        if (!VerifiedMediaModels.isImageModel(resolvedModel)) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "不支持的图片模型: " + resolvedModel);
        }
        String ratio = (aspectRatio == null || aspectRatio.isBlank()) ? "16:9" : aspectRatio.trim();
        if (!SUPPORTED_RATIOS.contains(ratio)) {
            return "16:9";
        }
        return ratio;
    }

    @Override
    public boolean supportsAsyncImageTask(String model) {
        return false;
    }

    @Override
    public ImageGenerationResult generateImage(String prompt, String model, String aspectRatio,
                                               List<String> references, String quality,
                                               String outputFormat, String background, Integer count) {
        String resolvedModel = resolveImageModel(model);
        String resolvedRatio = validateImageConfiguration(resolvedModel, aspectRatio);
        String effectivePrompt = appendReferenceHint(prompt, references);
        boolean zhipuOnly = VerifiedMediaModels.ZHIPU_IMAGE.equals(resolvedModel);

        List<String> failures = new ArrayList<>();

        if (!zhipuOnly) {
            if (agnes != null && agnes.configured()) {
                try {
                    String url = agnes.generateImage(effectivePrompt, resolvedRatio);
                    return new ImageGenerationResult(
                            List.of(new ImageGenerationResult.ImageData(url, null)),
                            VerifiedMediaModels.AGNES_IMAGE);
                } catch (RuntimeException error) {
                    String reason = AgnesMediaClient.DISPLAY_NAME + " 生图失败：" + safe(error.getMessage());
                    log.warn("{} (将尝试备用通道)", reason);
                    failures.add(reason);
                }
            } else {
                failures.add(AgnesMediaClient.DISPLAY_NAME + " 密钥未配置");
            }
        }

        if (zhipu != null && zhipu.configured()) {
            try {
                String url = zhipu.generateImage(effectivePrompt, resolvedRatio);
                return new ImageGenerationResult(
                        List.of(new ImageGenerationResult.ImageData(url, null)),
                        VerifiedMediaModels.ZHIPU_IMAGE);
            } catch (RuntimeException error) {
                String reason = ZhipuMediaClient.DISPLAY_NAME + " 生图失败：" + safe(error.getMessage());
                log.warn(reason);
                failures.add(reason);
            }
        } else {
            failures.add(ZhipuMediaClient.DISPLAY_NAME + " 密钥未配置");
        }

        String combined = String.join("；", failures);
        ResultCode code = (agnes == null || !agnes.configured()) && (zhipu == null || !zhipu.configured())
                ? ResultCode.CONFIG_ERROR : ResultCode.AI_SERVICE_ERROR;
        throw new BusinessException(code, combined);
    }

    @Override
    public ImageTaskResult submitImageTask(String prompt, String model, String aspectRatio, List<String> references) {
        throw new BusinessException(ResultCode.PARAM_INVALID, "当前图片模型使用同步生成模式");
    }

    @Override
    public ImageTaskResult queryImageTask(String taskId) {
        throw new BusinessException(ResultCode.PARAM_INVALID, "当前图片模型使用同步生成模式");
    }

    @Override
    public String uploadReferenceImage(byte[] content, String fileName, String contentType) {
        if (storage == null) {
            throw new BusinessException(ResultCode.CONFIG_ERROR, "存储服务未配置");
        }
        String ct = (contentType == null || contentType.isBlank()) ? "image/png" : contentType;
        String name = (fileName == null || fileName.isBlank()) ? "ref.png" : fileName;
        return storage.uploadAsset(new ByteArrayInputStream(content), name, ct);
    }

    // ==================== VideoGenerationProvider ====================

    @Override
    public void validateVideoModel(String model) {
        String resolved = resolveVideoModel(model);
        if (!VerifiedMediaModels.isVideoModel(resolved)) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "不支持的视频模型: " + resolved);
        }
    }

    @Override
    public int resolveVideoDuration(String model, Integer duration) {
        validateVideoModel(model);
        if (duration == null) return 5;
        return duration >= 8 ? 10 : 5;
    }

    @Override
    public boolean supportsMultipleReferenceImages(String model) {
        validateVideoModel(model);
        // Editor video requests attach bound scene/shot/character references; Agnes/Zhipu
        // text-to-video uses the rendered prompt cleanly without rejecting multi-ref shots.
        return true;
    }

    @Override
    public VideoTaskResult createVideo(String prompt, String model, String aspectRatio,
                                       Integer seconds, String size, List<String> references) {
        String resolvedModel = resolveVideoModel(model);
        validateVideoModel(resolvedModel);
        int resolvedDuration = resolveVideoDuration(resolvedModel, seconds);
        String resolvedRatio = resolveVideoRatio(aspectRatio, size);
        String effectivePrompt = appendReferenceHint(prompt, references);

        boolean zhipuOnly = VerifiedMediaModels.ZHIPU_VIDEO.equals(resolvedModel);
        String initialProvider;
        boolean allowFallback;
        Duration deadline;

        if (zhipuOnly) {
            if (zhipu == null || !zhipu.configured()) {
                throw new BusinessException(ResultCode.CONFIG_ERROR, "智谱密钥未配置，无法生成视频");
            }
            initialProvider = ZhipuMediaClient.ID;
            allowFallback = false;
            deadline = FALLBACK_VIDEO_DEADLINE;
        } else if (agnes != null && agnes.configured()) {
            initialProvider = AgnesMediaClient.ID;
            allowFallback = zhipu != null && zhipu.configured();
            deadline = VIDEO_DEADLINE;
        } else if (zhipu != null && zhipu.configured()) {
            initialProvider = ZhipuMediaClient.ID;
            allowFallback = false;
            deadline = FALLBACK_VIDEO_DEADLINE;
        } else {
            throw new BusinessException(ResultCode.CONFIG_ERROR, "Agnes AI 与智谱密钥均未配置，无法生成视频");
        }

        String localTaskId = "ev_" + UUID.randomUUID().toString().replace("-", "");
        Instant now = clock.instant();
        db.update("""
                INSERT INTO editor_video_tasks(
                    task_id, requested_model, current_provider, allow_fallback,
                    prompt, aspect_ratio, duration_seconds, provider_task_id,
                    status, attempts, next_attempt_at, deadline_at, video_url, last_error
                ) VALUES(?,?,?,?,?,?,?,NULL,'SUBMITTING',0,?,?,NULL,NULL)
                """,
                localTaskId, resolvedModel, initialProvider, allowFallback ? 1 : 0,
                effectivePrompt, resolvedRatio, resolvedDuration,
                Timestamp.from(now), Timestamp.from(now.plus(deadline)));

        return new VideoTaskResult(localTaskId, "pending", 10, null, null);
    }

    @Override
    public VideoTaskResult queryTaskStatus(String taskId) {
        if (taskId == null || taskId.isBlank()) {
            return new VideoTaskResult(taskId, "failed", 100, null, "视频任务编号为空");
        }
        var rows = db.queryForList("""
                SELECT task_id, requested_model, current_provider, allow_fallback,
                       prompt, aspect_ratio, duration_seconds, provider_task_id,
                       status, attempts, next_attempt_at, deadline_at, video_url, last_error
                FROM editor_video_tasks WHERE task_id=?
                """, taskId);
        if (rows.isEmpty()) {
            return new VideoTaskResult(taskId, "failed", 100, null, "未找到视频任务记录: " + taskId);
        }
        Map<String, Object> row = rows.get(0);
        String status = str(row.get("status"));
        String videoUrl = str(row.get("video_url"));
        String lastError = str(row.get("last_error"));

        if ("SUCCEEDED".equals(status)) {
            return new VideoTaskResult(taskId, "succeeded", 100, videoUrl, null);
        }
        if ("FAILED".equals(status)) {
            return new VideoTaskResult(taskId, "failed", 100, null,
                    lastError == null || lastError.isBlank() ? "视频生成失败" : lastError);
        }

        Instant now = clock.instant();
        String providerId = str(row.get("current_provider"));
        boolean allowFallback = toInt(row.get("allow_fallback")) == 1;
        Instant nextAttemptAt = toInstant(row.get("next_attempt_at"));
        Instant deadlineAt = toInstant(row.get("deadline_at"));
        int attempts = toInt(row.get("attempts"));

        if (deadlineAt != null && !now.isBefore(deadlineAt)) {
            String timeoutReason = providerDisplay(providerId) + " 视频生成超时"
                    + (lastError != null && !lastError.isBlank() ? "（" + lastError + "）" : "");
            if (switchToZhipuFallback(taskId, providerId, allowFallback, now, timeoutReason)) {
                return new VideoTaskResult(taskId, "pending", 15, null, null);
            }
            return markFailed(taskId, timeoutReason);
        }

        if (nextAttemptAt != null && now.isBefore(nextAttemptAt)) {
            boolean submitting = "SUBMITTING".equals(status);
            return new VideoTaskResult(taskId, submitting ? "pending" : "processing", submitting ? 15 : 50, null, null);
        }

        if ("SUBMITTING".equals(status)) {
            String prompt = str(row.get("prompt"));
            String aspectRatio = str(row.get("aspect_ratio"));
            int duration = toInt(row.get("duration_seconds"));
            return handleSubmit(taskId, providerId, allowFallback, prompt, aspectRatio, duration, attempts, deadlineAt, lastError, now);
        }

        String providerTaskId = str(row.get("provider_task_id"));
        return handlePoll(taskId, providerId, allowFallback, providerTaskId, attempts, deadlineAt, lastError, now);
    }

    @Override
    public VideoContentResult downloadVideoContent(VideoTaskResult task) {
        if (task == null || !isRemoteHttpUrl(task.resolvedVideoUrl())) {
            throw new BusinessException(ResultCode.AI_SERVICE_ERROR, "视频结果缺少可用的下载地址");
        }
        return downloader.download(task.resolvedVideoUrl());
    }

    // ==================== Video State Machine Helpers ====================

    private VideoTaskResult handleSubmit(String taskId, String providerId, boolean allowFallback,
                                         String prompt, String aspectRatio, int duration,
                                         int attempts, Instant deadlineAt, String lastError, Instant now) {
        try {
            String providerTaskId;
            if (AgnesMediaClient.ID.equalsIgnoreCase(providerId)) {
                if (agnes == null || !agnes.configured()) {
                    String reason = AgnesMediaClient.DISPLAY_NAME + " 密钥未配置";
                    if (switchToZhipuFallback(taskId, providerId, allowFallback, now, combineErrors(lastError, reason))) {
                        return new VideoTaskResult(taskId, "pending", 15, null, null);
                    }
                    return markFailed(taskId, combineErrors(lastError, reason));
                }
                providerTaskId = agnes.submitVideo(prompt, aspectRatio, duration);
            } else {
                if (zhipu == null || !zhipu.configured()) {
                    return markFailed(taskId, combineErrors(lastError, ZhipuMediaClient.DISPLAY_NAME + " 密钥未配置"));
                }
                providerTaskId = zhipu.submitVideo(prompt, aspectRatio);
            }

            Instant nextPoll = now.plus(MIN_POLL_INTERVAL);
            db.update("""
                    UPDATE editor_video_tasks
                    SET status='PENDING', provider_task_id=?, attempts=0, next_attempt_at=?, last_error=NULL
                    WHERE task_id=?
                    """, providerTaskId, Timestamp.from(nextPoll), taskId);
            return new VideoTaskResult(taskId, "processing", 30, null, null);
        } catch (RuntimeException error) {
            String reason = providerDisplay(providerId) + " 视频提交失败：" + safe(error.getMessage());
            if (isTransient(error)) {
                int nextAttempts = attempts + 1;
                Instant nextTry = now.plus(retryBackoff(nextAttempts));
                if (deadlineAt != null && !nextTry.isBefore(deadlineAt)) {
                    String combined = combineErrors(lastError, reason);
                    if (switchToZhipuFallback(taskId, providerId, allowFallback, now, combined)) {
                        return new VideoTaskResult(taskId, "pending", 15, null, null);
                    }
                    return markFailed(taskId, combined);
                }
                db.update("""
                        UPDATE editor_video_tasks
                        SET attempts=?, next_attempt_at=?, last_error=?
                        WHERE task_id=?
                        """, nextAttempts, Timestamp.from(nextTry), clip(reason, 480), taskId);
                return new VideoTaskResult(taskId, "pending", 15, null, null);
            }
            String combined = combineErrors(lastError, reason);
            if (switchToZhipuFallback(taskId, providerId, allowFallback, now, combined)) {
                return new VideoTaskResult(taskId, "pending", 15, null, null);
            }
            return markFailed(taskId, combined);
        }
    }

    private VideoTaskResult handlePoll(String taskId, String providerId, boolean allowFallback,
                                       String providerTaskId, int attempts, Instant deadlineAt,
                                       String lastError, Instant now) {
        if (providerTaskId == null || providerTaskId.isBlank()) {
            return markFailed(taskId, providerDisplay(providerId) + " 视频任务缺少上游任务编号");
        }
        GuideMediaProvider provider = AgnesMediaClient.ID.equalsIgnoreCase(providerId) ? agnes : zhipu;
        if (provider == null || !provider.configured()) {
            String reason = providerDisplay(providerId) + " 密钥未配置";
            if (switchToZhipuFallback(taskId, providerId, allowFallback, now, combineErrors(lastError, reason))) {
                return new VideoTaskResult(taskId, "pending", 15, null, null);
            }
            return markFailed(taskId, combineErrors(lastError, reason));
        }

        try {
            GuideMediaProvider.PollResult poll = provider.pollVideo(providerTaskId);
            if ("SUCCEEDED".equals(poll.status())) {
                if (!isRemoteHttpUrl(poll.url())) {
                    String reason = provider.displayName() + " 返回成功但未提供有效的视频地址";
                    String combined = combineErrors(lastError, reason);
                    if (switchToZhipuFallback(taskId, providerId, allowFallback, now, combined)) {
                        return new VideoTaskResult(taskId, "pending", 15, null, null);
                    }
                    return markFailed(taskId, combined);
                }
                db.update("UPDATE editor_video_tasks SET status='SUCCEEDED', video_url=?, last_error=NULL WHERE task_id=?",
                        poll.url(), taskId);
                return new VideoTaskResult(taskId, "succeeded", 100, poll.url(), null);
            }
            if ("FAILED".equals(poll.status())) {
                String reason = provider.displayName() + " 视频生成失败：" + safe(poll.error());
                String combined = combineErrors(lastError, reason);
                if (switchToZhipuFallback(taskId, providerId, allowFallback, now, combined)) {
                    return new VideoTaskResult(taskId, "pending", 15, null, null);
                }
                return markFailed(taskId, combined);
            }
            Instant nextPoll = now.plus(MIN_POLL_INTERVAL);
            db.update("UPDATE editor_video_tasks SET next_attempt_at=? WHERE task_id=?",
                    Timestamp.from(nextPoll), taskId);
            return new VideoTaskResult(taskId, "processing", 50, null, null);
        } catch (RuntimeException error) {
            String reason = "查询" + provider.displayName() + "视频状态失败：" + safe(error.getMessage());
            if (isTransient(error)) {
                int nextAttempts = attempts + 1;
                Instant nextTry = now.plus(retryBackoff(nextAttempts));
                if (deadlineAt != null && !nextTry.isBefore(deadlineAt)) {
                    String combined = combineErrors(lastError, reason);
                    if (switchToZhipuFallback(taskId, providerId, allowFallback, now, combined)) {
                        return new VideoTaskResult(taskId, "pending", 15, null, null);
                    }
                    return markFailed(taskId, combined);
                }
                db.update("""
                        UPDATE editor_video_tasks
                        SET attempts=?, next_attempt_at=?, last_error=?
                        WHERE task_id=?
                        """, nextAttempts, Timestamp.from(nextTry), clip(reason, 480), taskId);
                return new VideoTaskResult(taskId, "processing", 50, null, null);
            }
            String combined = combineErrors(lastError, reason);
            if (switchToZhipuFallback(taskId, providerId, allowFallback, now, combined)) {
                return new VideoTaskResult(taskId, "pending", 15, null, null);
            }
            return markFailed(taskId, combined);
        }
    }

    private boolean switchToZhipuFallback(String taskId, String currentProviderId, boolean allowFallback,
                                          Instant now, String reason) {
        if (!allowFallback || !AgnesMediaClient.ID.equalsIgnoreCase(currentProviderId)
                || zhipu == null || !zhipu.configured()) {
            return false;
        }
        log.warn("Agnes video task {} switching to Zhipu fallback: {}", taskId, reason);
        db.update("""
                UPDATE editor_video_tasks
                SET current_provider=?, allow_fallback=0, provider_task_id=NULL,
                    status='SUBMITTING', attempts=0, next_attempt_at=?, deadline_at=?, last_error=?
                WHERE task_id=?
                """,
                ZhipuMediaClient.ID,
                Timestamp.from(now),
                Timestamp.from(now.plus(FALLBACK_VIDEO_DEADLINE)),
                clip(reason, 480),
                taskId);
        return true;
    }

    private VideoTaskResult markFailed(String taskId, String reason) {
        String finalReason = (reason == null || reason.isBlank()) ? "视频生成失败" : clip(reason, 480);
        db.update("UPDATE editor_video_tasks SET status='FAILED', last_error=? WHERE task_id=?",
                finalReason, taskId);
        return new VideoTaskResult(taskId, "failed", 100, null, finalReason);
    }

    // ==================== Utility Helpers ====================

    private static String resolveImageModel(String model) {
        return (model == null || model.isBlank()) ? VerifiedMediaModels.AGNES_IMAGE : model.trim();
    }

    private static String resolveVideoModel(String model) {
        return (model == null || model.isBlank()) ? VerifiedMediaModels.AGNES_VIDEO : model.trim();
    }

    private static String resolveVideoRatio(String aspectRatio, String size) {
        if (aspectRatio != null && !aspectRatio.isBlank()) {
            return aspectRatio.trim();
        }
        if (size != null) {
            if (size.contains("720x1280") || size.contains("480x854") || size.contains("1024x1792")) {
                return "9:16";
            }
            if (size.contains("480x480") || size.contains("1024x1024")) {
                return "1:1";
            }
        }
        return "16:9";
    }

    private static String appendReferenceHint(String prompt, List<String> references) {
        String base = prompt == null ? "" : prompt.trim();
        if (references != null && !references.isEmpty() && !base.contains("保持视觉风格一致")) {
            return base + "\n（参考已选场景与角色设定，保持视觉风格一致）";
        }
        return base;
    }

    private static Duration retryBackoff(int attempts) {
        long seconds = Math.min(MAX_RETRY_BACKOFF.toSeconds(), Math.max(MIN_POLL_INTERVAL.toSeconds(), 10L * attempts));
        return Duration.ofSeconds(seconds);
    }

    private static boolean isTransient(Throwable error) {
        if (error instanceof MediaProviderException mpe) {
            return mpe.isTransient();
        }
        String msg = error.getMessage();
        if (msg == null) return false;
        String lower = msg.toLowerCase(Locale.ROOT);
        return lower.contains("429") || lower.contains("503") || lower.contains("502")
                || lower.contains("504") || lower.contains("500")
                || lower.contains("video_queue_full") || lower.contains("timeout")
                || lower.contains("timed out") || lower.contains("无法连接");
    }

    private static String providerDisplay(String id) {
        if (AgnesMediaClient.ID.equalsIgnoreCase(id)) return AgnesMediaClient.DISPLAY_NAME;
        if (ZhipuMediaClient.ID.equalsIgnoreCase(id)) return ZhipuMediaClient.DISPLAY_NAME;
        return id == null ? "未知服务" : id;
    }

    private static boolean isRemoteHttpUrl(String url) {
        return url != null && (url.startsWith("https://") || url.startsWith("http://"));
    }

    private static String combineErrors(String previous, String current) {
        if (previous == null || previous.isBlank()) return current;
        if (current == null || current.isBlank() || previous.contains(current)) return previous;
        return previous + "；" + current;
    }

    private static String safe(String message) {
        if (message == null || message.isBlank()) return "没有更多说明";
        String text = message.replaceAll("(?i)bearer\\s+\\S+", "密钥已隐藏");
        return text.length() > 180 ? text.substring(0, 180) : text;
    }

    private static String clip(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static int toInt(Object value) {
        if (value instanceof Number n) return n.intValue();
        if (value instanceof Boolean b) return b ? 1 : 0;
        return 0;
    }

    private static Instant toInstant(Object value) {
        if (value == null) return null;
        if (value instanceof Timestamp ts) return ts.toInstant();
        if (value instanceof java.time.LocalDateTime ldt) return ldt.atZone(java.time.ZoneId.systemDefault()).toInstant();
        if (value instanceof Instant instant) return instant;
        return null;
    }

    private static ContentDownloader defaultDownloader() {
        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        return url -> {
            try {
                HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(120))
                        .GET()
                        .build();
                HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    throw new BusinessException(ResultCode.AI_SERVICE_ERROR, "下载远端视频返回 HTTP " + response.statusCode());
                }
                String ct = response.headers().firstValue("Content-Type")
                        .map(v -> v.split(";")[0].trim())
                        .filter(v -> !v.isBlank())
                        .orElse("video/mp4");
                return new VideoContentResult(response.body(), ct);
            } catch (BusinessException e) {
                throw e;
            } catch (Exception e) {
                throw new BusinessException(ResultCode.AI_SERVICE_ERROR, "下载远端视频失败: " + safe(e.getMessage()), e);
            }
        };
    }
}
