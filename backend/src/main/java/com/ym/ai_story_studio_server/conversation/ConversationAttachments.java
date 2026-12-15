package com.ym.ai_story_studio_server.conversation;

/** Photos, PDF and Word never count as an image-generation request by themselves. */
public final class ConversationAttachments {
    private ConversationAttachments() {}

    public static String note(String content) {
        if (content == null) return "无照片或文档附件。";
        boolean namedFile = content.contains("【文档：")
                || content.matches("(?s).*(?i)\\.(png|jpe?g|gif|webp|pdf|docx?)\\b.*");
        boolean mentioned = content.contains("照片") || content.contains("图片附件")
                || content.contains("PDF") || content.contains("Word");
        if (namedFile || mentioned) {
            return "消息中提到照片、PDF 或 Word。文字模型不能读取这些文件，附件本身不是出图请求。";
        }
        return "没有不可读附件。";
    }
}
