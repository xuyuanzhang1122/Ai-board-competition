package com.ym.ai_story_studio_server.conversation;

/** Common provider abstraction for guided image and video generation. */
public interface GuideMediaProvider {
    /**
     * Normalized video poll result.
     * status is one of: "PENDING", "SUCCEEDED", "FAILED".
     */
    record PollResult(String status, String url, String error) {}

    String id();
    String displayName();
    String imageModel();
    String videoModel();
    boolean configured();

    String generateImage(String prompt);
    String submitVideo(String prompt);
    PollResult pollVideo(String taskId);
}
