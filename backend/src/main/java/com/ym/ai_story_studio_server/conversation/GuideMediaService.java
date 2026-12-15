package com.ym.ai_story_studio_server.conversation;

import com.ym.ai_story_studio_server.config.StorageProperties;
import com.ym.ai_story_studio_server.conversation.ConversationStudio.Handled;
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
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Guided image and video service.
 * Agnes AI is the primary provider, Zhipu is the fallback.
 * Missing keys or failed calls never become fake successes.
 */
@Service
public class GuideMediaService {
    private static final Logger log = LoggerFactory.getLogger(GuideMediaService.class);

    static final Duration VIDEO_DEADLINE = Duration.ofMinutes(15);
    static final Duration FALLBACK_VIDEO_DEADLINE = Duration.ofMinutes(10);
    static final Duration IMAGE_DEADLINE = Duration.ofMinutes(3);
    static final Duration MIN_POLL_INTERVAL = Duration.ofSeconds(10);
    static final Duration MAX_RETRY_BACKOFF = Duration.ofSeconds(60);

    public interface MediaDownloader {
        Downloaded download(String url);
    }

    public record Downloaded(byte[] bytes, String contentType) {}

    private final JdbcTemplate db;
    private final ConversationStudio studio;
    private final GuideMediaProvider agnes;
    private final GuideMediaProvider zhipu;
    private final StorageService storage;
    private final MediaDownloader downloader;
    private final String localUrlPrefix;
    private final Clock clock;
    private final Set<Long> inFlight = ConcurrentHashMap.newKeySet();

    @Autowired
    public GuideMediaService(JdbcTemplate db, ConversationStudio studio, StorageService storage,
                             StorageProperties storageProperties,
                             @Value("${AGNES_API_KEY:}") String agnesKey,
                             @Value("${ZHIPU_API_KEY:}") String zhipuKey) {
        this(db, studio, AgnesMediaClient.live(agnesKey), ZhipuMediaClient.live(zhipuKey),
                storage, defaultDownloader(), resolvePrefix(storageProperties), Clock.systemUTC());
    }

    GuideMediaService(JdbcTemplate db, ConversationStudio studio, ZhipuMediaClient zhipu) {
        this(db, studio, AgnesMediaClient.live(""), zhipu, null, null, "/uploads", Clock.systemUTC());
    }

    GuideMediaService(JdbcTemplate db, ConversationStudio studio,
                      GuideMediaProvider agnes, GuideMediaProvider zhipu) {
        this(db, studio, agnes, zhipu, null, null, "/uploads", Clock.systemUTC());
    }

