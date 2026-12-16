package com.ym.ai_story_studio_server.conversation;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ym.ai_story_studio_server.common.ResultCode;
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
import com.ym.ai_story_studio_server.exception.BusinessException;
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
import com.ym.ai_story_studio_server.service.StorageService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 决赛引导模式本地备选素材兜底服务。
 *
 * <p>当在线图片/视频生成耗时过久、失败或评委不想等待时，按项目 topicId 读取对应
 * {@code manifest.json}，将本地准备好的预生成素材写入对象存储并绑定到当前项目的
 * 角色、道具、场景或分镜资产，并统一标注来源为「预生成/历史结果」。
 */
@Slf4j
@Service
public class GuidedBackupService {

    public static final String BACKUP_ORIGIN = "GUIDED_BACKUP";
    public static final String DEFAULT_LABEL = "预生成/历史结果";
    public static final String BACKUP_FILENAME_PREFIX = "guided_backup_";

    private static final String CLASSPATH_ROOT = "guided-backup/";
    private static final int APPLY_RATE_LIMIT_PER_MINUTE = 20;
    private static final long RATE_WINDOW_MS = 60_000L;

    private static final Set<String> SHOT_IMG_JOB_TYPES = Set.of("BATCH_GEN_SHOT_IMG");
    private static final Set<String> SHOT_VIDEO_JOB_TYPES = Set.of("BATCH_GEN_VIDEO", "SINGLE_SHOT_VIDEO");
    private static final Set<String> CHAR_JOB_TYPES = Set.of("BATCH_GEN_CHAR_IMG");
    private static final Set<String> PROP_JOB_TYPES = Set.of("BATCH_GEN_PROP_IMG");
    private static final Set<String> SCENE_JOB_TYPES = Set.of("BATCH_GEN_SCENE_IMG");
    private static final Set<String> ASSET_JOB_TYPES = Set.of("BATCH_GEN_CHAR_IMG", "BATCH_GEN_PROP_IMG", "BATCH_GEN_SCENE_IMG");
    private static final Set<String> ALL_MEDIA_JOB_TYPES = Set.of(
            "BATCH_GEN_CHAR_IMG", "BATCH_GEN_PROP_IMG", "BATCH_GEN_SCENE_IMG",
            "BATCH_GEN_SHOT_IMG", "BATCH_GEN_VIDEO", "SINGLE_SHOT_VIDEO"
    );

    private final java.util.concurrent.ConcurrentHashMap<String, String> uploadedUrlCache = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<String, java.util.Deque<Long>> applyRateBuckets = new java.util.concurrent.ConcurrentHashMap<>();

    private final ProjectMapper projectMapper;
    private final ProjectCharacterMapper projectCharacterMapper;
    private final ProjectPropMapper projectPropMapper;
    private final ProjectSceneMapper projectSceneMapper;
    private final StoryboardShotMapper storyboardShotMapper;
    private final AssetMapper assetMapper;
    private final AssetVersionMapper assetVersionMapper;
    private final AssetRefMapper assetRefMapper;
    private final JobMapper jobMapper;
    private final JobItemMapper jobItemMapper;
    private final StorageService storageService;
    private final StorageProperties storageProperties;
    private final ObjectMapper objectMapper;
    private final String externalBackupDir;

    public GuidedBackupService(
            ProjectMapper projectMapper,
            ProjectCharacterMapper projectCharacterMapper,
            ProjectPropMapper projectPropMapper,
            ProjectSceneMapper projectSceneMapper,
            StoryboardShotMapper storyboardShotMapper,
            AssetMapper assetMapper,
            AssetVersionMapper assetVersionMapper,
            AssetRefMapper assetRefMapper,
            JobMapper jobMapper,
            JobItemMapper jobItemMapper,
            StorageService storageService,
            StorageProperties storageProperties,
            ObjectMapper objectMapper,
            @Value("${aiboard.guided-backup.external-dir:/var/lib/aiboard/guided-backup}") String externalBackupDir
    ) {
        this.projectMapper = projectMapper;
        this.projectCharacterMapper = projectCharacterMapper;
        this.projectPropMapper = projectPropMapper;
        this.projectSceneMapper = projectSceneMapper;
        this.storyboardShotMapper = storyboardShotMapper;
        this.assetMapper = assetMapper;
        this.assetVersionMapper = assetVersionMapper;
        this.assetRefMapper = assetRefMapper;
        this.jobMapper = jobMapper;
        this.jobItemMapper = jobItemMapper;
        this.storageService = storageService;
        this.storageProperties = storageProperties;
        this.objectMapper = objectMapper;
        this.externalBackupDir = externalBackupDir;
    }

