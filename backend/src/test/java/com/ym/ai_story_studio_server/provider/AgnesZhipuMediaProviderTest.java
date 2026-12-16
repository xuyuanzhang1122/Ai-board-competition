package com.ym.ai_story_studio_server.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ym.ai_story_studio_server.conversation.AgnesMediaClient;
import com.ym.ai_story_studio_server.conversation.MediaProviderException;
import com.ym.ai_story_studio_server.conversation.ZhipuMediaClient;
import com.ym.ai_story_studio_server.exception.BusinessException;
import com.ym.ai_story_studio_server.service.StorageService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class AgnesZhipuMediaProviderTest {
    private JdbcTemplate db;
    private MutableClock clock;
    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void setup() {
        var source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        db = new JdbcTemplate(source);
        db.execute("""
                CREATE TABLE editor_video_tasks (
                    task_id VARCHAR(64) NOT NULL PRIMARY KEY,
                    requested_model VARCHAR(64) NOT NULL,
                    current_provider VARCHAR(20) NOT NULL,
                    allow_fallback TINYINT NOT NULL DEFAULT 1,
                    prompt TEXT NOT NULL,
                    aspect_ratio VARCHAR(16) NOT NULL DEFAULT '16:9',
                    duration_seconds INT NOT NULL DEFAULT 5,
                    provider_task_id VARCHAR(128) NULL,
                    status VARCHAR(20) NOT NULL,
                    attempts INT NOT NULL DEFAULT 0,
                    next_attempt_at TIMESTAMP NULL,
                    deadline_at TIMESTAMP NOT NULL,
                    video_url VARCHAR(2048) NULL,
                    last_error VARCHAR(500) NULL
                )
                """);
        clock = new MutableClock(Instant.parse("2026-12-15T10:00:00Z"));
    }

    @AfterEach
    void tearDown() {
        db.execute("SHUTDOWN");
    }

    @Test
    void imageMapsAspectRatiosAndUsesAgnesPrimary() {
        List<String> bodies = new ArrayList<>();
        AgnesMediaClient agnes = new AgnesMediaClient("fake-agnes-token", new AgnesMediaClient.Transport() {
            @Override public String post(String path, String body, String key) {
                bodies.add(body);
                return "{\"data\":[{\"url\":\"https://cdn.example/agnes-img.png\"}]}";
            }
            @Override public String get(String path, String key) { return "{}"; }
        }, json);
        ZhipuMediaClient zhipu = new ZhipuMediaClient("", null, json);
        var provider = new AgnesZhipuMediaProvider(db, mock(StorageService.class), agnes, zhipu, null, clock);

        assertThat(provider.supportsAsyncImageTask(VerifiedMediaModels.AGNES_IMAGE)).isFalse();
        assertThat(AgnesMediaClient.mapImageRatio("21:9")).isEqualTo("16:9");
        assertThat(AgnesMediaClient.mapImageRatio("9:16")).isEqualTo("9:16");
        assertThat(AgnesMediaClient.mapImageRatio("1:1")).isEqualTo("1:1");

        ImageGenerationResult result = provider.generateImage("八仙过海", VerifiedMediaModels.AGNES_IMAGE, "21:9", List.of("https://ref/1.png"));
        assertThat(result.model()).isEqualTo(VerifiedMediaModels.AGNES_IMAGE);
        assertThat(result.data()).hasSize(1);
        assertThat(result.data().get(0).url()).isEqualTo("https://cdn.example/agnes-img.png");
        assertThat(bodies.get(0)).contains("\"ratio\":\"16:9\"").contains("保持视觉风格一致");
    }

    @Test
    void imageFallsBackToZhipuWhenAgnesFailsOrMissingKey() {
        AgnesMediaClient failingAgnes = new AgnesMediaClient("fake-agnes-token", new AgnesMediaClient.Transport() {
            @Override public String post(String path, String body, String key) {
                throw new MediaProviderException("Agnes AI", 500, true, "Agnes AI 接口返回 500");
            }
            @Override public String get(String path, String key) { return "{}"; }
        }, json);
        AtomicReference<String> zhipuBody = new AtomicReference<>();
        ZhipuMediaClient zhipu = new ZhipuMediaClient("fake-zhipu-token", new ZhipuMediaClient.Transport() {
            @Override public String post(String path, String body, String key) {
                zhipuBody.set(body);
                return "{\"data\":[{\"url\":\"https://cdn.example/zhipu-img.png\"}]}";
            }
            @Override public String get(String path, String key) { return "{}"; }
        }, json);

        var provider = new AgnesZhipuMediaProvider(db, mock(StorageService.class), failingAgnes, zhipu, null, clock);
        ImageGenerationResult res = provider.generateImage("蓬莱水城", VerifiedMediaModels.AGNES_IMAGE, "9:16", List.of());
        assertThat(res.model()).isEqualTo(VerifiedMediaModels.ZHIPU_IMAGE);
        assertThat(res.data().get(0).url()).isEqualTo("https://cdn.example/zhipu-img.png");
        assertThat(zhipuBody.get()).contains("\"size\":\"768x1344\"");
    }

    @Test
    void selectingZhipuModelUsesZhipuOnlyAndReportsRealProviderError() {
        AtomicInteger agnesCalls = new AtomicInteger();
        AgnesMediaClient agnes = new AgnesMediaClient("fake-agnes-token", new AgnesMediaClient.Transport() {
            @Override public String post(String path, String body, String key) {
                agnesCalls.incrementAndGet();
                return "{\"data\":[{\"url\":\"https://cdn.example/agnes.png\"}]}";
            }
            @Override public String get(String path, String key) { return "{}"; }
        }, json);
        ZhipuMediaClient failingZhipu = new ZhipuMediaClient("fake-zhipu-token", new ZhipuMediaClient.Transport() {
            @Override public String post(String path, String body, String key) {
                throw new MediaProviderException("智谱", 429, true, "智谱接口返回 429");
            }
            @Override public String get(String path, String key) { return "{}"; }
        }, json);

        var provider = new AgnesZhipuMediaProvider(db, mock(StorageService.class), agnes, failingZhipu, null, clock);
        assertThatThrownBy(() -> provider.generateImage("东坡望海", VerifiedMediaModels.ZHIPU_IMAGE, "16:9", List.of()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("智谱")
                .hasMessageContaining("429");
        assertThat(agnesCalls.get()).isZero();
    }

    @Test
    void videoRetriesQueueFullAndTransientPollThenSucceedsAndDownloads() {
        AtomicInteger submitCalls = new AtomicInteger();
        AtomicInteger pollCalls = new AtomicInteger();
        AgnesMediaClient agnes = new AgnesMediaClient("fake-agnes-token", new AgnesMediaClient.Transport() {
            @Override public String post(String path, String body, String key) {
                int n = submitCalls.incrementAndGet();
                if (n == 1) {
                    throw new MediaProviderException("Agnes AI", 503, true, "Agnes AI 接口返回 503（video_queue_full）");
                }
                return "{\"id\":\"agnes-vid-100\"}";
            }
            @Override public String get(String path, String key) {
                int n = pollCalls.incrementAndGet();
                if (n == 1) {
                    throw new MediaProviderException("Agnes AI", 429, true, "Agnes AI 接口返回 429");
                }
                if (n == 2) {
                    return "{\"status\":\"processing\"}";
                }
                return "{\"status\":\"completed\",\"url\":\"https://cdn.example/final.mp4\"}";
            }
        }, json);
        ZhipuMediaClient zhipu = new ZhipuMediaClient("", null, json);
        var provider = new AgnesZhipuMediaProvider(db, mock(StorageService.class), agnes, zhipu,
                url -> new VideoContentResult(new byte[]{1, 2, 3, 4}, "video/mp4"), clock);

        // createVideo returns immediately without calling upstream
        VideoTaskResult created = provider.createVideo("八仙过海", VerifiedMediaModels.AGNES_VIDEO, "16:9", 5, null, List.of());
        assertThat(created.status()).isEqualTo("pending");
        assertThat(submitCalls.get()).isZero();

        // 1st queryTaskStatus -> hits 503 video_queue_full -> stays pending with backoff
        VideoTaskResult q1 = provider.queryTaskStatus(created.taskId());
        assertThat(q1.status()).isEqualTo("pending");
        assertThat(submitCalls.get()).isEqualTo(1);

        // Calling too early respects backoff (does not hit upstream)
        clock.advanceSeconds(5);
        provider.queryTaskStatus(created.taskId());
        assertThat(submitCalls.get()).isEqualTo(1);

        // After backoff -> submits successfully
        clock.advanceSeconds(10);
        VideoTaskResult q2 = provider.queryTaskStatus(created.taskId());
        assertThat(q2.status()).isEqualTo("processing");
        assertThat(submitCalls.get()).isEqualTo(2);

        // After 10s -> 1st poll hits 429 (transient) -> stays processing
        clock.advanceSeconds(11);
        VideoTaskResult q3 = provider.queryTaskStatus(created.taskId());
        assertThat(q3.status()).isEqualTo("processing");
        assertThat(pollCalls.get()).isEqualTo(1);

        // After backoff -> 2nd poll returns processing
        clock.advanceSeconds(15);
        VideoTaskResult q4 = provider.queryTaskStatus(created.taskId());
        assertThat(q4.status()).isEqualTo("processing");
        assertThat(pollCalls.get()).isEqualTo(2);

        // After 10s -> 3rd poll returns completed with video URL
        clock.advanceSeconds(11);
        VideoTaskResult q5 = provider.queryTaskStatus(created.taskId());
        assertThat(q5.status()).isEqualTo("succeeded");
        assertThat(q5.resolvedVideoUrl()).isEqualTo("https://cdn.example/final.mp4");

        VideoContentResult downloaded = provider.downloadVideoContent(q5);
        assertThat(downloaded.content()).containsExactly(1, 2, 3, 4);
        assertThat(downloaded.contentType()).isEqualTo("video/mp4");
    }

    @Test
    void videoFallsBackToZhipuOnTerminalAgnesFailure() {
        AgnesMediaClient agnes = new AgnesMediaClient("fake-agnes-token", new AgnesMediaClient.Transport() {
            @Override public String post(String path, String body, String key) {
                throw new MediaProviderException("Agnes AI", 400, false, "Agnes AI 接口返回 400");
            }
            @Override public String get(String path, String key) { return "{}"; }
        }, json);
        ZhipuMediaClient zhipu = new ZhipuMediaClient("fake-zhipu-token", new ZhipuMediaClient.Transport() {
            @Override public String post(String path, String body, String key) {
                return "{\"id\":\"zhipu-vid-1\"}";
            }
            @Override public String get(String path, String key) {
                return "{\"task_status\":\"SUCCESS\",\"video_result\":[{\"url\":\"https://cdn.example/zhipu.mp4\"}]}";
            }
        }, json);
        var provider = new AgnesZhipuMediaProvider(db, mock(StorageService.class), agnes, zhipu, null, clock);

        VideoTaskResult created = provider.createVideo("八仙过海", VerifiedMediaModels.AGNES_VIDEO, "16:9", 5, null, List.of());
        // Agnes fails terminally -> switches to Zhipu
        VideoTaskResult afterAgnesFail = provider.queryTaskStatus(created.taskId());
        assertThat(afterAgnesFail.status()).isEqualTo("pending");
        // Next poll submits to Zhipu
        VideoTaskResult afterZhipuSubmit = provider.queryTaskStatus(created.taskId());
        assertThat(afterZhipuSubmit.status()).isEqualTo("processing");
        // Next poll >=10s later succeeds on Zhipu
        clock.advanceSeconds(11);
        VideoTaskResult done = provider.queryTaskStatus(created.taskId());
        assertThat(done.status()).isEqualTo("succeeded");
        assertThat(done.resolvedVideoUrl()).isEqualTo("https://cdn.example/zhipu.mp4");
    }

    @Test
    void createVideoHandlesRelativeLocalUploadReferencesWithoutFailing() {
        AgnesMediaClient agnes = new AgnesMediaClient("fake-agnes-token", new AgnesMediaClient.Transport() {
            @Override public String post(String path, String body, String key) {
                return "{\"id\":\"agnes-vid-local-1\"}";
            }
            @Override public String get(String path, String key) { return "{}"; }
        }, json);
        ZhipuMediaClient zhipu = new ZhipuMediaClient("", null, json);
        var provider = new AgnesZhipuMediaProvider(db, mock(StorageService.class), agnes, zhipu, null, clock);

        VideoTaskResult created = provider.createVideo(
                "八仙过海第一镜",
                VerifiedMediaModels.AGNES_VIDEO,
                "16:9",
                5,
                "854x480",
                List.of("/uploads/assets/2026/12/15/shot.png", "/uploads/assets/2026/12/15/scene.png")
        );
        assertThat(created.status()).isEqualTo("pending");
        assertThat(created.taskId()).startsWith("ev_");

        VideoTaskResult submitted = provider.queryTaskStatus(created.taskId());
        assertThat(submitted.status()).isEqualTo("processing");
    }

    @Test
    void rejectsUnknownMediaModel() {
        var provider = new AgnesZhipuMediaProvider(db, mock(StorageService.class),
                AgnesMediaClient.live(""), ZhipuMediaClient.live(""), null, clock);
        assertThatThrownBy(() -> provider.validateImageConfiguration("legacy-model", "16:9"))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> provider.validateVideoModel("legacy-video"))
                .isInstanceOf(BusinessException.class);
    }

    private static final class MutableClock extends Clock {
        private Instant current;
        MutableClock(Instant initial) { this.current = initial; }
        void advanceSeconds(long seconds) { this.current = this.current.plusSeconds(seconds); }
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return current; }
    }
}
