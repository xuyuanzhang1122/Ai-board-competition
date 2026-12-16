package com.ym.ai_story_studio_server.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ym.ai_story_studio_server.common.ResultCode;
import com.ym.ai_story_studio_server.conversation.ConversationAttachments;
import com.ym.ai_story_studio_server.conversation.ConversationRouter;
import com.ym.ai_story_studio_server.conversation.ConversationStudio;
import com.ym.ai_story_studio_server.conversation.GuideConversation;
import com.ym.ai_story_studio_server.conversation.GuideRateLimitProperties;
import com.ym.ai_story_studio_server.conversation.GuideRateLimiter;
import com.ym.ai_story_studio_server.conversation.GuideStep;
import com.ym.ai_story_studio_server.conversation.MediaNoticeComposer;
import com.ym.ai_story_studio_server.dto.toolbox.chat.*;
import com.ym.ai_story_studio_server.exception.BusinessException;
import com.ym.ai_story_studio_server.provider.TextGenerationProvider.ChatTurn;
import com.ym.ai_story_studio_server.util.UserContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;

/** Server-authored conversations. The client does not choose text or image, and cannot replace assistant turns. */
@Service
public class ToolboxChatService {
    public record Detail(ChatSession session, List<ChatMessage> messages, ConversationStudio.WorkspaceView workspace) {}
    public record Accepted(ChatMessage userMessage, ChatMessage assistantMessage, long jobId) {}
    private final JdbcTemplate db;
    private final TransactionTemplate transactions;
    private final AiTextService text;
    private final ObjectMapper json;
    private final ConversationRouter router;
    private final ConversationStudio studio;
    private final MediaNoticeComposer notices;
    private final GuideConversation guide;
    private final GuideRateLimiter rateLimiter;
    static final String GUIDE_REJECTION = "演示模式只接受已准备的标题和步骤。不能自由输入、上传附件，或自行要求生成画面和视频。";

    @Autowired
    public ToolboxChatService(JdbcTemplate db, TransactionTemplate transactions, AiTextService text, ObjectMapper json,
                              ConversationRouter router, ConversationStudio studio, MediaNoticeComposer notices,
                              GuideConversation guide, GuideRateLimiter rateLimiter) {
        this.db = db;
        this.transactions = transactions;
        this.text = text;
        this.json = json;
        this.router = router;
        this.studio = studio;
        this.notices = notices;
        this.guide = guide;
        this.rateLimiter = rateLimiter == null ? new GuideRateLimiter(new GuideRateLimitProperties()) : rateLimiter;
    }

    ToolboxChatService(JdbcTemplate db, TransactionTemplate transactions, AiTextService text, ObjectMapper json,
                       ConversationRouter router, ConversationStudio studio, MediaNoticeComposer notices, GuideConversation guide) {
        this(db, transactions, text, json, router, studio, notices, guide, new GuideRateLimiter(new GuideRateLimitProperties()));
    }

    private static final RowMapper<ChatSession> SESSION = (r, n) -> new ChatSession(r.getLong("id"), r.getString("title"),
            r.getTimestamp("created_at").toLocalDateTime(), r.getTimestamp("updated_at").toLocalDateTime());
    private static final RowMapper<ChatMessage> MESSAGE = (r, n) -> new ChatMessage(r.getLong("id"), r.getString("role"), r.getString("type"),
            r.getString("content"), r.getString("model"), r.getObject("job_id", Long.class), r.getString("status"),
            r.getString("result_url"), r.getString("error_message"), r.getTimestamp("created_at").toLocalDateTime());

    private long user() {
        Long user = UserContext.getUserId();
        if (user == null) throw new BusinessException(ResultCode.UNAUTHORIZED);
        return user;
    }

    public List<ChatSession> sessions() {
        return db.query("SELECT * FROM toolbox_chat_sessions WHERE user_id=? AND deleted_at IS NULL ORDER BY updated_at DESC,id DESC", SESSION, user());
    }

