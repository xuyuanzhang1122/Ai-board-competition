package com.ym.ai_story_studio_server.conversation;

public interface ConversationRouter {
    record RouteInput(String model, String message, String context, String attachmentNote) {}
    record Route(String modality, String stage, boolean needsConfirmation, String systemPrompt) {}

    Route route(RouteInput input);
}
