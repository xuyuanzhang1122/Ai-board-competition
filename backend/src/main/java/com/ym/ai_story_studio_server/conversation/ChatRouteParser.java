package com.ym.ai_story_studio_server.conversation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Accepts only one JSON object. Any other model text becomes an unparsed text route. */
public final class ChatRouteParser {
    private static final ObjectMapper JSON = new ObjectMapper();

    private ChatRouteParser() {}

    public static ChatRouteGuard.Decision parse(String raw) {
        if (raw == null || raw.isBlank()) return ChatRouteGuard.unparsed();
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) return ChatRouteGuard.unparsed();
        try {
            JsonNode node = JSON.readTree(raw.substring(start, end + 1));
            if (!node.isObject()) return ChatRouteGuard.unparsed();
            return new ChatRouteGuard.Decision(
                    node.path("modality").asText(""),
                    node.path("stage").asText("CHAT"),
                    node.path("needsConfirmation").asBoolean(false),
                    node.path("reason").asText(""));
        } catch (Exception error) {
            return ChatRouteGuard.unparsed();
        }
    }
}
