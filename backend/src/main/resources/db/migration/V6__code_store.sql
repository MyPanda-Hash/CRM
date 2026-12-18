-- V6: 代码分区存储 —— 仓库定时拉取 + 本地上传
-- 拉取的代码与本地上传的代码物理分区：
--   storage/code/pulled/client-{id}/repo-{repoId}/mirror.git   （bare mirror，git plumbing 读取）
--   storage/code/uploaded/client-{id}/src-{uuid}/              （解包后的目录树）
-- 两者都通过 crm_code_source 登记，kind 区分。

-- ========== crm_repo 扩展：拉取配置与凭据 ==========
ALTER TABLE crm_repo ADD COLUMN IF NOT EXISTS pull_enabled       BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE crm_repo ADD COLUMN IF NOT EXISTS pull_interval_hours INT     NOT NULL DEFAULT 24;
-- NONE / PAT / SSH
ALTER TABLE crm_repo ADD COLUMN IF NOT EXISTS auth_type          VARCHAR(16) NOT NULL DEFAULT 'NONE';
-- AES-GCM 加密后的凭据（PAT token 或 SSH 私钥 PEM），永不出接口
ALTER TABLE crm_repo ADD COLUMN IF NOT EXISTS credential_cipher  TEXT;
-- 明文尾 4 位提示，例如 "••••9f2c"，仅用于界面确认「已配置」
ALTER TABLE crm_repo ADD COLUMN IF NOT EXISTS credential_hint    VARCHAR(24);
-- SSH 公钥，需要展示给用户贴到 GitHub Deploy keys（公钥不是秘密）
ALTER TABLE crm_repo ADD COLUMN IF NOT EXISTS ssh_public_key     TEXT;
ALTER TABLE crm_repo ADD COLUMN IF NOT EXISTS last_pull_at       TIMESTAMPTZ;
ALTER TABLE crm_repo ADD COLUMN IF NOT EXISTS last_pull_status   VARCHAR(16);
ALTER TABLE crm_repo ADD COLUMN IF NOT EXISTS last_pull_message  VARCHAR(500);
ALTER TABLE crm_repo ADD COLUMN IF NOT EXISTS last_commit        VARCHAR(64);

COMMENT ON COLUMN crm_repo.credential_cipher IS '加密凭据；接口必须 @JsonIgnore，禁止明文返回';
COMMENT ON COLUMN crm_repo.last_pull_status  IS 'NONE/OK/FAIL/RUNNING';

-- 定时拉取扫描用：只看开启的仓库
CREATE INDEX IF NOT EXISTS idx_repo_pull ON crm_repo(pull_enabled, last_pull_at);

-- ========== 代码来源（两个分区的登记表）==========
CREATE TABLE IF NOT EXISTS crm_code_source (
    id           BIGSERIAL PRIMARY KEY,
    client_id    BIGINT       NOT NULL REFERENCES crm_client(id) ON DELETE CASCADE,
    repo_id      BIGINT       REFERENCES crm_repo(id) ON DELETE SET NULL,
    kind         VARCHAR(16)  NOT NULL,          -- PULLED / UPLOADED
    name         VARCHAR(200) NOT NULL,
    storage_path VARCHAR(400) NOT NULL,          -- 相对 crm.storage.root
    branch       VARCHAR(120),
    commit_sha   VARCHAR(64),
    file_count   INT,
    total_bytes  BIGINT,
    status       VARCHAR(16)  NOT NULL DEFAULT 'READY',   -- READY / FAILED
    message      VARCHAR(500),
    created_by   BIGINT REFERENCES sys_user(id),
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_code_source_kind CHECK (kind IN ('PULLED','UPLOADED'))
);
CREATE INDEX IF NOT EXISTS idx_code_source_client ON crm_code_source(client_id, kind, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_code_source_repo   ON crm_code_source(repo_id);

-- 一个仓库只保留一条 PULLED 记录（mirror 原地更新）
CREATE UNIQUE INDEX IF NOT EXISTS uq_code_source_repo_pulled
    ON crm_code_source(repo_id) WHERE kind = 'PULLED' AND repo_id IS NOT NULL;

-- ========== 拉取历史 ==========
CREATE TABLE IF NOT EXISTS crm_code_pull_log (
    id            BIGSERIAL PRIMARY KEY,
    repo_id       BIGINT      NOT NULL REFERENCES crm_repo(id) ON DELETE CASCADE,
    client_id     BIGINT      NOT NULL,
    started_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    finished_at   TIMESTAMPTZ,
    success       BOOLEAN     NOT NULL DEFAULT FALSE,
    commit_before VARCHAR(64),
    commit_after  VARCHAR(64),
    new_commits   INT,
    message       VARCHAR(1000)
);
CREATE INDEX IF NOT EXISTS idx_code_pull_log_repo ON crm_code_pull_log(repo_id, started_at DESC);