    public ChatSession createSession(String title) {
        long user = user();
        String value = title == null || title.isBlank() ? "新对话" : title.trim();
        if (value.length() > 100) throw new BusinessException(ResultCode.PARAM_INVALID, "会话标题过长");
        long id = insert("INSERT INTO toolbox_chat_sessions(user_id,title) VALUES(?,?)", user, value);
        return owned(id, false);
    }

    private ChatSession owned(long id, boolean lock) {
        var result = db.query("SELECT * FROM toolbox_chat_sessions WHERE id=? AND user_id=? AND deleted_at IS NULL" + (lock ? " FOR UPDATE" : ""), SESSION, id, user());
        if (result.isEmpty()) throw new BusinessException(ResultCode.RESOURCE_NOT_FOUND, "会话不存在");
        return result.get(0);
    }

    public Detail detail(long id) {
        synchronizeResults();
        return new Detail(owned(id, false), messages(id), studio.view(id));
    }

    private List<ChatMessage> messages(long id) {
        return db.query("SELECT * FROM toolbox_chat_messages WHERE session_id=? ORDER BY id", MESSAGE, id);
    }

    public Accepted send(long id, ChatSendRequest request) {
        String normalizedModel = request.model() == null ? "" : request.model().trim();
        ChatSendRequest normalized = new ChatSendRequest(request.clientRequestId(), request.type(), normalizedModel, request.content(), request.aspectRatio());
        record TxResult(Accepted accepted, Long pendingImageMessageId) {}
        TxResult result = transactions.execute(tx -> {
            owned(id, true);
            var previous = db.query("SELECT * FROM toolbox_chat_messages WHERE session_id=? AND client_request_id=? ORDER BY id", MESSAGE, id, normalized.clientRequestId());
            if (!previous.isEmpty()) {
                var userMessage = previous.get(0);
                if (!Objects.equals(userMessage.content(), normalized.content()) || !Objects.equals(userMessage.model(), normalized.model()) || !Objects.equals(userMessage.type(), normalized.type()))
                    throw new BusinessException(ResultCode.PARAM_INVALID, "请求标识已用于其他消息");
                long jobId = previous.size() > 1 && previous.get(1).jobId() != null ? previous.get(1).jobId() : 0L;
                return new TxResult(new Accepted(userMessage, previous.get(1), jobId), null);
            }
            if (normalized.clientRequestId() == null || !normalized.clientRequestId().matches("[A-Za-z0-9_-]{1,80}")
                    || normalized.content() == null || normalized.content().isBlank() || normalized.content().length() > 10000)
                throw new BusinessException(ResultCode.PARAM_INVALID, "消息参数无效");
            if (guide.enabled()) {
                GuideStep step = GuideStep.parse(normalized.content());
                if (step == null) throw new BusinessException(ResultCode.PARAM_INVALID, GUIDE_REJECTION);
                synchronizeLocalResults();
                rejectIfBusy(id);
                rateLimiter.checkAndConsume(step);
                if (step.media()) {
                    ConversationStudio.Handled handled = guide.prepareMedia(id, step);
                    Accepted accepted = acceptStudio(id, normalized, handled);
                    Long pendingImageId = null;
                    if ("PENDING".equals(handled.status())) {
                        guide.enqueueMedia(accepted.assistantMessage().id(), id, studio.topicId(id), step.kind());
                        if ("image".equals(step.kind())) {
                            pendingImageId = accepted.assistantMessage().id();
                        }
                    }
                    return new TxResult(accepted, pendingImageId);
                }
                ConversationStudio.Handled handled = "topic".equals(step.kind())
                        ? studio.beginPreparedTopic(id, step.argument(), normalized.model())
                        : studio.applyGuide(id, step, normalized.model());
                Accepted accepted = acceptStudio(id, normalized, handled);
                if (handled.providerTaskId() != null) guide.remember(accepted.assistantMessage().id(), id, studio.topicId(id), step.kind(), handled.providerTaskId());
                return new TxResult(accepted, null);
            }
            if (normalized.model().isBlank()) {
                throw new BusinessException(ResultCode.PARAM_INVALID, "请先选择可用的文字模型");
            }
            synchronizeLocalResults();
            rejectIfBusy(id);
            var history = messages(id);
            String context = context(history);
            var route = router.route(new ConversationRouter.RouteInput(normalized.model(), normalized.content(), context, ConversationAttachments.note(normalized.content())));
            var handled = studio.accept(id, normalized.content(), normalized.model(), route);
            if (handled.isPresent()) return new TxResult(acceptStudio(id, normalized, handled.get()), null);
            if ("IMAGE".equals(route.modality()) || "VIDEO".equals(route.modality())) return new TxResult(acceptMedia(id, normalized, route), null);
            var turns = new ArrayList<ChatTurn>();
            if (route.systemPrompt() != null && !route.systemPrompt().isBlank()) turns.add(new ChatTurn("system", route.systemPrompt()));
            for (int i = 0; i + 1 < history.size(); i += 2) {
                var userTurn = history.get(i);
                var assistant = history.get(i + 1);
                if ("USER".equals(userTurn.role()) && "ASSISTANT".equals(assistant.role()) && "SUCCEEDED".equals(assistant.status()) && "TEXT".equals(assistant.type())) {
                    turns.add(new ChatTurn("user", userTurn.content()));
                    turns.add(new ChatTurn("assistant", contextOf(assistant)));
                }
            }
            turns.add(new ChatTurn("user", normalized.content()));
            if (turns.size() > 200) throw new BusinessException(ResultCode.PARAM_INVALID, "本会话上下文过长，请创建新对话后继续");
            var job = text.createQueuedConversationJob(user(), normalized.model(), turns);
            long userId = insert("INSERT INTO toolbox_chat_messages(session_id,client_request_id,role,type,content,model,status,route_modality,route_stage,delivery) VALUES(?,?,'USER',?,?,?,'SUCCEEDED',?,?,'TEXT_JOB')",
                    id, normalized.clientRequestId(), normalized.type(), normalized.content(), normalized.model(), route.modality(), route.stage());
            long assistantId = insert("INSERT INTO toolbox_chat_messages(session_id,client_request_id,role,type,content,model,job_id,status,route_modality,route_stage,delivery) VALUES(?,?,'ASSISTANT','TEXT','',?,?, 'PENDING',?,?,'TEXT_JOB')",
                    id, normalized.clientRequestId(), normalized.model(), job.getId(), route.modality(), route.stage());
            db.update("UPDATE toolbox_chat_sessions SET updated_at=CURRENT_TIMESTAMP WHERE id=?", id);
            return new TxResult(new Accepted(message(userId), message(assistantId), job.getId()), null);
        });
        if (result.pendingImageMessageId() != null) {
            guide.executeImageTask(result.pendingImageMessageId());
            return new Accepted(result.accepted().userMessage(), message(result.pendingImageMessageId()), result.accepted().jobId());
        }
        return result.accepted();
    }

