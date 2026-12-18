-- V11: 取消「首次登录必须改密码」限制。
-- 建号/重置时设的密码即最终密码；历史遗留的标记一并清掉，否则老账号仍会被拦在改密页。
UPDATE sys_user SET must_change_password = false WHERE must_change_password IS TRUE;
