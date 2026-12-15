package com.ym.ai_story_studio_server.conversation;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ConversationCommands {
    public enum Kind { NONE, CONFIRM_DIRECTION, CONFIRM_SCRIPT, CONFIRM_BOARD, LOCK, UNLOCK, PARTIAL, EXPORT, PROJECT }
    public record Command(Kind kind, String argument, int directionIndex) {
        public static Command none() { return new Command(Kind.NONE, "", 0); }
    }

    private ConversationCommands() {}

    public static Command parse(String raw) {
        String text = raw == null ? "" : raw.trim();
        if (text.startsWith("确认剧本")) return new Command(Kind.CONFIRM_SCRIPT, "", 0);
        if (text.startsWith("确认分镜")) return new Command(Kind.CONFIRM_BOARD, "", 0);
        if (text.startsWith("解除锁定")) return new Command(Kind.UNLOCK, "", 0);
        if (text.startsWith("锁定镜头")) return new Command(Kind.LOCK, text.substring("锁定镜头".length()).trim(), 0);
        if (text.startsWith("重生成镜头")) return new Command(Kind.PARTIAL, text.substring("重生成镜头".length()).trim(), 0);
        if (text.startsWith("局部修改")) return new Command(Kind.PARTIAL, text.substring("局部修改".length()).trim(), 0);
        if (text.equals("导出分镜") || text.startsWith("导出分镜") || text.equals("导出Excel") || text.equals("导出 Excel")) {
            return new Command(Kind.EXPORT, "", 0);
        }
        if (text.equals("建立项目") || text.equals("建项目") || text.startsWith("建立项目") || text.startsWith("建项目")) {
            return new Command(Kind.PROJECT, "", 0);
        }
        Matcher identified = Pattern.compile("确认方向\\s*([A-Za-z0-9_-]{1,64})").matcher(text);
        if (identified.find()) return new Command(Kind.CONFIRM_DIRECTION, identified.group(1), 0);
        Matcher ordinal = Pattern.compile("(?:确认|选择|就用)第?([123一二三])").matcher(text);
        if (ordinal.find() && (text.contains("方向") || text.contains("个"))) {
            return new Command(Kind.CONFIRM_DIRECTION, "", ordinal(ordinal.group(1)));
        }
        return Command.none();
    }

    private static int ordinal(String token) {
        return switch (token) {
            case "1", "一" -> 1;
            case "2", "二" -> 2;
            case "3", "三" -> 3;
            default -> 0;
        };
    }
}
