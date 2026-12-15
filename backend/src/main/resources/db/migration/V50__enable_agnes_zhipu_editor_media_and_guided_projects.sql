SET NAMES utf8mb4;

-- 1. Non-blocking editor video task tracker (supports queue-full retry, >=10s polling, and Zhipu fallback).
CREATE TABLE IF NOT EXISTS editor_video_tasks (
    task_id VARCHAR(64) NOT NULL PRIMARY KEY,
    requested_model VARCHAR(64) NOT NULL,
    current_provider VARCHAR(20) NOT NULL,
    allow_fallback TINYINT NOT NULL DEFAULT 1,
    prompt TEXT NOT NULL,
    aspect_ratio VARCHAR(16) NOT NULL DEFAULT '16:9',
    duration_seconds INT NOT NULL DEFAULT 5,
    provider_task_id VARCHAR(128) NULL,
    status VARCHAR(20) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    next_attempt_at DATETIME(3) NULL,
    deadline_at DATETIME(3) NOT NULL,
    video_url VARCHAR(2048) NULL,
    last_error VARCHAR(500) NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    INDEX idx_editor_video_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='分镜编辑器视频异步任务追踪表';

-- 2. Enable verified competition media models (Agnes primary, Zhipu fallback).
INSERT INTO ai_models (code, name, type, provider, enabled, sort_order, description, source_url, upstream_metadata, upstream_present, catalog_revision)
VALUES
    (
        'agnes-image-2.5-flash',
        'Agnes 图片 2.5 Flash',
        'IMAGE',
        'Agnes',
        1,
        1,
        'Agnes AI 默认生图模型（支持自动回退智谱 CogView-3-Flash）',
        'https://api.agnes-ai.cn/v1/images/generations',
        '{"aspectRatios":["16:9","9:16","1:1","4:3","3:4","21:9"],"maxCount":4}',
        1,
        'verified-media-v50'
    ),
    (
        'cogview-3-flash',
        '智谱 CogView-3-Flash（备用）',
        'IMAGE',
        'Zhipu',
        1,
        2,
        '智谱 CogView-3-Flash 备用生图模型',
        'https://open.bigmodel.cn/api/paas/v4/images/generations',
        '{"aspectRatios":["16:9","9:16","1:1","4:3","3:4","21:9"],"maxCount":4}',
        1,
        'verified-media-v50'
    ),
    (
        'agnes-video-2.5-flash',
        'Agnes 视频 2.5 Flash',
        'VIDEO',
        'Agnes',
        1,
        1,
        'Agnes AI 默认视频模型（支持队列满重试与自动回退智谱 CogVideoX-Flash）',
        'https://api.agnes-ai.cn/v1/videos',
        '{"aspectRatios":["16:9","9:16","1:1"],"durations":[5,10],"resolutions":["1280x720","720x1280","1024x1024"]}',
        1,
        'verified-media-v50'
    ),
    (
        'cogvideox-flash',
        '智谱 CogVideoX-Flash（备用）',
        'VIDEO',
        'Zhipu',
        1,
        2,
        '智谱 CogVideoX-Flash 备用视频模型',
        'https://open.bigmodel.cn/api/paas/v4/videos/generations',
        '{"aspectRatios":["16:9","9:16","1:1"],"durations":[5],"resolutions":["1280x720","720x1280","1024x1024"]}',
        1,
        'verified-media-v50'
    )
ON DUPLICATE KEY UPDATE
    name = VALUES(name),
    type = VALUES(type),
    provider = VALUES(provider),
    enabled = 1,
    sort_order = VALUES(sort_order),
    description = VALUES(description),
    source_url = VALUES(source_url),
    upstream_metadata = VALUES(upstream_metadata),
    upstream_present = 1,
    catalog_revision = VALUES(catalog_revision);

-- 3. Free (0 points) pricing rules for competition demo.
INSERT INTO pricing_rules (biz_type, model_code, unit, price, enabled)
VALUES
    ('IMAGE_GENERATION', 'agnes-image-2.5-flash', 'PER_ITEM', 0, 1),
    ('IMAGE_GENERATION', 'cogview-3-flash', 'PER_ITEM', 0, 1),
    ('VIDEO_GENERATION', 'agnes-video-2.5-flash', 'PER_SECOND', 0, 1),
    ('VIDEO_GENERATION', 'cogvideox-flash', 'PER_SECOND', 0, 1)
ON DUPLICATE KEY UPDATE
    unit = VALUES(unit),
    price = 0,
    enabled = 1;

-- 4. Mark guided-mode projects created from the guide handoff.
ALTER TABLE projects ADD COLUMN guided TINYINT NOT NULL DEFAULT 0 COMMENT '是否由引导模式创建（1=引导演示项目，禁止自由输入提示词生成媒体）';
