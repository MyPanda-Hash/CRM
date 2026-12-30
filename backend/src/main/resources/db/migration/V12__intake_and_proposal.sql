-- V12: 客户问题/需求收集工作台 + AI 提问深化 + AI 方案与报价版本
-- 所有表继续以 client_id 为数据域隔离根，严格服从 AuthUser.scopeFilter() / CurrentUser.assertCanRead()

-- ========== 1. 客户沟通信息收集记录 ==========
CREATE TABLE IF NOT EXISTS crm_intake_record (
    id               BIGSERIAL PRIMARY KEY,
    client_id        BIGINT       NOT NULL REFERENCES crm_client(id) ON DELETE CASCADE,
    project_id       BIGINT       REFERENCES crm_project(id) ON DELETE SET NULL,
    title            VARCHAR(200) NOT NULL DEFAULT '客户沟通记录',
    channel          VARCHAR(32)  NOT NULL DEFAULT 'MEETING', -- MEETING/CALL/WECHAT/DOCUMENT/OTHER
    raw_text         TEXT,                                    -- 上传/粘贴的原始交流信息
    voice_text       TEXT,                                    -- 语音听写/录音转写补充
    extra_notes      TEXT,                                    -- 销售文字补充
    attachments_json TEXT,                                    -- 附件元数据 JSON（文档/录音）
    ai_summary       TEXT,                                    -- AI 提炼的核心摘要
    analysis_json    TEXT,                                    -- AI 产出的问题点 + 候选开放需求 JSON
    status           VARCHAR(24)  NOT NULL DEFAULT 'DRAFT',   -- DRAFT/ANALYZED/IMPORTED
    model            VARCHAR(80),
    created_by       BIGINT REFERENCES sys_user(id),
    updated_by       BIGINT REFERENCES sys_user(id),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_intake_client ON crm_intake_record(client_id, created_at DESC);

COMMENT ON TABLE crm_intake_record IS '销售/售前沟通收集记录：支持文字、文档、语音补充及 AI 问题点/需求拆解';

-- ========== 2. 开放需求表字段扩展（与现有 crm_requirement 完全兼容打通） ==========
ALTER TABLE crm_requirement ADD COLUMN IF NOT EXISTS category            VARCHAR(64);
ALTER TABLE crm_requirement ADD COLUMN IF NOT EXISTS pain_point          TEXT;
ALTER TABLE crm_requirement ADD COLUMN IF NOT EXISTS acceptance_criteria TEXT;
ALTER TABLE crm_requirement ADD COLUMN IF NOT EXISTS intake_id           BIGINT REFERENCES crm_intake_record(id) ON DELETE SET NULL;
ALTER TABLE crm_requirement ADD COLUMN IF NOT EXISTS qa_history_json     TEXT;

CREATE INDEX IF NOT EXISTS idx_req_category ON crm_requirement(client_id, category);
CREATE INDEX IF NOT EXISTS idx_req_intake   ON crm_requirement(intake_id);

COMMENT ON COLUMN crm_requirement.category            IS '开放需求业务归类（如：报价下单/生产排程/库存WMS/财务结算等）';
COMMENT ON COLUMN crm_requirement.pain_point          IS '对应的客户痛点/问题点描述';
COMMENT ON COLUMN crm_requirement.acceptance_criteria IS '验收口径与交付边界（可经 AI 提问深化补全）';
COMMENT ON COLUMN crm_requirement.intake_id           IS '来源收集记录 ID';
COMMENT ON COLUMN crm_requirement.qa_history_json     IS 'AI 提问深化历史 JSON';

-- ========== 3. AI 方案与报价（按客户多版本保存） ==========
CREATE TABLE IF NOT EXISTS crm_proposal (
    id                   BIGSERIAL PRIMARY KEY,
    client_id            BIGINT        NOT NULL REFERENCES crm_client(id) ON DELETE CASCADE,
    project_id           BIGINT        REFERENCES crm_project(id) ON DELETE SET NULL,
    version              INT           NOT NULL DEFAULT 1,
    title                VARCHAR(300)  NOT NULL,
    status               VARCHAR(24)   NOT NULL DEFAULT 'DRAFT', -- DRAFT/QUOTED/CONFIRMED/ARCHIVED
    background           TEXT,
    requirement_ids_json TEXT,                                   -- 纳入本方案的需求 ID 列表 JSON
    pricing_items_json   TEXT,                                   -- 按问题点整理的收费项明细 JSON
    schedule_json        TEXT,                                   -- 实施时间安排表 JSON
    notes_json           TEXT,                                   -- 补充注意事项 JSON
    currency             VARCHAR(16)   NOT NULL DEFAULT 'CNY',
    tax_rate             NUMERIC(5,2)  NOT NULL DEFAULT 0.00,    -- 税率（百分比，如 6.00）
    subtotal_amount      NUMERIC(16,2) NOT NULL DEFAULT 0.00,    -- 税前小计
    discount_amount      NUMERIC(16,2) NOT NULL DEFAULT 0.00,    -- 整单优惠
    total_amount         NUMERIC(16,2) NOT NULL DEFAULT 0.00,    -- 最终含税总报价
    total_days           NUMERIC(8,1)  NOT NULL DEFAULT 0.0,     -- 预估总工期（人日）
    payment_terms        VARCHAR(500),                           -- 付款节点说明
    contract_id          BIGINT        REFERENCES crm_contract(id) ON DELETE SET NULL,
    model                VARCHAR(80),
    created_by           BIGINT REFERENCES sys_user(id),
    updated_by           BIGINT REFERENCES sys_user(id),
    created_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_proposal_client_version UNIQUE (client_id, version)
);
CREATE INDEX IF NOT EXISTS idx_proposal_client ON crm_proposal(client_id, version DESC);

COMMENT ON TABLE crm_proposal IS 'AI 生成与人工调价的客户方案：收费项报价、实施排期、注意事项、多版本存档及转合同草稿';
