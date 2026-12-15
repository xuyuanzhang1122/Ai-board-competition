package com.ym.ai_story_studio_server.conversation;

import com.ym.ai_story_studio_server.conversation.ConversationStudio.Handled;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import java.util.List;

/** Guided demo is the default. Turning it off is an explicit team setting, still checked on the server. */
@Service
public class GuideConversation {
    private final boolean enabled;
    private final ConversationStudio studio;
    private final GuideMediaService media;

    public GuideConversation(@Value("${competition.guide.enabled:true}") boolean enabled,
                             ConversationStudio studio, GuideMediaService media) {
        this.enabled = enabled;
        this.studio = studio;
        this.media = media;
    }

    public boolean enabled() { return enabled; }

    public List<GuideTopics.Card> topics() { return GuideTopics.cards(); }

    public Handled media(long sessionId, GuideStep step) { return media.respond(sessionId, step); }

    public Handled prepareMedia(long sessionId, GuideStep step) { return media.prepare(sessionId, step); }

    public void enqueueMedia(long messageId, long sessionId, String topicId, String kind) {
        media.enqueueTask(messageId, sessionId, topicId, "video".equals(kind) ? "VIDEO" : "IMAGE");
    }

    public void executeImageTask(long messageId) {
        media.executeImageTask(messageId);
    }

    public void cancelMedia(long messageId) {
        media.cancel(messageId);
    }

    public void remember(long messageId, long sessionId, String topicId, String kind, String taskId) {
        media.remember(messageId, sessionId, topicId, "video".equals(kind) ? "VIDEO" : "IMAGE", taskId);
    }

    public void synchronize() {
        if (enabled) media.synchronize();
    }
}