    private Accepted acceptMedia(long id, ChatSendRequest request, ConversationRouter.Route route) {
        String notice = notices.compose(route.modality(), request.content());
        String summary = notices.summary(route.modality(), request.content());
        long userId = insert("INSERT INTO toolbox_chat_messages(session_id,client_request_id,role,type,content,model,status,route_modality,route_stage,delivery) VALUES(?,?,'USER',?,?,?,'SUCCEEDED',?,?,'MEDIA_NOTICE')",
                id, request.clientRequestId(), request.type(), request.content(), request.model(), route.modality(), route.stage());
        long assistantId = insert("INSERT INTO toolbox_chat_messages(session_id,client_request_id,role,type,content,model,status,route_modality,route_stage,context_summary,delivery) VALUES(?,?,'ASSISTANT','TEXT',?,?,'SUCCEEDED',?,?,?,'MEDIA_NOTICE')",
                id, request.clientRequestId(), notice, request.model(), route.modality(), route.stage(), clip(summary, 180));
        db.update("UPDATE toolbox_chat_sessions SET updated_at=CURRENT_TIMESTAMP WHERE id=?", id);
        return new Accepted(message(userId), message(assistantId), 0L);
    }

    private Accepted acceptStudio(long id, ChatSendRequest request, ConversationStudio.Handled handled) {
        long userId = insert("INSERT INTO toolbox_chat_messages(session_id,client_request_id,role,type,content,model,status,route_modality,route_stage,delivery) VALUES(?,?,'USER',?,?,?,'SUCCEEDED',?,?,'STUDIO')",
                id, request.clientRequestId(), request.type(), request.content(), request.model(), handled.modality(), handled.stage());
        String assistantType = handled.assistantType() == null ? "TEXT" : handled.assistantType();
        String delivery = handled.delivery() == null ? "STUDIO" : handled.delivery();
        long assistantId = handled.jobId() == null
                ? insert("INSERT INTO toolbox_chat_messages(session_id,client_request_id,role,type,content,model,status,result_url,route_modality,route_stage,context_summary,delivery) VALUES(?,?,'ASSISTANT',?,?,?,?,?,?,?,?,?)",
                id, request.clientRequestId(), assistantType, handled.content(), request.model(), handled.status(), handled.resultUrl(), handled.modality(), handled.stage(), clip(handled.summary(), 180), delivery)
                : insert("INSERT INTO toolbox_chat_messages(session_id,client_request_id,role,type,content,model,job_id,status,route_modality,route_stage,context_summary,delivery) VALUES(?,?,'ASSISTANT',?,?,?,?,?,?,?,?,?)",
                id, request.clientRequestId(), assistantType, handled.content(), request.model(), handled.jobId(), handled.status(), handled.modality(), handled.stage(), clip(handled.summary(), 180), delivery);
        db.update("UPDATE toolbox_chat_sessions SET updated_at=CURRENT_TIMESTAMP WHERE id=?", id);
        return new Accepted(message(userId), message(assistantId), handled.jobId() == null ? 0L : handled.jobId());
    }

