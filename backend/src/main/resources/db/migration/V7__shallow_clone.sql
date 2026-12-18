-- V7: 浅克隆
-- 大仓库全量镜像在慢线路上不可行（实测 YINJIA 历史库 866MB，直连约 65KB/s）。
-- 浅克隆只取默认分支最新一次提交的树，体积≈源码快照，定时拉取也能跑。
ALTER TABLE crm_repo ADD COLUMN IF NOT EXISTS shallow_clone BOOLEAN NOT NULL DEFAULT FALSE;
COMMENT ON COLUMN crm_repo.shallow_clone IS 'true=只拉默认分支最新快照（--depth=1），不保留历史';