    GuideMediaService(JdbcTemplate db, ConversationStudio studio,
                      GuideMediaProvider agnes, GuideMediaProvider zhipu,
                      StorageService storage, MediaDownloader downloader,
                      String localUrlPrefix, Clock clock) {
        this.db = db;
        this.studio = studio;
        this.agnes = agnes;
        this.zhipu = zhipu;
        this.storage = storage;
        this.downloader = downloader;
        this.localUrlPrefix = normalizePrefix(localUrlPrefix);
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    /**
     * Fast DB-only preparation called inside ToolboxChatService's transaction.
     * Never performs external HTTP calls while holding a DB transaction or row lock.
     */
    public Handled prepare(long sessionId, GuideStep step) {
        String topic = studio.topicId(sessionId);
        if (topic == null) return text("请先点选一个已准备的标题，再生成它的画面或短视频。");
        boolean video = "video".equals(step.kind());
        GuideMediaProvider primary = primaryProvider();
        if (primary == null) {
            return fallback(topic, video, "Agnes 与智谱密钥都未配置，没有发起在线生成。");
        }
        if (!video) {
            return media("正在调用" + primary.displayName() + "生成这个标题的画面。模型 "
                    + primary.imageModel() + "（" + primary.displayName() + "）。",
                    "IMAGE", null, "PENDING", null);
        }
        return media("正在向" + primary.displayName() + "提交这个标题的短视频。模型 "
                + primary.videoModel() + "（" + primary.displayName() + "）。完成后才会显示成片。",
                "VIDEO", null, "PENDING", null);
    }

    /**
     * Enqueue a media task row inside the transaction after the assistant PENDING message is inserted.
     */
    public void enqueueTask(long messageId, long sessionId, String topicId, String kind) {
        GuideMediaProvider primary = primaryProvider();
        if (primary == null || topicId == null || topicId.isBlank()) return;
        boolean video = "VIDEO".equalsIgnoreCase(kind);
        Instant now = clock.instant();
        String status = video ? "SUBMITTING" : "RUNNING";
        Instant deadline = now.plus(video ? VIDEO_DEADLINE : IMAGE_DEADLINE);
        db.update("""
                INSERT INTO guide_media_tasks(message_id,session_id,topic_id,kind,provider,provider_task_id,status,attempts,next_attempt_at,deadline_at,last_error)
                VALUES(?,?,?,?,?,NULL,?,0,?,?,NULL)
                """,
                messageId, sessionId, topicId, video ? "VIDEO" : "IMAGE", primary.id(),
                status, Timestamp.from(now), Timestamp.from(deadline));
    }

    /**
     * Execute an image generation task OUTSIDE any DB transaction / row lock.
     */
    public void executeImageTask(long messageId) {
        if (!inFlight.add(messageId)) return;
        try {
            var rows = db.queryForList("SELECT topic_id, status FROM guide_media_tasks WHERE message_id=?", messageId);
            if (rows.isEmpty()) return;
            String taskStatus = String.valueOf(rows.get(0).get("status"));
            if (!"RUNNING".equals(taskStatus) && !"SUBMITTING".equals(taskStatus)) return;
            if (!isMessageActive(messageId)) {
                markTaskCancelled(messageId);
                return;
            }
            String topic = String.valueOf(rows.get(0).get("topic_id"));
            ImageOutcome outcome = generateImageWithFallback(topic);
            if (!isMessageActive(messageId)) {
                markTaskCancelled(messageId);
                return;
            }
            if (outcome.succeeded()) {
                CachedUrl cached = cacheLocally(outcome.url(), topic, false);
                String caption = imageCaption(outcome.provider(), cached.cacheFailed());
                db.update("UPDATE toolbox_chat_messages SET status='SUCCEEDED', type='IMAGE', content=?, result_url=? WHERE id=? AND status IN ('PENDING','RUNNING')",
                        caption, cached.url(), messageId);
                db.update("UPDATE guide_media_tasks SET status='SUCCEEDED', provider=?, last_error=NULL WHERE message_id=? AND status!='CANCELLED'",
                        outcome.provider().id(), messageId);
            } else {
                failTask(messageId, topic, false, outcome.errorReason());
            }
        } finally {
            inFlight.remove(messageId);
        }
    }

    /**
     * Synchronous helper for direct invocations and unit tests.
     */
    public Handled respond(long sessionId, GuideStep step) {
        String topic = studio.topicId(sessionId);
        if (topic == null) return text("请先点选一个已准备的标题，再生成它的画面或短视频。");
        boolean video = "video".equals(step.kind());
        GuideMediaProvider primary = primaryProvider();
        if (primary == null) {
            return fallback(topic, video, "Agnes 与智谱密钥都未配置，没有发起在线生成。");
        }
        if (!video) {
            ImageOutcome outcome = generateImageWithFallback(topic);
            if (outcome.succeeded()) {
                CachedUrl cached = cacheLocally(outcome.url(), topic, false);
                return media(imageCaption(outcome.provider(), cached.cacheFailed()), "IMAGE", cached.url(), "SUCCEEDED", null);
            }
            return fallback(topic, false, outcome.errorReason());
        }
        return submitVideoImmediate(topic);
    }

    public void remember(long messageId, long sessionId, String topicId, String kind, String taskId) {
        if (taskId == null || taskId.isBlank()) return;
        GuideMediaProvider primary = primaryProvider();
        String providerId = primary != null ? primary.id() : ZhipuMediaClient.ID;
        Instant now = clock.instant();
        db.update("""
                INSERT INTO guide_media_tasks(message_id,session_id,topic_id,kind,provider,provider_task_id,status,attempts,next_attempt_at,deadline_at,last_error)
                VALUES(?,?,?,?,?,?,'PENDING',0,?,?,NULL)
                """,
                messageId, sessionId, topicId, kind, providerId, taskId,
                Timestamp.from(now.plus(MIN_POLL_INTERVAL)), Timestamp.from(now.plus(VIDEO_DEADLINE)));
    }

    public void cancel(long messageId) {
        db.update("UPDATE guide_media_tasks SET status='CANCELLED' WHERE message_id=? AND status IN ('SUBMITTING','PENDING','RUNNING')", messageId);
    }

    public void synchronize() {
        var rows = db.queryForList("""
                SELECT message_id, session_id, topic_id, kind, provider, provider_task_id, status, attempts, next_attempt_at, deadline_at, last_error
                FROM guide_media_tasks
                WHERE status IN ('SUBMITTING','PENDING','RUNNING')
                """);
        Instant now = clock.instant();
        for (var row : rows) {
            long messageId = ((Number) row.get("message_id")).longValue();
            if (!inFlight.add(messageId)) continue;
            try {
                processTaskRow(row, messageId, now);
            } finally {
                inFlight.remove(messageId);
            }
        }
    }

    private void processTaskRow(Map<String, Object> row, long messageId, Instant now) {
        if (!isMessageActive(messageId)) {
            markTaskCancelled(messageId);
            return;
        }
        String kind = String.valueOf(row.get("kind"));
        String status = String.valueOf(row.get("status"));
        String topic = row.get("topic_id") == null ? null : String.valueOf(row.get("topic_id"));
        Instant nextAttemptAt = toInstant(row.get("next_attempt_at"));
        Instant deadlineAt = toInstant(row.get("deadline_at"));
        String lastError = row.get("last_error") == null ? null : String.valueOf(row.get("last_error"));

        if ("IMAGE".equals(kind)) {
            if (deadlineAt != null && !now.isBefore(deadlineAt)) {
                failTask(messageId, topic, false, combineErrors(lastError, "画面生成超时。"));
            }
            return;
        }
        if (!"VIDEO".equals(kind)) return;
        if (nextAttemptAt != null && now.isBefore(nextAttemptAt)) return;

        String providerId = row.get("provider") == null ? ZhipuMediaClient.ID : String.valueOf(row.get("provider"));
        int attempts = row.get("attempts") == null ? 0 : ((Number) row.get("attempts")).intValue();
        String taskId = row.get("provider_task_id") == null ? null : String.valueOf(row.get("provider_task_id"));
        GuideMediaProvider provider = providerById(providerId);

        if (provider == null || !provider.configured()) {
            if (switchToZhipuFallback(messageId, providerId, now, combineErrors(lastError, providerDisplay(providerId) + " 密钥未配置"))) {
                return;
            }
            failTask(messageId, topic, true, combineErrors(lastError, providerDisplay(providerId) + " 密钥未配置，无法继续生成短视频。"));
            return;
        }

        if (deadlineAt != null && !now.isBefore(deadlineAt)) {
            String timeoutMsg = provider.displayName() + " 短视频生成超时" + (lastError != null && !lastError.isBlank() ? "（" + lastError + "）" : "");
            if (switchToZhipuFallback(messageId, providerId, now, timeoutMsg)) {
                return;
            }
            failTask(messageId, topic, true, timeoutMsg + "。");
            return;
        }

        if ("SUBMITTING".equals(status)) {
            handleVideoSubmit(messageId, topic, provider, attempts, deadlineAt, lastError, now);
        } else if ("PENDING".equals(status)) {
            handleVideoPoll(messageId, topic, provider, taskId, attempts, deadlineAt, lastError, now);
        }
    }

    private void handleVideoSubmit(long messageId, String topic, GuideMediaProvider provider,
                                   int attempts, Instant deadlineAt, String lastError, Instant now) {
        String prompt = GuideTopics.visualPrompt(topic, true);
        try {
            String taskId = provider.submitVideo(prompt);
            if (!isMessageActive(messageId)) {
                markTaskCancelled(messageId);
                return;
            }
            Instant nextPoll = now.plus(MIN_POLL_INTERVAL);
            db.update("UPDATE guide_media_tasks SET status='PENDING', provider_task_id=?, attempts=0, next_attempt_at=?, last_error=NULL WHERE message_id=? AND status!='CANCELLED'",
                    taskId, Timestamp.from(nextPoll), messageId);
            db.update("UPDATE toolbox_chat_messages SET content=? WHERE id=? AND status IN ('PENDING','RUNNING')",
                    "已向" + provider.displayName() + "提交这个标题的短视频。模型 "
                            + provider.videoModel() + "（" + provider.displayName() + "）。正在生成中，完成后才会显示成片。",
                    messageId);
        } catch (RuntimeException error) {
            String reason = provider.displayName() + " 短视频提交失败：" + safe(error.getMessage());
            if (isTransient(error)) {
                int nextAttempts = attempts + 1;
                Duration backoff = retryBackoff(nextAttempts);
                Instant nextTry = now.plus(backoff);
                if (deadlineAt != null && !nextTry.isBefore(deadlineAt)) {
                    if (switchToZhipuFallback(messageId, provider.id(), now, combineErrors(lastError, reason))) return;
                    failTask(messageId, topic, true, combineErrors(lastError, reason) + "。");
                } else {
                    db.update("UPDATE guide_media_tasks SET attempts=?, next_attempt_at=?, last_error=? WHERE message_id=? AND status!='CANCELLED'",
                            nextAttempts, Timestamp.from(nextTry), clip(reason, 480), messageId);
                }
            } else {
                if (switchToZhipuFallback(messageId, provider.id(), now, combineErrors(lastError, reason))) return;
                failTask(messageId, topic, true, combineErrors(lastError, reason) + "。");
            }
        }
    }

    private void handleVideoPoll(long messageId, String topic, GuideMediaProvider provider,
                                 String taskId, int attempts, Instant deadlineAt, String lastError, Instant now) {
        if (taskId == null || taskId.isBlank()) {
            failTask(messageId, topic, true, provider.displayName() + " 视频任务缺少任务编号。");
            return;
        }
        try {
            GuideMediaProvider.PollResult poll = provider.pollVideo(taskId);
            if (!isMessageActive(messageId)) {
                markTaskCancelled(messageId);
                return;
            }
            if ("SUCCEEDED".equals(poll.status())) {
                if (!isRemoteHttpUrl(poll.url())) {
                    String reason = provider.displayName() + " 返回成功但未提供有效的视频地址";
                    if (switchToZhipuFallback(messageId, provider.id(), now, combineErrors(lastError, reason))) return;
                    failTask(messageId, topic, true, combineErrors(lastError, reason) + "。");
                    return;
                }
                CachedUrl cached = cacheLocally(poll.url(), topic, true);
                String caption = videoCaption(provider, cached.cacheFailed());
                db.update("UPDATE toolbox_chat_messages SET status='SUCCEEDED', type='VIDEO', content=?, result_url=? WHERE id=? AND status IN ('PENDING','RUNNING')",
                        caption, cached.url(), messageId);
                db.update("UPDATE guide_media_tasks SET status='SUCCEEDED', last_error=NULL WHERE message_id=? AND status!='CANCELLED'", messageId);
            } else if ("FAILED".equals(poll.status())) {
                String reason = provider.displayName() + " 短视频生成失败：" + safe(poll.error());
                if (switchToZhipuFallback(messageId, provider.id(), now, combineErrors(lastError, reason))) return;
                failTask(messageId, topic, true, combineErrors(lastError, reason) + "。");
            } else {
                // Still PENDING: enforce minimum 10s poll interval
                Instant nextPoll = now.plus(MIN_POLL_INTERVAL);
                db.update("UPDATE guide_media_tasks SET next_attempt_at=? WHERE message_id=? AND status!='CANCELLED'",
                        Timestamp.from(nextPoll), messageId);
            }
        } catch (RuntimeException error) {
            String reason = "查询" + provider.displayName() + "短视频状态失败：" + safe(error.getMessage());
            if (isTransient(error)) {
                int nextAttempts = attempts + 1;
                Duration backoff = retryBackoff(nextAttempts);
                Instant nextTry = now.plus(backoff);
                if (deadlineAt != null && !nextTry.isBefore(deadlineAt)) {
                    if (switchToZhipuFallback(messageId, provider.id(), now, combineErrors(lastError, reason))) return;
                    failTask(messageId, topic, true, combineErrors(lastError, reason) + "。");
                } else {
                    db.update("UPDATE guide_media_tasks SET attempts=?, next_attempt_at=?, last_error=? WHERE message_id=? AND status!='CANCELLED'",
                            nextAttempts, Timestamp.from(nextTry), clip(reason, 480), messageId);
                }
            } else {
                if (switchToZhipuFallback(messageId, provider.id(), now, combineErrors(lastError, reason))) return;
                failTask(messageId, topic, true, combineErrors(lastError, reason) + "。");
            }
        }
    }

    private boolean switchToZhipuFallback(long messageId, String currentProviderId, Instant now, String reason) {
        if (!AgnesMediaClient.ID.equals(currentProviderId) || zhipu == null || !zhipu.configured()) {
            return false;
        }
        Instant fallbackDeadline = now.plus(FALLBACK_VIDEO_DEADLINE);
        int updated = db.update("""
                UPDATE guide_media_tasks
                SET provider=?, provider_task_id=NULL, status='SUBMITTING', attempts=0, next_attempt_at=?, deadline_at=?, last_error=?
                WHERE message_id=? AND status!='CANCELLED'
                """,
                ZhipuMediaClient.ID, Timestamp.from(now), Timestamp.from(fallbackDeadline), clip(reason, 480), messageId);
        if (updated > 0) {
            db.update("UPDATE toolbox_chat_messages SET content=? WHERE id=? AND status IN ('PENDING','RUNNING')",
                    "Agnes AI 暂不可用，已切换至智谱继续提交短视频。模型 " + zhipu.videoModel() + "（" + zhipu.displayName() + "）。",
                    messageId);
            return true;
        }
        return false;
    }

    private ImageOutcome generateImageWithFallback(String topic) {
        String prompt = GuideTopics.visualPrompt(topic, false);
        List<String> failures = new ArrayList<>();
        for (GuideMediaProvider provider : configuredProviders()) {
            try {
                String url = provider.generateImage(prompt);
                if (!isRemoteHttpUrl(url)) {
                    failures.add(provider.displayName() + " 未返回有效的画面地址");
                    continue;
                }
                return new ImageOutcome(provider, url, null);
            } catch (RuntimeException error) {
                failures.add(provider.displayName() + " 画面生成失败：" + safe(error.getMessage()));
            }
        }
        String combined = failures.isEmpty()
                ? "Agnes 与智谱密钥都未配置，没有发起在线生成。"
                : String.join("；", failures) + "。";
        return new ImageOutcome(null, null, combined);
    }

    private Handled submitVideoImmediate(String topic) {
        String prompt = GuideTopics.visualPrompt(topic, true);
        List<String> failures = new ArrayList<>();
        for (GuideMediaProvider provider : configuredProviders()) {
            try {
                String task = provider.submitVideo(prompt);
                return media("正在向" + provider.displayName() + "提交这个标题的短视频。模型 "
                        + provider.videoModel() + "（" + provider.displayName() + "）。完成后才会显示成片。",
                        "VIDEO", null, "PENDING", task);
            } catch (RuntimeException error) {
                failures.add(provider.displayName() + " 短视频提交失败：" + safe(error.getMessage()));
            }
        }
        String combined = failures.isEmpty()
                ? "Agnes 与智谱密钥都未配置，没有发起在线生成。"
                : String.join("；", failures) + "。";
        return fallback(topic, true, combined);
    }

    private void failTask(long messageId, String topic, boolean video, String reason) {
        Handled fallback = fallback(topic, video, reason);
        if (fallback.resultUrl() != null) {
            db.update("UPDATE toolbox_chat_messages SET status='SUCCEEDED', type=?, content=?, result_url=? WHERE id=? AND status IN ('PENDING','RUNNING')",
                    fallback.assistantType(), fallback.content(), fallback.resultUrl(), messageId);
        } else {
            db.update("UPDATE toolbox_chat_messages SET status='SUCCEEDED', type='TEXT', content=?, result_url=NULL WHERE id=? AND status IN ('PENDING','RUNNING')",
                    fallback.content(), messageId);
        }
        db.update("UPDATE guide_media_tasks SET status='FAILED', last_error=? WHERE message_id=? AND status!='CANCELLED'",
                clip(reason, 480), messageId);
    }

    private Handled fallback(String topic, boolean video, String reason) {
        Preset preset = topic == null ? null : preset(topic, video ? "VIDEO" : "IMAGE");
        if (preset == null) {
            return text(reason + "也没有这个标题已保存的预生成结果，所以没有展示画面或视频。");
        }
        return media(reason + "下面展示该标题已保存的预生成/历史结果，不是这次在线调用的结果。\n" + preset.caption,
                video ? "VIDEO" : "IMAGE", preset.url, "SUCCEEDED", null);
    }

    private Preset preset(String topic, String kind) {
        var rows = db.queryForList("SELECT media_url, caption FROM guide_preset_media WHERE topic_id=? AND kind=?", topic, kind);
        if (rows.isEmpty()) return null;
        String url = String.valueOf(rows.get(0).get("media_url"));
        if (!isAcceptableMediaUrl(url)) return null;
        return new Preset(url, String.valueOf(rows.get(0).get("caption")));
    }

    private CachedUrl cacheLocally(String remoteUrl, String topic, boolean video) {
        if (storage == null || downloader == null || remoteUrl == null || !isRemoteHttpUrl(remoteUrl)) {
            return new CachedUrl(remoteUrl, false);
        }
        try {
            Downloaded downloaded = downloader.download(remoteUrl);
            if (downloaded == null || downloaded.bytes() == null || downloaded.bytes().length == 0) {
                return new CachedUrl(remoteUrl, true);
            }
            String contentType = normalizeContentType(downloaded.contentType(), video);
            String ext = extensionFor(contentType, video);
            String safeTopic = topic == null ? "media" : topic.replaceAll("[^a-zA-Z0-9_-]", "_");
            String storedUrl = storage.uploadAsset(
                    new ByteArrayInputStream(downloaded.bytes()),
                    "guide-" + safeTopic + ext,
                    contentType);
            if (storedUrl == null || storedUrl.isBlank()) {
                return new CachedUrl(remoteUrl, true);
            }
            return new CachedUrl(storedUrl, false);
        } catch (Exception error) {
            log.warn("Guided media local cache failed, keeping remote URL: {}", safe(error.getMessage()));
            return new CachedUrl(remoteUrl, true);
        }
    }

    private boolean isMessageActive(long messageId) {
        var rows = db.queryForList("SELECT status FROM toolbox_chat_messages WHERE id=?", messageId);
        if (rows.isEmpty()) return false;
        String status = String.valueOf(rows.get(0).get("status"));
        return "PENDING".equals(status) || "RUNNING".equals(status);
    }

    private void markTaskCancelled(long messageId) {
        db.update("UPDATE guide_media_tasks SET status='CANCELLED' WHERE message_id=? AND status IN ('SUBMITTING','PENDING','RUNNING')", messageId);
    }

    private GuideMediaProvider primaryProvider() {
        List<GuideMediaProvider> providers = configuredProviders();
        return providers.isEmpty() ? null : providers.get(0);
    }

    private List<GuideMediaProvider> configuredProviders() {
        List<GuideMediaProvider> list = new ArrayList<>(2);
        if (agnes != null && agnes.configured()) list.add(agnes);
        if (zhipu != null && zhipu.configured()) list.add(zhipu);
        return list;
    }

    private GuideMediaProvider providerById(String id) {
        if (AgnesMediaClient.ID.equalsIgnoreCase(id)) return agnes;
        if (ZhipuMediaClient.ID.equalsIgnoreCase(id)) return zhipu;
        return null;
    }

    private String providerDisplay(String id) {
        if (AgnesMediaClient.ID.equalsIgnoreCase(id)) return AgnesMediaClient.DISPLAY_NAME;
        if (ZhipuMediaClient.ID.equalsIgnoreCase(id)) return ZhipuMediaClient.DISPLAY_NAME;
        return id == null ? "未知服务" : id;
    }

    private boolean isAcceptableMediaUrl(String url) {
        if (url == null || url.isBlank()) return false;
        return url.startsWith("https://") || url.startsWith("http://") || url.startsWith(localUrlPrefix + "/");
    }

    private static boolean isRemoteHttpUrl(String url) {
        return url != null && (url.startsWith("https://") || url.startsWith("http://"));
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

    private static Duration retryBackoff(int attempts) {
        long seconds = Math.min(MAX_RETRY_BACKOFF.toSeconds(), Math.max(MIN_POLL_INTERVAL.toSeconds(), 10L * attempts));
        return Duration.ofSeconds(seconds);
    }

    private static String imageCaption(GuideMediaProvider provider, boolean cacheFailed) {
        String base = "现场生成。模型 " + provider.imageModel() + "（" + provider.displayName()
                + "）。这是本次调用" + provider.displayName() + "接口得到的画面。";
        return cacheFailed ? base + "（本地缓存失败，当前展示远端链接，链接可能过期）" : base;
    }

    private static String videoCaption(GuideMediaProvider provider, boolean cacheFailed) {
        String base = "现场生成。模型 " + provider.videoModel() + "（" + provider.displayName()
                + "）。这是本次调用" + provider.displayName() + "接口得到的短视频。";
        return cacheFailed ? base + "（本地缓存失败，当前展示远端链接，链接可能过期）" : base;
    }

    private static String normalizeContentType(String raw, boolean video) {
        if (raw != null && !raw.isBlank()) {
            String main = raw.split(";")[0].trim().toLowerCase(Locale.ROOT);
            if (!video && Set.of("image/png", "image/jpeg", "image/jpg", "image/webp", "image/gif").contains(main)) {
                return main;
            }
            if (video && Set.of("video/mp4", "video/webm", "video/ogg", "video/quicktime").contains(main)) {
                return main;
            }
        }
        return video ? "video/mp4" : "image/png";
    }

    private static String extensionFor(String contentType, boolean video) {
        return switch (contentType) {
            case "image/jpeg", "image/jpg" -> ".jpg";
            case "image/webp" -> ".webp";
            case "image/gif" -> ".gif";
            case "video/webm" -> ".webm";
            case "video/ogg" -> ".ogg";
            case "video/quicktime" -> ".mov";
            default -> video ? ".mp4" : ".png";
        };
    }

    private static MediaDownloader defaultDownloader() {
        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        return url -> {
            try {
                HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(60))
                        .GET()
                        .build();
                HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    throw new IllegalStateException("下载远端媒体返回 " + response.statusCode());
                }
                String ct = response.headers().firstValue("Content-Type").orElse("");
                return new Downloaded(response.body(), ct);
            } catch (IllegalStateException error) {
                throw error;
            } catch (Exception error) {
                throw new IllegalStateException("下载远端媒体失败", error);
            }
        };
    }

