-- V4: 完整成员管理 + 登录安全

ALTER TABLE sys_user ADD COLUMN IF NOT EXISTS must_change_password BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE sys_user ADD COLUMN IF NOT EXISTS last_login_at TIMESTAMPTZ;
ALTER TABLE sys_user ADD COLUMN IF NOT EXISTS failed_attempts INT NOT NULL DEFAULT 0;
ALTER TABLE sys_user ADD COLUMN IF NOT EXISTS locked_until TIMESTAMPTZ;
ALTER TABLE sys_user ADD COLUMN IF NOT EXISTS password_changed_at TIMESTAMPTZ;

COMMENT ON COLUMN sys_user.must_change_password IS '下次登录必须改密码（新建账号/管理员重置后置 true）';
COMMENT ON COLUMN sys_user.failed_attempts     IS '连续登录失败次数，成功登录清零';
COMMENT ON COLUMN sys_user.locked_until        IS '锁定到期时间，NULL 表示未锁定';

CREATE TABLE IF NOT EXISTS sys_login_audit (
    id          BIGSERIAL PRIMARY KEY,
    username    VARCHAR(64)  NOT NULL,
    success     BOOLEAN      NOT NULL,
    reason      VARCHAR(64),
    ip          VARCHAR(64),
    user_agent  VARCHAR(300),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_login_audit_username ON sys_login_audit(username, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_login_audit_created  ON sys_login_audit(created_at DESC);

COMMENT ON TABLE sys_login_audit IS '登录审计：成功与失败都记录，用于排查与取证';

CREATE OR REPLACE VIEW v_active_admin_count AS
SELECT count(*) AS n FROM sys_user WHERE role = 'ADMIN' AND enabled = TRUE;
