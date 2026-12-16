package com.ym.ai_story_studio_server.conversation;

/** Whole-message tokens for the guided demo. Free prose and uploads never match. */
public record GuideStep(String kind, String argument) {
    public boolean media() { return "image".equals(kind) || "video".equals(kind); }

    public static GuideStep parse(String raw) {
        if (raw == null) return null;
        String text = raw.trim();
        if (!text.matches("guide:[a-z0-9:-]{1,80}") || text.contains("文档") || text.contains("照片")) return null;
        String[] parts = text.split(":", 3);
        if (parts.length < 2 || !"guide".equals(parts[0])) return null;
        String kind = parts[1];
        String argument = parts.length == 3 ? parts[2] : "";
        boolean ok = switch (kind) {
            case "topic" -> argument.matches("eight-immortals|qi-jiguang|su-shi");
            case "direction" -> argument.matches("[123]");
            case "lock", "partial" -> argument.matches("[1-8]");
            case "script", "board", "unlock", "export", "project", "image", "video" -> argument.isEmpty();
            default -> false;
        };
        return ok ? new GuideStep(kind, argument) : null;
    }
}