    public static boolean isBackupUrl(String url) {
        return url != null && url.contains(BACKUP_FILENAME_PREFIX);
    }

    public static boolean isBackupParamsJson(String paramsJson) {
        return paramsJson != null && paramsJson.contains(BACKUP_ORIGIN);
    }

    public static String extractSourceLabel(String paramsJson, String url) {
        if (isBackupParamsJson(paramsJson) || isBackupUrl(url)) {
            return DEFAULT_LABEL;
        }
        return null;
    }

    public AvailabilityVO availability(Long userId, Long projectId) {
        Project project = loadOwnedProject(userId, projectId);
        if (!isGuided(project)) {
            return AvailabilityVO.unavailable(null);
        }
        String topicId = resolveTopicId(project);
        if (topicId == null || topicId.isBlank()) {
            return AvailabilityVO.unavailable(null);
        }
        Manifest manifest = loadManifest(topicId);
        if (manifest == null) {
            return AvailabilityVO.unavailable(topicId);
        }
        int assetCount = manifest.assets() == null ? 0 : manifest.assets().size();
        int shotImageCount = manifest.shots() == null ? 0 : (int) manifest.shots().stream()
                .filter(s -> s.imageFile() != null && !s.imageFile().isBlank()).count();
        int shotVideoCount = manifest.shots() == null ? 0 : (int) manifest.shots().stream()
                .filter(s -> s.videoFile() != null && !s.videoFile().isBlank()).count();
        String label = manifest.label() == null || manifest.label().isBlank() ? DEFAULT_LABEL : manifest.label();
        String title = manifest.title() == null || manifest.title().isBlank()
                ? GuideTopics.titleOrEmpty(topicId) : manifest.title();
        return new AvailabilityVO(true, topicId, title, label, assetCount, shotImageCount, shotVideoCount);
    }

