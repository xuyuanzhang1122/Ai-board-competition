package com.ym.ai_story_studio_server.conversation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Agnes AI image and video client. The key never leaves this client. */
public final class AgnesMediaClient implements GuideMediaProvider {
    public static final String ID = "AGNES";
    public static final String DISPLAY_NAME = "Agnes AI";
    public static final String IMAGE_MODEL = "agnes-image-2.5-flash";
    public static final String VIDEO_MODEL = "agnes-video-2.5-flash";
    public static final String BASE = "https://api.agnes-ai.cn";

    public interface Transport {
        String post(String path, String json, String apiKey);
        String get(String path, String apiKey);
    }

    private final String apiKey;
    private final Transport transport;
    private final ObjectMapper json;

    public AgnesMediaClient(String apiKey, Transport transport, ObjectMapper json) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.transport = transport;
        this.json = json;
    }

    public static AgnesMediaClient live(String apiKey) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
        Transport transport = new Transport() {
            @Override
            public String post(String path, String body, String key) {
                Duration timeout = path.contains("/images/") ? Duration.ofSeconds(90) : Duration.ofSeconds(60);
                return exchange("POST", path, body, key, http, timeout);
            }

            @Override
            public String get(String path, String key) {
                return exchange("GET", path, null, key, http, Duration.ofSeconds(60));
            }
        };
        return new AgnesMediaClient(apiKey, transport, new ObjectMapper());
    }

    @Override public String id() { return ID; }
    @Override public String displayName() { return DISPLAY_NAME; }
    @Override public String imageModel() { return IMAGE_MODEL; }
    @Override public String videoModel() { return VIDEO_MODEL; }
    @Override public boolean configured() { return !apiKey.isBlank(); }

    public static String mapImageRatio(String aspectRatio) {
        if (aspectRatio == null || aspectRatio.isBlank()) return "16:9";
        return switch (aspectRatio.trim()) {
            case "16:9", "9:16", "1:1", "4:3", "3:4" -> aspectRatio.trim();
            case "21:9", "2:1", "3:2" -> "16:9";
            case "1:2", "2:3" -> "9:16";
            default -> "16:9";
        };
    }

    public static String mapVideoAspectRatio(String aspectRatio) {
        if (aspectRatio == null || aspectRatio.isBlank()) return "16:9";
        return switch (aspectRatio.trim()) {
            case "9:16", "1:2", "2:3", "3:4" -> "9:16";
            case "1:1" -> "1:1";
            default -> "16:9";
        };
    }

    public String imageRequest(String prompt) {
        return imageRequest(prompt, "16:9");
    }

    public String imageRequest(String prompt, String aspectRatio) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", IMAGE_MODEL);
        body.put("prompt", clip(prompt, 2000));
        body.put("size", "1K");
        body.put("ratio", mapImageRatio(aspectRatio));
        body.put("extra_body", Map.of("response_format", "url"));
        return write(body);
    }

    public String videoRequest(String prompt) {
        return videoRequest(prompt, "16:9", 5);
    }

    public String videoRequest(String prompt, String aspectRatio, Integer seconds) {
        int sec = (seconds != null && seconds >= 8) ? 10 : 5;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", VIDEO_MODEL);
        body.put("prompt", clip(prompt, 2000));
        body.put("seconds", String.valueOf(sec));
        body.put("mode", "text");
        body.put("size", "720P");
        body.put("aspect_ratio", mapVideoAspectRatio(aspectRatio));
        return write(body);
    }

    @Override
    public String generateImage(String prompt) {
        return generateImage(prompt, "16:9");
    }

    public String generateImage(String prompt, String aspectRatio) {
        requireKey();
        JsonNode node = read(transport.post("/v1/images/generations", imageRequest(prompt, aspectRatio), apiKey));
        return requireUrl(node.path("data").path(0).path("url").asText(""));
    }

    @Override
    public String submitVideo(String prompt) {
        return submitVideo(prompt, "16:9", 5);
    }

    public String submitVideo(String prompt, String aspectRatio, Integer seconds) {
        requireKey();
        JsonNode node = read(transport.post("/v1/videos", videoRequest(prompt, aspectRatio, seconds), apiKey));
        String id = firstNonBlank(
                node.path("id").asText(""),
                node.path("video_id").asText(""),
                node.path("task_id").asText(""));
        if (id.isBlank()) {
            throw new MediaProviderException(DISPLAY_NAME, 0, false, "Agnes AI 没有返回视频任务编号");
        }
        return id;
    }

    @Override
    public PollResult pollVideo(String taskId) {
        requireKey();
        String encoded = URLEncoder.encode(taskId, StandardCharsets.UTF_8);
        String path = "/agnesapi?video_id=" + encoded + "&model_name=" + VIDEO_MODEL;
        JsonNode node = read(transport.get(path, apiKey));
        String rawStatus = node.path("status").asText("").trim().toLowerCase(Locale.ROOT);
        String url = firstNonBlank(node.path("url").asText(""), node.path("video_url").asText(""));
        String error = extractError(node);
        String status = switch (rawStatus) {
            case "completed", "succeeded", "success" -> "SUCCEEDED";
            case "failed", "fail", "error", "canceled", "cancelled" -> "FAILED";
            default -> "PENDING";
        };
        return new PollResult(status, url, error);
    }

    private void requireKey() {
        if (!configured()) throw new MediaProviderException(DISPLAY_NAME, 0, false, "Agnes AI 密钥未配置");
    }

    private String requireUrl(String value) {
        if (value == null || value.isBlank() || (!value.startsWith("https://") && !value.startsWith("http://"))) {
            throw new MediaProviderException(DISPLAY_NAME, 0, false, "Agnes AI 没有返回可用的媒体地址");
        }
        return value;
    }

    private JsonNode read(String body) {
        try {
            return json.readTree(body == null ? "" : body);
        } catch (Exception error) {
            throw new MediaProviderException(DISPLAY_NAME, 0, false, "Agnes AI 响应无法读取", error);
        }
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (Exception error) {
            throw new MediaProviderException(DISPLAY_NAME, 0, false, "Agnes AI 请求无法构造", error);
        }
    }

    private static String extractError(JsonNode node) {
        JsonNode err = node.path("error");
        if (err.isObject()) {
            String nested = firstNonBlank(err.path("message").asText(""), err.path("code").asText(""));
            if (!nested.isBlank()) return nested;
        } else if (err.isTextual() && !err.asText().isBlank()) {
            return err.asText();
        }
        return firstNonBlank(node.path("message").asText(""), node.path("code").asText(""));
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) return value;
        }
        return "";
    }

    private static String clip(String value, int max) {
        String text = value == null ? "" : value.trim();
        return text.length() <= max ? text : text.substring(0, max);
    }

    private static String exchange(String method, String path, String body, String key, HttpClient http, Duration timeout) {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(BASE + path))
                    .timeout(timeout)
                    .header("Authorization", "Bearer " + key)
                    .header("Content-Type", "application/json");
            if ("POST".equals(method)) builder.POST(HttpRequest.BodyPublishers.ofString(body));
            else builder.GET();
            HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            int code = response.statusCode();
            if (code < 200 || code >= 300) {
                boolean isTransient = MediaProviderException.isTransientStatus(code);
                String detail = summarizeBody(response.body());
                String message = detail.isEmpty()
                        ? "Agnes AI 接口返回 " + code
                        : "Agnes AI 接口返回 " + code + "（" + detail + "）";
                throw new MediaProviderException(DISPLAY_NAME, code, isTransient, message);
            }
            return response.body();
        } catch (MediaProviderException error) {
            throw error;
        } catch (Exception error) {
            throw new MediaProviderException(DISPLAY_NAME, 0, true, "Agnes AI 接口无法连接", error);
        }
    }

    private static String summarizeBody(String body) {
        if (body == null || body.isBlank()) return "";
        String cleaned = body.replaceAll("\\s+", " ").trim();
        if (cleaned.contains("video_queue_full")) return "video_queue_full";
        return cleaned.length() > 100 ? cleaned.substring(0, 100) : cleaned;
    }
}
