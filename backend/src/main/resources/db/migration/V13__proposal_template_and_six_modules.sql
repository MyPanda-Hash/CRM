-- V13: 方案模板管理 + PMP 六大模块咨询式方案 + 双版本规格输出 + 软硬件分列报价 + 同步 PPT 演示稿

-- ========== 1. 方案模板库 ==========
CREATE TABLE IF NOT EXISTS crm_proposal_template (
    id                    BIGSERIAL PRIMARY KEY,
    name                  VARCHAR(160) NOT NULL,
    industry              VARCHAR(80),
    description           VARCHAR(500),
    is_default            BOOLEAN      NOT NULL DEFAULT FALSE,
    pmp_enabled           BOOLEAN      NOT NULL DEFAULT TRUE,
    company_intro         TEXT,
    sections_json         TEXT,                                    -- 六大章节结构与 AI 撰写指引 JSON
    default_daily_rate    NUMERIC(12,2) NOT NULL DEFAULT 1500.00,
    default_tax_rate      NUMERIC(5,2)  NOT NULL DEFAULT 6.00,
    default_payment_terms VARCHAR(500),
    default_notes_json    TEXT,                                    -- 预设补充注意事项 JSON
    prompt_rules          TEXT,                                    -- 编写口径与双版本内容深浅规范
    created_by            BIGINT REFERENCES sys_user(id),
    updated_by            BIGINT REFERENCES sys_user(id),
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_proposal_tpl_default ON crm_proposal_template(is_default DESC, updated_at DESC);

COMMENT ON TABLE crm_proposal_template IS '售前方案模板库：定义六大模块章节指引、PMP规范、客户交流版/内部交流版口径与默认报价/条款';

-- ========== 2. 方案表扩展（100% 向后兼容 V12 存量方案） ==========
ALTER TABLE crm_proposal ADD COLUMN IF NOT EXISTS template_id       BIGINT REFERENCES crm_proposal_template(id) ON DELETE SET NULL;
ALTER TABLE crm_proposal ADD COLUMN IF NOT EXISTS sections_json     TEXT;
ALTER TABLE crm_proposal ADD COLUMN IF NOT EXISTS ppt_outline_json  TEXT;
ALTER TABLE crm_proposal ADD COLUMN IF NOT EXISTS software_subtotal NUMERIC(16,2) NOT NULL DEFAULT 0.00;
ALTER TABLE crm_proposal ADD COLUMN IF NOT EXISTS hardware_subtotal NUMERIC(16,2) NOT NULL DEFAULT 0.00;
ALTER TABLE crm_proposal ADD COLUMN IF NOT EXISTS service_subtotal  NUMERIC(16,2) NOT NULL DEFAULT 0.00;

COMMENT ON COLUMN crm_proposal.sections_json     IS 'PMP 六大模块结构化正文 JSON（含客户交流版与内部交流版）';
COMMENT ON COLUMN crm_proposal.ppt_outline_json  IS '同步生成的 PPT 汇报演示稿分页大纲与演讲词 JSON';
COMMENT ON COLUMN crm_proposal.software_subtotal IS '软件定制开发收费小计';
COMMENT ON COLUMN crm_proposal.hardware_subtotal IS '硬件设备与外设集成收费小计';
COMMENT ON COLUMN crm_proposal.service_subtotal  IS '实施部署、培训与运维服务收费小计';

-- ========== 3. 内置默认模板（幂等写入） ==========
INSERT INTO crm_proposal_template (
    name, industry, description, is_default, pmp_enabled, company_intro,
    sections_json, default_daily_rate, default_tax_rate, default_payment_terms,
    default_notes_json, prompt_rules
)
SELECT
    'PMP 咨询式软硬件一体标准方案模板',
    '制造业 / MES / ERP / 工业信息化',
    '基于 PMP 项目管理体系规范的六大模块标准方案：先对齐经营战略与价值理解，突出关键痛点与分期经营产出，第五章自动输出「客户交流版」与「内部交流版」，第六章区分软件/硬件/服务报价并同步生成汇报 PPT。',
    TRUE,
    TRUE,
    '我们严格遵循 PMP 项目管理体系规范推进项目交付，通过清晰的范围基线、WBS 里程碑管理、干系人协同机制与阶段验收闭环，保障系统按期、高质量落地并产生持续经营回报。',
    '[
      {"key":"ch1_background","order":1,"title":"一、客户背景与行业背景","enabled":true,"guidance":"结合行业竞争态势、数字化趋势与客户企业发展阶段，建立高层共识，说明项目启动的必要性。"},
      {"key":"ch2_business_model","order":2,"title":"二、业务经营管理模型（现状与未来规划战略）","enabled":true,"guidance":"梳理客户当前经营运行模式与未来 1-3 年规划战略，紧扣「匹配未来目标」与「价值理解」，用经营语言而非纯技术术语阐述升级方向。"},
      {"key":"ch3_requirements","order":3,"title":"三、详细需求梳理和痛点（突出关键痛点）","enabled":true,"guidance":"按业务域系统归类全部开放需求，并重点标星提炼 3-6 个「关键痛点」，量化或具象描述对成本、效率、交期、质量或风控的影响。"},
      {"key":"ch4_roadmap","order":4,"title":"四、建设规划（分期建设、预算概算与持续经营产出）","enabled":true,"guidance":"站在决策层视角规划一期/二期/三期演进路径，明确各期建设重点、预算概算区间，并量化每期带来的持续经营产出（ROI/降本增效/管理抓手）。"},
      {"key":"ch5_solution","order":5,"title":"五、详细方案说明（开发规格说明书框架 · 软件/硬件）","enabled":true,"guidance":"双版本输出：客户交流版聚焦软硬件总体架构、业务流程闭环、核心功能模块清单、硬件选型与交付边界，不展开底层库表与算法实现细节；内部交流版完整展开技术架构、数据模型、接口契约、核心算法规则、硬件通信协议与 PMP WBS 工作包。"},
      {"key":"ch6_quote_time","order":6,"title":"六、报价与实施时间安排（含软硬件分列与注意事项）","enabled":true,"guidance":"落到本期签约范围，按问题点拆解收费项并明确区分「软件定制开发 / 硬件设备集成 / 实施培训服务」三大类；按 PMP 里程碑制定实施排期表，补全前置假设、客户配合、范围边界、验收付款与风险提示。"}
    ]',
    1500.00,
    6.00,
    '合同签订后 5 个工作日内支付 30% 启动款；核心模块上线试运行支付 40%；项目终验合格支付 30%。',
    '[
      {"id":"tpl-n1","category":"前置假设","title":"基础主数据与接口配合","content":"项目启动前，客户方需指定唯一项目接口人，并提供完整的物料/客户/工艺基础数据清单；涉及第三方系统对接的，由客户方协调原厂提供测试环境与接口文档。"},
      {"id":"tpl-n2","category":"客户配合","title":"阶段签字与关键用户参与","content":"遵循 PMP 阶段关口管理：需求蓝图、原型确认、UAT 验收等关键里程碑需在 3 个工作日内完成书面签字确认，避免后期范围蔓延。"},
      {"id":"tpl-n3","category":"范围边界","title":"本期范围与变更管理","content":"本报价仅覆盖第六章所列收费项及明确交付物；超出本期清单的新增功能或第三方未开放接口改造，将按 PMP 变更控制流程另行评估人日与费用。"},
      {"id":"tpl-n4","category":"硬件说明","title":"硬件质保与现场网络环境","content":"硬件设备报价含常规安装调试指导，不含车间强弱电布线及土建施工；硬件质保按设备原厂标准执行。"},
      {"id":"tpl-n5","category":"验收付款","title":"验收口径与免费运维期","content":"系统按第三章及第五章确认的验收口径完成试运行 15 天无阻断性故障即视为验收合格；终验后提供 6 个月免费 Bug 修复与远程技术支持。"}
    ]',
    '1. 全文遵循 PMP 项目管理规范（范围、进度、成本、质量、风险、干系人六大控制点）。\n2. 贯穿价值导向：持续经营进步、匹配未来目标、价值理解。\n3. 客户交流版聚焦业务架构、模块能力与交付边界，不展开具体数据库建表字段、核心算法公式或接口报文细则；技术实现细则仅写入内部交流版。\n4. 严禁在生成的任何标题、正文或 PPT 文案中出现任何内部策略性敏感字眼。\n5. 所有收费项必须标注归属类别（SOFTWARE / HARDWARE / SERVICE）并与客户关键痛点一一呼应。'
