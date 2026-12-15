package com.ym.ai_story_studio_server.provider;

import com.ym.ai_story_studio_server.entity.AiModel;
import java.util.Map;
import java.util.Set;

/**
 * Verified competition media models (Agnes AI primary, Zhipu fallback).
 * Any other IMAGE/VIDEO model remains hidden and blocked.
 */
public final class VerifiedMediaModels {
    public static final String AGNES_IMAGE = "agnes-image-2.5-flash";
    public static final String ZHIPU_IMAGE = "cogview-3-flash";
    public static final String AGNES_VIDEO = "agnes-video-2.5-flash";
    public static final String ZHIPU_VIDEO = "cogvideox-flash";

    public static final String PROVIDER_AGNES = "Agnes";
    public static final String PROVIDER_ZHIPU = "Zhipu";

    public static final Set<String> IMAGE_CODES = Set.of(AGNES_IMAGE, ZHIPU_IMAGE);
    public static final Set<String> VIDEO_CODES = Set.of(AGNES_VIDEO, ZHIPU_VIDEO);
    public static final Set<String> ALL_CODES = Set.of(AGNES_IMAGE, ZHIPU_IMAGE, AGNES_VIDEO, ZHIPU_VIDEO);

    private static final Map<String, Spec> SPECS = Map.of(
            AGNES_IMAGE, new Spec(AGNES_IMAGE, "IMAGE", PROVIDER_AGNES),
            ZHIPU_IMAGE, new Spec(ZHIPU_IMAGE, "IMAGE", PROVIDER_ZHIPU),
            AGNES_VIDEO, new Spec(AGNES_VIDEO, "VIDEO", PROVIDER_AGNES),
            ZHIPU_VIDEO, new Spec(ZHIPU_VIDEO, "VIDEO", PROVIDER_ZHIPU)
    );

    private record Spec(String code, String type, String provider) {}

    private VerifiedMediaModels() {}

    public static boolean isVerifiedCode(String code) {
        return code != null && ALL_CODES.contains(code.trim());
    }

    public static boolean isImageModel(String code) {
        return code != null && IMAGE_CODES.contains(code.trim());
    }

    public static boolean isVideoModel(String code) {
        return code != null && VIDEO_CODES.contains(code.trim());
    }

    public static boolean isVerified(AiModel model) {
        if (model == null || model.getCode() == null || model.getType() == null || model.getProvider() == null) {
            return false;
        }
        Spec spec = SPECS.get(model.getCode().trim());
        if (spec == null) {
            return false;
        }
        return spec.type().equalsIgnoreCase(model.getType().trim())
                && spec.provider().equalsIgnoreCase(model.getProvider().trim());
    }
}
