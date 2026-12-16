package com.ym.ai_story_studio_server.conversation;

import com.ym.ai_story_studio_server.workbench.ManagedPromptRenderer;
import org.springframework.stereotype.Service;
import java.util.Map;

/** Image and video intents stop here while the media provider is unavailable. */
@Service
public class MediaNoticeComposer {
    private final ManagedPromptRenderer renderer;

    public MediaNoticeComposer(ManagedPromptRenderer renderer) { this.renderer = renderer; }

    public String compose(String modality, String message) {
        boolean video = "VIDEO".equals(modality);
        String prompt = visualPrompt(video ? "SHOT_VIDEO" : "SHOT_IMAGE", video ? "VIDEO" : "IMAGE", message);
        String lead = video
                ? "视频生成尚未开通。本次已识别为视频意图，但没有调用出视频服务，也没有生成视频文件。"
                : "出图尚未开放。本次已识别为出图意图，但应用内图片供应商未接通，因此没有调用上游，也没有生成图片。";
        return lead + "\n\n可复制的画面提示词：\n\n```\n" + prompt + "\n```";
    }

    public String summary(String modality, String message) {
        String topic = message == null ? "" : message.trim().replaceAll("\\s+", " ");
        if (topic.length() > 80) topic = topic.substring(0, 80);
        return ("VIDEO".equals(modality) ? "视频未执行。画面：" : "出图未执行。画面：") + topic;
    }

    private String visualPrompt(String stage, String capability, String message) {
        String script = message == null ? "" : message.trim();
        if (script.length() > 4000) script = script.substring(0, 4000);
        try {
            return renderer.render(stage, Map.of("scriptText", script), capability).rendered();
        } catch (RuntimeException ignored) {
            return script;
        }
    }
}
