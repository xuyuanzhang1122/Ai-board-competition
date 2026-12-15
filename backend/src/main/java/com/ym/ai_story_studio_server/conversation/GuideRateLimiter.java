package com.ym.ai_story_studio_server.conversation;

import com.ym.ai_story_studio_server.common.ResultCode;
import com.ym.ai_story_studio_server.exception.BusinessException;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * In-memory per-IP hourly sliding window and global daily cap limiter for guided steps.
 */
@Service
public class GuideRateLimiter {
    public enum Category {
        TEXT, IMAGE, VIDEO
    }

    private static final Duration IP_WINDOW = Duration.ofHours(1);

    private final GuideRateLimitProperties properties;
    private final Clock clock;

    private final Object lock = new Object();
    private LocalDate currentDay;
    private final EnumMap<Category, Integer> globalDailyCounts = new EnumMap<>(Category.class);
    private final LinkedHashMap<String, EnumMap<Category, Deque<Instant>>> ipBuckets =
            new LinkedHashMap<>(64, 0.75f, true);

    @Autowired
    public GuideRateLimiter(GuideRateLimitProperties properties) {
        this(properties, Clock.systemDefaultZone());
    }

    public GuideRateLimiter(GuideRateLimitProperties properties, Clock clock) {
        this.properties = properties == null ? new GuideRateLimitProperties() : properties;
        this.clock = clock == null ? Clock.systemDefaultZone() : clock;
        this.currentDay = LocalDate.now(this.clock);
        resetDailyCounts();
    }

    public static Category categoryFor(GuideStep step) {
        if (step == null || step.kind() == null) return null;
        return switch (step.kind()) {
            case "topic", "direction", "script", "partial" -> Category.TEXT;
            case "image" -> Category.IMAGE;
            case "video" -> Category.VIDEO;
            default -> null;
        };
    }

    public void checkAndConsume(GuideStep step) {
        Category category = categoryFor(step);
        if (category == null || !properties.isEnabled()) return;
        checkAndConsume(category, resolveCurrentRequestIp());
    }

    public void checkAndConsume(GuideStep step, String clientIp) {
        Category category = categoryFor(step);
        if (category == null || !properties.isEnabled()) return;
        checkAndConsume(category, clientIp);
    }

    public void checkAndConsume(Category category, String clientIp) {
        checkAndConsume(category, clientIp, 1);
    }

    public void checkAndConsume(Category category, int count) {
        if (category == null || !properties.isEnabled()) return;
        checkAndConsume(category, resolveCurrentRequestIp(), count);
    }

    public void checkAndConsume(Category category, String clientIp, int count) {
        if (category == null || !properties.isEnabled()) return;
        int units = Math.max(1, count);
        Instant now = clock.instant();
        Instant cutoff = now.minus(IP_WINDOW);
        LocalDate today = LocalDate.now(clock);

        synchronized (lock) {
            if (!today.equals(currentDay)) {
                currentDay = today;
                resetDailyCounts();
            }

            // 1. Check global daily cap first
            int dailyLimit = globalLimit(category);
            int dailyUsed = globalDailyCounts.getOrDefault(category, 0);
            if (dailyUsed + units > dailyLimit) {
                throw new BusinessException(ResultCode.REQUEST_TOO_FREQUENT, globalCapMessage(category));
            }

            // 2. Check per-IP hourly sliding window (skipped when clientIp is null/blank)
            String normalizedIp = normalizeIp(clientIp);
            Deque<Instant> deque = null;
            if (normalizedIp != null) {
                int ipLimit = perIpLimit(category);
                EnumMap<Category, Deque<Instant>> bucket = ipBuckets.get(normalizedIp);
                if (bucket != null) {
                    deque = bucket.get(category);
                    if (deque != null) {
                        evictOld(deque, cutoff);
                    }
                }
                if (ipLimit <= 0) {
                    throw new BusinessException(ResultCode.REQUEST_TOO_FREQUENT, perIpMessage(category, ipLimit, 60));
                }
                int usedInWindow = deque == null ? 0 : deque.size();
                if (usedInWindow + units > ipLimit) {
                    Instant oldest = deque == null ? null : deque.peekFirst();
                    long waitMinutes = oldest == null ? 1L
                            : Math.max(1L, (long) Math.ceil(Duration.between(now, oldest.plus(IP_WINDOW)).toSeconds() / 60.0));
                    throw new BusinessException(ResultCode.REQUEST_TOO_FREQUENT, perIpMessage(category, ipLimit, waitMinutes));
                }
            }

            // 3. Both checks passed: record consumption
            globalDailyCounts.put(category, dailyUsed + units);
            if (normalizedIp != null) {
                EnumMap<Category, Deque<Instant>> bucket = ipBuckets.get(normalizedIp);
                if (bucket == null) {
                    evictIfNeeded(cutoff);
                    bucket = new EnumMap<>(Category.class);
                    ipBuckets.put(normalizedIp, bucket);
                }
                Deque<Instant> target = bucket.computeIfAbsent(category, k -> new ArrayDeque<>());
                for (int i = 0; i < units; i++) {
                    target.addLast(now);
                }
            }
        }
    }

