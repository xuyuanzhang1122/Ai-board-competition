package com.ym.ai_story_studio_server.conversation;

import com.ym.ai_story_studio_server.common.ResultCode;
import com.ym.ai_story_studio_server.exception.BusinessException;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GuideRateLimiterTest {

    static final class MutableClock extends Clock {
        private Instant current;
        private final ZoneId zone;

        MutableClock(Instant start, ZoneId zone) {
            this.current = start;
            this.zone = zone;
        }

        void advance(Duration duration) {
            this.current = this.current.plus(duration);
        }

        @Override public ZoneId getZone() { return zone; }
        @Override public Clock withZone(ZoneId zone) { return new MutableClock(current, zone); }
        @Override public Instant instant() { return current; }
    }

    @Test
    void perIpHourlyWindowRejectsAndRecoversAndKeepsIpsIndependent() {
        var props = new GuideRateLimitProperties();
        props.getPerIpHour().setVideo(2);
        var clock = new MutableClock(Instant.parse("2026-12-15T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
        var limiter = new GuideRateLimiter(props, clock);
        var video = GuideStep.parse("guide:video");

        limiter.checkAndConsume(video, "1.2.3.4");
        clock.advance(Duration.ofMinutes(10));
        limiter.checkAndConsume(video, "1.2.3.4");

        assertThatThrownBy(() -> limiter.checkAndConsume(video, "1.2.3.4"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getCode()).isEqualTo(ResultCode.REQUEST_TOO_FREQUENT.getCode());
                    assertThat(be.getMessage()).contains("同一网络每小时最多生成 2 段视频").contains("50 分钟后再试");
                });

        // Independent IP is unaffected
        limiter.checkAndConsume(video, "5.6.7.8");

        // After 50 more minutes (1 hour from first call), oldest expires and 1.2.3.4 recovers
        clock.advance(Duration.ofMinutes(50));
        limiter.checkAndConsume(video, "1.2.3.4");
    }

    @Test
    void globalDailyCapRejectsAndResetsNextCalendarDay() {
        var props = new GuideRateLimitProperties();
        props.getPerIpHour().setVideo(10);
        props.getGlobalDay().setVideo(2);
        var clock = new MutableClock(Instant.parse("2026-12-15T15:30:00Z"), ZoneId.of("Asia/Shanghai")); // 23:30 CST
        var limiter = new GuideRateLimiter(props, clock);
        var video = GuideStep.parse("guide:video");

        limiter.checkAndConsume(video, "10.0.0.1");
        limiter.checkAndConsume(video, "10.0.0.2");

        assertThatThrownBy(() -> limiter.checkAndConsume(video, "10.0.0.3"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("今天的在线视频生成名额已用完")
                .hasMessageContaining("预生成/历史结果");

        // Advance past midnight CST -> 00:05 next day
        clock.advance(Duration.ofMinutes(35));
        limiter.checkAndConsume(video, "10.0.0.3");
    }

    @Test
    void disabledFlagAndFreeStepsAreNeverLimited() {
        var props = new GuideRateLimitProperties();
        props.getPerIpHour().setText(0);
        props.getGlobalDay().setText(0);
        props.setEnabled(false);
        var limiter = new GuideRateLimiter(props, Clock.fixed(Instant.parse("2026-12-15T02:00:00Z"), ZoneId.of("Asia/Shanghai")));

        limiter.checkAndConsume(GuideStep.parse("guide:topic:eight-immortals"), "1.1.1.1");

        props.setEnabled(true);
        for (String free : new String[]{"guide:board", "guide:lock:1", "guide:unlock", "guide:export", "guide:project"}) {
            limiter.checkAndConsume(GuideStep.parse(free), "1.1.1.1");
        }
    }

    @Test
    void trustProxyHeaderParsingPrefersRealIpThenLastXffThenRemoteAddr() {
        var props = new GuideRateLimitProperties();
        props.setTrustProxy(true);
        var limiter = new GuideRateLimiter(props);

        MockHttpServletRequest req1 = new MockHttpServletRequest();
        req1.setRemoteAddr("127.0.0.1");
        req1.addHeader("X-Real-IP", "203.0.113.5");
        req1.addHeader("X-Forwarded-For", "198.51.100.1, 198.51.100.2");
        assertThat(limiter.resolveClientIp(req1)).isEqualTo("203.0.113.5");

        MockHttpServletRequest req2 = new MockHttpServletRequest();
        req2.setRemoteAddr("127.0.0.1");
        req2.addHeader("X-Forwarded-For", "198.51.100.1, 198.51.100.9");
        assertThat(limiter.resolveClientIp(req2)).isEqualTo("198.51.100.9");

        MockHttpServletRequest req3 = new MockHttpServletRequest();
        req3.setRemoteAddr("10.0.0.7");
        assertThat(limiter.resolveClientIp(req3)).isEqualTo("10.0.0.7");

        // When trust-proxy is false, ignore headers
        props.setTrustProxy(false);
        assertThat(limiter.resolveClientIp((HttpServletRequest) req1)).isEqualTo("127.0.0.1");
    }

    @Test
    void trackedIpMapIsBoundedByMaxTrackedIps() {
        var props = new GuideRateLimitProperties();
        props.setMaxTrackedIps(3);
        var limiter = new GuideRateLimiter(props, Clock.fixed(Instant.parse("2026-12-15T02:00:00Z"), ZoneId.of("Asia/Shanghai")));
        var text = GuideStep.parse("guide:topic:eight-immortals");

        for (int i = 1; i <= 6; i++) {
            limiter.checkAndConsume(text, "10.0.0." + i);
        }
        assertThat(limiter.trackedIpCount()).isLessThanOrEqualTo(3);
    }

    @Test
    void defaultLimitsAllowGuidedImageBatchesAndKeepVideoAndTextDefaults() {
        var props = new GuideRateLimitProperties();
        assertThat(props.getPerIpHour().getText()).isEqualTo(30);
        assertThat(props.getPerIpHour().getImage()).isEqualTo(60);
        assertThat(props.getPerIpHour().getVideo()).isEqualTo(3);
        assertThat(props.getGlobalDay().getText()).isEqualTo(400);
        assertThat(props.getGlobalDay().getImage()).isEqualTo(600);
        assertThat(props.getGlobalDay().getVideo()).isEqualTo(40);

        var limiter = new GuideRateLimiter(props, Clock.fixed(Instant.parse("2026-12-15T02:00:00Z"), ZoneId.of("Asia/Shanghai")));
        // One-click generate all character/prop/scene images (~19) + shot images fits comfortably in 60/hour
        limiter.checkAndConsume(GuideRateLimiter.Category.IMAGE, "192.0.2.10", 19);
        limiter.checkAndConsume(GuideRateLimiter.Category.IMAGE, "192.0.2.10", 41);

        assertThatThrownBy(() -> limiter.checkAndConsume(GuideRateLimiter.Category.IMAGE, "192.0.2.10", 1))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("同一网络每小时最多生成 60 张画面");
    }
}
