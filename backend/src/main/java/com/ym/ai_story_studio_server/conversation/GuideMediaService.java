package com.ym.ai_story_studio_server.conversation;

import com.ym.ai_story_studio_server.conversation.ConversationStudio.Handled;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Guided image and video only. Missing key or a failed call never becomes a fake success. */
@Service
public class GuideMediaService {
    private final JdbcTemplate db;
    private final ConversationStudio studio;
    private final ZhipuMediaClient zhipu;

    @Autowired
    public GuideMediaService(JdbcTemplate db, ConversationStudio studio,
                             @Value("${ZHIPU_API_KEY:}") String apiKey) {
        this(db, studio, ZhipuMediaClient.live(apiKey));
    }

    GuideMediaService(JdbcTemplate db, ConversationStudio studio, ZhipuMediaClient zhipu) {
        this.db = db;
        this.studio = studio;
        this.zhipu = zhipu;
    }

    public Handled respond(long sessionId, GuideStep step) {
        String topic = studio.topicId(sessionId);
        if (topic == null) return text("请先点选一个已准备的标题，再生成它的画面或短视频。");
        boolean video = "video".equals(step.kind());
        String prompt = GuideTopics.visualPrompt(topic);
        if (!zhipu.configured()) return fallback(topic, video, "智谱密钥未配置，没有发起在线生成。");
        try {
            if (!video) {
                String url = zhipu.generateImage(prompt);
                return media("现场生成。模型 " + ZhipuMediaClient.IMAGE_MODEL + "。这是本次调用智谱接口得到的画面。", "IMAGE", url, "SUCCEEDED", null);
            }
            String task = zhipu.submitVideo(prompt);
            return media("正在向智谱提交这个标题的短视频。模型 " + ZhipuMediaClient.VIDEO_MODEL + "。完成后才会显示成片。", "VIDEO", null, "PENDING", task);
        } catch (RuntimeException error) {
            return fallback(topic, video, "在线生成失败：" + safe(error.getMessage()) + "。");
        }
    }

    public void remember(long messageId, long sessionId, String topicId, String kind, String taskId) {
        if (taskId == null || taskId.isBlank()) return;
        db.update("INSERT INTO guide_media_tasks(message_id,session_id,topic_id,kind,provider_task_id,status) VALUES(?,?,?,?,?,'PENDING')",
                messageId, sessionId, topicId, kind, taskId);
    }

    public void synchronize() {
        var rows = db.queryForList("SELECT message_id, provider_task_id, kind FROM guide_media_tasks WHERE status='PENDING'");
        for (var row : rows) {
            long messageId = ((Number) row.get("message_id")).longValue();
            String taskId = String.valueOf(row.get("provider_task_id"));
            try {
                if (!"VIDEO".equals(row.get("kind"))) continue;
                ZhipuMediaClient.VideoPoll poll = zhipu.queryVideo(taskId);
                if ("SUCCESS".equals(poll.status()) && poll.url() != null && poll.url().startsWith("https://")) {
                    db.update("UPDATE toolbox_chat_messages SET status='SUCCEEDED', content=?, result_url=? WHERE id=? AND status IN ('PENDING','RUNNING')",
                            "现场生成。模型 " + ZhipuMediaClient.VIDEO_MODEL + "。这是本次调用智谱接口得到的短视频。", poll.url(), messageId);
                    db.update("UPDATE guide_media_tasks SET status='SUCCEEDED' WHERE message_id=?", messageId);
                } else if ("FAIL".equals(poll.status())) {
                    fail(messageId, "在线短视频失败：" + safe(poll.error()) + "。");
                }
            } catch (RuntimeException error) {
                fail(messageId, "查询智谱短视频失败：" + safe(error.getMessage()) + "。");
            }
        }
    }

    private void fail(long messageId, String reason) {
        var topicRows = db.queryForList("SELECT topic_id FROM guide_media_tasks WHERE message_id=?", messageId);
        String topic = topicRows.isEmpty() ? null : String.valueOf(topicRows.get(0).get("topic_id"));
        Handled fallback = fallback(topic, true, reason);
        if (fallback.resultUrl() != null) {
            db.update("UPDATE toolbox_chat_messages SET status='SUCCEEDED', type=?, content=?, result_url=? WHERE id=? AND status IN ('PENDING','RUNNING')",
                    fallback.assistantType(), fallback.content(), fallback.resultUrl(), messageId);
        } else {
            db.update("UPDATE toolbox_chat_messages SET status='SUCCEEDED', type='TEXT', content=?, result_url=NULL WHERE id=? AND status IN ('PENDING','RUNNING')",
                    fallback.content(), messageId);
        }
        db.update("UPDATE guide_media_tasks SET status='FAILED' WHERE message_id=?", messageId);
    }

    private Handled fallback(String topic, boolean video, String reason) {
        Preset preset = topic == null ? null : preset(topic, video ? "VIDEO" : "IMAGE");
        if (preset == null) {
            return text(reason + "也没有这个标题已保存的预生成结果，所以没有展示画面或视频。");
        }
        return media(reason + "下面展示该标题已保存的预生成/历史结果，不是这次在线调用的结果。\n" + preset.caption, video ? "VIDEO" : "IMAGE", preset.url, "SUCCEEDED", null);
    }

    private Preset preset(String topic, String kind) {
        var rows = db.queryForList("SELECT media_url, caption FROM guide_preset_media WHERE topic_id=? AND kind=?", topic, kind);
        if (rows.isEmpty()) return null;
        String url = String.valueOf(rows.get(0).get("media_url"));
        if (!url.startsWith("https://")) return null;
        return new Preset(url, String.valueOf(rows.get(0).get("caption")));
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

    private record Preset(String url, String caption) {}
}