    public ChatMessage cancel(long messageId) {
        return transactions.execute(tx -> {
            var current = message(messageId);
            Long session = db.queryForObject("SELECT session_id FROM toolbox_chat_messages WHERE id=?", Long.class, messageId);
            owned(session, true);
            if (!"ASSISTANT".equals(current.role())) throw new BusinessException(ResultCode.PARAM_INVALID, "只能取消助手任务");
            String delivery = db.queryForObject("SELECT delivery FROM toolbox_chat_messages WHERE id=?", String.class, messageId);
            if (current.jobId() != null) db.update("UPDATE jobs SET status='CANCELED',finished_at=CURRENT_TIMESTAMP WHERE id=? AND status='PENDING'", current.jobId());
            int changed = db.update("UPDATE toolbox_chat_messages SET status='CANCELED',error_message='已停止显示；已受理的上游调用可能继续执行' WHERE id=? AND status IN ('PENDING','RUNNING')", messageId);
            if ("STUDIO".equals(delivery) && changed == 1) studio.onCanceled(session);
            if ("MEDIA_LIVE".equals(delivery) && changed == 1) guide.cancelMedia(messageId);
            return message(messageId);
        });
    }

    public void deleteSession(long id) {
        transactions.executeWithoutResult(tx -> {
            owned(id, true);
            db.update("UPDATE toolbox_chat_sessions SET deleted_at=CURRENT_TIMESTAMP WHERE id=?", id);
        });
    }

    private ChatMessage message(long id) {
        var rows = db.query("SELECT * FROM toolbox_chat_messages WHERE id=?", MESSAGE, id);
        if (rows.isEmpty()) throw new BusinessException(ResultCode.RESOURCE_NOT_FOUND, "消息不存在");
        return rows.get(0);
    }

    private long insert(String sql, Object... args) {
        var key = new GeneratedKeyHolder();
        db.update(connection -> {
            var statement = connection.prepareStatement(sql, new String[]{"id"});
            for (int i = 0; i < args.length; i++) statement.setObject(i + 1, args[i]);
            return statement;
        }, key);
        return Objects.requireNonNull(key.getKey()).longValue();
    }

