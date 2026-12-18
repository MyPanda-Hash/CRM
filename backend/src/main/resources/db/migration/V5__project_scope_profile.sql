-- V5: 项目两级 + 账号个性化 + 客户删除

-- ========== 1. 项目两级 ==========
-- 现状：crm_project 必须挂 client_id
-- 目标：一级是「全局项目框架」(client_id 可为 NULL)，二级是「客户项目」
ALTER TABLE crm_project ALTER COLUMN client_id DROP NOT NULL;

COMMENT ON COLUMN crm_project.client_id IS
    'NULL = 全局项目框架（不属于任何客户）；非 NULL = 该客户的专属项目';

-- 区分层级用的标记，避免靠 client_id 是否为空隐式判断
ALTER TABLE crm_project ADD COLUMN IF NOT EXISTS scope VARCHAR(16) NOT NULL DEFAULT 'CLIENT';
COMMENT ON COLUMN crm_project.scope IS 'GLOBAL 全局框架 / CLIENT 客户项目';

-- 存量数据全部是客户项目
UPDATE crm_project SET scope = 'CLIENT' WHERE scope IS NULL OR scope <> 'GLOBAL';

-- 全局框架可以有子项目
ALTER TABLE crm_project ADD COLUMN IF NOT EXISTS parent_project_id BIGINT REFERENCES crm_project(id) ON DELETE SET NULL;

CREATE INDEX IF NOT EXISTS idx_project_scope  ON crm_project(scope);
CREATE INDEX IF NOT EXISTS idx_project_parent ON crm_project(parent_project_id);

-- 统计视图要兼容 client_id 为空。
-- 注意：CREATE OR REPLACE VIEW 不允许改列名/顺序，必须先 DROP。
DROP VIEW IF EXISTS v_project_stats;
CREATE VIEW v_project_stats AS
SELECT
    p.id                                   AS project_id,
    p.client_id,
    p.scope,
    p.name,
    p.status,
    p.progress,
    p.manager_user_id,
    (SELECT count(*) FROM crm_requirement r WHERE r.project_id = p.id)               AS requirement_count,
    (SELECT count(*) FROM crm_requirement r WHERE r.project_id = p.id
        AND r.status IN ('DELIVERED','CLOSED'))                                       AS requirement_done,
    (SELECT count(*) FROM crm_document d WHERE d.project_id = p.id)                   AS document_count,
    (SELECT count(*) FROM crm_repo rp WHERE rp.project_id = p.id)                     AS repo_count,
    (SELECT coalesce(sum(d.size_bytes),0) FROM crm_document d WHERE d.project_id = p.id) AS storage_bytes
FROM crm_project p;

-- ========== 2. 账号个性化 ==========
ALTER TABLE sys_user ADD COLUMN IF NOT EXISTS avatar_path VARCHAR(500);
ALTER TABLE sys_user ADD COLUMN IF NOT EXISTS avatar_mime VARCHAR(64);

COMMENT ON COLUMN sys_user.avatar_path IS '头像文件相对路径（相对 storage/avatars）';
COMMENT ON COLUMN sys_user.avatar_mime IS '头像 MIME 类型';

-- ========== 3. 客户软删除（避免误删连带数据）==========
ALTER TABLE crm_client ADD COLUMN IF NOT EXISTS deleted_at TIMESTAMPTZ;
ALTER TABLE crm_client ADD COLUMN IF NOT EXISTS deleted_by BIGINT REFERENCES sys_user(id);

COMMENT ON COLUMN crm_client.deleted_at IS '软删除时间；非空表示已删除，所有查询需过滤';

CREATE INDEX IF NOT EXISTS idx_client_deleted ON crm_client(deleted_at);