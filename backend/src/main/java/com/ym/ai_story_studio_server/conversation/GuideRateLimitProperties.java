package com.ym.ai_story_studio_server.conversation;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Configurable in-memory rate limits for guided mode.
 */
@Data
@Component
@ConfigurationProperties(prefix = "guide.rate-limit")
public class GuideRateLimitProperties {
    private boolean enabled = true;
    private boolean trustProxy = true;
    private int maxTrackedIps = 10_000;
    private Limits perIpHour = new Limits(30, 12, 3);
    private Limits globalDay = new Limits(400, 300, 40);

    @Data
    public static class Limits {
        private int text;
        private int image;
        private int video;

        public Limits() {}

        public Limits(int text, int image, int video) {
            this.text = text;
            this.image = image;
            this.video = video;
        }
    }
}
