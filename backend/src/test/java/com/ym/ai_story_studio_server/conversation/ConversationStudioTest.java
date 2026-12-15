package com.ym.ai_story_studio_server.conversation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ym.ai_story_studio_server.brainstorm.BrainstormService;
import com.ym.ai_story_studio_server.brainstorm.BrainstormTypes.Create;
import com.ym.ai_story_studio_server.brainstorm.BrainstormTypes.Direction;
import com.ym.ai_story_studio_server.brainstorm.BrainstormTypes.Draft;
import com.ym.ai_story_studio_server.brainstorm.BrainstormTypes.Generate;
import com.ym.ai_story_studio_server.brainstorm.BrainstormTypes.Outline;
import com.ym.ai_story_studio_server.brainstorm.BrainstormTypes.Run;
import com.ym.ai_story_studio_server.creation.CreationExport;
import com.ym.ai_story_studio_server.creation.CreationService;
import com.ym.ai_story_studio_server.creation.CreationTypes.Body;
import com.ym.ai_story_studio_server.creation.CreationTypes.Brief;
import com.ym.ai_story_studio_server.util.UserContext;
import com.ym.ai_story_studio_server.workbench.WorkbenchLibraryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ConversationStudioTest {
    JdbcTemplate db;
    BrainstormService brainstorm;
    CreationService creation;
    ConversationStudio studio;
    Brief brief = new Brief("蓬莱海岸", "", "", "", 30, "16:9", "资料", List.of());

    @BeforeEach void setup() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:studio" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        db = new JdbcTemplate(source);
        db.execute("CREATE TABLE toolbox_chat_sessions(id BIGINT PRIMARY KEY,user_id BIGINT,title VARCHAR(100),deleted_at TIMESTAMP)");
        db.execute("CREATE TABLE toolbox_chat_messages(id BIGINT AUTO_INCREMENT PRIMARY KEY,session_id BIGINT,role VARCHAR(20),content CLOB,status VARCHAR(20),delivery VARCHAR(20),error_message VARCHAR(1000),context_summary VARCHAR(500))");
        db.execute("CREATE TABLE toolbox_chat_workspaces(session_id BIGINT PRIMARY KEY,phase VARCHAR(32),brief_json CLOB,brainstorm_draft_id BIGINT,creation_draft_id BIGINT,project_id BIGINT,pending_kind VARCHAR(32),pending_run_id BIGINT,guide_topic VARCHAR(64),updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        db.execute("CREATE TABLE brainstorm_runs(id BIGINT PRIMARY KEY,draft_id BIGINT,job_id BIGINT)");
        db.update("INSERT INTO toolbox_chat_sessions(id,user_id,title) VALUES(1,7,'对话')");
        db.update("INSERT INTO brainstorm_runs(id,draft_id,job_id) VALUES(9,3,44)");
        brainstorm = mock(BrainstormService.class);
        creation = mock(CreationService.class);
        studio = new ConversationStudio(db, new ObjectMapper(), brainstorm, creation, mock(CreationExport.class), mock(WorkbenchLibraryService.class));
        UserContext.setUserId(7L);
    }

    @AfterEach void cleanup() { UserContext.clear(); }

    @Test void narrationDoesNotOpenTheOutlinePipeline() {
        var route = new ConversationRouter.Route("TEXT", "CHAT", false, "原则");
        assertThat(studio.accept(1, "帮我写一段旁白", "deepseek-flash", route)).isEmpty();
        verifyNoInteractions(brainstorm);
    }

    @Test void drawingIsLeftToTheMediaNotice() {
        var route = new ConversationRouter.Route("IMAGE", "SHOT_IMAGE", false, null);
        assertThat(studio.accept(1, "画一张蓬莱海岸", "deepseek-flash", route)).isEmpty();
        verifyNoInteractions(brainstorm, creation);
    }

    @Test void confirmingADirectionHandsOffAndStartsTheScript() {
        Direction direction = new Direction("d1", "海岸相聚", "合力", "渡海", List.of("相聚"), "壮", "同行", List.of(), List.of("传说"));
        Outline outline = new Outline(List.of(direction), null, "");
        Draft brainstormDraft = new Draft(3, 1, brief, outline, false, null, List.of(new Run(9, "SUCCEEDED", 1, "deepseek-flash", 1, null, outline, true, List.of())));
        when(brainstorm.detail(3)).thenReturn(brainstormDraft);
        when(brainstorm.save(eq(3L), any())).thenReturn(new Draft(3, 2, brief, new Outline(outline.directions(), "d1", "在对话中确认采用该方向"), false, null, brainstormDraft.runs()));
        when(brainstorm.confirm(eq(3L), any())).thenReturn(new Draft(3, 3, brief, outline, true, null, brainstormDraft.runs()));
        when(brainstorm.handoff(eq(3L), any())).thenReturn(new com.ym.ai_story_studio_server.brainstorm.BrainstormTypes.CreationResult(8));
        when(creation.detail(8)).thenReturn(new com.ym.ai_story_studio_server.creation.CreationTypes.Draft(8, 1, "蓬莱", new Body(brief, "", 0, false, null, 0, false), null, List.of(), List.of()));
        when(creation.generate(eq(8L), any())).thenReturn(new com.ym.ai_story_studio_server.creation.CreationTypes.Run(5, "SCRIPT", "PENDING", 1, "deepseek-flash", 21, null, null, 1, false));
        db.update("INSERT INTO toolbox_chat_workspaces(session_id,phase,brainstorm_draft_id) VALUES(1,'AWAIT_DIRECTION',3)");
        var handled = studio.accept(1, "确认方向 1", "deepseek-flash", new ConversationRouter.Route("TEXT", "BRAINSTORM", true, null)).orElseThrow();
        assertThat(handled.content()).contains("海岸相聚").contains("正在");
        assertThat(handled.jobId()).isEqualTo(21L);
        assertThat(db.queryForObject("SELECT phase FROM toolbox_chat_workspaces WHERE session_id=1", String.class)).isEqualTo("SCRIPT_RUNNING");
        assertThat(db.queryForObject("SELECT creation_draft_id FROM toolbox_chat_workspaces WHERE session_id=1", Long.class)).isEqualTo(8L);
        verify(creation).generate(eq(8L), argThat(request -> "SCRIPT".equals(request.stage())));
    }

    @Test void aFinishedOutlineBecomesDirectionsWaitingForConfirmation() {
        Direction direction = new Direction("d1", "海岸相聚", "合力", "渡海", List.of("相聚"), "壮", "同行", List.of(), List.of("传说"));
        Outline outline = new Outline(List.of(direction), null, "");
        Run run = new Run(9, "SUCCEEDED", 1, "deepseek-flash", 1, null, outline, false, List.of());
        when(brainstorm.detail(3)).thenReturn(new Draft(3, 1, brief, null, false, null, List.of(run)));
        when(brainstorm.adopt(eq(3L), eq(9L), any())).thenReturn(new Draft(3, 2, brief, outline, false, null, List.of()));
        db.update("INSERT INTO toolbox_chat_workspaces(session_id,phase,brainstorm_draft_id,pending_kind,pending_run_id) VALUES(1,'OUTLINE_RUNNING',3,'OUTLINE',9)");
        db.update("INSERT INTO toolbox_chat_messages(session_id,role,content,status,delivery) VALUES(1,'ASSISTANT','整理中','PENDING','STUDIO')");
        studio.synchronize();
        assertThat(db.queryForObject("SELECT content FROM toolbox_chat_messages WHERE id=1", String.class)).contains("海岸相聚").contains("采用方向 1");
        assertThat(db.queryForObject("SELECT phase FROM toolbox_chat_workspaces WHERE session_id=1", String.class)).isEqualTo("AWAIT_DIRECTION");
        verify(brainstorm).adopt(eq(3L), eq(9L), any());
    }

    @Test void beginPreparedTopicUsesGuidedOutlineWithoutUnreviewedKnowledgeNotice() {
        for (var card : GuideTopics.cards()) {
            Brief topicBrief = GuideTopics.brief(card.id());
            when(brainstorm.create(any())).thenReturn(new Draft(3, 1, topicBrief, null, false, null, List.of()));
            when(brainstorm.generateGuided(eq(3L), any(), eq(GuideTopics.factType(card.id()))))
                    .thenReturn(new Run(9, "PENDING", 1, "deepseek-flash", 1, null, null, false, List.of()));
            var handled = studio.beginPreparedTopic(1, card.id(), "deepseek-flash");
            assertThat(handled.status()).isEqualTo("PENDING");
            assertThat(handled.content()).contains("已载入已审核的预置资料").doesNotContain("没有命中已审核知识");
            assertThat(db.queryForObject("SELECT guide_topic FROM toolbox_chat_workspaces WHERE session_id=1", String.class)).isEqualTo(card.id());
        }
    }

    @Test void failedOutlineAndScriptRestorePhaseForRetryInSameSession() {
        Run failedOutline = new Run(9, "FAILED", 1, "deepseek-flash", 1, "模型没有给出方向，可以重试", null, false, List.of());
        when(brainstorm.detail(3)).thenReturn(new Draft(3, 1, brief, null, false, null, List.of(failedOutline)));
        db.update("INSERT INTO toolbox_chat_workspaces(session_id,phase,brainstorm_draft_id,pending_kind,pending_run_id,guide_topic) VALUES(1,'OUTLINE_RUNNING',3,'OUTLINE',9,'eight-immortals')");
        db.update("INSERT INTO toolbox_chat_messages(session_id,role,content,status,delivery) VALUES(1,'ASSISTANT','整理中','PENDING','STUDIO')");
        studio.synchronize();
        assertThat(db.queryForObject("SELECT status FROM toolbox_chat_messages WHERE id=1", String.class)).isEqualTo("FAILED");
        assertThat(db.queryForObject("SELECT error_message FROM toolbox_chat_messages WHERE id=1", String.class)).contains("模型没有给出方向");
        assertThat(db.queryForObject("SELECT phase FROM toolbox_chat_workspaces WHERE session_id=1", String.class)).isEqualTo("IDLE");
        assertThat(db.queryForObject("SELECT guide_topic FROM toolbox_chat_workspaces WHERE session_id=1", String.class)).isEqualTo("eight-immortals");

        var failedScript = new com.ym.ai_story_studio_server.creation.CreationTypes.Run(5, "SCRIPT", "FAILED", 1, "deepseek-flash", 21, null, "上游超时", 1, false);
        when(creation.detail(8)).thenReturn(new com.ym.ai_story_studio_server.creation.CreationTypes.Draft(8, 1, "八仙过海", new Body(brief, "", 0, false, null, 0, false), null, List.of(failedScript), List.of()));
        db.update("UPDATE toolbox_chat_workspaces SET phase='SCRIPT_RUNNING', creation_draft_id=8, pending_kind='SCRIPT', pending_run_id=5 WHERE session_id=1");
        db.update("INSERT INTO toolbox_chat_messages(session_id,role,content,status,delivery) VALUES(1,'ASSISTANT','写剧本中','PENDING','STUDIO')");
        studio.synchronize();
        assertThat(db.queryForObject("SELECT status FROM toolbox_chat_messages WHERE id=2", String.class)).isEqualTo("FAILED");
        assertThat(db.queryForObject("SELECT phase FROM toolbox_chat_workspaces WHERE session_id=1", String.class)).isEqualTo("AWAIT_DIRECTION");
    }
}
