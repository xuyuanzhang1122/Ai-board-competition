ALTER TABLE guide_media_tasks ADD COLUMN provider VARCHAR(20) NOT NULL DEFAULT 'ZHIPU';
ALTER TABLE guide_media_tasks ADD COLUMN attempts INT NOT NULL DEFAULT 0;
ALTER TABLE guide_media_tasks ADD COLUMN next_attempt_at DATETIME(3) NULL;
ALTER TABLE guide_media_tasks ADD COLUMN deadline_at DATETIME(3) NULL;
ALTER TABLE guide_media_tasks ADD COLUMN last_error VARCHAR(500) NULL;
