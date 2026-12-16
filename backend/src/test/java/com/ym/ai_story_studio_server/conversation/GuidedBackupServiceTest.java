package com.ym.ai_story_studio_server.conversation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ym.ai_story_studio_server.config.StorageProperties;
import com.ym.ai_story_studio_server.entity.Asset;
import com.ym.ai_story_studio_server.entity.AssetRef;
import com.ym.ai_story_studio_server.entity.AssetVersion;
import com.ym.ai_story_studio_server.entity.Job;
import com.ym.ai_story_studio_server.entity.JobItem;
import com.ym.ai_story_studio_server.entity.Project;
import com.ym.ai_story_studio_server.entity.ProjectCharacter;
import com.ym.ai_story_studio_server.entity.ProjectProp;
import com.ym.ai_story_studio_server.entity.ProjectScene;
import com.ym.ai_story_studio_server.entity.StoryboardShot;
import com.ym.ai_story_studio_server.mapper.AssetMapper;
import com.ym.ai_story_studio_server.mapper.AssetRefMapper;
import com.ym.ai_story_studio_server.mapper.AssetVersionMapper;
import com.ym.ai_story_studio_server.mapper.JobItemMapper;
import com.ym.ai_story_studio_server.mapper.JobMapper;
import com.ym.ai_story_studio_server.mapper.ProjectCharacterMapper;
import com.ym.ai_story_studio_server.mapper.ProjectMapper;
import com.ym.ai_story_studio_server.mapper.ProjectPropMapper;
import com.ym.ai_story_studio_server.mapper.ProjectSceneMapper;
import com.ym.ai_story_studio_server.mapper.StoryboardShotMapper;
import com.ym.ai_story_studio_server.service.AssetCreationService;
import com.ym.ai_story_studio_server.service.StorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.InputStream;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GuidedBackupServiceTest {

    @Mock private ProjectMapper projectMapper;
    @Mock private ProjectCharacterMapper projectCharacterMapper;
    @Mock private ProjectPropMapper projectPropMapper;
    @Mock private ProjectSceneMapper projectSceneMapper;
    @Mock private StoryboardShotMapper storyboardShotMapper;
    @Mock private AssetMapper assetMapper;
    @Mock private AssetVersionMapper assetVersionMapper;
    @Mock private AssetRefMapper assetRefMapper;
    @Mock private JobMapper jobMapper;
    @Mock private JobItemMapper jobItemMapper;
    @Mock private StorageService storageService;

    private GuidedBackupService service;
    private StorageProperties storageProperties;

    @BeforeEach
    void setUp() {
        storageProperties = new StorageProperties();
        storageProperties.setProvider("local");
        service = new GuidedBackupService(
                projectMapper,
                projectCharacterMapper,
                projectPropMapper,
                projectSceneMapper,
                storyboardShotMapper,
                assetMapper,
                assetVersionMapper,
                assetRefMapper,
                jobMapper,
                jobItemMapper,
                storageService,
                storageProperties,
                new ObjectMapper(),
                "/non-existent-dir-for-unit-test"
        );
    }

    @Test
    void availabilityReturnsTrueForEightImmortalsGuidedProject() {
        Project project = guidedProject(10L, 1L, "eight-immortals");
        when(projectMapper.selectById(10L)).thenReturn(project);

        GuidedBackupService.AvailabilityVO vo = service.availability(1L, 10L);

        assertTrue(vo.available());
        assertEquals("eight-immortals", vo.topicId());
        assertEquals("八仙过海", vo.title());
        assertEquals("预生成/历史结果", vo.label());
        assertEquals(19, vo.assetCount());
        assertEquals(4, vo.shotImageCount());
        assertEquals(1, vo.shotVideoCount());
    }

    @Test
    void availabilityReturnsFalseForTopicsWithoutBackupPackOrNonGuidedProject() {
        Project qiProject = guidedProject(11L, 1L, "qi-jiguang");
        when(projectMapper.selectById(11L)).thenReturn(qiProject);
        assertFalse(service.availability(1L, 11L).available());

        Project normalProject = guidedProject(12L, 1L, "eight-immortals");
        normalProject.setGuided(0);
        when(projectMapper.selectById(12L)).thenReturn(normalProject);
        assertFalse(service.availability(1L, 12L).available());
    }

    @Test
    void applyAllMatchesByNameAndFallbackOrderAndCancelsActiveJobs() {
        Project project = guidedProject(20L, 1L, "eight-immortals");
        when(projectMapper.selectById(20L)).thenReturn(project);

        ProjectCharacter c1 = new ProjectCharacter();
        c1.setId(101L);
        c1.setProjectId(20L);
        c1.setDisplayName("吕洞宾");
        ProjectCharacter c2 = new ProjectCharacter();
        c2.setId(102L);
        c2.setProjectId(20L);
        c2.setDisplayName("未知海客"); // 名称不匹配时应按顺序兜底，不得崩溃
        when(projectCharacterMapper.selectList(any())).thenReturn(List.of(c1, c2));

        ProjectProp p1 = new ProjectProp();
        p1.setId(201L);
        p1.setProjectId(20L);
        p1.setDisplayName("玉板");
        when(projectPropMapper.selectList(any())).thenReturn(List.of(p1));

        ProjectScene s1 = new ProjectScene();
        s1.setId(301L);
        s1.setProjectId(20L);
        s1.setDisplayName("蓬莱海岸");
        when(projectSceneMapper.selectList(any())).thenReturn(List.of(s1));

        StoryboardShot shot1 = new StoryboardShot();
        shot1.setId(401L);
        shot1.setProjectId(20L);
        shot1.setShotNo(1);
        StoryboardShot shot2 = new StoryboardShot();
        shot2.setId(402L);
        shot2.setProjectId(20L);
        shot2.setShotNo(2);
        when(storyboardShotMapper.selectList(any())).thenReturn(List.of(shot1, shot2));

        when(storageService.uploadAsset(any(InputStream.class), anyString(), anyString()))
                .thenAnswer(inv -> "/uploads/assets/test/" + inv.getArgument(1, String.class));

        AtomicLong idGen = new AtomicLong(1000L);
        when(assetMapper.insert(any(Asset.class))).thenAnswer(inv -> {
            Asset a = inv.getArgument(0);
            a.setId(idGen.incrementAndGet());
            return 1;
        });
        when(assetVersionMapper.insert(any(AssetVersion.class))).thenAnswer(inv -> {
            AssetVersion v = inv.getArgument(0);
            v.setId(idGen.incrementAndGet());
            return 1;
        });
        when(assetRefMapper.selectOne(any())).thenReturn(null);

        Job activeJob = new Job();
        activeJob.setId(500L);
        activeJob.setProjectId(20L);
        activeJob.setJobType("BATCH_GEN_SHOT_IMG");
        activeJob.setStatus("RUNNING");
        JobItem activeItem = new JobItem();
        activeItem.setId(501L);
        activeItem.setJobId(500L);
        activeItem.setTargetType("SHOT");
        activeItem.setTargetId(401L);
        activeItem.setStatus("RUNNING");
        when(jobMapper.selectList(any())).thenReturn(List.of(activeJob));
        when(jobItemMapper.selectList(any())).thenReturn(List.of(activeItem));

        GuidedBackupService.ApplyResultVO res = service.apply(1L, 20L, "ALL", null);

        assertEquals(2, res.appliedCharacters());
        assertEquals(1, res.appliedProps());
        assertEquals(1, res.appliedScenes());
        assertEquals(2, res.appliedShotImages());
        assertEquals(1, res.appliedShotVideos()); // 仅 shot 1 有视频，shot 2 在 ALL 模式下不强制塞视频
        assertTrue(GuidedBackupService.isBackupUrl(c1.getThumbnailUrl()));
        assertTrue(c1.getThumbnailUrl().contains("character-04.jpg")); // 吕洞宾精确匹配 character-04
        assertTrue(GuidedBackupService.isBackupUrl(c2.getThumbnailUrl())); // 兜底匹配成功
        assertTrue(p1.getThumbnailUrl().contains("prop-08.jpg")); // 玉板精确匹配 prop-08
        assertTrue(s1.getThumbnailUrl().contains("scene-01.jpg")); // 蓬莱海岸精确匹配 scene-01

        assertEquals("CANCELED", activeItem.getStatus());
        assertEquals("CANCELED", activeJob.getStatus());
        verify(jobItemMapper).updateById(activeItem);
        verify(jobMapper).updateById(activeJob);

        ArgumentCaptor<AssetVersion> versionCaptor = ArgumentCaptor.forClass(AssetVersion.class);
        verify(assetVersionMapper, org.mockito.Mockito.times(3)).insert(versionCaptor.capture());
        for (AssetVersion v : versionCaptor.getAllValues()) {
            assertEquals("IMPORT", v.getSource());
            assertTrue(GuidedBackupService.isBackupParamsJson(v.getParamsJson()));
            assertEquals("预生成/历史结果", GuidedBackupService.extractSourceLabel(v.getParamsJson(), v.getUrl()));
        }
    }

    @Test
    void applySingleShotVideoDoesNotReuseShot1VideoForShot2() {
        Project project = guidedProject(30L, 1L, "eight-immortals");
        when(projectMapper.selectById(30L)).thenReturn(project);

        StoryboardShot shot2 = new StoryboardShot();
        shot2.setId(402L);
        shot2.setProjectId(30L);
        shot2.setShotNo(2);
        when(storyboardShotMapper.selectList(any())).thenReturn(List.of(shot2));
        when(jobMapper.selectList(any())).thenReturn(List.of());

        GuidedBackupService.ApplyResultVO res = service.apply(1L, 30L, "SHOT_VIDEO", 402L);

        assertEquals(0, res.appliedShotVideos());
        assertTrue(res.appliedUrls().isEmpty());
        assertNotNull(res.message());
        assertTrue(res.message().contains("暂无预生成视频"));
        verify(storageService, never()).uploadAsset(any(), anyString(), anyString());
    }

    @Test
    void applySingleShotImageOnlyCancelsImageJobsNotVideoJobsAndReusesCachedFile() {
        Project project = guidedProject(31L, 1L, "eight-immortals");
        when(projectMapper.selectById(31L)).thenReturn(project);

        StoryboardShot shot1 = new StoryboardShot();
        shot1.setId(401L);
        shot1.setProjectId(31L);
        shot1.setShotNo(1);
        when(storyboardShotMapper.selectList(any())).thenReturn(List.of(shot1));
        when(storageService.uploadAsset(any(InputStream.class), anyString(), anyString()))
                .thenAnswer(inv -> "/uploads/assets/test/" + inv.getArgument(1, String.class));
        when(assetMapper.insert(any(Asset.class))).thenAnswer(inv -> {
            Asset a = inv.getArgument(0);
            a.setId(2001L);
            return 1;
        });
        when(assetVersionMapper.insert(any(AssetVersion.class))).thenAnswer(inv -> {
            AssetVersion v = inv.getArgument(0);
            v.setId(2002L);
            return 1;
        });
        when(assetRefMapper.selectOne(any())).thenReturn(null);

        Job videoJob = new Job();
        videoJob.setId(600L);
        videoJob.setProjectId(31L);
        videoJob.setJobType("SINGLE_SHOT_VIDEO");
        videoJob.setStatus("RUNNING");
        Job imageJob = new Job();
        imageJob.setId(601L);
        imageJob.setProjectId(31L);
        imageJob.setJobType("BATCH_GEN_SHOT_IMG");
        imageJob.setStatus("RUNNING");
        JobItem imageItem = new JobItem();
        imageItem.setId(602L);
        imageItem.setJobId(601L);
        imageItem.setTargetType("SHOT");
        imageItem.setTargetId(401L);
        imageItem.setStatus("RUNNING");

        when(jobMapper.selectList(any())).thenReturn(List.of(videoJob, imageJob));
        when(jobItemMapper.selectList(any())).thenReturn(List.of(imageItem));

        service.apply(1L, 31L, "SHOT_IMAGE", 401L);
        service.apply(1L, 31L, "SHOT_IMAGE", 401L);

        // 视频任务不应被图片套用取消
        assertEquals("RUNNING", videoJob.getStatus());
        assertEquals("CANCELED", imageJob.getStatus());
        // 第二次套用复用已上传文件，只上传一次
        verify(storageService, org.mockito.Mockito.times(1)).uploadAsset(any(), anyString(), anyString());
    }

    @Test
    void newRealtimeGenerationAfterBackupCanWriteNewAssetVersion() {
        AssetCreationService creationService = new AssetCreationService(
                assetMapper, assetVersionMapper, storageProperties);

        when(assetMapper.insert(any(Asset.class))).thenAnswer(inv -> {
            Asset a = inv.getArgument(0);
            a.setId(9100L);
            return 1;
        });

        Asset created = creationService.createAssetWithVersion(
                20L, "SHOT", 401L, "SHOT_IMG",
                "/uploads/assets/new-realtime.png", "prompt", "agnes", "16:9", 1L, null);

        assertEquals(9100L, created.getId());
        verify(assetMapper).insert(any(Asset.class));
        verify(assetVersionMapper).insert(any(AssetVersion.class));
    }

    private Project guidedProject(Long id, Long userId, String topicId) {
        Project p = new Project();
        p.setId(id);
        p.setUserId(userId);
        p.setGuided(1);
        p.setName("八仙过海演示");
        p.setModelConfigJson("{\"topicId\":\"" + topicId + "\"}");
        return p;
    }
}
