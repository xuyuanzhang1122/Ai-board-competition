package com.ym.ai_story_studio_server.conversation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ym.ai_story_studio_server.brainstorm.BrainstormService;
import com.ym.ai_story_studio_server.brainstorm.BrainstormTypes.Create;
import com.ym.ai_story_studio_server.brainstorm.BrainstormTypes.Direction;
import com.ym.ai_story_studio_server.brainstorm.BrainstormTypes.Draft;
import com.ym.ai_story_studio_server.brainstorm.BrainstormTypes.Generate;
import com.ym.ai_story_studio_server.brainstorm.BrainstormTypes.Handoff;
import com.ym.ai_story_studio_server.brainstorm.BrainstormTypes.Outline;
import com.ym.ai_story_studio_server.brainstorm.BrainstormTypes.Revision;
import com.ym.ai_story_studio_server.brainstorm.BrainstormTypes.Run;
import com.ym.ai_story_studio_server.brainstorm.BrainstormTypes.Save;
import com.ym.ai_story_studio_server.creation.CreationExport;
import com.ym.ai_story_studio_server.creation.CreationService;
import com.ym.ai_story_studio_server.creation.StoryboardProjectWriter;
import com.ym.ai_story_studio_server.creation.CreationTypes.Body;
import com.ym.ai_story_studio_server.creation.CreationTypes.Brief;
import com.ym.ai_story_studio_server.creation.CreationTypes.Confirm;
import com.ym.ai_story_studio_server.creation.CreationTypes.PartialGenerate;
import com.ym.ai_story_studio_server.creation.CreationTypes.ProjectRequest;
import com.ym.ai_story_studio_server.creation.CreationTypes.Shot;
import com.ym.ai_story_studio_server.creation.CreationTypes.ShotLocks;
import com.ym.ai_story_studio_server.exception.BusinessException;
import com.ym.ai_story_studio_server.util.UserContext;
import com.ym.ai_story_studio_server.workbench.WorkbenchLibraryService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** One conversation drives the existing outline, script, storyboard, export and project services. */
@Service
public class ConversationStudio {
    public record GuideOption(String token, String label) {}
    public record AssetIntro(String id, String type, String name, String description) {}
    public record WorkspaceView(String phase, Long brainstormDraftId, Long creationDraftId, Long projectId, String hint, String topicId, List<GuideOption> options, List<AssetIntro> assets) {
        public WorkspaceView(String phase, Long brainstormDraftId, Long creationDraftId, Long projectId, String hint, String topicId, List<GuideOption> options) {
            this(phase, brainstormDraftId, creationDraftId, projectId, hint, topicId, options, List.of());
        }
        public WorkspaceView(String phase, Long brainstormDraftId, Long creationDraftId, Long projectId, String hint) {
            this(phase, brainstormDraftId, creationDraftId, projectId, hint, null, List.of(), List.of());
        }
    }
    public record Handled(String content, String status, Long jobId, String summary, String modality, String stage,
                          String assistantType, String resultUrl, String delivery, String providerTaskId) {
        public Handled(String content, String status, Long jobId, String summary, String modality, String stage) {
            this(content, status, jobId, summary, modality, stage, "TEXT", null, "STUDIO", null);
        }
    }

    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final BrainstormService brainstorm;
    private final CreationService creation;
    private final CreationExport export;
    private final WorkbenchLibraryService library;

    public ConversationStudio(JdbcTemplate db, ObjectMapper json, BrainstormService brainstorm, CreationService creation,
                              CreationExport export, WorkbenchLibraryService library) {
        this.db = db;
        this.json = json;
        this.brainstorm = brainstorm;
        this.creation = creation;
        this.export = export;
        this.library = library;
    }

    public Optional<Handled> accept(long sessionId, String content, String model, ConversationRouter.Route route) {
        if ("IMAGE".equals(route.modality()) || "VIDEO".equals(route.modality())) return Optional.empty();
        Workspace workspace = load(sessionId);
        ConversationCommands.Command command = ConversationCommands.parse(content);
        if (command.kind() != ConversationCommands.Kind.NONE) return Optional.of(command(sessionId, workspace, command, model));
        if ("STORYBOARD_PARTIAL".equals(route.stage()) && (workspace == null || workspace.creationId == null)) {
            return Optional.of(done("当前对话还没有可修改的分镜。可以先从题材或创作简报开始，确认方向后再生成分镜。", "STORYBOARD_PARTIAL"));
        }
        if (workspace != null && "AWAIT_SCRIPT".equals(workspace.phase)) return Optional.of(reviseScript(sessionId, workspace, content, model));
        if (shouldStartOutline(workspace, route, content)) return Optional.of(startOutline(sessionId, content, model));
        return Optional.empty();
    }

