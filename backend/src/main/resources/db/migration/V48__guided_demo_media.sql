ALTER TABLE toolbox_chat_workspaces ADD COLUMN guide_topic VARCHAR(64) NULL;

CREATE TABLE guide_preset_media (
 topic_id VARCHAR(64) NOT NULL,
 kind VARCHAR(16) NOT NULL,
 media_url VARCHAR(2048) NOT NULL,
 caption VARCHAR(500) NOT NULL,
 PRIMARY KEY (topic_id, kind)
);

CREATE TABLE guide_media_tasks (
 message_id BIGINT NOT NULL PRIMARY KEY,
 session_id BIGINT NOT NULL,
 topic_id VARCHAR(64) NOT NULL,
 kind VARCHAR(16) NOT NULL,
 provider_task_id VARCHAR(120) NULL,
 status VARCHAR(20) NOT NULL,
 created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
);
