package com.ym.ai_story_studio_server.conversation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ym.ai_story_studio_server.brainstorm.BrainstormService;
import com.ym.ai_story_studio_server.common.ResultCode;
import com.ym.ai_story_studio_server.config.AiProperties;
import com.ym.ai_story_studio_server.controller.GenerateController;
import com.ym.ai_story_studio_server.creation.CreationExport;
import com.ym.ai_story_studio_server.creation.CreationService;
import com.ym.ai_story_studio_server.creation.CreationTypes;
import com.ym.ai_story_studio_server.creation.StoryboardProjectWriter;
import com.ym.ai_story_studio_server.dto.ai.BatchGenerateRequest;
import com.ym.ai_story_studio_server.dto.ai.BatchGenerateResponse;
import com.ym.ai_story_studio_server.dto.ai.ShotVideoGenerateRequest;
import com.ym.ai_story_studio_server.entity.Project;
import com.ym.ai_story_studio_server.entity.StoryboardShot;
import com.ym.ai_story_studio_server.exception.BusinessException;
import com.ym.ai_story_studio_server.mapper.JobItemMapper;
import com.ym.ai_story_studio_server.mapper.JobMapper;
import com.ym.ai_story_studio_server.mapper.ProjectCharacterMapper;
import com.ym.ai_story_studio_server.mapper.ProjectMapper;
import com.ym.ai_story_studio_server.mapper.ProjectPropMapper;
import com.ym.ai_story_studio_server.mapper.ProjectSceneMapper;
import com.ym.ai_story_studio_server.mapper.SceneLibraryMapper;
import com.ym.ai_story_studio_server.mapper.ShotBindingMapper;
import com.ym.ai_story_studio_server.mapper.StoryboardShotMapper;
import com.ym.ai_story_studio_server.mq.MQProducer;
import com.ym.ai_story_studio_server.provider.ImageGenerationProvider;
import com.ym.ai_story_studio_server.provider.VideoGenerationProvider;
import com.ym.ai_story_studio_server.service.AiImageService;
import com.ym.ai_story_studio_server.service.AiTextService;
import com.ym.ai_story_studio_server.service.AiVideoService;
import com.ym.ai_story_studio_server.service.BatchGenerationService;
import com.ym.ai_story_studio_server.util.UserContext;
import com.ym.ai_story_studio_server.workbench.WorkbenchLibraryService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EditorGuidedHandoffAndProtectionTest {

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    @Test
    void guidedHandoffImportsShotsStylePromptPresetSceneAndIsIdempotent() {
        var source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        var db = new JdbcTemplate(source);
        db.execute("CREATE TABLE projects(id BIGINT AUTO_INCREMENT PRIMARY KEY,user_id BIGINT,name VARCHAR(128),aspect_ratio VARCHAR(16),style_code VARCHAR(64),raw_text CLOB,status VARCHAR(32),model_config_json CLOB,guided TINYINT DEFAULT 0,deleted_at TIMESTAMP)");
        db.execute("CREATE TABLE project_characters(id BIGINT AUTO_INCREMENT PRIMARY KEY,project_id BIGINT,display_name VARCHAR(128),override_description CLOB)");
        db.execute("CREATE TABLE project_scenes(id BIGINT AUTO_INCREMENT PRIMARY KEY,project_id BIGINT,display_name VARCHAR(128),override_description CLOB,thumbnail_url VARCHAR(2048))");
        db.execute("CREATE TABLE project_props(id BIGINT AUTO_INCREMENT PRIMARY KEY,project_id BIGINT,display_name VARCHAR(128),override_description CLOB)");
        db.execute("CREATE TABLE storyboard_shots(id BIGINT AUTO_INCREMENT PRIMARY KEY,project_id BIGINT,shot_no INT,script_text CLOB,creation_metadata_json CLOB)");
        db.execute("CREATE TABLE shot_bindings(id BIGINT AUTO_INCREMENT PRIMARY KEY,shot_id BIGINT,bind_type VARCHAR(16),bind_id BIGINT)");
        db.execute("CREATE TABLE toolbox_chat_workspaces(session_id BIGINT PRIMARY KEY,phase VARCHAR(32),brief_json CLOB,brainstorm_draft_id BIGINT,creation_draft_id BIGINT,project_id BIGINT,pending_kind VARCHAR(32),pending_run_id BIGINT,guide_topic VARCHAR(64),updated_at TIMESTAMP)");
        db.execute("CREATE TABLE toolbox_chat_messages(id BIGINT AUTO_INCREMENT PRIMARY KEY,session_id BIGINT,role VARCHAR(16),type VARCHAR(16),status VARCHAR(16),content CLOB,result_url VARCHAR(2048))");
        db.execute("CREATE TABLE guide_preset_media(topic_id VARCHAR(64),kind VARCHAR(16),media_url VARCHAR(2048),caption VARCHAR(500))");
        try {
            db.update("INSERT INTO guide_preset_media VALUES('eight-immortals','IMAGE','/uploads/preset-eight.png','八仙过海预生成图')");
            db.update("INSERT INTO toolbox_chat_workspaces(session_id,phase,creation_draft_id,guide_topic) VALUES(10,'READY',50,'eight-immortals')");

            ObjectMapper json = new ObjectMapper();
            StoryboardProjectWriter writer = new StoryboardProjectWriter(db, json);
            CreationTypes.Brief brief = GuideTopics.brief("eight-immortals");
            CreationTypes.Board board = new CreationTypes.Board(
                    1,
                    "八仙过海短片",
                    List.of(
                            new CreationTypes.Asset("C1", "CHARACTER", "吕洞宾", "背负宝剑"),
                            new CreationTypes.Asset("S1", "SCENE", "蓬莱海岸", "波涛汹涌的东海")
                    ),
                    List.of(
                            new CreationTypes.Shot("SH1", 1, 15, "全景", "横移", "八仙齐聚蓬莱海岸", "传说八仙各显神通", "", List.of("C1"), "S1", List.of(), "海浪声", "", List.of("penglai_culture"))
                    ),
                    List.of()
            );
            CreationTypes.Body body = new CreationTypes.Body(brief, "完整剧本", 1, true, board, 1, true);
            CreationTypes.Draft draft = new CreationTypes.Draft(50L, 3L, "八仙过海", body, null, List.of(), List.of());

            CreationService creation = mock(CreationService.class);
            when(creation.detail(50L)).thenReturn(draft);
            when(creation.createProject(eq(50L), any(), any())).thenAnswer(inv -> {
                StoryboardProjectWriter.GuidedImport gi = inv.getArgument(2);
                long pid = writer.create(7L, body, "deepseek-chat", gi);
                return new CreationTypes.ProjectResult(pid);
            });

            ConversationStudio studio = new ConversationStudio(db, json, mock(BrainstormService.class), creation,
                    mock(CreationExport.class), mock(WorkbenchLibraryService.class));

            // READY phase workspace view exposes prepared character/prop/scene introductions before import
            var readyView = studio.view(10L);
            assertThat(readyView.assets()).hasSize(2);
            assertThat(readyView.assets()).extracting(ConversationStudio.AssetIntro::name)
                    .containsExactly("吕洞宾", "蓬莱海岸");
            assertThat(readyView.assets()).extracting(ConversationStudio.AssetIntro::description)
                    .containsExactly("背负宝剑", "波涛汹涌的东海");

            ConversationStudio.Handled first = studio.applyGuide(10L, GuideStep.parse("guide:project"), "");
            assertThat(first.content()).contains("/editor/");
            Long projectId = studio.view(10L).projectId();
            assertThat(projectId).isNotNull();

            // Verify guided flag, null style_code, topicId in model_config_json, style-prefixed visual prompt,
            // and NULL scene thumbnail_url so each scene can be generated from its own description
            assertThat(db.queryForObject("SELECT guided FROM projects WHERE id=?", Integer.class, projectId)).isEqualTo(1);
            assertThat(db.queryForObject("SELECT style_code FROM projects WHERE id=?", String.class, projectId)).isNull();
            assertThat(db.queryForObject("SELECT model_config_json FROM projects WHERE id=?", String.class, projectId))
                    .contains("\"topicId\":\"eight-immortals\"");
            String shotScript = db.queryForObject("SELECT script_text FROM storyboard_shots WHERE project_id=?", String.class, projectId);
            assertThat(shotScript).contains("八仙过海").contains("工笔重彩").contains("八仙齐聚蓬莱海岸");
            var scene = db.queryForMap("SELECT display_name, override_description, thumbnail_url FROM project_scenes WHERE project_id=?", projectId);
            assertThat(String.valueOf(scene.get("display_name"))).isEqualTo("蓬莱海岸");
            assertThat(String.valueOf(scene.get("override_description"))).isEqualTo("波涛汹涌的东海");
            assertThat(scene.get("thumbnail_url")).isNull();

            // Clicking twice is idempotent and reuses the same project without calling createProject again
            ConversationStudio.Handled second = studio.applyGuide(10L, GuideStep.parse("guide:project"), "");
            assertThat(second.content()).contains("/editor/" + projectId);
            verify(creation, times(1)).createProject(eq(50L), any(), any());
        } finally {
            db.execute("SHUTDOWN");
        }
    }

    @Test
    void importDerivesNonEmptyPreparedDescriptionsForAnyGuidedTopic() {
        var source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        var db = new JdbcTemplate(source);
        db.execute("CREATE TABLE projects(id BIGINT AUTO_INCREMENT PRIMARY KEY,user_id BIGINT,name VARCHAR(128),aspect_ratio VARCHAR(16),style_code VARCHAR(64),raw_text CLOB,status VARCHAR(32),model_config_json CLOB,guided TINYINT DEFAULT 0,deleted_at TIMESTAMP)");
        db.execute("CREATE TABLE project_characters(id BIGINT AUTO_INCREMENT PRIMARY KEY,project_id BIGINT,display_name VARCHAR(128),override_description CLOB)");
        db.execute("CREATE TABLE project_scenes(id BIGINT AUTO_INCREMENT PRIMARY KEY,project_id BIGINT,display_name VARCHAR(128),override_description CLOB,thumbnail_url VARCHAR(2048))");
        db.execute("CREATE TABLE project_props(id BIGINT AUTO_INCREMENT PRIMARY KEY,project_id BIGINT,display_name VARCHAR(128),override_description CLOB)");
        db.execute("CREATE TABLE storyboard_shots(id BIGINT AUTO_INCREMENT PRIMARY KEY,project_id BIGINT,shot_no INT,script_text CLOB,creation_metadata_json CLOB)");
        db.execute("CREATE TABLE shot_bindings(id BIGINT AUTO_INCREMENT PRIMARY KEY,shot_id BIGINT,bind_type VARCHAR(16),bind_id BIGINT)");
        try {
            StoryboardProjectWriter writer = new StoryboardProjectWriter(db, new ObjectMapper());
            for (String topicId : List.of("qi-jiguang", "su-shi")) {
                CreationTypes.Brief brief = GuideTopics.brief(topicId);
                CreationTypes.Board board = new CreationTypes.Board(
                        1,
                        GuideTopics.title(topicId) + "短片",
                        List.of(
                                new CreationTypes.Asset("C1", "CHARACTER", "主角", "  "),
                                new CreationTypes.Asset("P1", "PROP", "信物", ""),
                                new CreationTypes.Asset("S1", "SCENE", "海岸高台", null)
                        ),
                        List.of(
                                new CreationTypes.Shot("SH1", 1, 10, "全景", "推镜", "海岸风起云涌，主角登高远望", "旁白测试", "",
                                        List.of("C1"), "S1", List.of("P1"), "", "", List.of(brief.sources().get(0).id()))
                        ),
                        List.of()
                );
                CreationTypes.Body body = new CreationTypes.Body(brief, "剧本", 1, true, board, 1, true);
                long pid = writer.create(3L, body, "deepseek-chat",
                        new StoryboardProjectWriter.GuidedImport(topicId, GuideTopics.stylePrefix(topicId), null, false));
                assertThat(db.queryForObject("SELECT override_description FROM project_characters WHERE project_id=?", String.class, pid))
                        .isNotBlank().contains("主角");
                assertThat(db.queryForObject("SELECT override_description FROM project_props WHERE project_id=?", String.class, pid))
                        .isNotBlank().contains("信物");
                assertThat(db.queryForObject("SELECT override_description FROM project_scenes WHERE project_id=?", String.class, pid))
                        .isNotBlank().contains("海岸高台");
            }
        } finally {
            db.execute("SHUTDOWN");
        }
    }

    @Test
    void rejectsCustomPromptOverrideOnGuidedProjects() {
        UserContext.setUserId(1L);
        ProjectMapper projectMapper = mock(ProjectMapper.class);
        StoryboardShotMapper shotMapper = mock(StoryboardShotMapper.class);
        Project guidedProject = new Project();
        guidedProject.setId(9L);
        guidedProject.setUserId(1L);
        guidedProject.setGuided(1);
        when(projectMapper.selectById(9L)).thenReturn(guidedProject);

        StoryboardShot shot = new StoryboardShot();
        shot.setId(101L);
        shot.setProjectId(9L);
        shot.setScriptText("已准备好的分镜画面描述");
        when(shotMapper.selectById(101L)).thenReturn(shot);

        BatchGenerationService service = new BatchGenerationService(
                null, mock(MQProducer.class), mock(JobMapper.class), mock(JobItemMapper.class),
                projectMapper, shotMapper, mock(ProjectCharacterMapper.class), mock(ProjectSceneMapper.class),
                mock(ProjectPropMapper.class), mock(SceneLibraryMapper.class), mock(ShotBindingMapper.class),
                new ObjectMapper(), mock(ImageGenerationProvider.class), mock(VideoGenerationProvider.class),
                new AiProperties(), mock(AiTextService.class), mock(WorkbenchLibraryService.class));

        assertThatThrownBy(() -> service.generateSingleShot(9L, 101L, "16:9", "agnes-image-2.5-flash", "自由输入提示词", List.of()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("引导演示项目不支持自定义提示词");

        var videoReq = new ShotVideoGenerateRequest(
                "篡改后的自由提示词", "16:9", 5, "1280x720", null, "agnes-video-2.5-flash",
                new ShotVideoGenerateRequest.AssetResource(1L, "场景", "/uploads/s.png"),
                List.of(), List.of());
        assertThatThrownBy(() -> service.generateSingleShotVideo(9L, 101L, videoReq))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("引导演示项目不支持自定义提示词");

        assertThatThrownBy(() -> service.generateSingleCharacter(9L, 201L, "1:1", "agnes-image-2.5-flash", "自由角色提示词"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("引导演示项目不支持自定义提示词");

        assertThatThrownBy(() -> service.generateSingleScene(9L, 301L, "16:9", "agnes-image-2.5-flash", "自由场景提示词"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("引导演示项目不支持自定义提示词");

        assertThatThrownBy(() -> service.generateSingleProp(9L, 401L, "1:1", "agnes-image-2.5-flash", "自由道具提示词"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("引导演示项目不支持自定义提示词");
    }

    @Test
    void assetEndpointsApplyGuidedRateLimiterCountingEachAssetAsOneImage() {
        GuideRateLimitProperties props = new GuideRateLimitProperties();
        props.setEnabled(true);
        props.setGlobalDay(new GuideRateLimitProperties.Limits(100, 3, 2));
        props.setPerIpHour(new GuideRateLimitProperties.Limits(100, 3, 2));
        GuideRateLimiter limiter = new GuideRateLimiter(props, Clock.fixed(Instant.parse("2026-12-15T10:00:00Z"), ZoneOffset.UTC));

        BatchGenerationService batch = mock(BatchGenerationService.class);
        when(batch.generateCharactersBatch(eq(1L), any())).thenReturn(BatchGenerateResponse.pending(20L, 2));
        when(batch.generateSingleProp(eq(1L), eq(5L), any(), any(), any())).thenReturn(BatchGenerateResponse.pending(21L, 1));

        GenerateController controller = new GenerateController(
                mock(AiTextService.class), mock(AiImageService.class), mock(AiVideoService.class), batch, limiter);

        controller.generateCharactersBatch(1L, new BatchGenerateRequest(List.of(1L, 2L), "MISSING", 1, "1:1", "agnes-image-2.5-flash"));
        controller.generateSingleProp(1L, 5L, "1:1", "agnes-image-2.5-flash", null);
        assertThatThrownBy(() -> controller.generateSingleScene(1L, 9L, "16:9", "agnes-image-2.5-flash", null))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ResultCode.REQUEST_TOO_FREQUENT.getCode());
    }

    @Test
    void editorEndpointsApplyGuidedRateLimiterWithBatchCounts() {
        GuideRateLimitProperties props = new GuideRateLimitProperties();
        props.setEnabled(true);
        props.setGlobalDay(new GuideRateLimitProperties.Limits(100, 3, 2));
        props.setPerIpHour(new GuideRateLimitProperties.Limits(100, 3, 2));
        GuideRateLimiter limiter = new GuideRateLimiter(props, Clock.fixed(Instant.parse("2026-12-15T10:00:00Z"), ZoneOffset.UTC));

        BatchGenerationService batch = mock(BatchGenerationService.class);
        when(batch.generateShotsBatch(eq(1L), any())).thenReturn(BatchGenerateResponse.pending(10L, 2));
        when(batch.generateSingleShot(eq(1L), eq(1L), any(), any(), any(), any())).thenReturn(BatchGenerateResponse.pending(11L, 1));
        when(batch.generateVideosBatch(eq(1L), any())).thenReturn(BatchGenerateResponse.pending(12L, 2));

        GenerateController controller = new GenerateController(
                mock(AiTextService.class), mock(AiImageService.class), mock(AiVideoService.class), batch, limiter);

        // Batch of 2 shots consumes 2 of 3 IMAGE quota
        controller.generateShotsBatch(1L, new BatchGenerateRequest(List.of(1L, 2L), "ALL", 1, "16:9", "agnes-image-2.5-flash"));
        // Single shot consumes 3rd IMAGE quota
        controller.generateSingleShot(1L, 1L, "16:9", "agnes-image-2.5-flash", null, null, null);
        // 4th IMAGE call is rejected before creating a job
        assertThatThrownBy(() -> controller.generateSingleShot(1L, 2L, "16:9", "agnes-image-2.5-flash", null, null, null))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ResultCode.REQUEST_TOO_FREQUENT.getCode());

        // Batch of 3 videos exceeds VIDEO cap of 2 -> rejected atomically without creating a job
        assertThatThrownBy(() -> controller.generateVideosBatch(1L, new BatchGenerateRequest(List.of(1L, 2L, 3L), "ALL", 1, "16:9", "agnes-video-2.5-flash")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("视频");
        verify(batch, times(0)).generateVideosBatch(eq(1L), any());
    }
}
