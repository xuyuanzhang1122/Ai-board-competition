package com.ym.ai_story_studio_server.conversation;

import com.ym.ai_story_studio_server.common.Result;
import com.ym.ai_story_studio_server.util.UserContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 决赛引导模式本地备选素材接口。
 */
@RestController
@RequestMapping("/api/projects/{projectId}/guided-backup")
public class GuidedBackupController {

    private final GuidedBackupService guidedBackupService;

    public GuidedBackupController(GuidedBackupService guidedBackupService) {
        this.guidedBackupService = guidedBackupService;
    }

    public record ApplyRequest(String scope, Long targetId) {}

    @GetMapping("/availability")
    public Result<GuidedBackupService.AvailabilityVO> availability(@PathVariable Long projectId) {
        Long userId = UserContext.getUserId();
        return Result.success(guidedBackupService.availability(userId, projectId));
    }

    @PostMapping("/apply")
    public Result<GuidedBackupService.ApplyResultVO> apply(
            @PathVariable Long projectId,
            @RequestBody(required = false) ApplyRequest request
    ) {
        Long userId = UserContext.getUserId();
        String scope = request == null ? "ALL" : request.scope();
        Long targetId = request == null ? null : request.targetId();
        return Result.success(guidedBackupService.apply(userId, projectId, scope, targetId));
    }
}