    public void reconcileInterruptedJobs() {
        db.update("UPDATE jobs SET status='FAILED',error_message='服务重启，上游受理状态需确认；未自动重发，请核对后重试',finished_at=CURRENT_TIMESTAMP WHERE status='RUNNING' AND id IN (SELECT job_id FROM toolbox_chat_messages WHERE job_id IS NOT NULL AND delivery='TEXT_JOB')");
        synchronizeResults();
    }

    public void synchronizeResults() {
        synchronizeLocalResults();
        if (guide.enabled()) guide.synchronize();
    }

    private void synchronizeLocalResults() {
        var rows = db.query("""
                SELECT m.id,j.status,j.meta_json,j.error_message,j.result_url FROM toolbox_chat_messages m
                JOIN jobs j ON m.job_id=j.id
                WHERE m.role='ASSISTANT' AND m.delivery='TEXT_JOB' AND m.status IN ('PENDING','RUNNING')
                """, (r, n) -> {
            Map<String, Object> row = new HashMap<>();
            row.put("id", r.getLong("id"));
            row.put("status", r.getString("status"));
            row.put("meta_json", r.getString("meta_json"));
            row.put("error_message", r.getString("error_message"));
            row.put("result_url", r.getString("result_url"));
            return row;
        });
        for (var row : rows) {
            String state = (String) row.get("status");
            String content = "";
            if ("SUCCEEDED".equals(state)) {
                try { content = json.readTree((String) row.get("meta_json")).path("text").asText(""); }
                catch (Exception e) { state = "FAILED"; row.put("error_message", "任务结果无法读取，请核对任务记录"); }
            }
            db.update("UPDATE toolbox_chat_messages SET status=?,content=?,error_message=?,result_url=? WHERE id=? AND status IN ('PENDING','RUNNING')",
                    state, content, row.get("error_message"), row.get("result_url"), row.get("id"));
        }
        studio.synchronize();
    }

    private void rejectIfBusy(long id) {
        Integer active = db.queryForObject("""
                SELECT COUNT(*) FROM toolbox_chat_messages m
                LEFT JOIN jobs j ON m.job_id=j.id
                WHERE m.session_id=? AND m.role='ASSISTANT' AND (m.status IN ('PENDING','RUNNING') OR j.status IN ('PENDING','RUNNING'))
                """, Integer.class, id);
        if (active != null && active > 0) throw new BusinessException(ResultCode.REQUEST_TOO_FREQUENT, "本会话已有任务执行中，请等待完成");
    }

    public List<Map<String, Object>> pendingJobs() {
        return db.queryForList("""
                SELECT DISTINCT j.id,j.user_id,j.project_id FROM jobs j
                JOIN toolbox_chat_messages m ON m.job_id=j.id
                WHERE j.status='PENDING' AND m.delivery='TEXT_JOB' ORDER BY j.id LIMIT 16
                """);
    }

    private String context(List<ChatMessage> history) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i + 1 < history.size(); i += 2) {
            var userTurn = history.get(i);
            var assistant = history.get(i + 1);
            if (!"SUCCEEDED".equals(assistant.status())) continue;
            text.append("用户：").append(clip(userTurn.content(), 120)).append("\n助手：").append(clip(contextOf(assistant), 180)).append('\n');
        }
        return clip(text.toString(), 2000);
    }

    private String contextOf(ChatMessage message) {
        String modality = db.queryForObject("SELECT route_modality FROM toolbox_chat_messages WHERE id=?", String.class, message.id());
        String summary = db.queryForObject("SELECT context_summary FROM toolbox_chat_messages WHERE id=?", String.class, message.id());
        boolean media = "IMAGE".equals(modality) || "VIDEO".equals(modality)
                || (message.resultUrl() != null && !message.resultUrl().isBlank());
        if (media) return summary == null || summary.isBlank() ? "已有图片或视频结果，后续文字只保留摘要" : summary;
        return message.content() == null ? "" : message.content();
    }

    private static String clip(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, max);
    }
}