WHERE NOT EXISTS (SELECT 1 FROM crm_proposal_template WHERE name = 'PMP 咨询式软硬件一体标准方案模板');

INSERT INTO crm_proposal_template (
    name, industry, description, is_default, pmp_enabled, company_intro,
    sections_json, default_daily_rate, default_tax_rate, default_payment_terms,
    default_notes_json, prompt_rules
)
SELECT
    '轻量一期快速报价方案模板',
    '通用软件定制 / 快速试点一期',
    '适用于需求相对聚焦、决策链较短的快速试点项目：精炼背景与战略阐述，直击关键痛点、一期交付规格、软硬件分列报价与短周期落地排期。',
    FALSE,
    TRUE,
    '我们采用敏捷迭代结合 PMP 里程碑管控的方式，确保试点一期快速上线见效，为后续二期扩展夯实数据与流程基础。',
    '[
      {"key":"ch1_background","order":1,"title":"一、客户与业务背景","enabled":true,"guidance":"用精炼语言概括客户业务现状与本次试点目标。"},
      {"key":"ch2_business_model","order":2,"title":"二、现状与目标管理模型","enabled":true,"guidance":"对比现状流程瓶颈与一期上线后的目标闭环，突出见效快与平滑扩展能力。"},
      {"key":"ch3_requirements","order":3,"title":"三、本期核心痛点与需求清单","enabled":true,"guidance":"聚焦本期必做的关键痛点与高优先级开放需求，明确不做项。"},
      {"key":"ch4_roadmap","order":4,"title":"四、分期路线与持续经营收益","enabled":true,"guidance":"重点讲透一期快速回报（ROI），简要勾勒二期可选演进方向。"},
      {"key":"ch5_solution","order":5,"title":"五、软硬件解决方案框架","enabled":true,"guidance":"客户交流版简洁清晰、明确边界；内部交流版补齐开发架构、数据表、接口与 WBS。"},
      {"key":"ch6_quote_time","order":6,"title":"六、明细报价与落地排期","enabled":true,"guidance":"清晰列出软件/硬件/实施三类收费项与周级落地排期表。"}
    ]',
    1500.00,
    6.00,
    '合同签订支付 50% 启动款；验收上线支付 50% 尾款。',
    '[
      {"id":"tpl-q1","category":"范围边界","title":"快速试点边界","content":"本期聚焦核心主流程跑通，非核心报表与二期扩展功能可在试运行稳定后按需追加。"},
      {"id":"tpl-q2","category":"验收付款","title":"试运行与验收","content":"核心流程连续试运行 7 个工作日正常即可进入验收流程。"}
    ]',
    '语言务实紧凑，突出短周期上线与投入产出比；客户交流版聚焦业务与边界、内部交流版完整展开技术实现；软硬件分列报价，正文不出现内部敏感字眼。'
WHERE NOT EXISTS (SELECT 1 FROM crm_proposal_template WHERE name = '轻量一期快速报价方案模板');
