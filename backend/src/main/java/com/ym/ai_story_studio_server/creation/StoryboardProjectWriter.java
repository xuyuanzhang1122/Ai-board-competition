package com.ym.ai_story_studio_server.creation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ym.ai_story_studio_server.conversation.GuideTopics;
import com.ym.ai_story_studio_server.provider.VerifiedMediaModels;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;
import static com.ym.ai_story_studio_server.creation.CreationTypes.*;

/** Called inside the owning transaction only, after validation and explicit confirmation. */
@Service
public class StoryboardProjectWriter {
    public record GuidedImport(String topicId, String stylePrefix, String referenceImageUrl, boolean presetReference) {}

    private final JdbcTemplate db;
    private final ObjectMapper json;
    public StoryboardProjectWriter(JdbcTemplate db,ObjectMapper json){this.db=db;this.json=json;}

    /** Shared prepared asset list used by both the guide page introduction and project import. */
    public static List<Asset> preparedAssets(Body body, String topicId) {
        if (body == null || body.storyboard() == null || body.storyboard().assets() == null) {
            return List.of();
        }
        List<Asset> result = new ArrayList<>();
        for (Asset asset : body.storyboard().assets()) {
            if (asset == null) continue;
            String name = asset.name() == null || asset.name().isBlank() ? defaultAssetName(asset.type()) : asset.name().trim();
            String desc = ensureAssetDescription(asset, body, topicId);
            result.add(new Asset(asset.id(), asset.type(), name, desc));
        }
        return List.copyOf(result);
    }

    /** Guarantees every imported character, prop, and scene has a usable non-empty description. */
    public static String ensureAssetDescription(Asset asset, Body body, String topicId) {
        if (asset != null && asset.description() != null && !asset.description().isBlank()) {
            return asset.description().trim();
        }
        String type = asset == null || asset.type() == null ? "" : asset.type().trim().toUpperCase(Locale.ROOT);
        String name = asset == null || asset.name() == null || asset.name().isBlank()
                ? defaultAssetName(type) : asset.name().trim();
        String storyTitle = GuideTopics.titleOrEmpty(topicId);
        if (storyTitle.isBlank() && body != null && body.storyboard() != null && body.storyboard().title() != null) {
            storyTitle = body.storyboard().title().trim();
        }
        if (storyTitle.isBlank() && body != null && body.brief() != null && body.brief().theme() != null) {
            storyTitle = body.brief().theme().trim();
        }
        String titlePart = storyTitle.isBlank() ? "" : "《" + storyTitle + "》中的";
        String shotHint = findShotHint(asset == null ? null : asset.id(), type, body);
        String base = switch (type) {
            case "CHARACTER" -> titlePart + "角色「" + name + "」";
            case "PROP" -> titlePart + "关键道具「" + name + "」";
            case "SCENE" -> titlePart + "场景「" + name + "」";
            default -> titlePart + "「" + name + "」";
        };
        if (!shotHint.isBlank()) {
            return base + "，" + switch (type) {
                case "CHARACTER" -> "出场设定与画面表现：" + shotHint;
                case "PROP" -> "使用情境与外观特点：" + shotHint;
                case "SCENE" -> "环境与氛围：" + shotHint;
                default -> shotHint;
            };
        }
        return switch (type) {
            case "CHARACTER" -> base + "，服饰与神态契合题材背景，形象鲜明。";
            case "PROP" -> base + "，造型精致且具有辨识度，契合题材设定。";
            case "SCENE" -> base + "，构图开阔且富有氛围感，展现题材特色环境背景。";
            default -> base + "，符合题材设定。";
        };
    }

    private static String findShotHint(String assetId, String type, Body body) {
        if (assetId == null || assetId.isBlank() || body == null || body.storyboard() == null || body.storyboard().shots() == null) {
            return "";
        }
        for (Shot shot : body.storyboard().shots()) {
            if (shot == null || shot.visual() == null || shot.visual().isBlank()) continue;
            boolean matched = switch (type) {
                case "CHARACTER" -> shot.characters() != null && shot.characters().contains(assetId);
                case "PROP" -> shot.props() != null && shot.props().contains(assetId);
                case "SCENE" -> assetId.equals(shot.scene());
                default -> false;
            };
            if (matched) {
                String visual = shot.visual().trim();
                return visual.length() > 80 ? visual.substring(0, 80) : visual;
            }
        }
        return "";
    }

    private static String defaultAssetName(String type) {
        if (type == null) return "未命名设定";
        return switch (type.toUpperCase(Locale.ROOT)) {
            case "CHARACTER" -> "未命名角色";
            case "PROP" -> "未命名道具";
            case "SCENE" -> "未命名场景";
            default -> "未命名设定";
        };
    }

    public long create(long user,Body body,String model) {
        return create(user, body, model, null);
    }

