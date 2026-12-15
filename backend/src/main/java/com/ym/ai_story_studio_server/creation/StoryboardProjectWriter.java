package com.ym.ai_story_studio_server.creation;

import com.fasterxml.jackson.databind.ObjectMapper;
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

    public long create(long user,Body body,String model) {
        return create(user, body, model, null);
    }

    public long create(long user,Body body,String model,GuidedImport guidedImport) {
        boolean isGuided = guidedImport != null;
        Map<String, Object> modelConfig = new LinkedHashMap<>();
        modelConfig.put("languageModel", model == null ? "" : model);
        if (isGuided) {
            modelConfig.put("shotImageModel", VerifiedMediaModels.AGNES_IMAGE);
            modelConfig.put("characterImageModel", VerifiedMediaModels.AGNES_IMAGE);
            modelConfig.put("sceneImageModel", VerifiedMediaModels.AGNES_IMAGE);
            modelConfig.put("videoModel", VerifiedMediaModels.AGNES_VIDEO);
        }
        long project;
        if (isGuided) {
            project = JdbcIds.insert(db,
                    "INSERT INTO projects(user_id,name,aspect_ratio,style_code,raw_text,status,model_config_json,guided) VALUES(?,?,?,'cinematic',?,'READY',?,1)",
                    user, body.storyboard().title(), body.brief().aspectRatio(), body.script(), encode(modelConfig));
        } else {
            project = JdbcIds.insert(db,
                    "INSERT INTO projects(user_id,name,aspect_ratio,style_code,raw_text,status,model_config_json) VALUES(?,?,?,'cinematic',?,'READY',?)",
                    user, body.storyboard().title(), body.brief().aspectRatio(), body.script(), encode(modelConfig));
        }

        String refUrl = isGuided && guidedImport.referenceImageUrl() != null && !guidedImport.referenceImageUrl().isBlank()
                ? guidedImport.referenceImageUrl().trim() : null;
        boolean presetRef = isGuided && guidedImport.presetReference();

        Map<String,Long> ids=new HashMap<>();
        Long fallbackSceneId = null;
        for(var a:body.storyboard().assets()) {
            String table=switch(a.type()){case "CHARACTER"->"project_characters";case "SCENE"->"project_scenes";case "PROP"->"project_props";default->throw StoryboardContract.invalid("资产类型无效");};
            if ("SCENE".equals(a.type()) && refUrl != null) {
                String sceneName = presetRef && !a.name().contains("预生成/历史结果")
                        ? a.name() + "（预生成/历史结果）" : a.name();
                String sceneDesc = presetRef
                        ? (a.description() == null ? "" : a.description() + " ") + "[参考图来源：预生成/历史结果]"
                        : a.description();
                long sceneId = JdbcIds.insert(db,
                        "INSERT INTO project_scenes(project_id,display_name,override_description,thumbnail_url) VALUES(?,?,?,?)",
                        project, sceneName, sceneDesc, refUrl);
                ids.put(a.id(), sceneId);
                if (fallbackSceneId == null) fallbackSceneId = sceneId;
            } else {
                long assetId = JdbcIds.insert(db,
                        "INSERT INTO "+table+"(project_id,display_name,override_description) VALUES(?,?,?)",
                        project, a.name(), a.description());
                ids.put(a.id(), assetId);
                if ("SCENE".equals(a.type()) && fallbackSceneId == null) fallbackSceneId = assetId;
            }
        }
        if (refUrl != null && fallbackSceneId == null) {
            String sceneName = (body.storyboard().title() == null ? "主场景" : body.storyboard().title() + " 参考场景")
                    + (presetRef ? "（预生成/历史结果）" : "");
            fallbackSceneId = JdbcIds.insert(db,
                    "INSERT INTO project_scenes(project_id,display_name,override_description,thumbnail_url) VALUES(?,?,?,?)",
                    project, sceneName, presetRef ? "引导参考图（预生成/历史结果）" : "引导阶段生成的参考场景图", refUrl);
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
