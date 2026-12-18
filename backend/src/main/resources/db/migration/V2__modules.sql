-- V2: 客户交付知识中枢 —— 需求 / 合同 / 代码 / 资料库 / AI 会话
-- 所有业务表继续以 client_id 为数据域根，隔离规则不变

-- ========== 审计字段补齐（Zoho 逆向得出的必要项）==========
ALTER TABLE crm_client   ADD COLUMN IF NOT EXISTS created_by BIGINT REFERENCES sys_user(id);
ALTER TABLE crm_client   ADD COLUMN IF NOT EXISTS updated_by BIGINT REFERENCES sys_user(id);
ALTER TABLE crm_project  ADD COLUMN IF NOT EXISTS created_by BIGINT REFERENCES sys_user(id);
ALTER TABLE crm_project  ADD COLUMN IF NOT EXISTS updated_by BIGINT REFERENCES sys_user(id);
ALTER TABLE crm_document ADD COLUMN IF NOT EXISTS updated_by BIGINT REFERENCES sys_user(id);
ALTER TABLE crm_document ADD COLUMN IF NOT EXISTS summary    TEXT;

-- ========== 需求（条目化，不是文件）==========
CREATE TABLE crm_requirement (
    id            BIGSERIAL PRIMARY KEY,
    client_id     BIGINT       NOT NULL REFERENCES crm_client(id) ON DELETE CASCADE,
    project_id    BIGINT       REFERENCES crm_project(id) ON DELETE SET NULL,
    code          VARCHAR(40),
    title         VARCHAR(300) NOT NULL,
    detail        TEXT,
    status        VARCHAR(24)  NOT NULL DEFAULT 'PENDING',
    priority      VARCHAR(12)  NOT NULL DEFAULT 'MEDIUM',
    source        VARCHAR(24),
    req_type      VARCHAR(24),
    next_step     VARCHAR(300),
    drop_reason   VARCHAR(300),
    expected_date DATE,
    work_days     NUMERIC(8,1),
    created_by    BIGINT REFERENCES sys_user(id),
    updated_by    BIGINT REFERENCES sys_user(id),
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_req_client   ON crm_requirement(client_id);
CREATE INDEX idx_req_project  ON crm_requirement(project_id);
CREATE INDEX idx_req_status   ON crm_requirement(client_id, status);
CREATE INDEX idx_req_title_trgm ON crm_requirement USING gin (title gin_trgm_ops);
CREATE INDEX idx_req_detail_trgm ON crm_requirement USING gin (detail gin_trgm_ops);

-- ========== 合同 ==========
CREATE TABLE crm_contract (
    id            BIGSERIAL PRIMARY KEY,
    client_id     BIGINT       NOT NULL REFERENCES crm_client(id) ON DELETE CASCADE,
    project_id    BIGINT       REFERENCES crm_project(id) ON DELETE SET NULL,
    code          VARCHAR(40),
    title         VARCHAR(300) NOT NULL,
    amount        NUMERIC(16,2),
    signed_date   DATE,
    start_date    DATE,
    end_date      DATE,
    status        VARCHAR(20)  NOT NULL DEFAULT 'DRAFT',
    payment_terms VARCHAR(500),
    remark        TEXT,
    created_by    BIGINT REFERENCES sys_user(id),
    updated_by    BIGINT REFERENCES sys_user(id),
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_contract_client ON crm_contract(client_id);

-- ========== 代码仓库引用（不搬代码，只存指针）==========
CREATE TABLE crm_repo (
    id            BIGSERIAL PRIMARY KEY,
    client_id     BIGINT       NOT NULL REFERENCES crm_client(id) ON DELETE CASCADE,
    project_id    BIGINT       REFERENCES crm_project(id) ON DELETE SET NULL,
    name          VARCHAR(200) NOT NULL,
    repo_url      VARCHAR(500),
    provider      VARCHAR(32),
    default_branch VARCHAR(120) DEFAULT 'main',
    tech_stack    VARCHAR(200),
    deploy_target VARCHAR(300),
    status        VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    remark        TEXT,
    created_by    BIGINT REFERENCES sys_user(id),
    updated_by    BIGINT REFERENCES sys_user(id),
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_repo_client ON crm_repo(client_id);

-- ========== AI 会话（按客户隔离）==========
CREATE TABLE crm_ai_session (
    id            BIGSERIAL PRIMARY KEY,
    client_id     BIGINT       NOT NULL REFERENCES crm_client(id) ON DELETE CASCADE,
    title         VARCHAR(300) NOT NULL DEFAULT '新对话',
    mode          VARCHAR(32)  NOT NULL DEFAULT 'CHAT',
    created_by    BIGINT REFERENCES sys_user(id),
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_ai_session_client ON crm_ai_session(client_id, updated_at DESC);

CREATE TABLE crm_ai_message (
    id            BIGSERIAL PRIMARY KEY,
    session_id    BIGINT       NOT NULL REFERENCES crm_ai_session(id) ON DELETE CASCADE,
    role          VARCHAR(16)  NOT NULL,
    content       TEXT         NOT NULL,
    tokens        INT,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_ai_msg_session ON crm_ai_message(session_id, id);
