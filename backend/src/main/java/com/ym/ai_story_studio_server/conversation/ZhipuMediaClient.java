package com.ym.ai_story_studio_server.conversation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/** CogView-3-Flash and CogVideoX-Flash. The key never leaves this client. */
public final class ZhipuMediaClient implements GuideMediaProvider {
    public static final String ID = "ZHIPU";
    public static final String DISPLAY_NAME = "智谱";
    public static final String IMAGE_MODEL = "cogview-3-flash";
    public static final String VIDEO_MODEL = "cogvideox-flash";
    public static final String BASE = "https://open.bigmodel.cn/api/paas/v4";

    public interface Transport {
        String post(String path, String json, String apiKey);
        String get(String path, String apiKey);
    }

    public record VideoPoll(String status, String url, String error) {}

    private final String apiKey;
    private final Transport transport;
    private final ObjectMapper json;

    public ZhipuMediaClient(String apiKey, Transport transport, ObjectMapper json) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.transport = transport;
        this.json = json;
    }

    public static ZhipuMediaClient live(String apiKey) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
        Transport transport = new Transport() {
            @Override public String post(String path, String body, String key) { return exchange("POST", path, body, key, http); }
            @Override public String get(String path, String key) { return exchange("GET", path, null, key, http); }
        };
        return new ZhipuMediaClient(apiKey, transport, new ObjectMapper());
    }

    @Override public String id() { return ID; }
    @Override public String displayName() { return DISPLAY_NAME; }
    @Override public String imageModel() { return IMAGE_MODEL; }
    @Override public String videoModel() { return VIDEO_MODEL; }
    @Override public boolean configured() { return !apiKey.isBlank(); }

    public static String mapImageSize(String aspectRatio) {
        if (aspectRatio == null || aspectRatio.isBlank()) return "1440x720";
        return switch (aspectRatio.trim()) {
            case "1:1" -> "1024x1024";
            case "9:16", "1:2", "2:3" -> "768x1344";
            case "3:4" -> "864x1152";
            case "4:3" -> "1152x864";
            default -> "1440x720";
        };
    }

    public static String mapVideoSize(String aspectRatio) {
        if (aspectRatio == null || aspectRatio.isBlank()) return "1280x720";
        return switch (aspectRatio.trim()) {
            case "9:16", "1:2", "2:3", "3:4" -> "720x1280";
            case "1:1" -> "1024x1024";
            default -> "1280x720";
        };
    }

    public String imageRequest(String prompt) {
        return imageRequest(prompt, null);
    }

    public String imageRequest(String prompt, String aspectRatio) {
        return write(Map.of("model", IMAGE_MODEL, "prompt", clip(prompt, 1000), "size", mapImageSize(aspectRatio)));
    }

    public String videoRequest(String prompt) {
        return videoRequest(prompt, null);
    }

    public String videoRequest(String prompt, String aspectRatio) {
        return write(Map.of("model", VIDEO_MODEL, "prompt", clip(prompt, 500), "size", mapVideoSize(aspectRatio), "fps", 30));
    }

    @Override
    public String generateImage(String prompt) {
        return generateImage(prompt, null);
    }

    public String generateImage(String prompt, String aspectRatio) {
        requireKey();
        String body = imageRequest(prompt, aspectRatio);
        return url(read(transport.post("/images/generations", body, apiKey)).path("data").path(0).path("url").asText(""));
    }

    @Override
    public String submitVideo(String prompt) {
        return submitVideo(prompt, null);
    }

    public String submitVideo(String prompt, String aspectRatio) {
        requireKey();
        JsonNode node = read(transport.post("/videos/generations", videoRequest(prompt, aspectRatio), apiKey));
        String id = node.path("id").asText("");
        if (id.isBlank()) throw new MediaProviderException(DISPLAY_NAME, 0, false, "智谱没有返回视频任务编号");
        return id;
    }

    public VideoPoll queryVideo(String taskId) {
        requireKey();
        JsonNode node = read(transport.get("/async-result/" + taskId, apiKey));
        String status = node.path("task_status").asText("");
        String url = node.path("video_result").path(0).path("url").asText("");
        String error = node.path("message").asText(node.path("error").path("message").asText(""));
        return new VideoPoll(status, url, error);
    }

    @Override
    public PollResult pollVideo(String taskId) {
        VideoPoll poll = queryVideo(taskId);
        String raw = poll.status() == null ? "" : poll.status().trim().toUpperCase();
        String status = switch (raw) {
            case "SUCCESS", "SUCCEEDED", "COMPLETED" -> "SUCCEEDED";
            case "FAIL", "FAILED", "ERROR" -> "FAILED";
            default -> "PENDING";
        };
        return new PollResult(status, poll.url(), poll.error());
    }

    private void requireKey() {
        if (!configured()) throw new MediaProviderException(DISPLAY_NAME, 0, false, "智谱密钥未配置");
    }

    private String url(String value) {
        if (value.isBlank() || !value.startsWith("https://")) {
            throw new MediaProviderException(DISPLAY_NAME, 0, false, "智谱没有返回可用的媒体地址");
        }
        return value;
    }

    private JsonNode read(String body) {
        try { return json.readTree(body == null ? "" : body); }
        catch (Exception error) { throw new MediaProviderException(DISPLAY_NAME, 0, false, "智谱响应无法读取", error); }
    }

    private String write(Object value) {
        try { return json.writeValueAsString(value); }
        catch (Exception error) { throw new MediaProviderException(DISPLAY_NAME, 0, false, "智谱请求无法构造", error); }
    }

    private static String clip(String value, int max) {
        String text = value == null ? "" : value.trim();
        return text.length() <= max ? text : text.substring(0, max);
    }

    private static String exchange(String method, String path, String body, String key, HttpClient http) {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(BASE + path))
                    .timeout(Duration.ofSeconds(60))
                    .header("Authorization", "Bearer " + key)
                    .header("Content-Type", "application/json");
            if ("POST".equals(method)) builder.POST(HttpRequest.BodyPublishers.ofString(body));
            else builder.GET();
            HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            int code = response.statusCode();
            if (code < 200 || code >= 300) {
                throw new MediaProviderException(DISPLAY_NAME, code, MediaProviderException.isTransientStatus(code),
                        "智谱接口返回 " + code);
            }
            return response.body();
        } catch (MediaProviderException error) {
            throw error;
        } catch (Exception error) {
            throw new MediaProviderException(DISPLAY_NAME, 0, true, "智谱接口无法连接", error);
        }
    }
}