    public void onCanceled(long sessionId) {
        db.update("""
                UPDATE toolbox_chat_workspaces SET phase='IDLE', pending_kind=NULL, pending_run_id=NULL, updated_at=CURRENT_TIMESTAMP
                WHERE session_id=? AND phase IN ('OUTLINE_RUNNING','SCRIPT_RUNNING','BOARD_RUNNING','PARTIAL_RUNNING')
                """, sessionId);
    }

    public WorkspaceView view(long sessionId) {
        Workspace workspace = load(sessionId);
        if (workspace == null) return new WorkspaceView("IDLE", null, null, null, "请点选一个已准备的标题。", null, List.of(), List.of());
        String hintText = "IDLE".equals(workspace.phase) && workspace.topic() != null
                ? "已选定标题，可以生成这个标题的画面或短视频。"
                : hint(workspace.phase);
        List<AssetIntro> assets = "READY".equals(workspace.phase) ? loadPreparedAssets(workspace) : List.of();
        return new WorkspaceView(workspace.phase, workspace.brainstormId, workspace.creationId, workspace.projectId, hintText, workspace.topic(), options(workspace.phase, workspace.topic()), assets);
    }

    private List<AssetIntro> loadPreparedAssets(Workspace workspace) {
        if (workspace.creationId == null) return List.of();
        try {
            var draft = creation.detail(workspace.creationId);
            if (draft == null || draft.body() == null || draft.body().storyboard() == null) return List.of();
            return StoryboardProjectWriter.preparedAssets(draft.body(), workspace.topic()).stream()
                    .map(a -> new AssetIntro(a.id(), a.type(), a.name(), a.description()))
                    .toList();
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    public String topicId(long sessionId) {
        Workspace workspace = load(sessionId);
        return workspace == null ? null : workspace.topic();
    }

    public Handled beginPreparedTopic(long sessionId, String topicId, String model) {
        Brief brief = GuideTopics.brief(topicId);
        if (model == null || model.isBlank()) {
            save(sessionId, "IDLE", brief, null, null, null, null, null);
            db.update("UPDATE toolbox_chat_workspaces SET guide_topic=? WHERE session_id=?", topicId, sessionId);
            return done("已选定标题《" + GuideTopics.title(topicId) + "》。当前未配置文字模型，暂不生成故事方向；可以直接点选下方按钮生成这个标题的画面或短视频。", "BRAINSTORM");
        }
        Handled handled = startGuidedOutline(sessionId, topicId, brief, model);
        db.update("UPDATE toolbox_chat_workspaces SET guide_topic=? WHERE session_id=?", topicId, sessionId);
        return handled;
    }

    public Handled applyGuide(long sessionId, GuideStep step, String model) {
        Workspace workspace = load(sessionId);
        if (workspace == null || workspace.topic() == null) return done("请先点选一个已准备的标题。", "CHAT");
        boolean needsTextModel = "direction".equals(step.kind()) || "script".equals(step.kind()) || "partial".equals(step.kind());
        if (needsTextModel && (model == null || model.isBlank())) {
            return done("当前未配置文字模型，无法执行该文字步骤；仍可生成这个标题的画面或短视频。", "CHAT");
        }
        return switch (step.kind()) {
            case "direction" -> confirmDirection(sessionId, workspace, new ConversationCommands.Command(ConversationCommands.Kind.CONFIRM_DIRECTION, step.argument(), Integer.parseInt(step.argument())), model);
            case "script" -> confirmScript(sessionId, workspace, model);
            case "board" -> confirmBoard(sessionId, workspace);
            case "lock" -> lock(workspace, step.argument(), false);
            case "unlock" -> lock(workspace, "", true);
            case "partial" -> partial(sessionId, workspace, step.argument() + "：" + GuideTopics.partialInstruction(), model);
            case "export" -> exportNote(workspace);
            case "project" -> project(sessionId, workspace);
            default -> done("这个步骤现在不能使用。", "CHAT");
        };
    }

    public byte[] export(long sessionId, long userId) {
        Integer owned = db.queryForObject("SELECT COUNT(*) FROM toolbox_chat_sessions WHERE id=? AND user_id=? AND deleted_at IS NULL", Integer.class, sessionId, userId);
        if (owned == null || owned == 0) throw new BusinessException(com.ym.ai_story_studio_server.common.ResultCode.RESOURCE_NOT_FOUND, "会话不存在");
        Workspace workspace = load(sessionId);
        if (workspace == null || workspace.creationId == null) throw new BusinessException(com.ym.ai_story_studio_server.common.ResultCode.PARAM_INVALID, "当前对话还没有可导出的分镜");
        return export.export(workspace.creationId);
    }

    public void synchronize() {
        var rows = db.queryForList("""
                SELECT m.id message_id, m.session_id, w.phase, w.pending_kind, w.pending_run_id, w.brainstorm_draft_id, w.creation_draft_id, s.user_id
                FROM toolbox_chat_messages m
                JOIN toolbox_chat_workspaces w ON w.session_id=m.session_id
                JOIN toolbox_chat_sessions s ON s.id=m.session_id
                WHERE m.delivery='STUDIO' AND m.role='ASSISTANT' AND m.status IN ('PENDING','RUNNING')
                """);
        if (rows.isEmpty()) return;
        brainstorm.synchronizeResults();
        creation.synchronizeResults();
        for (var row : rows) {
            long sessionId = ((Number) row.get("session_id")).longValue();
            long messageId = ((Number) row.get("message_id")).longValue();
            long owner = ((Number) row.get("user_id")).longValue();
            Long previous = UserContext.getUserId();
            UserContext.setUserId(owner);
            try {
                project(sessionId, messageId, String.valueOf(row.get("pending_kind")), number(row.get("pending_run_id")),
                        number(row.get("brainstorm_draft_id")), number(row.get("creation_draft_id")));
            } catch (RuntimeException error) {
                fail(messageId, sessionId, error instanceof BusinessException ? error.getMessage() : "创作结果还不能写入对话，请稍后重试");
            } finally {
                if (previous == null) UserContext.clear();
                else UserContext.setUserId(previous);
            }
        }
    }

    private void project(long sessionId, long messageId, String kind, Long runId, Long brainstormId, Long creationId) {
        if ("OUTLINE".equals(kind) && brainstormId != null && runId != null) projectOutline(sessionId, messageId, brainstormId, runId);
        else if (creationId != null && runId != null) projectCreation(sessionId, messageId, creationId, runId, kind);
    }

    private void projectOutline(long sessionId, long messageId, long draftId, long runId) {
        Draft draft = brainstorm.detail(draftId);
        Run run = draft.runs().stream().filter(item -> item.id() == runId).findFirst().orElse(null);
        if (run == null || "PENDING".equals(run.status()) || "RUNNING".equals(run.status())) return;
        if (run.output() == null || run.output().directions() == null || run.output().directions().isEmpty()) {
            fail(messageId, sessionId, run.error() == null || run.error().isBlank() ? "模型没有给出方向，可以重试" : run.error());
            return;
        }
        if (!run.applied()) brainstorm.adopt(draft.id(), run.id(), new Revision(draft.revision()));
        String text = directions(run.output());
        complete(messageId, text, "请回复「确认方向 1」或方向 ID。确认前不会写剧本。");
        db.update("UPDATE toolbox_chat_workspaces SET phase='AWAIT_DIRECTION', pending_kind=NULL, pending_run_id=NULL, updated_at=CURRENT_TIMESTAMP WHERE session_id=?", sessionId);
    }

    private void projectCreation(long sessionId, long messageId, long draftId, long runId, String kind) {
        var draft = creation.detail(draftId);
        var run = draft.runs().stream().filter(item -> item.id() == runId).findFirst().orElse(null);
        if (run == null || "PENDING".equals(run.status()) || "RUNNING".equals(run.status())) return;
        if (!"SUCCEEDED".equals(run.status()) || run.output() == null || run.output().isBlank()) {
            fail(messageId, sessionId, run == null || run.error() == null ? "生成没有完成，请重试" : run.error());
            return;
        }
        if (!run.applied()) draft = creation.adopt(draftId, run.id(), new com.ym.ai_story_studio_server.creation.CreationTypes.Adopt(draft.revision()));
        if ("SCRIPT".equals(kind)) {
            complete(messageId, "剧本已写好。请回复「确认剧本」后生成分镜；直接发送修改意见会按补充要求重写剧本。\n\n" + draft.body().script(), "剧本待确认");
            db.update("UPDATE toolbox_chat_workspaces SET phase='AWAIT_SCRIPT', pending_kind=NULL, pending_run_id=NULL, updated_at=CURRENT_TIMESTAMP WHERE session_id=?", sessionId);
            return;
        }
        String board = shots(draft.body());
        complete(messageId, "分镜已更新。可以回复「确认分镜」、`锁定镜头 1` 或 `重生成镜头 1：修改要求`。\n\n" + board, "分镜待确认或继续修改");
        db.update("UPDATE toolbox_chat_workspaces SET phase='AWAIT_BOARD', pending_kind=NULL, pending_run_id=NULL, updated_at=CURRENT_TIMESTAMP WHERE session_id=?", sessionId);
    }

    private Handled startOutline(long sessionId, String content, String model) {
        return startOutline(sessionId, ConversationBriefs.parse(content), model);
    }

    private Handled startGuidedOutline(long sessionId, String topicId, Brief brief, String model) {
        var hits = library.approvedKnowledge(clip(brief.theme(), 200));
        String sourceNames = brief.sources() == null ? "" : brief.sources().stream()
                .map(com.ym.ai_story_studio_server.creation.CreationTypes.Source::title)
                .filter(t -> t != null && !t.isBlank())
                .reduce((a, b) -> a + "、" + b).orElse("");
        String knowledge = "已载入已审核的预置资料" + (sourceNames.isBlank() ? "" : "：" + sourceNames)
                + (hits.isEmpty() ? "" : "（另命中 " + hits.size() + " 条知识库资料）") + "。";
        Draft draft = brainstorm.create(new Create(UUID.randomUUID().toString(), brief));
        Run run = brainstorm.generateGuided(draft.id(), new Generate(UUID.randomUUID().toString(), draft.revision(), model), GuideTopics.factType(topicId));
        save(sessionId, "OUTLINE_RUNNING", brief, draft.id(), null, null, "OUTLINE", run.id());
        return pending(knowledge + "\n\n正在整理 2–3 个故事方向。请点选下一步里的方向，确认前不会写剧本。", brainstormJob(run.id(), draft.id()), "BRAINSTORM", "正在整理故事方向");
    }

    private Handled startOutline(long sessionId, Brief brief, String model) {
        var hits = library.approvedKnowledge(clip(brief.theme(), 200));
        String knowledge = hits.isEmpty()
                ? "没有命中已审核知识。大纲会把缺失标成待核实，不会编造来源。"
                : "已检索到 " + hits.size() + " 条已审核知识：" + hits.stream().map(WorkbenchLibraryService.Knowledge::title).limit(5).reduce((a, b) -> a + "、" + b).orElse("");
        Draft draft = brainstorm.create(new Create(UUID.randomUUID().toString(), brief));
        Run run = brainstorm.generate(draft.id(), new Generate(UUID.randomUUID().toString(), draft.revision(), model));
        save(sessionId, "OUTLINE_RUNNING", brief, draft.id(), null, null, "OUTLINE", run.id());
        return pending(knowledge + "\n\n正在整理 2–3 个故事方向。请点选下一步里的方向，确认前不会写剧本。", brainstormJob(run.id(), draft.id()), "BRAINSTORM", "正在整理故事方向");
    }

    private Handled command(long sessionId, Workspace workspace, ConversationCommands.Command command, String model) {
        if (workspace == null) return done("当前对话还没有创作进度。可以先发送题材或创作简报。", "CHAT");
        return switch (command.kind()) {
            case CONFIRM_DIRECTION -> confirmDirection(sessionId, workspace, command, model);
            case CONFIRM_SCRIPT -> confirmScript(sessionId, workspace, model);
            case CONFIRM_BOARD -> confirmBoard(sessionId, workspace);
            case LOCK -> lock(workspace, command.argument(), false);
            case UNLOCK -> lock(workspace, "", true);
            case PARTIAL -> partial(sessionId, workspace, command.argument(), model);
            case EXPORT -> exportNote(workspace);
            case PROJECT -> project(sessionId, workspace);
            case NONE -> done("还不能识别这条创作指令。", "CHAT");
        };
    }

    private Handled confirmDirection(long sessionId, Workspace workspace, ConversationCommands.Command command, String model) {
        if (workspace.brainstormId == null) return done("还没有可确认的故事方向。", "BRAINSTORM");
        Draft draft = brainstorm.detail(workspace.brainstormId);
        Outline outline = draft.outline();
        if (outline == null || outline.directions() == null || outline.directions().isEmpty()) {
            return done("方向还没有准备好。请等当前整理结束，或补充描述后再生成。", "BRAINSTORM");
        }
        Direction chosen = choose(outline, command);
        if (chosen == null) return done("没有找到这个方向。请回复「确认方向 1」或列表中的方向 ID。", "BRAINSTORM");
        Outline selected = new Outline(outline.directions(), chosen.id(), "在对话中确认采用该方向");
        Draft saved = brainstorm.save(draft.id(), new Save(draft.revision(), draft.brief(), selected));
        Draft confirmed = brainstorm.confirm(saved.id(), new Revision(saved.revision()));
        var handoff = brainstorm.handoff(confirmed.id(), new Handoff(confirmed.revision(), UUID.randomUUID().toString()));
        var creationDraft = creation.detail(handoff.draftId());
        var run = creation.generate(creationDraft.id(), new com.ym.ai_story_studio_server.creation.CreationTypes.Generate(
                UUID.randomUUID().toString(), creationDraft.revision(), "SCRIPT", model));
        save(sessionId, "SCRIPT_RUNNING", creationDraft.body().brief(), workspace.brainstormId, handoff.draftId(), null, "SCRIPT", run.id());
        return pending("已确认方向《" + chosen.title() + "》。正在根据已发布剧本提示词写剧本。", run.jobId(), "SCRIPT", "正在写剧本");
    }

    private Handled confirmScript(long sessionId, Workspace workspace, String model) {
        if (workspace.creationId == null) return done("还没有剧本可以确认。", "SCRIPT");
        var draft = creation.detail(workspace.creationId);
        if (draft.body().script() == null || draft.body().script().isBlank()) return done("剧本还没有写完。", "SCRIPT");
        var confirmed = draft.body().scriptConfirmed() ? draft : creation.confirm(draft.id(), new Confirm(draft.revision(), "SCRIPT"));
        var run = creation.generate(confirmed.id(), new com.ym.ai_story_studio_server.creation.CreationTypes.Generate(
                UUID.randomUUID().toString(), confirmed.revision(), "STORYBOARD", model));
        save(sessionId, "BOARD_RUNNING", confirmed.body().brief(), workspace.brainstormId, confirmed.id(), workspace.projectId, "BOARD", run.id());
        return pending("剧本已确认。正在生成结构化分镜。", run.jobId(), "STORYBOARD", "正在生成分镜");
    }

    private Handled confirmBoard(long sessionId, Workspace workspace) {
        if (workspace.creationId == null) return done("还没有分镜可以确认。", "STORYBOARD");
        var draft = creation.detail(workspace.creationId);
        var confirmed = draft.body().boardConfirmed() ? draft : creation.confirm(draft.id(), new Confirm(draft.revision(), "STORYBOARD"));
        save(sessionId, "READY", confirmed.body().brief(), workspace.brainstormId, confirmed.id(), workspace.projectId, null, null);
        return done("分镜已确认。可以点选导出六 Sheet Excel，或建立项目后打开 /editor。", "STORYBOARD");
    }

    private Handled lock(Workspace workspace, String argument, boolean unlock) {
        if (workspace.creationId == null) return done("还没有可锁定的分镜。", "STORYBOARD_PARTIAL");
        var draft = creation.detail(workspace.creationId);
        List<String> ids = unlock ? List.of() : shotIds(draft.body(), argument, false);
        creation.lockShots(draft.id(), new ShotLocks(draft.revision(), ids));
        return done(unlock ? "已解除全部镜头锁定。" : "已锁定镜头：" + String.join("、", ids) + "。锁定镜头不会被局部重生成改写。", "STORYBOARD_PARTIAL");
    }

    private Handled partial(long sessionId, Workspace workspace, String argument, String model) {
        if (workspace.creationId == null) return done("还没有可局部修改的分镜。", "STORYBOARD_PARTIAL");
        int split = argument.indexOf('：');
        if (split < 0) split = argument.indexOf(':');
        if (split <= 0 || split == argument.length() - 1) return done("请用「重生成镜头 1：修改要求」指定镜头和修改内容。", "STORYBOARD_PARTIAL");
        var draft = creation.detail(workspace.creationId);
        List<String> shots = shotIds(draft.body(), argument.substring(0, split), false);
        String instruction = argument.substring(split + 1).trim();
        var run = creation.partial(draft.id(), new PartialGenerate(UUID.randomUUID().toString(), draft.revision(), model, shots, draft.lockedShotIds(), instruction));
        save(sessionId, "PARTIAL_RUNNING", draft.body().brief(), workspace.brainstormId, draft.id(), workspace.projectId, "PARTIAL", run.id());
        return pending("正在按已发布的局部修订提示词重写镜头 " + String.join("、", shots) + "。锁定镜头会保持不变。", run.jobId(), "STORYBOARD_PARTIAL", "正在局部重写分镜");
    }

    private Handled exportNote(Workspace workspace) {
        if (workspace.creationId == null) return done("还没有可导出的分镜。", "STORYBOARD");
        var body = creation.detail(workspace.creationId).body();
        if (!(body.scriptConfirmed() && body.boardConfirmed() && body.scriptVersion() == body.boardScriptVersion())) {
            return done("请先确认当前剧本和分镜，再导出。Excel 含分镜、出场人物、场景、道具、来源与复核、创作记录六个 Sheet。", "STORYBOARD");
        }
        return done("六 Sheet Excel 已可下载。表为分镜、出场人物、场景、道具、来源与复核、创作记录。", "STORYBOARD");
    }

    private Handled project(long sessionId, Workspace workspace) {
        if (workspace.creationId == null) return done("还没有可建项的分镜。", "STORYBOARD");
        if (workspace.projectId != null) {
            return done("项目已导入分镜编辑页：/editor/" + workspace.projectId, "STORYBOARD");
        }
        var draft = creation.detail(workspace.creationId);
        if (draft.projectId() != null) {
            save(sessionId, "READY", draft.body().brief(), workspace.brainstormId, draft.id(), draft.projectId(), null, null);
            return done("项目已导入分镜编辑页：/editor/" + draft.projectId(), "STORYBOARD");
        }
        String topicId = workspace.topic();
        com.ym.ai_story_studio_server.creation.StoryboardProjectWriter.GuidedImport guidedImport = null;
        if (topicId != null && !topicId.isBlank()) {
            GuidedReference ref = resolveGuidedReferenceImage(sessionId, topicId);
            guidedImport = new com.ym.ai_story_studio_server.creation.StoryboardProjectWriter.GuidedImport(
                    topicId,
                    GuideTopics.stylePrefix(topicId),
                    ref.url(),
                    ref.preset()
            );
        }
        String deterministicRequestId = "guide-project-" + sessionId + "-" + draft.id();
        var result = creation.createProject(draft.id(), new ProjectRequest(draft.revision(), deterministicRequestId), guidedImport);
        save(sessionId, "READY", draft.body().brief(), workspace.brainstormId, draft.id(), result.projectId(), null, null);
        return done("项目已导入分镜编辑页：/editor/" + result.projectId(), "STORYBOARD");
    }

    private record GuidedReference(String url, boolean preset) {}

    private GuidedReference resolveGuidedReferenceImage(long sessionId, String topicId) {
        try {
            var rows = db.queryForList("""
                    SELECT result_url, content FROM toolbox_chat_messages
                    WHERE session_id=? AND role='ASSISTANT' AND type='IMAGE' AND status='SUCCEEDED'
                      AND result_url IS NOT NULL AND result_url <> ''
                    ORDER BY id DESC LIMIT 1
                    """, sessionId);
            if (!rows.isEmpty()) {
                String url = String.valueOf(rows.get(0).get("result_url"));
                String content = rows.get(0).get("content") == null ? "" : String.valueOf(rows.get(0).get("content"));
                if (!url.isBlank()) {
                    return new GuidedReference(url, content.contains("预生成/历史结果"));
                }
            }
        } catch (RuntimeException ignored) {
            // Fall through to preset lookup if chat messages table is unavailable in unit tests.
        }
        try {
            var presets = db.queryForList(
                    "SELECT media_url FROM guide_preset_media WHERE topic_id=? AND kind='IMAGE' LIMIT 1",
                    topicId);
            if (!presets.isEmpty() && presets.get(0).get("media_url") != null) {
                String url = String.valueOf(presets.get(0).get("media_url"));
                if (!url.isBlank()) {
                    return new GuidedReference(url, true);
                }
            }
        } catch (RuntimeException ignored) {
            // Preset table optional in minimal unit tests.
        }
        return new GuidedReference(null, false);
    }

    private Handled reviseScript(long sessionId, Workspace workspace, String content, String model) {
        var draft = creation.detail(workspace.creationId);
        String materials = draft.body().brief().materials();
        String addition = "\n补充要求：" + content.trim();
        if (materials.length() + addition.length() > 11000) return done("补充要求超过简报长度上限，请精简后再发送。", "SCRIPT");
        Brief brief = new Brief(draft.body().brief().theme(), draft.body().brief().audience(), draft.body().brief().channel(),
                draft.body().brief().goal(), draft.body().brief().duration(), draft.body().brief().aspectRatio(),
                materials + addition, draft.body().brief().sources());
        var saved = creation.save(draft.id(), new com.ym.ai_story_studio_server.creation.CreationTypes.Save(
                draft.revision(), brief, draft.body().script(), draft.body().storyboard()));
        var run = creation.generate(saved.id(), new com.ym.ai_story_studio_server.creation.CreationTypes.Generate(
                UUID.randomUUID().toString(), saved.revision(), "SCRIPT", model));
        save(sessionId, "SCRIPT_RUNNING", brief, workspace.brainstormId, saved.id(), workspace.projectId, "SCRIPT", run.id());
        return pending("已把修改意见写入选填简报，正在重写剧本。", run.jobId(), "SCRIPT", "正在按修改意见重写剧本");
    }

    private boolean shouldStartOutline(Workspace workspace, ConversationRouter.Route route, String content) {
        boolean open = workspace == null || "IDLE".equals(workspace.phase) || "AWAIT_DIRECTION".equals(workspace.phase);
        if (!open) return false;
        if ("BRAINSTORM".equals(route.stage()) || "SCRIPT".equals(route.stage()) || "STORYBOARD".equals(route.stage())) return true;
        return content != null && content.contains("【创作简报】");
    }

    private Direction choose(Outline outline, ConversationCommands.Command command) {
        if (command.directionIndex() >= 1 && command.directionIndex() <= outline.directions().size()) {
            return outline.directions().get(command.directionIndex() - 1);
        }
        for (Direction direction : outline.directions()) {
            if (direction.id().equals(command.argument()) || String.valueOf(outline.directions().indexOf(direction) + 1).equals(command.argument())) {
                return direction;
            }
        }
        return null;
    }

    private List<String> shotIds(Body body, String argument, boolean allowEmpty) {
        if (body.storyboard() == null) throw new BusinessException(com.ym.ai_story_studio_server.common.ResultCode.PARAM_INVALID, "尚无分镜");
        List<String> ids = new ArrayList<>();
        for (String token : argument.split("[,、\\s]+")) {
            if (token.isBlank()) continue;
            Shot shot = body.storyboard().shots().stream()
                    .filter(item -> item.id().equals(token) || Integer.toString(item.no()).equals(token))
                    .findFirst().orElseThrow(() -> new BusinessException(com.ym.ai_story_studio_server.common.ResultCode.PARAM_INVALID, "找不到镜头 " + token));
            if (!ids.contains(shot.id())) ids.add(shot.id());
        }
        if (ids.isEmpty() && !allowEmpty) throw new BusinessException(com.ym.ai_story_studio_server.common.ResultCode.PARAM_INVALID, "请指定镜头序号或 ID");
        return ids;
    }

    private String directions(Outline outline) {
        StringBuilder text = new StringBuilder("已整理出以下方向。请点选「采用方向 1」或对应方向，确认前不会写剧本。\n");
        int index = 1;
        for (Direction direction : outline.directions()) {
            text.append('\n').append(index++).append(". ").append(direction.title()).append("（").append(direction.id()).append("）\n");
            text.append("角度：").append(nullToEmpty(direction.angle())).append('\n');
            text.append("核心：").append(nullToEmpty(direction.keyMessage())).append('\n');
            if (direction.beats() != null && !direction.beats().isEmpty()) text.append("节拍：").append(String.join("、", direction.beats())).append('\n');
            if (direction.reviewNotes() != null && !direction.reviewNotes().isEmpty()) text.append("待核实：").append(String.join("、", direction.reviewNotes())).append('\n');
        }
        return text.toString();
    }

    private String shots(Body body) {
        if (body.storyboard() == null) return "分镜结果为空。";
        StringBuilder text = new StringBuilder(body.storyboard().title() == null ? "" : body.storyboard().title());
        for (Shot shot : body.storyboard().shots()) {
            text.append("\n").append(shot.no()).append(". ").append(shot.id()).append(" ").append(nullToEmpty(shot.visual()));
            if (shot.narration() != null && !shot.narration().isBlank()) text.append(" 旁白：").append(shot.narration());
        }
        return text.toString();
    }

    private void save(long sessionId, String phase, Brief brief, Long brainstormId, Long creationId, Long projectId, String pendingKind, Long pendingRunId) {
        String briefJson = encode(brief);
        Integer count = db.queryForObject("SELECT COUNT(*) FROM toolbox_chat_workspaces WHERE session_id=?", Integer.class, sessionId);
        if (count != null && count > 0) {
            db.update("""
                    UPDATE toolbox_chat_workspaces SET phase=?, brief_json=?, brainstorm_draft_id=?, creation_draft_id=?, project_id=?,
                    pending_kind=?, pending_run_id=?, updated_at=CURRENT_TIMESTAMP WHERE session_id=?
                    """, phase, briefJson, brainstormId, creationId, projectId, pendingKind, pendingRunId, sessionId);
        } else {
            db.update("""
                    INSERT INTO toolbox_chat_workspaces(session_id,phase,brief_json,brainstorm_draft_id,creation_draft_id,project_id,pending_kind,pending_run_id)
                    VALUES(?,?,?,?,?,?,?,?)
                    """, sessionId, phase, briefJson, brainstormId, creationId, projectId, pendingKind, pendingRunId);
        }
    }

    private Workspace load(long sessionId) {
        var rows = db.queryForList("SELECT * FROM toolbox_chat_workspaces WHERE session_id=?", sessionId);
        if (rows.isEmpty()) return null;
        var row = rows.get(0);
        return new Workspace(String.valueOf(row.get("phase")), number(row.get("brainstorm_draft_id")),
                number(row.get("creation_draft_id")), number(row.get("project_id")), row.get("guide_topic") == null ? null : String.valueOf(row.get("guide_topic")));
    }

    private Long brainstormJob(long runId, long draftId) {
        try {
            var rows = db.queryForList("SELECT job_id FROM brainstorm_runs WHERE id=? AND draft_id=?", runId, draftId);
            if (rows.isEmpty() || rows.get(0).get("job_id") == null) return null;
            return ((Number) rows.get(0).get("job_id")).longValue();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private void complete(long messageId, String content, String summary) {
        db.update("UPDATE toolbox_chat_messages SET status='SUCCEEDED', content=?, error_message=NULL, context_summary=? WHERE id=? AND status IN ('PENDING','RUNNING')",
                content, clip(summary, 180), messageId);
    }

    private void fail(long messageId, long sessionId, String reason) {
        db.update("UPDATE toolbox_chat_messages SET status='FAILED', error_message=?, context_summary=? WHERE id=? AND status IN ('PENDING','RUNNING')",
                clip(reason, 400), "创作没有完成", messageId);
        Workspace workspace = load(sessionId);
        String nextPhase = workspace == null ? "IDLE" : switch (workspace.phase) {
            case "SCRIPT_RUNNING" -> "AWAIT_DIRECTION";
            case "BOARD_RUNNING" -> "AWAIT_SCRIPT";
            case "PARTIAL_RUNNING" -> "AWAIT_BOARD";
            default -> "IDLE";
        };
        db.update("UPDATE toolbox_chat_workspaces SET phase=?, pending_kind=NULL, pending_run_id=NULL, updated_at=CURRENT_TIMESTAMP WHERE session_id=?", nextPhase, sessionId);
    }

    private Handled pending(String content, Long jobId, String stage, String summary) {
        return new Handled(content, "PENDING", jobId, clip(summary, 180), "TEXT", stage);
    }

    private Handled done(String content, String stage) {
        return new Handled(content, "SUCCEEDED", null, clip(content, 180), "TEXT", stage);
    }

    private String hint(String phase) {
        return switch (phase) {
            case "OUTLINE_RUNNING" -> "正在整理故事方向。";
            case "AWAIT_DIRECTION" -> "点选一个方向。确认前不会写剧本。";
            case "SCRIPT_RUNNING" -> "正在写剧本。";
            case "AWAIT_SCRIPT" -> "点选「确认剧本并生成分镜」。";
            case "BOARD_RUNNING", "PARTIAL_RUNNING" -> "正在处理分镜。";
            case "AWAIT_BOARD" -> "可以确认分镜、锁定镜头，或按标题生成画面和短视频。";
            case "READY" -> "可以导出 Excel、建立项目，或查看这个标题的画面和短视频。";
            default -> "请点选一个已准备的标题。";
        };
    }

    private String encode(Object value) {
        try { return json.writeValueAsString(value); }
        catch (Exception error) { throw new IllegalStateException("创作简报保存失败", error); }
    }

    private static Long number(Object value) { return value == null ? null : ((Number) value).longValue(); }
    private static String nullToEmpty(String value) { return value == null ? "" : value; }
    private static String clip(String value, int max) {
        if (value == null) return "";
        String text = value.replace('\n', ' ').trim();
        return text.length() <= max ? text : text.substring(0, max);
    }

    private List<GuideOption> options(String phase, String topic) {
        List<GuideOption> list = new ArrayList<>();
        switch (phase) {
            case "AWAIT_DIRECTION" -> {
                list.add(new GuideOption("guide:direction:1", "采用方向 1"));
                list.add(new GuideOption("guide:direction:2", "采用方向 2"));
                list.add(new GuideOption("guide:direction:3", "采用方向 3"));
            }
            case "AWAIT_SCRIPT" -> list.add(new GuideOption("guide:script", "确认剧本并生成分镜"));
            case "AWAIT_BOARD" -> {
                list.add(new GuideOption("guide:board", "确认分镜"));
                list.add(new GuideOption("guide:lock:1", "锁定第 1 镜"));
                list.add(new GuideOption("guide:partial:1", "重生成第 1 镜"));
                list.add(new GuideOption("guide:unlock", "解除锁定"));
            }
            case "READY" -> {
                list.add(new GuideOption("guide:project", "导入分镜编辑页"));
                list.add(new GuideOption("guide:export", "导出六 Sheet Excel"));
            }
            default -> { }
        }
        if (topic != null && !phase.endsWith("RUNNING")) {
            list.add(new GuideOption("guide:image", "生成这个标题的画面"));
            list.add(new GuideOption("guide:video", "生成这个标题的短视频"));
        }
        return List.copyOf(list);
    }

    private record Workspace(String phase, Long brainstormId, Long creationId, Long projectId, String topic) {}
}
