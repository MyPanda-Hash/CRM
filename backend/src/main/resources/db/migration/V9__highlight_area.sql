-- V9: 公共代码库增加「区域」分类（前端 / 后端 / 其他）
-- 已有条目默认算后端；前端条目由 language 自动推断或显式指定。
ALTER TABLE crm_code_highlight ADD COLUMN IF NOT EXISTS area VARCHAR(16) NOT NULL DEFAULT 'BACKEND';
CREATE INDEX IF NOT EXISTS idx_highlight_area ON crm_code_highlight(area);