    @Transactional(rollbackFor = Exception.class)
    public ApplyResultVO apply(Long userId, Long projectId, String rawScope, Long targetId) {
        enforceApplyRateLimit(userId, projectId);
        Project project = loadOwnedProject(userId, projectId);
        if (!isGuided(project)) {
            throw new BusinessException(ResultCode.ACCESS_DENIED, "仅引导演示项目可使用本地备选方案");
        }
        String topicId = resolveTopicId(project);
        Manifest manifest = topicId == null ? null : loadManifest(topicId);
        if (manifest == null) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "当前题目暂无本地备选素材");
        }
        String label = manifest.label() == null || manifest.label().isBlank() ? DEFAULT_LABEL : manifest.label();
        String scope = rawScope == null || rawScope.isBlank() ? "ALL" : rawScope.trim().toUpperCase(Locale.ROOT);

        Map<String, String> appliedUrls = new LinkedHashMap<>();
        int appliedCharacters = 0;
        int appliedProps = 0;
        int appliedScenes = 0;
        int appliedShotImages = 0;
        int appliedShotVideos = 0;
        String message = null;

        switch (scope) {
            case "ALL" -> {
                appliedCharacters = applyAllCharacters(projectId, topicId, manifest, appliedUrls);
                appliedProps = applyAllProps(projectId, topicId, manifest, appliedUrls);
                appliedScenes = applyAllScenes(projectId, topicId, manifest, appliedUrls);
                appliedShotImages = applyAllShotImages(userId, projectId, topicId, label, manifest, appliedUrls);
                appliedShotVideos = applyAllShotVideos(userId, projectId, topicId, label, manifest, appliedUrls);
                cancelActiveJobs(projectId, ALL_MEDIA_JOB_TYPES, null, null);
            }
            case "ASSETS" -> {
                appliedCharacters = applyAllCharacters(projectId, topicId, manifest, appliedUrls);
                appliedProps = applyAllProps(projectId, topicId, manifest, appliedUrls);
                appliedScenes = applyAllScenes(projectId, topicId, manifest, appliedUrls);
                cancelActiveJobs(projectId, ASSET_JOB_TYPES, Set.of("PCHAR", "PPROP", "PSCENE"), null);
            }
            case "CHARACTER" -> {
                appliedCharacters = applySingleCharacter(projectId, targetId, topicId, manifest, appliedUrls);
                cancelActiveJobs(projectId, CHAR_JOB_TYPES, Set.of("PCHAR"), targetId);
            }
            case "PROP" -> {
                appliedProps = applySingleProp(projectId, targetId, topicId, manifest, appliedUrls);
                cancelActiveJobs(projectId, PROP_JOB_TYPES, Set.of("PPROP"), targetId);
            }
            case "SCENE" -> {
                appliedScenes = applySingleScene(projectId, targetId, topicId, manifest, appliedUrls);
                cancelActiveJobs(projectId, SCENE_JOB_TYPES, Set.of("PSCENE"), targetId);
            }
            case "SHOT_IMAGE" -> {
                appliedShotImages = applySingleShotImage(userId, projectId, targetId, topicId, label, manifest, appliedUrls);
                cancelActiveJobs(projectId, SHOT_IMG_JOB_TYPES, Set.of("SHOT"), targetId);
            }
            case "SHOT_VIDEO" -> {
                appliedShotVideos = applySingleShotVideo(userId, projectId, targetId, topicId, label, manifest, appliedUrls);
                cancelActiveJobs(projectId, SHOT_VIDEO_JOB_TYPES, Set.of("SHOT"), targetId);
                if (appliedShotVideos == 0) {
                    message = "该分镜暂无预生成视频（仅第 1 镜包含备选视频，预览成片时其余镜头将自动展示分镜图）";
                }
            }
            default -> throw new BusinessException(ResultCode.PARAM_INVALID, "不支持的备选套用范围: " + scope);
        }

        log.info("本地备选方案套用完成 - projectId: {}, topicId: {}, scope: {}, targetId: {}, chars: {}, props: {}, scenes: {}, shotImgs: {}, shotVideos: {}",
                projectId, topicId, scope, targetId, appliedCharacters, appliedProps, appliedScenes, appliedShotImages, appliedShotVideos);

        return new ApplyResultVO(
                topicId,
                label,
                scope,
                appliedCharacters,
                appliedProps,
                appliedScenes,
                appliedShotImages,
                appliedShotVideos,
                appliedUrls,
                message
        );
    }

    private int applyAllCharacters(Long projectId, String topicId, Manifest manifest, Map<String, String> appliedUrls) {
        List<ProjectCharacter> list = projectCharacterMapper.selectList(
                new LambdaQueryWrapper<ProjectCharacter>()
                        .eq(ProjectCharacter::getProjectId, projectId)
                        .orderByAsc(ProjectCharacter::getId)
        );
        List<ManifestAsset> candidates = filterAssets(manifest, "CHARACTER");
        if (list.isEmpty() || candidates.isEmpty()) return 0;
        int count = 0;
        for (int i = 0; i < list.size(); i++) {
            ProjectCharacter item = list.get(i);
            ManifestAsset matched = matchAsset(candidates, item.getDisplayName(), i);
            if (matched != null) {
                String url = storeBackupFile(topicId, matched.file(), matched.contentType(), "image/jpeg");
                item.setThumbnailUrl(url);
                projectCharacterMapper.updateById(item);
                appliedUrls.put("CHARACTER:" + item.getId(), url);
                count++;
            }
        }
        return count;
    }

    private int applySingleCharacter(Long projectId, Long targetId, String topicId, Manifest manifest, Map<String, String> appliedUrls) {
        if (targetId == null) {
            return applyAllCharacters(projectId, topicId, manifest, appliedUrls);
        }
        List<ProjectCharacter> list = projectCharacterMapper.selectList(
                new LambdaQueryWrapper<ProjectCharacter>()
                        .eq(ProjectCharacter::getProjectId, projectId)
                        .orderByAsc(ProjectCharacter::getId)
        );
        List<ManifestAsset> candidates = filterAssets(manifest, "CHARACTER");
        int index = indexOf(list, c -> Objects.equals(c.getId(), targetId));
        if (index < 0) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "未找到对应的项目角色");
        }
        ProjectCharacter item = list.get(index);
        ManifestAsset matched = matchAsset(candidates, item.getDisplayName(), index);
        if (matched == null) return 0;
        String url = storeBackupFile(topicId, matched.file(), matched.contentType(), "image/jpeg");
        item.setThumbnailUrl(url);
        projectCharacterMapper.updateById(item);
        appliedUrls.put("CHARACTER:" + item.getId(), url);
        return 1;
    }

    private int applyAllProps(Long projectId, String topicId, Manifest manifest, Map<String, String> appliedUrls) {
        List<ProjectProp> list = projectPropMapper.selectList(
                new LambdaQueryWrapper<ProjectProp>()
                        .eq(ProjectProp::getProjectId, projectId)
                        .orderByAsc(ProjectProp::getId)
        );
        List<ManifestAsset> candidates = filterAssets(manifest, "PROP");
        if (list.isEmpty() || candidates.isEmpty()) return 0;
        int count = 0;
        for (int i = 0; i < list.size(); i++) {
            ProjectProp item = list.get(i);
            ManifestAsset matched = matchAsset(candidates, item.getDisplayName(), i);
            if (matched != null) {
                String url = storeBackupFile(topicId, matched.file(), matched.contentType(), "image/jpeg");
                item.setThumbnailUrl(url);
                projectPropMapper.updateById(item);
                appliedUrls.put("PROP:" + item.getId(), url);
                count++;
            }
        }
        return count;
    }

    private int applySingleProp(Long projectId, Long targetId, String topicId, Manifest manifest, Map<String, String> appliedUrls) {
        if (targetId == null) {
            return applyAllProps(projectId, topicId, manifest, appliedUrls);
        }
        List<ProjectProp> list = projectPropMapper.selectList(
                new LambdaQueryWrapper<ProjectProp>()
                        .eq(ProjectProp::getProjectId, projectId)
                        .orderByAsc(ProjectProp::getId)
        );
        List<ManifestAsset> candidates = filterAssets(manifest, "PROP");
        int index = indexOf(list, p -> Objects.equals(p.getId(), targetId));
        if (index < 0) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "未找到对应的项目道具");
        }
        ProjectProp item = list.get(index);
        ManifestAsset matched = matchAsset(candidates, item.getDisplayName(), index);
        if (matched == null) return 0;
        String url = storeBackupFile(topicId, matched.file(), matched.contentType(), "image/jpeg");
        item.setThumbnailUrl(url);
        projectPropMapper.updateById(item);
        appliedUrls.put("PROP:" + item.getId(), url);
        return 1;
    }

    private int applyAllScenes(Long projectId, String topicId, Manifest manifest, Map<String, String> appliedUrls) {
        List<ProjectScene> list = projectSceneMapper.selectList(
                new LambdaQueryWrapper<ProjectScene>()
                        .eq(ProjectScene::getProjectId, projectId)
                        .orderByAsc(ProjectScene::getId)
        );
        List<ManifestAsset> candidates = filterAssets(manifest, "SCENE");
        if (list.isEmpty() || candidates.isEmpty()) return 0;
        int count = 0;
        for (int i = 0; i < list.size(); i++) {
            ProjectScene item = list.get(i);
            ManifestAsset matched = matchAsset(candidates, item.getDisplayName(), i);
            if (matched != null) {
                String url = storeBackupFile(topicId, matched.file(), matched.contentType(), "image/jpeg");
                item.setThumbnailUrl(url);
                projectSceneMapper.updateById(item);
                appliedUrls.put("SCENE:" + item.getId(), url);
                count++;
            }
        }
        return count;
    }

    private int applySingleScene(Long projectId, Long targetId, String topicId, Manifest manifest, Map<String, String> appliedUrls) {
        if (targetId == null) {
            return applyAllScenes(projectId, topicId, manifest, appliedUrls);
        }
        List<ProjectScene> list = projectSceneMapper.selectList(
                new LambdaQueryWrapper<ProjectScene>()
                        .eq(ProjectScene::getProjectId, projectId)
                        .orderByAsc(ProjectScene::getId)
        );
        List<ManifestAsset> candidates = filterAssets(manifest, "SCENE");
        int index = indexOf(list, s -> Objects.equals(s.getId(), targetId));
        if (index < 0) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "未找到对应的项目场景");
        }
        ProjectScene item = list.get(index);
        ManifestAsset matched = matchAsset(candidates, item.getDisplayName(), index);
        if (matched == null) return 0;
        String url = storeBackupFile(topicId, matched.file(), matched.contentType(), "image/jpeg");
        item.setThumbnailUrl(url);
        projectSceneMapper.updateById(item);
        appliedUrls.put("SCENE:" + item.getId(), url);
        return 1;
    }

    private int applyAllShotImages(Long userId, Long projectId, String topicId, String label, Manifest manifest, Map<String, String> appliedUrls) {
        List<StoryboardShot> shots = loadShots(projectId);
        List<ManifestShot> candidates = manifest.shots() == null ? List.of() : manifest.shots();
        if (shots.isEmpty() || candidates.isEmpty()) return 0;
        int count = 0;
        for (int i = 0; i < shots.size(); i++) {
            StoryboardShot shot = shots.get(i);
            ManifestShot matched = matchShot(candidates, shot.getShotNo(), i);
            if (matched != null && matched.imageFile() != null && !matched.imageFile().isBlank()) {
                String url = storeBackupFile(topicId, matched.imageFile(), matched.imageContentType(), "image/jpeg");
                persistShotAsset(userId, projectId, shot.getId(), "SHOT_IMG", "SHOT_IMG_CURRENT",
                        url, topicId, label, matched.imageFile());
                appliedUrls.put("SHOT_IMAGE:" + shot.getId(), url);
                count++;
            }
        }
        return count;
    }

    private int applySingleShotImage(Long userId, Long projectId, Long shotId, String topicId, String label, Manifest manifest, Map<String, String> appliedUrls) {
        if (shotId == null) {
            return applyAllShotImages(userId, projectId, topicId, label, manifest, appliedUrls);
        }
        List<StoryboardShot> shots = loadShots(projectId);
        List<ManifestShot> candidates = manifest.shots() == null ? List.of() : manifest.shots();
        int index = indexOf(shots, s -> Objects.equals(s.getId(), shotId));
        if (index < 0) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "未找到对应的分镜");
        }
        StoryboardShot shot = shots.get(index);
        ManifestShot matched = matchShot(candidates, shot.getShotNo(), index);
        if (matched == null || matched.imageFile() == null || matched.imageFile().isBlank()) {
            matched = candidates.stream()
                    .filter(s -> s.imageFile() != null && !s.imageFile().isBlank())
                    .findFirst().orElse(null);
        }
        if (matched == null) return 0;
        String url = storeBackupFile(topicId, matched.imageFile(), matched.imageContentType(), "image/jpeg");
        persistShotAsset(userId, projectId, shot.getId(), "SHOT_IMG", "SHOT_IMG_CURRENT",
                url, topicId, label, matched.imageFile());
        appliedUrls.put("SHOT_IMAGE:" + shot.getId(), url);
        return 1;
    }

    private int applyAllShotVideos(Long userId, Long projectId, String topicId, String label, Manifest manifest, Map<String, String> appliedUrls) {
        List<StoryboardShot> shots = loadShots(projectId);
        List<ManifestShot> candidates = manifest.shots() == null ? List.of() : manifest.shots();
        if (shots.isEmpty() || candidates.isEmpty()) return 0;
        int count = 0;
        for (int i = 0; i < shots.size(); i++) {
            StoryboardShot shot = shots.get(i);
            ManifestShot matched = matchShot(candidates, shot.getShotNo(), i);
            if (matched != null && matched.videoFile() != null && !matched.videoFile().isBlank()) {
                String url = storeBackupFile(topicId, matched.videoFile(), matched.videoContentType(), "video/mp4");
                persistShotAsset(userId, projectId, shot.getId(), "VIDEO", "SHOT_VIDEO_CURRENT",
                        url, topicId, label, matched.videoFile());
                appliedUrls.put("SHOT_VIDEO:" + shot.getId(), url);
                count++;
            }
        }
        return count;
    }

    private int applySingleShotVideo(Long userId, Long projectId, Long shotId, String topicId, String label, Manifest manifest, Map<String, String> appliedUrls) {
        if (shotId == null) {
            return applyAllShotVideos(userId, projectId, topicId, label, manifest, appliedUrls);
        }
        List<StoryboardShot> shots = loadShots(projectId);
        List<ManifestShot> candidates = manifest.shots() == null ? List.of() : manifest.shots();
        int index = indexOf(shots, s -> Objects.equals(s.getId(), shotId));
        if (index < 0) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "未找到对应的分镜");
        }
        StoryboardShot shot = shots.get(index);
        ManifestShot matched = matchShot(candidates, shot.getShotNo(), index);
        // 与全部套用保持一致：仅当该镜头在清单中配置了专属预生成视频时才写入，不跨镜错配
        if (matched == null || matched.videoFile() == null || matched.videoFile().isBlank()) {
            return 0;
        }
        String url = storeBackupFile(topicId, matched.videoFile(), matched.videoContentType(), "video/mp4");
        persistShotAsset(userId, projectId, shot.getId(), "VIDEO", "SHOT_VIDEO_CURRENT",
                url, topicId, label, matched.videoFile());
        appliedUrls.put("SHOT_VIDEO:" + shot.getId(), url);
        return 1;
    }

    private void persistShotAsset(
            Long userId,
            Long projectId,
            Long shotId,
            String assetType,
            String refType,
            String url,
            String topicId,
            String label,
            String fileName
    ) {
        Asset asset = new Asset();
        asset.setProjectId(projectId);
        asset.setOwnerType("SHOT");
        asset.setOwnerId(shotId);
        asset.setAssetType(assetType);
        assetMapper.insert(asset);

        AssetVersion version = new AssetVersion();
        version.setAssetId(asset.getId());
        version.setVersionNo(1);
        version.setSource("IMPORT");
        version.setProvider(resolveStorageProvider());
        version.setUrl(url);
        version.setPrompt("[" + label + "] " + topicId + " / " + fileName);
        version.setParamsJson(buildBackupParamsJson(topicId, label, fileName));
        version.setStatus("READY");
        version.setCreatedBy(userId);
        assetVersionMapper.insert(version);

        AssetRef existingRef = assetRefMapper.selectOne(
                new LambdaQueryWrapper<AssetRef>()
                        .eq(AssetRef::getRefType, refType)
                        .eq(AssetRef::getRefOwnerId, shotId)
                        .last("LIMIT 1")
        );
        if (existingRef == null) {
            AssetRef ref = new AssetRef();
            ref.setProjectId(projectId);
            ref.setRefType(refType);
            ref.setRefOwnerId(shotId);
            ref.setAssetVersionId(version.getId());
            assetRefMapper.insert(ref);
        } else {
            existingRef.setAssetVersionId(version.getId());
            assetRefMapper.updateById(existingRef);
        }
    }

    private void cancelActiveJobs(Long projectId, Set<String> allowedJobTypes, Set<String> targetTypes, Long targetId) {
        LambdaQueryWrapper<Job> jobQuery = new LambdaQueryWrapper<Job>()
                .eq(Job::getProjectId, projectId)
                .in(Job::getStatus, List.of("PENDING", "RUNNING"));
        if (allowedJobTypes != null && !allowedJobTypes.isEmpty()) {
            jobQuery.in(Job::getJobType, allowedJobTypes);
        }
        List<Job> activeJobs = jobMapper.selectList(jobQuery);
        if (activeJobs.isEmpty()) return;
        LocalDateTime now = LocalDateTime.now();
        for (Job job : activeJobs) {
            if (allowedJobTypes != null && !allowedJobTypes.isEmpty()
                    && job.getJobType() != null && !allowedJobTypes.contains(job.getJobType())) {
                continue;
            }
            List<JobItem> items = jobItemMapper.selectList(
                    new LambdaQueryWrapper<JobItem>().eq(JobItem::getJobId, job.getId())
            );
            boolean modified = false;
            for (JobItem item : items) {
                if (!"PENDING".equals(item.getStatus()) && !"RUNNING".equals(item.getStatus())) {
                    continue;
                }
                boolean typeMatches = targetTypes == null || targetTypes.contains(item.getTargetType());
                boolean idMatches = targetId == null || Objects.equals(item.getTargetId(), targetId);
                if (typeMatches && idMatches) {
                    item.setStatus("CANCELED");
                    item.setErrorMessage("已切换为本地备选方案");
                    item.setFinishedAt(now);
                    jobItemMapper.updateById(item);
                    modified = true;
                }
            }
            if (modified) {
                boolean anyStillActive = items.stream()
                        .anyMatch(it -> "PENDING".equals(it.getStatus()) || "RUNNING".equals(it.getStatus()));
                if (!anyStillActive) {
                    job.setStatus("CANCELED");
                    job.setFinishedAt(now);
                    job.setErrorMessage("已切换为本地备选方案");
                    jobMapper.updateById(job);
                }
            }
        }
    }

    private void enforceApplyRateLimit(Long userId, Long projectId) {
        String key = (userId == null ? "anon" : userId) + ":" + projectId;
        long now = System.currentTimeMillis();
        java.util.Deque<Long> timestamps = applyRateBuckets.computeIfAbsent(key, k -> new java.util.ArrayDeque<>());
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && now - timestamps.peekFirst() > RATE_WINDOW_MS) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= APPLY_RATE_LIMIT_PER_MINUTE) {
                throw new BusinessException(ResultCode.PARAM_INVALID, "套用本地备选方案过于频繁，请稍后再试");
            }
            timestamps.addLast(now);
        }
    }

    private String storeBackupFile(String topicId, String fileName, String contentType, String fallbackContentType) {
        String cacheKey = topicId + ":" + fileName;
        String cachedUrl = uploadedUrlCache.get(cacheKey);
        if (cachedUrl != null && !cachedUrl.isBlank()) {
            return cachedUrl;
        }
        byte[] bytes = readBackupBytes(topicId, fileName);
        String normalizedContentType = (contentType == null || contentType.isBlank()) ? fallbackContentType : contentType;
        String cleanName = fileName.endsWith(".b64")
                ? fileName.substring(0, fileName.length() - 4)
                : fileName;
        String uploadFileName = BACKUP_FILENAME_PREFIX + topicId + "_" + cleanName;
        try (InputStream is = new ByteArrayInputStream(bytes)) {
            String url = storageService.uploadAsset(is, uploadFileName, normalizedContentType);
            uploadedUrlCache.put(cacheKey, url);
            return url;
        } catch (IOException e) {
            throw new BusinessException(ResultCode.SYSTEM_ERROR, "写入本地备选素材失败: " + e.getMessage());
        }
    }

    private byte[] readBackupBytes(String topicId, String fileName) {
        byte[] raw = readRawResource(topicId, fileName);
        if (raw == null) {
            throw new BusinessException(ResultCode.SYSTEM_ERROR, "备选素材文件缺失: " + topicId + "/" + fileName);
        }
        if (fileName.endsWith(".b64")) {
            String text = new String(raw, StandardCharsets.UTF_8).replaceAll("\\s+", "");
            return Base64.getDecoder().decode(text);
        }
        return raw;
    }

    private Manifest loadManifest(String topicId) {
        byte[] raw = readRawResource(topicId, "manifest.json");
        if (raw == null) {
            return null;
        }
        try {
            return objectMapper.readValue(raw, Manifest.class);
        } catch (IOException e) {
            log.warn("解析本地备选清单失败 - topicId: {}", topicId, e);
            return null;
        }
    }

    private byte[] readRawResource(String topicId, String fileName) {
        if (topicId == null || topicId.isBlank() || fileName == null || fileName.isBlank()) {
            return null;
        }
        // 防止路径穿越
        if (topicId.contains("..") || topicId.contains("/") || topicId.contains("\\")
                || fileName.contains("..") || fileName.contains("/") || fileName.contains("\\")) {
            return null;
        }
        // 1. 优先查外部目录（便于服务器部署时热替换或补充其他题材包）
        if (externalBackupDir != null && !externalBackupDir.isBlank()) {
            Path externalFile = Paths.get(externalBackupDir, topicId, fileName).normalize();
            if (Files.isRegularFile(externalFile)) {
                try {
                    return Files.readAllBytes(externalFile);
                } catch (IOException e) {
                    log.warn("读取外部备选素材失败: {}", externalFile, e);
                }
            }
        }
        // 2. 回退读取 classpath: guided-backup/<topicId>/<fileName>
        ClassPathResource resource = new ClassPathResource(CLASSPATH_ROOT + topicId + "/" + fileName);
        if (resource.exists()) {
            try (InputStream is = resource.getInputStream()) {
                return is.readAllBytes();
            } catch (IOException e) {
                log.warn("读取类路径备选素材失败: {}", resource.getPath(), e);
            }
        }
        return null;
    }

    private Project loadOwnedProject(Long userId, Long projectId) {
        Project project = projectMapper.selectById(projectId);
        if (project == null || project.getDeletedAt() != null) {
            throw new BusinessException(ResultCode.PROJECT_NOT_FOUND);
        }
        if (userId != null && !Objects.equals(project.getUserId(), userId)) {
            throw new BusinessException(ResultCode.ACCESS_DENIED);
        }
        return project;
    }

    private boolean isGuided(Project project) {
        return project != null && Integer.valueOf(1).equals(project.getGuided());
    }

    private String resolveTopicId(Project project) {
        String fromConfig = extractTopicIdFromJson(project.getModelConfigJson());
        if (fromConfig != null) {
            return fromConfig;
        }
        String name = project.getName();
        if (name != null) {
            if (name.contains("八仙过海")) return "eight-immortals";
            if (name.contains("戚继光") || name.contains("海防")) return "qi-jiguang";
            if (name.contains("苏轼") || name.contains("东坡") || name.contains("海市")) return "su-shi";
        }
        return null;
    }

    private String extractTopicIdFromJson(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            JsonNode node = objectMapper.readTree(json);
            String topicId = node.path("topicId").asText("");
            return topicId.isBlank() ? null : topicId.trim();
        } catch (Exception ignored) {
            return null;
        }
    }

    private List<StoryboardShot> loadShots(Long projectId) {
        return storyboardShotMapper.selectList(
                new LambdaQueryWrapper<StoryboardShot>()
                        .eq(StoryboardShot::getProjectId, projectId)
                        .isNull(StoryboardShot::getDeletedAt)
                        .orderByAsc(StoryboardShot::getShotNo)
                        .orderByAsc(StoryboardShot::getId)
        );
    }

    private List<ManifestAsset> filterAssets(Manifest manifest, String type) {
        if (manifest.assets() == null) return List.of();
        return manifest.assets().stream()
                .filter(a -> type.equalsIgnoreCase(a.type()))
                .sorted(Comparator.comparingInt(a -> a.order() == null ? Integer.MAX_VALUE : a.order()))
                .toList();
    }

    static ManifestAsset matchAsset(List<ManifestAsset> candidates, String displayName, int fallbackIndex) {
        if (candidates == null || candidates.isEmpty()) return null;
        String normalized = normalizeName(displayName);
        if (!normalized.isEmpty()) {
            // 1. 精确匹配
            for (ManifestAsset candidate : candidates) {
                if (normalized.equals(normalizeName(candidate.name()))) {
                    return candidate;
                }
            }
            // 2. 包含关系匹配（如 "铁拐李（李玄）" 匹配 "铁拐李"）
            for (ManifestAsset candidate : candidates) {
                String candName = normalizeName(candidate.name());
                if (!candName.isEmpty() && (normalized.contains(candName) || candName.contains(normalized))) {
                    return candidate;
                }
            }
        }
        // 3. 按顺序/类型兜底（不越界）
        int safeIndex = Math.max(0, fallbackIndex) % candidates.size();
        return candidates.get(safeIndex);
    }

    static ManifestShot matchShot(List<ManifestShot> candidates, Integer shotNo, int fallbackIndex) {
        if (candidates == null || candidates.isEmpty()) return null;
        if (shotNo != null) {
            for (ManifestShot candidate : candidates) {
                if (Objects.equals(candidate.order(), shotNo)) {
                    return candidate;
                }
            }
        }
        int safeIndex = Math.max(0, fallbackIndex) % candidates.size();
        return candidates.get(safeIndex);
    }

    private static String normalizeName(String name) {
        if (name == null) return "";
        return name.replaceAll("\\s+", "").trim();
    }

    private static <T> int indexOf(List<T> list, java.util.function.Predicate<T> predicate) {
        for (int i = 0; i < list.size(); i++) {
            if (predicate.test(list.get(i))) return i;
        }
        return -1;
    }

    private String buildBackupParamsJson(String topicId, String label, String fileName) {
        try {
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("origin", BACKUP_ORIGIN);
            params.put("label", label);
            params.put("topicId", topicId);
            params.put("file", fileName);
            return objectMapper.writeValueAsString(params);
        } catch (Exception e) {
            return "{\"origin\":\"" + BACKUP_ORIGIN + "\",\"label\":\"" + DEFAULT_LABEL + "\"}";
        }
    }

    private String resolveStorageProvider() {
        String provider = storageProperties == null ? null : storageProperties.getProvider();
        return provider == null || provider.isBlank() ? "LOCAL" : provider.toUpperCase(Locale.ROOT);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Manifest(
            String topicId,
            String title,
            String label,
            List<ManifestAsset> assets,
            List<ManifestShot> shots
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ManifestAsset(
            String type,
            Integer order,
            String name,
            String file,
            String contentType
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ManifestShot(
            Integer order,
            String imageFile,
            String imageContentType,
            String videoFile,
            String videoContentType
    ) {}

    public record AvailabilityVO(
            boolean available,
            String topicId,
            String title,
            String label,
            int assetCount,
            int shotImageCount,
            int shotVideoCount
    ) {
        public static AvailabilityVO unavailable(String topicId) {
            return new AvailabilityVO(false, topicId, "", DEFAULT_LABEL, 0, 0, 0);
        }
    }

    public record ApplyResultVO(
            String topicId,
            String label,
            String scope,
            int appliedCharacters,
            int appliedProps,
            int appliedScenes,
            int appliedShotImages,
            int appliedShotVideos,
            Map<String, String> appliedUrls,
            String message
    ) {}
}