    private static String resolvePrefix(StorageProperties properties) {
        if (properties == null || properties.getLocal() == null) return "/uploads";
        return normalizePrefix(properties.getLocal().getUrlPrefix());
    }

    private static String normalizePrefix(String prefix) {
        if (prefix == null || prefix.isBlank()) return "/uploads";
        String trimmed = prefix.trim().replaceAll("/+$", "");
        return trimmed.startsWith("/") ? trimmed : "/" + trimmed;
    }

    private static Instant toInstant(Object value) {
        if (value == null) return null;
        if (value instanceof Timestamp ts) return ts.toInstant();
        if (value instanceof java.time.LocalDateTime ldt) return ldt.atZone(java.time.ZoneId.systemDefault()).toInstant();
        if (value instanceof Instant instant) return instant;
        return null;
    }

    private static String combineErrors(String previous, String current) {
        if (previous == null || previous.isBlank()) return current;
        if (current == null || current.isBlank() || previous.contains(current)) return previous;
        return previous + "；" + current;
    }

    private Handled text(String content) {
        return new Handled(content, "SUCCEEDED", null, content, "TEXT", "CHAT", "TEXT", null, "MEDIA_NOTICE", null);
    }

    private Handled media(String content, String type, String url, String status, String taskId) {
        return new Handled(content, status, null, content, "image".equalsIgnoreCase(type) ? "IMAGE" : "VIDEO", type, type, url, "MEDIA_LIVE", taskId);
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

    private record Preset(String url, String caption) {}
    private record CachedUrl(String url, boolean cacheFailed) {}
    private record ImageOutcome(GuideMediaProvider provider, String url, String errorReason) {
        boolean succeeded() { return provider != null && url != null; }
    }
}
