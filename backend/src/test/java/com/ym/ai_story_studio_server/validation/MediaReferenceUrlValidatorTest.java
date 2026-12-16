package com.ym.ai_story_studio_server.validation;

import com.ym.ai_story_studio_server.config.StorageProperties;
import com.ym.ai_story_studio_server.dto.ai.ImageGenerateRequest;
import com.ym.ai_story_studio_server.dto.ai.ShotVideoGenerateRequest;
import com.ym.ai_story_studio_server.dto.ai.ShotVideoGenerateRequest.AssetResource;
import com.ym.ai_story_studio_server.dto.ai.VideoGenerateRequest;
import com.ym.ai_story_studio_server.dto.toolbox.ToolboxGenerateRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class MediaReferenceUrlValidatorTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void acceptsAbsoluteHttpAndLocalUploadsUrlsInShotVideoGenerateRequest() {
        ShotVideoGenerateRequest request = new ShotVideoGenerateRequest(
                "八仙过海第一镜画面描述",
                "16:9",
                5,
                "854x480",
                "/uploads/assets/2026/12/15/shot_1.png",
                "agnes-video-2.5-flash",
                new AssetResource(10L, "蓬莱海岸", "/uploads/assets/2026/12/15/scene.png"),
                List.of(new AssetResource(11L, "吕洞宾", "/uploads/assets/2026/12/15/char.png")),
                List.of(new AssetResource(12L, "宝剑", "https://cdn.example.com/prop.png"))
        );

        Set<ConstraintViolation<ShotVideoGenerateRequest>> violations = validator.validate(request);
        assertThat(violations).isEmpty();
    }

    @Test
    void rejectsPathTraversalAndDisallowedSchemesInShotVideoGenerateRequest() {
        ShotVideoGenerateRequest traversalRef = new ShotVideoGenerateRequest(
                "八仙过海",
                "16:9",
                5,
                "854x480",
                "/uploads/assets/../../etc/passwd",
                "agnes-video-2.5-flash",
                new AssetResource(10L, "蓬莱海岸", "/uploads/assets/scene.png"),
                List.of(),
                List.of()
        );
        assertThat(validator.validate(traversalRef))
                .extracting(v -> v.getPropertyPath().toString())
                .contains("referenceImageUrl");

        ShotVideoGenerateRequest encodedTraversalScene = new ShotVideoGenerateRequest(
                "八仙过海",
                "16:9",
                5,
                "854x480",
                "/uploads/assets/shot.png",
                "agnes-video-2.5-flash",
                new AssetResource(10L, "蓬莱海岸", "/uploads/%2e%2e/secret.png"),
                List.of(new AssetResource(11L, "角色", "file:///etc/passwd")),
                List.of(new AssetResource(12L, "道具", "/other/assets/prop.png"))
        );
        assertThat(validator.validate(encodedTraversalScene))
                .extracting(v -> v.getPropertyPath().toString())
                .contains("scene.thumbnailUrl", "characters[0].thumbnailUrl", "props[0].thumbnailUrl");
    }

    @Test
    void acceptsLocalUploadsUrlsInVideoImageAndToolboxRequests() {
        VideoGenerateRequest videoReq = new VideoGenerateRequest(
                "镜头推进",
                "16:9",
                5,
                "854x480",
                "/uploads/assets/shot.png",
                1L,
                "agnes-video-2.5-flash",
                List.of("/uploads/assets/scene.png", "https://cdn.example.com/char.png")
        );
        assertThat(validator.validate(videoReq)).isEmpty();

        ImageGenerateRequest imageReq = new ImageGenerateRequest(
                "海岸镜头",
                "agnes-image-2.5-flash",
                "16:9",
                List.of("/uploads/assets/char.png"),
                "/uploads/assets/ref.png",
                1L
        );
        assertThat(validator.validate(imageReq)).isEmpty();

        ToolboxGenerateRequest toolboxReq = new ToolboxGenerateRequest(
                "VIDEO",
                "海岸镜头",
                "agnes-video-2.5-flash",
                "16:9",
                5,
                List.of("/uploads/assets/ref1.png"),
                "/uploads/assets/ref2.png",
                100L,
                1,
                null,
                null,
                null
        );
        assertThat(validator.validate(toolboxReq)).isEmpty();
    }

    @Test
    void respectsConfiguredCustomStorageLocalUrlPrefix() {
        StorageProperties props = new StorageProperties();
        props.getLocal().setUrlPrefix("/custom-media/");
        MediaReferenceUrlValidator customValidator = new MediaReferenceUrlValidator(props);

        assertThat(customValidator.isValid("/custom-media/assets/a.png", null)).isTrue();
        assertThat(customValidator.isValid("/uploads/assets/a.png", null)).isFalse();
        assertThat(customValidator.isValid("/custom-media/../secret.png", null)).isFalse();
        assertThat(customValidator.isValid("https://example.com/a.png", null)).isTrue();
        assertThat(customValidator.isValid(null, null)).isTrue();
        assertThat(customValidator.isValid("", null)).isTrue();
        assertThat(customValidator.isValid("   ", null)).isFalse();
    }
}
