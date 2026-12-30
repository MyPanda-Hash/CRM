-- AI 模型配置（可保存多套，active 唯一；无 active 时回退 crm.ai.* 环境变量）
CREATE TABLE crm_ai_config (
    id              BIGSERIAL PRIMARY KEY,
    name            VARCHAR(120) NOT NULL,
    provider        VARCHAR(40)  NOT NULL DEFAULT 'custom',
    base_url        VARCHAR(500) NOT NULL,
    api_key_cipher  TEXT,
    api_key_hint    VARCHAR(24),
    model           VARCHAR(200) NOT NULL,
    timeout_seconds INTEGER NOT NULL DEFAULT 120,
    active          BOOLEAN NOT NULL DEFAULT FALSE,
    created_by      BIGINT REFERENCES sys_user(id) ON DELETE SET NULL,
    updated_by      BIGINT REFERENCES sys_user(id) ON DELETE SET NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX crm_ai_config_one_active ON crm_ai_config(active) WHERE active;