    public String resolveCurrentRequestIp() {
        var attributes = RequestContextHolder.getRequestAttributes();
        if (!(attributes instanceof ServletRequestAttributes servletAttributes)) {
            return null;
        }
        return resolveClientIp(servletAttributes.getRequest());
    }

    public String resolveClientIp(HttpServletRequest request) {
        if (request == null) return null;
        if (properties.isTrustProxy()) {
            String realIp = normalizeIp(request.getHeader("X-Real-IP"));
            if (realIp != null) return realIp;
            String xff = request.getHeader("X-Forwarded-For");
            if (xff != null && !xff.isBlank()) {
                String[] parts = xff.split(",");
                for (int i = parts.length - 1; i >= 0; i--) {
                    String candidate = normalizeIp(parts[i]);
                    if (candidate != null) return candidate;
                }
            }
        }
        return normalizeIp(request.getRemoteAddr());
    }

    int trackedIpCount() {
        synchronized (lock) {
            return ipBuckets.size();
        }
    }

    private void resetDailyCounts() {
        for (Category c : Category.values()) {
            globalDailyCounts.put(c, 0);
        }
    }

    private void evictOld(Deque<Instant> deque, Instant cutoff) {
        while (!deque.isEmpty() && !deque.peekFirst().isAfter(cutoff)) {
            deque.pollFirst();
        }
    }

    private void evictIfNeeded(Instant cutoff) {
        int cap = Math.max(1, properties.getMaxTrackedIps());
        if (ipBuckets.size() < cap) return;
        Iterator<Map.Entry<String, EnumMap<Category, Deque<Instant>>>> it = ipBuckets.entrySet().iterator();
        while (it.hasNext()) {
            EnumMap<Category, Deque<Instant>> map = it.next().getValue();
            boolean anyActive = false;
            for (Deque<Instant> q : map.values()) {
                evictOld(q, cutoff);
                if (!q.isEmpty()) anyActive = true;
            }
            if (!anyActive) {
                it.remove();
            }
        }
        while (ipBuckets.size() >= cap) {
            Iterator<String> oldest = ipBuckets.keySet().iterator();
            if (!oldest.hasNext()) break;
            oldest.next();
            oldest.remove();
        }
    }

    private int perIpLimit(Category category) {
        var limits = properties.getPerIpHour();
        return switch (category) {
            case TEXT -> limits.getText();
            case IMAGE -> limits.getImage();
            case VIDEO -> limits.getVideo();
        };
    }

    private int globalLimit(Category category) {
        var limits = properties.getGlobalDay();
        return switch (category) {
            case TEXT -> limits.getText();
            case IMAGE -> limits.getImage();
            case VIDEO -> limits.getVideo();
        };
    }

    private static String perIpMessage(Category category, int limit, long waitMinutes) {
        String unit = switch (category) {
            case VIDEO -> "生成 " + limit + " 段视频";
            case IMAGE -> "生成 " + limit + " 张画面";
            case TEXT -> "发起 " + limit + " 次文字生成";
        };
        return "当前使用的人比较多，同一网络每小时最多" + unit + "，请 " + waitMinutes + " 分钟后再试";
    }

    private static String globalCapMessage(Category category) {
        return switch (category) {
            case VIDEO -> "今天的在线视频生成名额已用完，请改看已保存的预生成/历史结果，明天再试";
            case IMAGE -> "今天的在线画面生成名额已用完，请改看已保存的预生成/历史结果，明天再试";
            case TEXT -> "今天的在线文字生成名额已用完，请明天再试";
        };
    }

    private static String normalizeIp(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
