-- V3: 项目管理增强 —— 负责人 / 预算 / 进度 / 代码包分类
-- 目标：项目成为与客户同级的独立工作单元，文档与代码都能挂到项目上

-- ========== 项目字段补强 ==========
ALTER TABLE crm_project ADD COLUMN IF NOT EXISTS manager_user_id BIGINT REFERENCES sys_user(id);
ALTER TABLE crm_project ADD COLUMN IF NOT EXISTS budget NUMERIC(16,2);
ALTER TABLE crm_project ADD COLUMN IF NOT EXISTS progress SMALLINT NOT NULL DEFAULT 0;
ALTER TABLE crm_project ADD COLUMN IF NOT EXISTS actual_end_date DATE;

COMMENT ON COLUMN crm_project.manager_user_id IS '项目负责人';
COMMENT ON COLUMN crm_project.budget IS '合同内预算（元）';
COMMENT ON COLUMN crm_project.progress IS '进度百分比 0-100';
COMMENT ON COLUMN crm_project.actual_end_date IS '实际完成日期';

-- 进度必须是 0-100
ALTER TABLE crm_project DROP CONSTRAINT IF EXISTS ck_project_progress;
ALTER TABLE crm_project ADD CONSTRAINT ck_project_progress
    CHECK (progress >= 0 AND progress <= 100);

-- ========== 文档：项目级分类补全 ==========
-- 已有 category 字段，补充 CODE（代码包/源码归档）与 CONTRACT（合同扫描件）
COMMENT ON COLUMN crm_document.category IS
    'REQUIREMENT 需求 / CONTRACT 合同 / DESIGN 设计 / CODE 代码包 / ACCEPTANCE 验收 / OTHER 其他';

-- 项目维度检索要快
CREATE INDEX IF NOT EXISTS idx_document_client_project ON crm_document(client_id, project_id);

-- ========== 代码仓库：补 last_sync 用于提示「多久没更新了」==========
ALTER TABLE crm_repo ADD COLUMN IF NOT EXISTS last_sync_at TIMESTAMPTZ;
COMMENT ON COLUMN crm_repo.last_sync_at IS '最后一次人工确认/同步时间';

-- ========== 项目进度自动汇总视图（只读，供列表页快速展示）==========
CREATE OR REPLACE VIEW v_project_stats AS
SELECT
    p.id                                   AS project_id,
    p.client_id,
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

COMMENT ON VIEW v_project_stats IS '项目级统计：需求数/完成数/文档数/代码库数/存储占用';
