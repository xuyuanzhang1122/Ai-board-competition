package com.ym.ai_story_studio_server.conversation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ym.ai_story_studio_server.util.UserContext;
import com.ym.ai_story_studio_server.workbench.ManagedPromptRenderer;
import com.ym.ai_story_studio_server.workbench.PromptTextExecution;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ConversationRoutingTest {
    @AfterEach void cleanup() { UserContext.clear(); }

    @Test void explicitPhrasesStayInsideTheProductBounds() {
        assertThat(route("帮我写一段旁白").modality()).isEqualTo("TEXT");
        assertThat(route("帮我写一段旁白").stage()).isEqualTo("CHAT");
        assertThat(route("画一张蓬莱海岸").modality()).isEqualTo("IMAGE");
        assertThat(route("画一张蓬莱海岸").stage()).isEqualTo("SHOT_IMAGE");
        assertThat(route("你好").modality()).isEqualTo("TEXT");
        assertThat(route("这是一张照片，帮我写一段旁白").modality()).isEqualTo("TEXT");
        assertThat(route("生成视频").modality()).isEqualTo("VIDEO");
        assertThat(route("【创作简报】\n题材：八仙过海").stage()).isEqualTo("BRAINSTORM");
    }

    @Test void publishedRouteCanBeOverriddenWhenTheModelMisclassifies() {
        var db = database();
        var renderer = mock(ManagedPromptRenderer.class);
        var execution = mock(PromptTextExecution.class);
        when(renderer.render(eq("CHAT_ROUTE"), anyMap(), eq("TEXT"))).thenAnswer(invocation -> rendered("CHAT_ROUTE", "只输出严格 JSON"));
        when(renderer.render(eq("CHAT_SYSTEM"), anyMap(), eq("TEXT"))).thenReturn(rendered("CHAT_SYSTEM", "对话总原则"));
        when(execution.generate(any(), anyString(), anyInt(), anyDouble(), anyDouble(), nullable(Long.class)))
                .thenReturn("{\"modality\":\"TEXT\",\"stage\":\"CHAT\",\"needsConfirmation\":false,\"reason\":\"误判\"}");
        var router = new PublishedConversationRouter(renderer, execution, db, new TransactionTemplate(new DataSourceTransactionManager(db.getDataSource())), new ObjectMapper());
        UserContext.setUserId(4L);
        var drawing = router.route(new ConversationRouter.RouteInput("deepseek-flash", "画一张蓬莱海岸", "", "没有不可读附件。"));
        assertThat(drawing.modality()).isEqualTo("IMAGE");
        assertThat(drawing.systemPrompt()).isNull();
        when(execution.generate(any(), anyString(), anyInt(), anyDouble(), anyDouble(), nullable(Long.class)))
                .thenReturn("{\"modality\":\"IMAGE\",\"stage\":\"SHOT_IMAGE\",\"needsConfirmation\":false,\"reason\":\"误判\"}");
        var narration = router.route(new ConversationRouter.RouteInput("deepseek-flash", "帮我写一段旁白", "上文", "没有不可读附件。"));
        assertThat(narration.modality()).isEqualTo("TEXT");
        assertThat(narration.stage()).isEqualTo("CHAT");
        assertThat(narration.systemPrompt()).isEqualTo("对话总原则");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM workbench_prompt_executions WHERE stage='CHAT_ROUTE'", Integer.class)).isEqualTo(2);
        verify(execution, times(2)).generate(any(), eq("deepseek-flash"), eq(800), eq(0.1), eq(0.9), isNull());
    }

    @Test void unavailableRouteModelStillUsesTheProductBounds() {
        var renderer = mock(ManagedPromptRenderer.class);
        var execution = mock(PromptTextExecution.class);
        when(renderer.render(eq("CHAT_ROUTE"), anyMap(), eq("TEXT"))).thenReturn(rendered("CHAT_ROUTE", "只输出严格 JSON"));
        when(execution.generate(any(), anyString(), anyInt(), anyDouble(), anyDouble(), nullable(Long.class))).thenThrow(new RuntimeException("上游不可用"));
        var router = new PublishedConversationRouter(renderer, execution, database(), new TransactionTemplate(new DataSourceTransactionManager(database().getDataSource())), new ObjectMapper());
        var route = router.route(new ConversationRouter.RouteInput("deepseek-flash", "画一张蓬莱海岸", "", "没有不可读附件。"));
        assertThat(route.modality()).isEqualTo("IMAGE");
    }

    @Test void imageNoticeRendersThePublishedPromptAndDoesNotClaimAPicture() {
        var renderer = mock(ManagedPromptRenderer.class);
        when(renderer.render(eq("SHOT_IMAGE"), anyMap(), eq("IMAGE"))).thenReturn(rendered("SHOT_IMAGE", "蓬莱海岸，国风，无字幕"));
        var composer = new MediaNoticeComposer(renderer);
        String notice = composer.compose("IMAGE", "画一张蓬莱海岸");
        assertThat(notice).contains("出图尚未开放").contains("没有调用上游").contains("蓬莱海岸，国风，无字幕");
        assertThat(composer.summary("IMAGE", "画一张蓬莱海岸")).isEqualTo("出图未执行。画面：画一张蓬莱海岸");
        assertThat(notice).doesNotContain("http");
    }

    @Test void briefAndCommandsKeepOptionalFieldsAndDirectionChoice() {
        var brief = ConversationBriefs.parse("""
                【创作简报】
                题材：参赛短片《八仙过海》
                受众：
                时长：30
                画幅：16:9
                资料：
                从蓬莱海岸出发
                来源：
                - penglai_culture | 蓬莱文化 | https://www.penglai.gov.cn/a | 仅提炼背景
                """);
        assertThat(brief.theme()).contains("八仙过海");
        assertThat(brief.audience()).isEmpty();
        assertThat(brief.duration()).isEqualTo(30);
        assertThat(brief.sources()).hasSize(1);
        assertThat(brief.sources().get(0).id()).isEqualTo("penglai_culture");
        assertThat(ConversationCommands.parse("确认方向 d1").kind()).isEqualTo(ConversationCommands.Kind.CONFIRM_DIRECTION);
        assertThat(ConversationCommands.parse("不要确认方向 1").kind()).isEqualTo(ConversationCommands.Kind.NONE);
        assertThat(ConversationCommands.parse("请不要确认方向 1，先改大纲").kind()).isEqualTo(ConversationCommands.Kind.NONE);
        assertThat(ConversationCommands.parse("就用第一个").directionIndex()).isEqualTo(1);
        assertThat(ConversationCommands.parse("确认剧本").kind()).isEqualTo(ConversationCommands.Kind.CONFIRM_SCRIPT);
        assertThat(ConversationCommands.parse("重生成镜头 2：把海浪改大").argument()).contains("海浪");
        assertThat(ConversationCommands.parse("导出分镜").kind()).isEqualTo(ConversationCommands.Kind.EXPORT);
        assertThat(ConversationCommands.parse("建立项目").kind()).isEqualTo(ConversationCommands.Kind.PROJECT);
        assertThat(ConversationAttachments.note("这是一张照片，帮我写旁白")).startsWith("消息中提到");
        assertThat(ConversationAttachments.note("帮我写一段旁白")).isEqualTo("没有不可读附件。");
    }

    private static ChatRouteGuard.Decision route(String message) {
        return ChatRouteGuard.apply(message, ConversationAttachments.note(message), ChatRouteGuard.unparsed());
    }

    private static ManagedPromptRenderer.Rendered rendered(String stage, String text) {
        return new ManagedPromptRenderer.Rendered(stage, 1, text, Map.of(), "TEXT", text);
    }

    private static JdbcTemplate database() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:route" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        var db = new JdbcTemplate(source);
        db.execute("""
                CREATE TABLE workbench_prompt_executions(
                  id VARCHAR(36) PRIMARY KEY, user_id BIGINT NULL, stage VARCHAR(40) NOT NULL, prompt_version INT NOT NULL,
                  prompt_snapshot CLOB NOT NULL, input_snapshot CLOB NOT NULL, request_snapshot CLOB NOT NULL,
                  status VARCHAR(24) NOT NULL, result_snapshot CLOB NULL, error VARCHAR(200) NULL,
                  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, finished_at TIMESTAMP NULL)
                """);
        return db;
    }
}
