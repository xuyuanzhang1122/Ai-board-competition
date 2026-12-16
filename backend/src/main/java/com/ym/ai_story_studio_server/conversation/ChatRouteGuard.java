package com.ym.ai_story_studio_server.conversation;

import java.util.Set;
import java.util.regex.Pattern;

/** Product bounds around the published route JSON. Ambiguous requests stay text. */
public final class ChatRouteGuard {
    public record Decision(String modality, String stage, boolean needsConfirmation, String reason) {}

    private static final Pattern IMAGE = Pattern.compile("画一张|画一幅|画个|画图|生成图|生成一张|出一张|出图|帮我画|绘制|来一张");
    private static final Pattern VIDEO = Pattern.compile("生成视频|出视频|做视频|拍一段视频|来一段视频");
    private static final Pattern WRITING = Pattern.compile("写一段|写大纲|写剧本|帮我写|大纲|剧本|分镜|旁白|润色|改写|问询|描述|什么是|为什么|怎么");
    private static final Set<String> MODALITIES = Set.of("TEXT", "IMAGE", "VIDEO");
    private static final Set<String> STAGES = Set.of(
            "CHAT", "BRAINSTORM", "SCRIPT", "STORYBOARD", "STORYBOARD_PARTIAL",
            "ASSET_CHARACTER_DESCRIPTION", "ASSET_SCENE_DESCRIPTION", "ASSET_PROP_DESCRIPTION",
            "SHOT_IMAGE", "SHOT_VIDEO");

    private ChatRouteGuard() {}

    public static Decision unparsed() {
        return new Decision("TEXT", "CHAT", false, "路由结果无法解析，按文字处理");
    }

    public static Decision apply(String message, String attachmentNote, Decision model) {
        String text = message == null ? "" : message;
        boolean image = IMAGE.matcher(text).find();
        boolean video = VIDEO.matcher(text).find() && !image;
        boolean writing = WRITING.matcher(text).find();
        if (image && writing) return textDecision(text, "同时出现写作和出图要求，默认文字");
        if (image) return new Decision("IMAGE", "SHOT_IMAGE", false, "明确的出图请求");
        if (video && !writing) return new Decision("VIDEO", "SHOT_VIDEO", false, "明确的视频请求");
        Decision asset = assetDecision(text);
        if (asset != null) return asset;
        boolean structured = text.contains("【创作简报】") || text.contains("故事方向") || text.contains("大纲")
                || text.contains("剧本") || text.contains("分镜") || text.contains("局部") || text.contains("重生成");
        boolean attachment = attachmentNote != null && attachmentNote.startsWith("消息中提到");
        if (!structured) {
            return new Decision("TEXT", "CHAT", false, attachment
                    ? "附件不能单独触发出图，按文字处理" : "写作、润色、问询或未明确的请求");
        }
        Decision inferred = textDecision(text, "按消息内容选择文字阶段");
        Decision base = sanitize(model);
        if ("IMAGE".equals(base.modality()) || "VIDEO".equals(base.modality())) return inferred;
        if (!"CHAT".equals(inferred.stage())) return inferred;
        return "CHAT".equals(base.stage()) ? inferred : base;
    }

    private static Decision assetDecision(String text) {
        if (text.contains("角色") && (text.contains("外貌") || text.contains("描述"))) {
            return new Decision("TEXT", "ASSET_CHARACTER_DESCRIPTION", false, "复用角色描述模板");
        }
        if (text.contains("场景") && text.contains("描述") && !text.contains("画")) {
            return new Decision("TEXT", "ASSET_SCENE_DESCRIPTION", false, "复用场景描述模板");
        }
        if (text.contains("道具") && (text.contains("描述") || text.contains("外观"))) {
            return new Decision("TEXT", "ASSET_PROP_DESCRIPTION", false, "复用道具描述模板");
        }
        return null;
    }

    private static Decision textDecision(String text, String reason) {
        if (text.contains("【创作简报】") || text.contains("故事方向") || text.contains("故事大纲") || text.contains("大纲")) {
            return new Decision("TEXT", "BRAINSTORM", true, reason);
        }
        if (text.contains("局部") || text.contains("重生成")) {
            return new Decision("TEXT", "STORYBOARD_PARTIAL", false, reason);
        }
        if (text.contains("分镜")) return new Decision("TEXT", "STORYBOARD", true, reason);
        if (text.contains("剧本")) return new Decision("TEXT", "SCRIPT", true, reason);
        return new Decision("TEXT", "CHAT", false, reason);
    }

    private static Decision sanitize(Decision model) {
        if (model == null || model.modality() == null || !MODALITIES.contains(model.modality())) return unparsed();
        String stage = model.stage() != null && STAGES.contains(model.stage()) ? model.stage() : "CHAT";
        boolean confirm = model.needsConfirmation() || Set.of("BRAINSTORM", "SCRIPT", "STORYBOARD").contains(stage);
        String reason = model.reason() == null || model.reason().isBlank() ? "已发布路由" : model.reason();
        if (reason.length() > 200) reason = reason.substring(0, 200);
        return new Decision(model.modality(), stage, confirm, reason);
    }
}
