package com.ym.ai_story_studio_server.conversation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ym.ai_story_studio_server.conversation.ZhipuMediaClient.Transport;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.util.ArrayList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GuideMediaTest {
    @Test void requestBodiesUseTheFreeZhipuModelsAndOmitTheKey() {
        var calls = new ArrayList<String>();
        ZhipuMediaClient client = client("test-key", (path, json, key) -> {
            calls.add(path + " " + json);
            assertThat(key).isEqualTo("test-key");
            assertThat(json).doesNotContain("test-key");
            if (path.contains("images")) return "{\"data\":[{\"url\":\"https://cdn.example/image.png\"}]}";
            return "{\"id\":\"task-1\",\"task_status\":\"PROCESSING\"}";
        }, true);
        assertThat(client.imageRequest("蓬莱海岸")).contains("cogview-3-flash").contains("1440x720");
        assertThat(client.videoRequest("蓬莱海岸")).contains("cogvideox-flash").contains("1280x720");
        assertThat(client.generateImage("蓬莱海岸")).isEqualTo("https://cdn.example/image.png");
        assertThat(client.submitVideo("蓬莱海岸")).isEqualTo("task-1");
        assertThat(calls).hasSize(2);
    }

    @Test void missingKeyDoesNotCallUpstreamAndFallsBackToALabeledPreset() {
        ConversationStudio studio = mock(ConversationStudio.class);
        when(studio.topicId(4L)).thenReturn("qi-jiguang");
        JdbcTemplate db = database();
        db.update("INSERT INTO guide_preset_media(topic_id,kind,media_url,caption) VALUES('qi-jiguang','IMAGE','https://cdn.example/saved.png','戚继光练兵历史画面')");
        var media = new GuideMediaService(db, studio, new ZhipuMediaClient("", post((path, json, key) -> {
            throw new AssertionError("未配置时不能访问智谱");
        }), new ObjectMapper()));
        var handled = media.respond(4, GuideStep.parse("guide:image"));
        assertThat(handled.content()).contains("智谱密钥未配置").contains("预生成/历史结果");
        assertThat(handled.resultUrl()).isEqualTo("https://cdn.example/saved.png");
        assertThat(handled.content()).doesNotContain("现场生成");
    }

    @Test void onlineFailureFallsBackWithoutPretendingTheFallbackWasLive() {
        ConversationStudio studio = mock(ConversationStudio.class);
        when(studio.topicId(4L)).thenReturn("su-shi");
        JdbcTemplate db = database();
        db.update("INSERT INTO guide_preset_media(topic_id,kind,media_url,caption) VALUES('su-shi','VIDEO','https://cdn.example/saved.mp4','登州海市历史短视频')");
        var media = new GuideMediaService(db, studio, new ZhipuMediaClient("key", post((path, json, key) -> {
            throw new IllegalStateException("智谱接口返回 503");
        }), new ObjectMapper()));
        var handled = media.respond(4, GuideStep.parse("guide:video"));
        assertThat(handled.content()).contains("在线生成失败").contains("预生成/历史结果").doesNotContain("现场生成");
        assertThat(handled.resultUrl()).isEqualTo("https://cdn.example/saved.mp4");
    }

    @Test void missingKeyAndMissingPresetDoesNotInventAResult() {
        ConversationStudio studio = mock(ConversationStudio.class);
        when(studio.topicId(4L)).thenReturn("eight-immortals");
        var media = new GuideMediaService(database(), studio, new ZhipuMediaClient("", post((path, json, key) -> {
            throw new AssertionError(path);
        }), new ObjectMapper()));
        var handled = media.respond(4, GuideStep.parse("guide:image"));
        assertThat(handled.resultUrl()).isNull();
        assertThat(handled.assistantType()).isEqualTo("TEXT");
        assertThat(handled.content()).contains("没有这个标题已保存的预生成结果");
    }

    private interface Post {
        String apply(String path, String json, String key);
    }

    private static ZhipuMediaClient client(String key, Post post, boolean allowGet) {
        return new ZhipuMediaClient(key, post(post), new ObjectMapper());
    }

    private static Transport post(Post post) {
        return new Transport() {
            @Override public String post(String path, String json, String key) { return post.apply(path, json, key); }
            @Override public String get(String path, String key) { throw new AssertionError(path); }
        };
    }

    private static JdbcTemplate database() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:guide" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        var db = new JdbcTemplate(source);
        db.execute("CREATE TABLE guide_preset_media(topic_id VARCHAR(64), kind VARCHAR(16), media_url VARCHAR(2048), caption VARCHAR(500), PRIMARY KEY(topic_id, kind))");
        db.execute("CREATE TABLE guide_media_tasks(message_id BIGINT PRIMARY KEY, session_id BIGINT, topic_id VARCHAR(64), kind VARCHAR(16), provider_task_id VARCHAR(120), status VARCHAR(20))");
        return db;
    }
}
