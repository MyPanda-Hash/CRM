-- V8: AI 知识中枢 —— 客户画像 / 公共代码库 / 演示附件 / 代码亮点扫描任务
-- 说明：客户画像与代码亮点都以 client_id 追溯到来源客户，但公共代码库对外只展示脱敏标签。

-- ========== 客户画像（版本化，当前=最大 version）==========
CREATE TABLE IF NOT EXISTS crm_client_profile (
    id               BIGSERIAL PRIMARY KEY,
    client_id        BIGINT NOT NULL REFERENCES crm_client(id) ON DELETE CASCADE,
    version          INT    NOT NULL,
    summary          TEXT,
    industry         VARCHAR(64),
    scale            VARCHAR(64),
    business_traits  TEXT,
    tech_stack       TEXT,
    pain_points      TEXT,
    decision_chain   TEXT,
    risks            TEXT,
    origin           VARCHAR(16) NOT NULL DEFAULT 'AI',
    created_by       BIGINT REFERENCES sys_user(id),
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_client_profile_version UNIQUE (client_id, version)
);
CREATE INDEX IF NOT EXISTS idx_client_profile_current ON crm_client_profile(client_id, version DESC);

-- ========== 公共代码库（跨客户共享，展示脱敏）==========
CREATE TABLE IF NOT EXISTS crm_code_highlight (
    id             BIGSERIAL PRIMARY KEY,
    client_id      BIGINT REFERENCES crm_client(id) ON DELETE SET NULL,
    code_source_id BIGINT REFERENCES crm_code_source(id) ON DELETE SET NULL,
    source_path    VARCHAR(1000),
    language       VARCHAR(40),
    title          VARCHAR(300) NOT NULL,
    snippet        TEXT,
    start_line     INT,
    reason         TEXT,
    pattern        VARCHAR(80),
    tags           VARCHAR(300),
    demo_url       VARCHAR(1000),
    masked_client  VARCHAR(100),
    status         VARCHAR(16) NOT NULL DEFAULT 'PUBLISHED',
    created_by     BIGINT REFERENCES sys_user(id),
    updated_by     BIGINT REFERENCES sys_user(id),
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_highlight_created ON crm_code_highlight(created_at DESC);
CREATE INDEX IF NOT EXISTS idx_highlight_language ON crm_code_highlight(language);
CREATE INDEX IF NOT EXISTS idx_highlight_pattern ON crm_code_highlight(pattern);
CREATE INDEX IF NOT EXISTS idx_highlight_title_trgm ON crm_code_highlight USING gin (title gin_trgm_ops);
CREATE INDEX IF NOT EXISTS idx_highlight_reason_trgm ON crm_code_highlight USING gin (reason gin_trgm_ops);

-- ========== 亮点演示附件（图片 / 视频）==========
CREATE TABLE IF NOT EXISTS crm_highlight_asset (
    id           BIGSERIAL PRIMARY KEY,
    highlight_id BIGINT NOT NULL REFERENCES crm_code_highlight(id) ON DELETE CASCADE,
    kind         VARCHAR(16) NOT NULL,
    file_path    VARCHAR(500) NOT NULL,
    mime_type    VARCHAR(80),
    size_bytes   BIGINT,
    caption      VARCHAR(300),
    origin       VARCHAR(16) NOT NULL DEFAULT 'MANUAL',
    created_by   BIGINT REFERENCES sys_user(id),
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_highlight_asset_kind CHECK (kind IN ('IMAGE','VIDEO'))
);
CREATE INDEX IF NOT EXISTS idx_highlight_asset ON crm_highlight_asset(highlight_id, id);

-- ========== 代码亮点扫描任务（异步，前端轮询）==========
CREATE TABLE IF NOT EXISTS crm_code_scan_job (
    id             BIGSERIAL PRIMARY KEY,
    client_id      BIGINT NOT NULL REFERENCES crm_client(id) ON DELETE CASCADE,
    code_source_id BIGINT NOT NULL REFERENCES crm_code_source(id) ON DELETE CASCADE,
    scope_json     TEXT NOT NULL,
    status         VARCHAR(16) NOT NULL DEFAULT 'QUEUED',
    file_count     INT,
    model          VARCHAR(80),
    result_json    TEXT,
    message        VARCHAR(1000),
    created_by     BIGINT REFERENCES sys_user(id),
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_scan_job_client ON crm_code_scan_job(client_id, created_at DESC);
