package com.ym.ai_story_studio_server.conversation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ym.ai_story_studio_server.service.StorageService;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GuideMediaTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test void agnesRequestBodiesAndParsingMatchVerifiedApiShape() throws Exception {
        var calls = new ArrayList<String>();
        AgnesMediaClient client = new AgnesMediaClient("agnes-secret", new AgnesMediaClient.Transport() {
            @Override
            public String post(String path, String body, String key) {
                calls.add("POST " + path);
                assertThat(key).isEqualTo("agnes-secret");
                assertThat(body).doesNotContain("agnes-secret");
                if (path.equals("/v1/images/generations")) {
                    return "{\"data\":[{\"url\":\"https://cos-platform-outputs.agnes-ai.cn/images/t2i/task_1/out.png\",\"b64_json\":\"\"}],\"task_id\":\"task_1\"}";
                }
                if (path.equals("/v1/videos")) {
                    return "{\"id\":\"task_7Fkkka\",\"video_id\":\"task_7Fkkka\",\"task_id\":\"task_7Fkkka\",\"object\":\"video\",\"model\":\"agnes-video-2.5-flash\",\"status\":\"queued\",\"progress\":0}";
                }
                throw new AssertionError("Unexpected POST " + path);
            }

            @Override
            public String get(String path, String key) {
                calls.add("GET " + path);
                assertThat(key).isEqualTo("agnes-secret");
                assertThat(path).isEqualTo("/agnesapi?video_id=task_7Fkkka&model_name=agnes-video-2.5-flash");
                return "{\"id\":\"task_7Fkkka\",\"internal_status\":\"pending\",\"status\":\"completed\",\"progress\":100,\"url\":\"https://cos-platform-outputs.agnes-ai.cn/videos/task_7Fkkka.mp4\",\"error\":null}";
            }
        }, JSON);

        JsonNode imageReq = JSON.readTree(client.imageRequest("八仙过海"));
        assertThat(imageReq.path("model").asText()).isEqualTo("agnes-image-2.5-flash");
        assertThat(imageReq.path("size").asText()).isEqualTo("1K");
        assertThat(imageReq.path("ratio").asText()).isEqualTo("16:9");
        assertThat(imageReq.path("extra_body").path("response_format").asText()).isEqualTo("url");
        assertThat(imageReq.has("response_format")).isFalse();

        JsonNode videoReq = JSON.readTree(client.videoRequest("八仙过海"));
        assertThat(videoReq.path("model").asText()).isEqualTo("agnes-video-2.5-flash");
        assertThat(videoReq.path("seconds").asText()).isEqualTo("5");
        assertThat(videoReq.path("mode").asText()).isEqualTo("text");
        assertThat(videoReq.path("size").asText()).isEqualTo("720P");
        assertThat(videoReq.path("aspect_ratio").asText()).isEqualTo("16:9");

        assertThat(client.generateImage("八仙过海")).isEqualTo("https://cos-platform-outputs.agnes-ai.cn/images/t2i/task_1/out.png");
        assertThat(client.submitVideo("八仙过海")).isEqualTo("task_7Fkkka");
        GuideMediaProvider.PollResult poll = client.pollVideo("task_7Fkkka");
        assertThat(poll.status()).isEqualTo("SUCCEEDED");
        assertThat(poll.url()).isEqualTo("https://cos-platform-outputs.agnes-ai.cn/videos/task_7Fkkka.mp4");
        assertThat(calls).containsExactly("POST /v1/images/generations", "POST /v1/videos", "GET /agnesapi?video_id=task_7Fkkka&model_name=agnes-video-2.5-flash");
    }

    @Test void requestBodiesUseTheFreeZhipuModelsAndOmitTheKey() {
        var calls = new ArrayList<String>();
        ZhipuMediaClient client = new ZhipuMediaClient("test-key", zhipuPost((path, json, key) -> {
            calls.add(path + " " + json);
            assertThat(key).isEqualTo("test-key");
            assertThat(json).doesNotContain("test-key");
            if (path.contains("images")) return "{\"data\":[{\"url\":\"https://cdn.example/image.png\"}]}";
            return "{\"id\":\"task-1\",\"task_status\":\"PROCESSING\"}";
        }), JSON);
        assertThat(client.imageRequest("蓬莱海岸")).contains("cogview-3-flash").contains("1440x720");
        assertThat(client.videoRequest("蓬莱海岸")).contains("cogvideox-flash").contains("1280x720");
        assertThat(client.generateImage("蓬莱海岸")).isEqualTo("https://cdn.example/image.png");
        assertThat(client.submitVideo("蓬莱海岸")).isEqualTo("task-1");
        assertThat(calls).hasSize(2);
    }

    @Test void agnesIsDefaultProviderAndFallsBackToZhipuOnTerminalFailure() {
        ConversationStudio studio = mock(ConversationStudio.class);
        when(studio.topicId(4L)).thenReturn("eight-immortals");
        JdbcTemplate db = database();

        AgnesMediaClient agnesOk = new AgnesMediaClient("agnes-key", agnesPost((path, body, key) ->
                "{\"data\":[{\"url\":\"https://cdn.agnes.example/ok.png\"}]}"), JSON);
        ZhipuMediaClient zhipuUnused = new ZhipuMediaClient("zhipu-key", zhipuPost((path, body, key) -> {
            throw new AssertionError("Agnes 成功时不应调用智谱");
        }), JSON);
        var service = new GuideMediaService(db, studio, agnesOk, zhipuUnused);
        var handled = service.respond(4, GuideStep.parse("guide:image"));
        assertThat(handled.resultUrl()).isEqualTo("https://cdn.agnes.example/ok.png");
        assertThat(handled.content()).contains("现场生成").contains("agnes-image-2.5-flash").contains("Agnes AI");

        AgnesMediaClient agnesFail = new AgnesMediaClient("agnes-key", agnesPost((path, body, key) -> {
            throw new MediaProviderException("Agnes AI", 400, false, "Agnes AI 接口返回 400");
        }), JSON);
        ZhipuMediaClient zhipuOk = new ZhipuMediaClient("zhipu-key", zhipuPost((path, body, key) ->
                "{\"data\":[{\"url\":\"https://cdn.zhipu.example/fallback.png\"}]}"), JSON);
        var fallbackService = new GuideMediaService(db, studio, agnesFail, zhipuOk);
        var fallbackHandled = fallbackService.respond(4, GuideStep.parse("guide:image"));
        assertThat(fallbackHandled.resultUrl()).isEqualTo("https://cdn.zhipu.example/fallback.png");
        assertThat(fallbackHandled.content()).contains("现场生成").contains("cogview-3-flash").contains("智谱");
    }

    @Test void missingBothKeysDoesNotCallUpstreamAndAcceptsLocalPresetUrl() {
        ConversationStudio studio = mock(ConversationStudio.class);
        when(studio.topicId(4L)).thenReturn("qi-jiguang");
        JdbcTemplate db = database();
        db.update("INSERT INTO guide_preset_media(topic_id,kind,media_url,caption) VALUES('qi-jiguang','IMAGE','/uploads/assets/saved.png','戚继光练兵历史画面')");
        var media = new GuideMediaService(db, studio,
                new AgnesMediaClient("", agnesPost((path, json, key) -> { throw new AssertionError("未配置时不能访问 Agnes"); }), JSON),
                new ZhipuMediaClient("", zhipuPost((path, json, key) -> { throw new AssertionError("未配置时不能访问智谱"); }), JSON));
        var handled = media.respond(4, GuideStep.parse("guide:image"));
        assertThat(handled.content()).contains("Agnes 与智谱密钥都未配置").contains("预生成/历史结果");
        assertThat(handled.resultUrl()).isEqualTo("/uploads/assets/saved.png");
        assertThat(handled.content()).doesNotContain("现场生成");
    }

    @Test void failureReasonReportsActualProviderAndNeverBlamesMissingKey() {
        ConversationStudio studio = mock(ConversationStudio.class);
        when(studio.topicId(4L)).thenReturn("su-shi");
        JdbcTemplate db = database();
        db.update("INSERT INTO guide_preset_media(topic_id,kind,media_url,caption) VALUES('su-shi','IMAGE','https://cdn.example/saved.png','登州海市历史画面')");
        AgnesMediaClient agnesFail = new AgnesMediaClient("agnes-key", agnesPost((path, body, key) -> {
            throw new MediaProviderException("Agnes AI", 500, true, "Agnes AI 接口返回 500");
        }), JSON);
        ZhipuMediaClient zhipuUnconfigured = new ZhipuMediaClient("", zhipuPost((path, body, key) -> {
            throw new AssertionError("未配置不应调用");
        }), JSON);
        var media = new GuideMediaService(db, studio, agnesFail, zhipuUnconfigured);
        var handled = media.respond(4, GuideStep.parse("guide:image"));
        assertThat(handled.content())
                .contains("Agnes AI")
                .contains("500")
                .contains("预生成/历史结果")
                .doesNotContain("智谱密钥未配置")
                .doesNotContain("现场生成");
        assertThat(handled.resultUrl()).isEqualTo("https://cdn.example/saved.png");
    }

    @Test void missingKeyAndMissingPresetDoesNotInventAResult() {
        ConversationStudio studio = mock(ConversationStudio.class);
        when(studio.topicId(4L)).thenReturn("eight-immortals");
        var media = new GuideMediaService(database(), studio, new ZhipuMediaClient("", zhipuPost((path, json, key) -> {
            throw new AssertionError(path);
        }), JSON));
        var handled = media.respond(4, GuideStep.parse("guide:image"));
        assertThat(handled.resultUrl()).isNull();
        assertThat(handled.assistantType()).isEqualTo("TEXT");
        assertThat(handled.content()).contains("没有这个标题已保存的预生成结果");
    }

    @Test void videoSubmitRetries503QueueFullAndPollRetries429ThenCachesLocally() {
        ConversationStudio studio = mock(ConversationStudio.class);
        when(studio.topicId(10L)).thenReturn("eight-immortals");
        JdbcTemplate db = database();
        insertPendingMessage(db, 100L, 10L, "VIDEO");

        var now = new AtomicReference<>(Instant.parse("2026-12-15T06:00:00Z"));
        Clock clock = new MutableClock(now);
        var submitCalls = new AtomicInteger();
        var pollCalls = new AtomicInteger();

        AgnesMediaClient agnes = new AgnesMediaClient("agnes-key", new AgnesMediaClient.Transport() {
            @Override
            public String post(String path, String body, String key) {
                int attempt = submitCalls.incrementAndGet();
                if (attempt <= 2) {
                    throw new MediaProviderException("Agnes AI", 503, true, "Agnes AI 接口返回 503（video_queue_full）");
                }
                return "{\"id\":\"task_vid_1\",\"status\":\"queued\"}";
            }

            @Override
            public String get(String path, String key) {
                int attempt = pollCalls.incrementAndGet();
                if (attempt == 1) {
                    throw new MediaProviderException("Agnes AI", 429, true, "Agnes AI 接口返回 429");
                }
                if (attempt == 2) {
                    return "{\"id\":\"task_vid_1\",\"status\":\"processing\",\"progress\":50}";
                }
                return "{\"id\":\"task_vid_1\",\"status\":\"completed\",\"url\":\"https://cos.agnes.example/v1.mp4\"}";
            }
        }, JSON);

        StorageService storage = mock(StorageService.class);
        when(storage.uploadAsset(any(InputStream.class), anyString(), anyString()))
                .thenReturn("/uploads/assets/2026/12/15/guide-eight-immortals.mp4");
        GuideMediaService.MediaDownloader downloader = url -> new GuideMediaService.Downloaded(new byte[]{1, 2, 3}, "video/mp4");

        var service = new GuideMediaService(db, studio, agnes, ZhipuMediaClient.live(""), storage, downloader, "/uploads", clock);
        service.enqueueTask(100L, 10L, "eight-immortals", "VIDEO");

        // Attempt 1: 503 queue full -> stays SUBMITTING with backoff
        service.synchronize();
        assertThat(submitCalls.get()).isEqualTo(1);
        assertThat(taskStatus(db, 100L)).isEqualTo("SUBMITTING");
        assertThat(messageStatus(db, 100L)).isEqualTo("PENDING");

        // Before backoff elapses -> skipped
        now.set(now.get().plusSeconds(5));
        service.synchronize();
        assertThat(submitCalls.get()).isEqualTo(1);

        // Attempt 2: 503 queue full again -> stays SUBMITTING
        now.set(now.get().plusSeconds(10));
        service.synchronize();
        assertThat(submitCalls.get()).isEqualTo(2);
        assertThat(taskStatus(db, 100L)).isEqualTo("SUBMITTING");

        // Attempt 3: succeeds -> transitions to PENDING
        now.set(now.get().plusSeconds(25));
        service.synchronize();
        assertThat(submitCalls.get()).isEqualTo(3);
        assertThat(taskStatus(db, 100L)).isEqualTo("PENDING");

        // Poll immediately (within 10s) -> skipped to prevent 429
        now.set(now.get().plusSeconds(4));
        service.synchronize();
        assertThat(pollCalls.get()).isEqualTo(0);

        // Poll 1: HTTP 429 transient -> NOT marked failed
        now.set(now.get().plusSeconds(7));
        service.synchronize();
        assertThat(pollCalls.get()).isEqualTo(1);
        assertThat(taskStatus(db, 100L)).isEqualTo("PENDING");
        assertThat(messageStatus(db, 100L)).isEqualTo("PENDING");

        // Poll 2: still processing
        now.set(now.get().plusSeconds(15));
        service.synchronize();
        assertThat(pollCalls.get()).isEqualTo(2);
        assertThat(taskStatus(db, 100L)).isEqualTo("PENDING");

        // Poll 3: completed -> cached locally and message updated
        now.set(now.get().plusSeconds(11));
        service.synchronize();
        assertThat(pollCalls.get()).isEqualTo(3);
        assertThat(taskStatus(db, 100L)).isEqualTo("SUCCEEDED");
        assertThat(messageStatus(db, 100L)).isEqualTo("SUCCEEDED");
        assertThat(db.queryForObject("SELECT result_url FROM toolbox_chat_messages WHERE id=100", String.class))
                .isEqualTo("/uploads/assets/2026/12/15/guide-eight-immortals.mp4");
        assertThat(db.queryForObject("SELECT content FROM toolbox_chat_messages WHERE id=100", String.class))
                .contains("现场生成").contains("agnes-video-2.5-flash").contains("Agnes AI");
    }

    @Test void localCacheFailureKeepsRemoteUrlAndNotesIt() {
        ConversationStudio studio = mock(ConversationStudio.class);
        when(studio.topicId(4L)).thenReturn("eight-immortals");
        JdbcTemplate db = database();
        AgnesMediaClient agnes = new AgnesMediaClient("agnes-key", agnesPost((path, body, key) ->
                "{\"data\":[{\"url\":\"https://cos.agnes.example/temp.png\"}]}"), JSON);
        StorageService storage = mock(StorageService.class);
        GuideMediaService.MediaDownloader failingDownloader = url -> {
            throw new IllegalStateException("download timeout");
        };
        var service = new GuideMediaService(db, studio, agnes, ZhipuMediaClient.live(""), storage, failingDownloader, "/uploads", Clock.systemUTC());
        var handled = service.respond(4L, GuideStep.parse("guide:image"));
        assertThat(handled.resultUrl()).isEqualTo("https://cos.agnes.example/temp.png");
        assertThat(handled.content()).contains("本地缓存失败");
    }

    @Test void providerSuccessWithoutUrlFailsCleanlyAndFallsBackToPreset() {
        ConversationStudio studio = mock(ConversationStudio.class);
        JdbcTemplate db = database();
        insertPendingMessage(db, 200L, 10L, "VIDEO");
        db.update("INSERT INTO guide_preset_media(topic_id,kind,media_url,caption) VALUES('su-shi','VIDEO','/uploads/preset-sushi.mp4','预生成登州海市短视频')");

        AgnesMediaClient agnes = new AgnesMediaClient("agnes-key", new AgnesMediaClient.Transport() {
            @Override public String post(String path, String body, String key) { throw new AssertionError(); }
            @Override public String get(String path, String key) {
                return "{\"id\":\"task_empty\",\"status\":\"completed\",\"url\":\"\"}";
            }
        }, JSON);
        var now = new AtomicReference<>(Instant.parse("2026-12-15T06:00:00Z"));
        var service = new GuideMediaService(db, studio, agnes, ZhipuMediaClient.live(""), null, null, "/uploads", new MutableClock(now));
        service.remember(200L, 10L, "su-shi", "VIDEO", "task_empty");

        now.set(now.get().plusSeconds(15));
        service.synchronize();
        assertThat(taskStatus(db, 200L)).isEqualTo("FAILED");
        assertThat(messageStatus(db, 200L)).isEqualTo("SUCCEEDED");
        assertThat(db.queryForObject("SELECT result_url FROM toolbox_chat_messages WHERE id=200", String.class))
                .isEqualTo("/uploads/preset-sushi.mp4");
        assertThat(db.queryForObject("SELECT content FROM toolbox_chat_messages WHERE id=200", String.class))
                .contains("未提供有效的视频地址").contains("预生成/历史结果");
    }

    @Test void cancelStopsPollingAndNeverOverwritesCancelledMessage() {
        ConversationStudio studio = mock(ConversationStudio.class);
        JdbcTemplate db = database();
        insertPendingMessage(db, 300L, 10L, "VIDEO");
        var pollCalls = new AtomicInteger();

        AgnesMediaClient agnes = new AgnesMediaClient("agnes-key", new AgnesMediaClient.Transport() {
            @Override public String post(String path, String body, String key) { throw new AssertionError(); }
            @Override public String get(String path, String key) {
                pollCalls.incrementAndGet();
                return "{\"id\":\"task_cancel\",\"status\":\"completed\",\"url\":\"https://cos.agnes.example/v.mp4\"}";
            }
        }, JSON);
        var now = new AtomicReference<>(Instant.parse("2026-12-15T06:00:00Z"));
        var service = new GuideMediaService(db, studio, agnes, ZhipuMediaClient.live(""), null, null, "/uploads", new MutableClock(now));
        service.remember(300L, 10L, "eight-immortals", "VIDEO", "task_cancel");

        db.update("UPDATE toolbox_chat_messages SET status='CANCELED', error_message='已停止显示' WHERE id=300");
        service.cancel(300L);

        now.set(now.get().plusSeconds(30));
        service.synchronize();
        assertThat(pollCalls.get()).isZero();
        assertThat(taskStatus(db, 300L)).isEqualTo("CANCELLED");
        assertThat(messageStatus(db, 300L)).isEqualTo("CANCELED");
    }

    @Test void guideTopicsVisualPromptsAreConcreteForAllTopics() {
        String eightImg = GuideTopics.visualPrompt("eight-immortals");
        assertThat(eightImg)
                .contains("汉钟离").contains("芭蕉扇")
                .contains("张果老").contains("毛驴")
                .contains("韩湘子").contains("玉笛")
                .contains("铁拐李").contains("大葫芦")
                .contains("吕洞宾").contains("宝剑")
                .contains("何仙姑").contains("荷花")
                .contains("蓝采和").contains("花篮")
                .contains("曹国舅").contains("玉板")
                .contains("东海").contains("工笔").contains("16:9");
        assertThat(GuideTopics.visualPrompt("qi-jiguang")).contains("戚继光").contains("蓬莱").contains("16:9");
        assertThat(GuideTopics.visualPrompt("su-shi")).contains("苏轼").contains("登州").contains("16:9");
        assertThat(GuideTopics.visualPrompt("eight-immortals", true)).contains("八仙过海").contains("东海");
    }

    private interface Post {
        String apply(String path, String json, String key);
    }

    private static ZhipuMediaClient.Transport zhipuPost(Post post) {
        return new ZhipuMediaClient.Transport() {
            @Override public String post(String path, String json, String key) { return post.apply(path, json, key); }
            @Override public String get(String path, String key) { throw new AssertionError(path); }
        };
    }

    private static AgnesMediaClient.Transport agnesPost(Post post) {
        return new AgnesMediaClient.Transport() {
            @Override public String post(String path, String json, String key) { return post.apply(path, json, key); }
            @Override public String get(String path, String key) { throw new AssertionError(path); }
        };
    }

    private static JdbcTemplate database() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:guide" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        var db = new JdbcTemplate(source);
        db.execute("CREATE TABLE guide_preset_media(topic_id VARCHAR(64), kind VARCHAR(16), media_url VARCHAR(2048), caption VARCHAR(500), PRIMARY KEY(topic_id, kind))");
        db.execute("""
                CREATE TABLE guide_media_tasks(
                    message_id BIGINT PRIMARY KEY,
                    session_id BIGINT,
                    topic_id VARCHAR(64),
                    kind VARCHAR(16),
                    provider VARCHAR(20) NOT NULL DEFAULT 'ZHIPU',
                    provider_task_id VARCHAR(120),
                    status VARCHAR(20),
                    attempts INT NOT NULL DEFAULT 0,
                    next_attempt_at TIMESTAMP NULL,
                    deadline_at TIMESTAMP NULL,
                    last_error VARCHAR(500) NULL
                )
                """);
        db.execute("""
                CREATE TABLE toolbox_chat_messages(
                    id BIGINT PRIMARY KEY,
                    session_id BIGINT,
                    role VARCHAR(20),
                    type VARCHAR(10),
                    content CLOB,
                    status VARCHAR(20),
                    result_url VARCHAR(2048),
                    error_message VARCHAR(1000)
                )
                """);
        return db;
    }

    private static void insertPendingMessage(JdbcTemplate db, long id, long sessionId, String type) {
        db.update("INSERT INTO toolbox_chat_messages(id,session_id,role,type,content,status) VALUES(?,?,'ASSISTANT',?,'生成中','PENDING')",
                id, sessionId, type);
    }

    private static String taskStatus(JdbcTemplate db, long messageId) {
        return db.queryForObject("SELECT status FROM guide_media_tasks WHERE message_id=?", String.class, messageId);
    }

    private static String messageStatus(JdbcTemplate db, long messageId) {
        return db.queryForObject("SELECT status FROM toolbox_chat_messages WHERE id=?", String.class, messageId);
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> ref;
        MutableClock(AtomicReference<Instant> ref) { this.ref = ref; }
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return ref.get(); }
    }
}
