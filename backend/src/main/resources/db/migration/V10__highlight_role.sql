-- V10: 公共代码库条目补充「在系统中承担什么职责」，用于入库后的说明与评审依据
ALTER TABLE crm_code_highlight ADD COLUMN IF NOT EXISTS role TEXT;
