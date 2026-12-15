package com.ym.ai_story_studio_server.conversation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ym.ai_story_studio_server.util.UserContext;
import com.ym.ai_story_studio_server.workbench.ManagedPromptRenderer;
import com.ym.ai_story_studio_server.workbench.PromptTextExecution;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.Map;
import java.util.UUID;

/** Runs the published route prompt, then applies the product bounds and keeps both snapshots. */
@Service
public class PublishedConversationRouter implements ConversationRouter {
    private final ManagedPromptRenderer renderer;
    private final PromptTextExecution execution;
    private final JdbcTemplate db;
    private final TransactionTemplate audit;
    private final ObjectMapper json;

    public PublishedConversationRouter(ManagedPromptRenderer renderer, PromptTextExecution execution,
                                       JdbcTemplate db, TransactionTemplate transactions, ObjectMapper json) {
        this.renderer = renderer;
        this.execution = execution;
        this.db = db;
        this.json = json;
        audit = new TransactionTemplate(java.util.Objects.requireNonNull(transactions.getTransactionManager()));
        audit.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public Route route(RouteInput input) {
        String message = input.message() == null ? "" : input.message();
        String context = input.context() == null ? "" : input.context();
        String attachment = input.attachmentNote() == null ? "没有不可读附件。" : input.attachmentNote();
        var rendered = renderer.render("CHAT_ROUTE", Map.of(
                "message", clip(message, 8000),
                "context", clip(context, 4000),
                "attachmentNote", clip(attachment, 500)), "TEXT");
        String raw = "";
        try {
            raw = execution.generate(rendered, input.model(), 800, 0.1, 0.9, null);
        } catch (RuntimeException ignored) {
            raw = "";
        }
        ChatRouteGuard.Decision decision = ChatRouteGuard.apply(message, attachment, ChatRouteParser.parse(raw));
        remember(rendered, message, decision);
        return new Route(decision.modality(), decision.stage(), decision.needsConfirmation(), systemPrompt(decision, message, context));
    }

    private String systemPrompt(ChatRouteGuard.Decision decision, String message, String context) {
        if (!"TEXT".equals(decision.modality())) return null;
        String principles = renderer.render("CHAT_SYSTEM", Map.of("context", clip(context, 4000)), "TEXT").rendered();
        if (decision.stage().startsWith("ASSET_")) {
            String name = assetName(message);
            try {
                String specialized = renderer.render(decision.stage(), Map.of("assetName", name, "sourceText", clip(message, 8000)), "TEXT").rendered();
                return principles + "\n\n" + specialized;
            } catch (RuntimeException ignored) {
                return principles;
            }
        }
        return "CHAT".equals(decision.stage()) ? principles : null;
    }

    private void remember(ManagedPromptRenderer.Rendered rendered, String message, ChatRouteGuard.Decision decision) {
        try {
            String id = UUID.randomUUID().toString();
            String result = json.writeValueAsString(Map.of(
                    "modality", decision.modality(),
                    "stage", decision.stage(),
                    "needsConfirmation", decision.needsConfirmation(),
                    "reason", decision.reason()));
            audit.executeWithoutResult(status -> db.update("""
                    INSERT INTO workbench_prompt_executions(id,user_id,stage,prompt_version,prompt_snapshot,input_snapshot,request_snapshot,status,result_snapshot,finished_at)
                    VALUES(?,?,?,?,?,?,?,'SUCCEEDED',?,CURRENT_TIMESTAMP)
                    """, id, UserContext.getUserId(), "CHAT_ROUTE", rendered.version(), rendered.template(),
                    clip(message, 8000), result, result));
        } catch (Exception ignored) {
            // The model call already has its own snapshot. A decision-log failure must not drop the reply.
        }
    }

    private static String assetName(String message) {
        String text = message == null ? "" : message.trim();
        int colon = Math.max(text.indexOf('：'), text.indexOf(':'));
        if (colon >= 0 && colon < text.length() - 1) {
            String name = text.substring(colon + 1).trim();
            int end = name.indexOf('\n');
            if (end > 0) name = name.substring(0, end).trim();
            if (!name.isBlank() && name.length() <= 80) return name;
        }
        return "未命名";
    }

    private static String clip(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, max);
    }
}
