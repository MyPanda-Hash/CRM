-- V1: CRM P0 基线
-- 客户数据域隔离是核心约束：所有业务表都必须有 client_id

-- ========== 用户与权限 ==========
CREATE TABLE sys_user (
    id            BIGSERIAL PRIMARY KEY,
    username      VARCHAR(64)  NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    display_name  VARCHAR(64)  NOT NULL,
    role          VARCHAR(20)  NOT NULL DEFAULT 'MEMBER',  -- ADMIN / MEMBER
    enabled       BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);
COMMENT ON COLUMN sys_user.role IS 'ADMIN=可访问全部客户; MEMBER=仅授权客户';

-- ========== 客户（数据域的根）==========
CREATE TABLE crm_client (
    id            BIGSERIAL PRIMARY KEY,
    code          VARCHAR(32)  NOT NULL UNIQUE,        -- CUS-202611-0001
    name          VARCHAR(200) NOT NULL,
    short_name    VARCHAR(64),
    industry      VARCHAR(64),
    scale         VARCHAR(32),
    status        VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE', -- ACTIVE/PAUSED/ARCHIVED
    owner_user_id BIGINT REFERENCES sys_user(id),
    remark        TEXT,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_client_name_trgm ON crm_client USING gin (name gin_trgm_ops);

-- 用户 ↔ 客户 授权（数据域隔离的唯一权威来源）
CREATE TABLE crm_client_grant (
    id           BIGSERIAL PRIMARY KEY,
    user_id      BIGINT      NOT NULL REFERENCES sys_user(id) ON DELETE CASCADE,
    client_id    BIGINT      NOT NULL REFERENCES crm_client(id) ON DELETE CASCADE,
    access_level VARCHAR(16) NOT NULL DEFAULT 'READ',  -- READ / WRITE / ADMIN
    granted_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (user_id, client_id)
);
CREATE INDEX idx_grant_user ON crm_client_grant(user_id);

-- ========== 项目 ==========
CREATE TABLE crm_project (
    id            BIGSERIAL PRIMARY KEY,
    client_id     BIGINT       NOT NULL REFERENCES crm_client(id) ON DELETE CASCADE,
    name          VARCHAR(200) NOT NULL,
    phase         VARCHAR(64),          -- 一期上线 / 二期扩展
    status        VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    start_date    DATE,
    go_live_date  DATE,
    remark        TEXT,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_project_client ON crm_project(client_id);

-- ========== 文档（文件落磁盘，元数据入库）==========
CREATE TABLE crm_document (
    id            BIGSERIAL PRIMARY KEY,
    client_id     BIGINT       NOT NULL REFERENCES crm_client(id) ON DELETE CASCADE,
    project_id    BIGINT       REFERENCES crm_project(id) ON DELETE SET NULL,
    category      VARCHAR(32)  NOT NULL DEFAULT 'OTHER', -- REQUIREMENT/CONTRACT/DESIGN/ACCEPTANCE/OTHER
    title         VARCHAR(300) NOT NULL,
    original_name VARCHAR(300) NOT NULL,
    storage_path  VARCHAR(500) NOT NULL,   -- 相对 /opt/crm/storage
    size_bytes    BIGINT       NOT NULL DEFAULT 0,
    mime_type     VARCHAR(128),
    content_text  TEXT,                    -- 提取的正文，供 pg_trgm 检索
    uploaded_by   BIGINT REFERENCES sys_user(id),
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_document_client  ON crm_document(client_id);
CREATE INDEX idx_document_project ON crm_document(project_id);
CREATE INDEX idx_document_title_trgm   ON crm_document USING gin (title gin_trgm_ops);
CREATE INDEX idx_document_content_trgm ON crm_document USING gin (content_text gin_trgm_ops);