    public long create(long user,Body body,String model,GuidedImport guidedImport) {
        boolean isGuided = guidedImport != null;
        String topicId = isGuided && guidedImport.topicId() != null && !guidedImport.topicId().isBlank()
                ? guidedImport.topicId().trim() : null;
        Map<String, Object> modelConfig = new LinkedHashMap<>();
        modelConfig.put("languageModel", model == null ? "" : model);
        if (isGuided) {
            modelConfig.put("shotImageModel", VerifiedMediaModels.AGNES_IMAGE);
            modelConfig.put("characterImageModel", VerifiedMediaModels.AGNES_IMAGE);
            modelConfig.put("sceneImageModel", VerifiedMediaModels.AGNES_IMAGE);
            modelConfig.put("videoModel", VerifiedMediaModels.AGNES_VIDEO);
            if (topicId != null) {
                modelConfig.put("topicId", topicId);
            }
        }
        long project;
        if (isGuided) {
            project = JdbcIds.insert(db,
                    "INSERT INTO projects(user_id,name,aspect_ratio,style_code,raw_text,status,model_config_json,guided) VALUES(?,?,?,NULL,?,'READY',?,1)",
                    user, body.storyboard().title(), body.brief().aspectRatio(), body.script(), encode(modelConfig));
        } else {
            project = JdbcIds.insert(db,
                    "INSERT INTO projects(user_id,name,aspect_ratio,style_code,raw_text,status,model_config_json) VALUES(?,?,?,NULL,?,'READY',?)",
                    user, body.storyboard().title(), body.brief().aspectRatio(), body.script(), encode(modelConfig));
        }

        String refUrl = isGuided && guidedImport.referenceImageUrl() != null && !guidedImport.referenceImageUrl().isBlank()
                ? guidedImport.referenceImageUrl().trim() : null;
        boolean presetRef = isGuided && guidedImport.presetReference();

        Map<String,Long> ids=new HashMap<>();
        Long fallbackSceneId = null;
        for(var a:preparedAssets(body, topicId)) {
            String table=switch(a.type()){case "CHARACTER"->"project_characters";case "SCENE"->"project_scenes";case "PROP"->"project_props";default->throw StoryboardContract.invalid("资产类型无效");};
            // Leave thumbnail_url NULL on import (including scenes) so every character, prop, and scene
            // can be generated from its own description without being blocked by a copied reference image.
            long assetId = JdbcIds.insert(db,
                    "INSERT INTO "+table+"(project_id,display_name,override_description) VALUES(?,?,?)",
                    project, a.name(), a.description());
            ids.put(a.id(), assetId);
            if ("SCENE".equals(a.type()) && fallbackSceneId == null) fallbackSceneId = assetId;
        }
        if (fallbackSceneId == null) {
            String baseTitle = body.storyboard().title() == null || body.storyboard().title().isBlank()
                    ? (topicId != null ? GuideTopics.titleOrEmpty(topicId) : "主场景")
                    : body.storyboard().title().trim();
            String sceneName = baseTitle.isBlank() ? "主场景" : baseTitle + " 主场景";
            String sceneDesc = ensureAssetDescription(new Asset("S_DEFAULT", "SCENE", sceneName, ""), body, topicId);
            fallbackSceneId = JdbcIds.insert(db,
                    "INSERT INTO project_scenes(project_id,display_name,override_description) VALUES(?,?,?)",
                    project, sceneName, sceneDesc);
        }

        String stylePrefix = isGuided && guidedImport.stylePrefix() != null ? guidedImport.stylePrefix().trim() : "";
        for(var s:body.storyboard().shots()) {
            String visual = s.visual() == null ? "" : s.visual().trim();
            String visualPrompt = (!stylePrefix.isBlank() && !visual.startsWith(stylePrefix))
                    ? (visual.isBlank() ? stylePrefix : stylePrefix + "画面内容：" + visual)
                    : visual;
            String script="【"+s.duration()+"秒 · "+s.shotSize()+" · "+s.cameraMovement()+"】\n"+visualPrompt
                    +(s.narration()==null||s.narration().isBlank()?"":"\n旁白："+s.narration())
                    +(s.dialogue()==null||s.dialogue().isBlank()?"":"\n对白："+s.dialogue());
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("id", s.id());
            metadata.put("no", s.no());
            metadata.put("duration", s.duration());
            metadata.put("shotSize", s.shotSize());
            metadata.put("cameraMovement", s.cameraMovement());
            metadata.put("visual", s.visual());
            metadata.put("visualPrompt", visualPrompt);
            metadata.put("narration", s.narration());
            metadata.put("dialogue", s.dialogue());
            if (isGuided && guidedImport.topicId() != null) {
                metadata.put("topicId", guidedImport.topicId());
            }
            if (refUrl != null) {
                metadata.put("referenceImageUrl", refUrl);
                metadata.put("presetReference", presetRef);
            }
            long shot=insertShot(project,s.no(),script,encode(isGuided ? metadata : s));
            for(String id:s.characters()) {
                Long target = ids.get(id);
                if (target != null) bind(shot,"PCHAR",target);
            }
            Long sceneTarget = s.scene() != null ? ids.get(s.scene()) : null;
            if (sceneTarget == null) sceneTarget = fallbackSceneId;
            if (sceneTarget != null) bind(shot,"PSCENE",sceneTarget);
            for(String id:s.props()) {
                Long target = ids.get(id);
                if (target != null) bind(shot,"PPROP",target);
            }
        }
        return project;
    }
    /** Shared with legacy Excel import so both paths use the same row insertion semantics. */
    public long insertShot(long project,int no,String script,String metadata) {
        return JdbcIds.insert(db,"INSERT INTO storyboard_shots(project_id,shot_no,script_text,creation_metadata_json) VALUES(?,?,?,?)",project,no,script,metadata);
    }
    private void bind(long shot,String type,Long id){db.update("INSERT INTO shot_bindings(shot_id,bind_type,bind_id) VALUES(?,?,?)",shot,type,id);}
    private String encode(Object value){try{return json.writeValueAsString(value);}catch(Exception e){throw new IllegalStateException("结构化分镜保存失败",e);}}
}
