-- 客户备忘录（参考 macOS 备忘录：置顶 + 自动保存）
CREATE TABLE crm_client_note (
    id         BIGSERIAL PRIMARY KEY,
    client_id  BIGINT       NOT NULL REFERENCES crm_client(id) ON DELETE CASCADE,
    title      VARCHAR(200) NOT NULL DEFAULT '',
    content    TEXT         NOT NULL DEFAULT '',
    pinned     BOOLEAN      NOT NULL DEFAULT FALSE,
    created_by BIGINT REFERENCES sys_user(id) ON DELETE SET NULL,
    updated_by BIGINT REFERENCES sys_user(id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_client_note_client ON crm_client_note(client_id, pinned DESC, updated_at DESC);
COMMENT ON TABLE crm_client_note IS '客户备忘录；AI 生成画像时会作为依据';
COMMENT ON COLUMN crm_document.category IS 'REQUIREMENT/CONTRACT/DESIGN/ACCEPTANCE/WECHAT/OTHER';
