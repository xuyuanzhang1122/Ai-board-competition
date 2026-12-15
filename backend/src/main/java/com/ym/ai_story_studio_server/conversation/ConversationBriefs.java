package com.ym.ai_story_studio_server.conversation;

import com.ym.ai_story_studio_server.creation.CreationTypes.Brief;
import com.ym.ai_story_studio_server.creation.CreationTypes.Source;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Optional brief. Audience, channel and goal may stay empty. */
public final class ConversationBriefs {
    private static final Pattern FIELD = Pattern.compile("(?m)^(题材|受众|渠道|目标|时长|画幅|资料|来源)：[ \\t]*(.*)$");
    private static final Set<String> RATIOS = Set.of("16:9", "9:16", "1:1", "21:9");

    private ConversationBriefs() {}

    public static Brief parse(String content) {
        String raw = content == null ? "" : content;
        Map<String, String> fields = fields(raw);
        String theme = clean(fields.get("题材"), 500);
        if (theme.isBlank()) {
            String stripped = raw.replace("【创作简报】", "").trim();
            int newline = stripped.indexOf('\n');
            theme = clean(newline >= 0 ? stripped.substring(0, newline) : stripped, 500);
        }
        if (theme.isBlank()) theme = "未命名创作";
        int duration = 30;
        Matcher digits = Pattern.compile("(\\d{1,3})").matcher(fields.getOrDefault("时长", ""));
        if (digits.find()) duration = Integer.parseInt(digits.group(1));
        if (duration < 15) duration = 15;
        if (duration > 90) duration = 90;
        String ratio = fields.getOrDefault("画幅", "").trim();
        if (!RATIOS.contains(ratio)) ratio = "16:9";
        String materials = fields.containsKey("资料") ? fields.get("资料").trim() : raw.trim();
        if (materials.length() > 11000) materials = materials.substring(0, 11000);
        return new Brief(theme, empty(fields.get("受众")), empty(fields.get("渠道")), empty(fields.get("目标")),
                duration, ratio, materials, sources(fields.get("来源")));
    }

    private static Map<String, String> fields(String content) {
        Matcher matcher = FIELD.matcher(content);
        List<Integer> starts = new ArrayList<>();
        List<Integer> ends = new ArrayList<>();
        List<String> names = new ArrayList<>();
        List<String> heads = new ArrayList<>();
        while (matcher.find()) {
            starts.add(matcher.start());
            ends.add(matcher.end());
            names.add(matcher.group(1));
            heads.add(matcher.group(2));
        }
        Map<String, String> found = new LinkedHashMap<>();
        for (int i = 0; i < names.size(); i++) {
            String rest = content.substring(ends.get(i), i + 1 < starts.size() ? starts.get(i + 1) : content.length());
            String value = heads.get(i);
            if (!rest.isBlank()) value = (value + "\n" + rest).trim();
            found.put(names.get(i), value.trim());
        }
        return found;
    }

    private static List<Source> sources(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        List<Source> list = new ArrayList<>();
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (String line : raw.split("\n")) {
            String item = line.trim();
            if (item.startsWith("- ")) item = item.substring(2).trim();
            if (item.isBlank()) continue;
            String[] parts = item.split("\\s*\\|\\s*", 4);
            if (parts.length < 2) continue;
            String id = parts[0].trim();
            if (!id.matches("[A-Za-z0-9_-]{1,64}") || !ids.add(id)) continue;
            String title = parts[1].trim();
            String url = parts.length > 2 ? parts[2].trim() : "";
            String license = parts.length > 3 ? parts[3].trim() : "";
            if (title.isBlank() || title.length() > 200 || url.length() > 2000 || license.length() > 1000) continue;
            if (!url.isEmpty() && !url.matches("https?://\\S+")) url = "";
            list.add(new Source(id, title, url, license.isBlank() ? "待核实" : license));
            if (list.size() == 20) break;
        }
        return List.copyOf(list);
    }

    private static String empty(String value) { return value == null ? "" : value.trim(); }
    private static String clean(String value, int max) {
        String text = value == null ? "" : value.trim();
        return text.length() > max ? text.substring(0, max) : text;
    }
}
