# CRM 内部系统

客户交付知识中枢：按客户隔离数据域，管理需求、合同、文档与交付基线。

## 当前状态

**P0 骨架已完成并部署到测试服务器。**

| 项 | 值 |
|---|---|
| 服务器 | 27.40.90.17（阿里云 ECS，Ubuntu 22.04.5） |
| 访问地址 | http://27.40.90.17:8092 |
| 端口 | nginx 8092 → 后端 127.0.0.1:8091（仅本机） |
| 数据库 | PostgreSQL 16.16（Docker 容器 `crm-pg`，127.0.0.1:5433） |
| 部署目录 | /opt/crm |
| systemd | `crm-backend.service`（enabled，开机自启） |

## 目录结构

```
crm-system/
├── backend/                    Spring Boot 3.5.3 + MyBatis-Plus + Flyway
│   ├── pom.xml
│   └── src/main/
│       ├── java/com/crm/
│       │   ├── common/         统一响应、异常处理
│       │   ├── security/       JWT、AuthUser（数据域）、CurrentUser 断言
│       │   ├── entity/         实体
│       │   ├── mapper/          MyBatis-Plus Mapper
│       │   ├── service/        业务层（含数据域过滤）
│       │   ├── controller/     REST 接口
│       │   ├── dto/            请求/响应对象
│       │   └── bootstrap/      管理员初始化
│       └── resources/
│           ├── application.yml
│           └── db/migration/V1__baseline.sql
├── frontend/                   Vue 3 + Element Plus + Vite
└── docs/
```

## 数据模型（V1）

| 表 | 用途 | 关键约束 |
|---|---|---|
| `sys_user` | 内部用户 | `role` = ADMIN / MEMBER |
| `crm_client` | 客户（数据域的根） | `code` 唯一，名称建 pg_trgm 索引 |
| `crm_client_grant` | 用户 ↔ 客户授权 | 数据域隔离的唯一权威来源 |
| `crm_project` | 项目（一个客户多期） | `client_id` 外键 |
| `crm_document` | 文档元数据（文件落磁盘） | `storage_path` 相对路径，正文建 trgm 索引 |

## 数据域隔离设计（核心安全约束）

```
AuthUser.scopeFilter():
  ADMIN  → null（不过滤，全部客户可见）
  MEMBER → Set<Long>（只含被授权的客户 id）
```

**所有查询必须经过 `scopeFilter()` 或 `CurrentUser.assertCanRead(clientId)`。**

- 列表查询：`qw.in("id", scope)`；scope 为空集直接返回空列表
- 详情/写入：`CurrentUser.assertCanRead(clientId)`，越权返回 403
- 越权与不存在统一返回 403，避免探测客户是否存在

## API

| 方法 | 路径 | 权限 |
|---|---|---|
| POST | /api/auth/login | 公开 |
| GET | /api/auth/me | 已登录 |
| GET | /api/health | 公开 |
| GET | /api/clients | 已登录（按数据域过滤） |
| GET | /api/clients/{id} | 数据域内 |
| POST | /api/clients | ADMIN |
| PUT | /api/clients/{id} | ADMIN |
| GET | /api/projects?clientId= | 数据域内 |
| POST | /api/projects | 数据域内 |
| GET | /api/users | ADMIN |
| POST | /api/users | ADMIN |
| PUT | /api/users/{id}/grants | ADMIN |

## 构建与部署

### 构建

```bash
cd ~/Projects/MA/crm-system/backend
export JAVA_HOME="$HOME/.local/jdk/jdk-17.0.21+9/Contents/Home"
export PATH="$JAVA_HOME/bin:$PATH"
~/.local/maven/bin/mvn -q -B package -DskipTests
```

产出 `target/crm-backend.jar`（约 32 MB）。

### 部署

```bash
scp -B target/crm-backend.jar root@27.40.90.17:/opt/crm/app/
ssh root@27.40.90.17 "systemctl restart crm-backend"
```

### 配置文件

`/opt/crm/config/crm.env`（权限 600，未进 git）：

```
CRM_DB_URL=jdbc:postgresql://127.0.0.1:5433/crm
CRM_DB_USER=crm
CRM_DB_PASSWORD=***
CRM_JWT_SECRET=***
CRM_ADMIN_USER=admin
CRM_ADMIN_PASSWORD=***
CRM_PORT=8092
CRM_STORAGE_ROOT=/opt/crm/storage
```

## JVM 参数（按 1.6G 内存机器调优）

```
-Xms64m -Xmx256m -XX:MaxMetaspaceSize=128m -XX:+UseSerialGC
```

实测 RSS ≈ 186 MB。

## 数据库备份

```
/opt/crm/backup.sh            pg_dump -Fc + gzip，保留 7 天
crontab: 15 3 * * *           每日 03:15
/opt/crm/logs/backup.log      执行日志
```

## 已验证（2026-11-20）

| 测试 | 结果 |
|---|---|
| 未登录访问 /api/clients | 403 拒绝 ✅ |
| 错误密码登录 | 401 + 统一提示 ✅ |
| 正确登录 | 返回 token + 角色 ✅ |
| 普通用户客户列表 | 只返回已授权客户 ✅ |
| 跨客户访问详情 | 403 ✅ |
| 跨客户建项目 | 403 ✅ |
| 跨客户查项目 | 403 ✅ |
| 非管理员建客户 | 403 ✅ |
| 非管理员查用户 | 403 ✅ |
| Flyway 迁移 | V1 成功应用 ✅ |


## 前端

| 项 | 值 |
|---|---|
| 技术栈 | Vue 3.5 + Element Plus 2.9 + Pinia + Vue Router + Vite 6 |
| 路由模式 | hash（`#/clients`），无需后端 SPA 回退 |
| 线上目录 | /var/www/crm/current（nginx root） |
| 开发代理 | vite `/api` → http://127.0.0.1:8092 |

### 页面

| 路由 | 页面 | 说明 |
|---|---|---|
| `#/login` | 登录 | 无 token 自动跳转 |
| `#/clients` | 客户列表 | 搜索、状态、点击进详情、管理员可新建 |
| `#/clients/:id` | 客户详情 | 左字段卡片 / 右项目表格（预留文档·需求·交付位） |
| `#/projects` | 项目列表 | 跨客户汇总 |
| `#/users` | 成员 | 仅管理员；建号、行内改授权客户 |

### 设计约定

- 配色：深蓝侧栏 `#12233d` + 浅灰底 `#f6f7f9` + 单一强调色 `#1f6feb`；无紫渐变、无装饰色块
- 状态标签自绘（不用 el-tag 浅色默认），保证对比度
- 表格行高 48px（列表）/ 56px（含控件行）
- 工具条：左侧筛选，右上新建（实心主色）
- 窄屏 <768px 侧栏收成图标条

### 构建与发布

```bash
cd ~/Projects/MA/crm-system/frontend
export PATH="$HOME/.local/node/bin:$PATH"
npm install && npm run build

tar czf - dist | ssh root@27.40.90.17 \
  'rm -rf /var/www/crm/current/* && tar xzf - -C /var/www/crm/current --strip-components=1 && chown -R www-data:www-data /var/www/crm'
```

## nginx 配置（/etc/nginx/sites-available/crm）

```nginx
server {
    listen 8092;
    root /var/www/crm/current;
    client_max_body_size 200m;
    location / { try_files $uri $uri/ /index.html; }
    location /assets/ { expires 30d; add_header Cache-Control "public, immutable"; }
    location /api/ {
        proxy_pass http://127.0.0.1:8091;
        proxy_set_header Host $http_host;   # 必须带端口，否则后端判 Origin 跨域 → 403
        proxy_read_timeout 120s;
    }
}
```

## 已知问题 / 待办

- [ ] **未登录返回 403 而非 401**：Spring Security 默认行为，语义上应改为 401
- [x] 前端已建（登录/客户列表/客户详情/项目/成员）
- [ ] 文档上传/下载接口未实现
- [ ] 需求条目化（P1）
- [ ] 中文全文检索（P1）
- [x] nginx 反代 8092 已配置

## 2026-11-24 新增：AI 知识中枢

| 能力 | 入口 | 说明 |
|---|---|---|
| 客户画像 | 客户详情「画像」 | 结构化字段 + 版本化；AI 生成草稿，人工确认后保存 |
| 需求补全 | 客户详情「需求」 | 结构化条目；AI 从需求书正文抽取候选，勾选后入库 |
| **AI 需求导入** | 客户详情「需求」 | 零散调研记录整段粘进去（或读 .txt/.md），AI 拆成候选、默认全选、逐条可改，勾选后批量入库 |
| 公共代码库 | 侧栏「代码库」 | 圈定目录/文件扫描亮点，人工挑选入库；客户名自动脱敏 |
| 演示附件 | 条目详情 | 图片/视频上传 + 自动截图（本机 ego lite 无头模式） |
| **Agent 开发资料** | 代码库「导出 Agent 资料」/ 条目详情「给 Agent 用」 | 把条目转成 `skills/<name>/SKILL.md` 结构：何时用、硬规则、缺什么、可复制实现、反向用例；可下载 zip 或一键落盘到 `~/.dsh/skills` |

Agent 资料生成是确定性的（不调模型）：同一份库导出两次逐字节相同，才能 review、才能写单测锁死。生成器会点名片段里「被引用但没有赋值」的常量、按约束关键词反推反向用例（签名→篡改、过期→改大过期时间沿用原签名…），并在找不到本项目标识符时不硬凑 `rg` 命令。

数据表与接口见 `~/crm-home/docs/DEPLOY.md` 的「AI 知识中枢」与「Agent 开发资料」两节。

## 账号与改密（2026-11-25 起）

- **不再强制首次登录改密**：建号时设的密码就是可用密码；管理员重置后的新密码同样直接可用。`must_change_password` 一律置 `false`（V11 迁移已清历史值），登录/守卫里也没有强制跳转了
- 自助改密仍在：右上角头像菜单 →「修改密码」（`#/change-password`），旧密码校验 + 新密码 ≥8 位
- 旧密码输错返回 **400**（不是 401），避免被前端拦截器判成「登录过期」把人踢回登录页

## 踩过的坑

1. **record 组件不能与静态工厂同名**：`ApiResponse(boolean ok, ...)` + `static ok()` 编译失败，组件改名为 `success`
2. **首次登录前必须先有管理员**：`AdminInitializer` 需 `CRM_ADMIN_PASSWORD` 环境变量，缺失时跳过初始化并告警
3. **PostgreSQL `text` 不能带长度**：`body text VARCHAR(200)` 语法错误
4. **启动时 Spring Security 生成随机密码**：日志里的 `Using generated security password` 是默认 in-memory 用户，不影响 JWT 登录
5. **未绑定的 ref 会静默失败**（2026-11-25）：改密页写了 `formRef.value.validate()`，但模板既没有 `el-form` 也没有 `ref="formRef"`，`null.validate()` 抛的 TypeError 被 `catch { return }` 吞掉——点「确认修改」零请求、零提示。教训：`catch` 里不许无声 return，校验不通过必须有可见提示
6. **别在 DTO 里写死字段**：`/api/auth/me` 曾把 `mustChangePassword` 写死 `false`、`UserService.create` 返回的 `UserView` 也写死 `true`，两边都与库里的真实值不符（后者害我以为改动没生效）。该功能已于 2026-11-25 取消，但「返回值里写死一个字段」这类坑要记住：DTO 一律从实体取值
7. **401 不等于「业务校验失败」**：旧密码输错原本返回 401，前端拦截器据此判定登录过期并把人踢回登录页。业务校验失败一律 400

## 2026-12-18 ~ 12-30 新增：动态模型配置、备忘录、需求收集与 PMP 六大模块方案（V12–V15）

| 能力 | 入口 | 说明 |
|---|---|---|
| **AI 模型动态配置（V12）** | 侧栏「模型配置」（`#/ai-config`，仅管理员） | 页面维护多套 OpenAI 兼容模型（阿里云百炼 / OpenCode Go / DeepSeek / OpenAI / Kimi / 智谱 / 自定义），支持一键测试连接、拉取模型列表、AES-GCM 加密落库与随时切换当前启用模型 |
| **客户备忘录 & 微信聊天资料（V13）** | 客户详情「备忘录」Tab / 「资料库」选「微信聊天」 | 备忘录支持置顶、搜索与 600ms 自动保存；资料库支持微信聊天记录 HTML/文本自动转码提取正文，并自动纳入 AI 客户画像与客户全景分析上下文 |
| **问题与需求收集（V14）** | 侧栏「需求收集」（`#/intake`） | 销售上传沟通文本/文档（支持 `.txt/.md/.csv/.docx` 自动提取正文）、语音补充（麦克风实时转文字、录音上传转写、上传音频文件转写）与文字补充；大模型提炼问题点并按业务分类拆解为候选，确认后归类写入客户开放需求 |
| **AI 提问深化修正（V14）** | 开放需求池 / 客户详情「需求」Tab 点击任意条目 | 人工修正表单 + AI 盲区诊断与澄清提问（含快捷选项与语音回答）→ 预览深化修订稿 → 一键应用并沉淀多轮问答历史 |
| **方案模板管理（V15）** | 需求收集页 / 方案工作台「方案模板管理」 | 维护多套行业/产品线模板（内置 2 套 PMP 模板），配置六大模块章节标题与 AI 指引、PMP 规范开关、默认人日单价/税率/付款节奏、双版本编写口径与预设注意事项 |
| **PMP 六大模块双版本方案 & PPT（V15）** | 侧栏「需求收集」第 ③ 步 | 按模板生成一～六章咨询式方案（详见 `docs/proposal-framework.md`）：同步输出**客户交流版**、**内部交流版（含完整技术架构/库表/算法/接口/WBS）**与 **PPT 汇报演示稿（16:9 实时预览 + 演讲词 + 纯 JDK `.pptx` 下载）**；第六章收费项区分**软件定制开发 / 硬件设备集成 / 实施部署服务**三大类并支持逐项调价、多版本存档、双版本 PDF/Word/MD 导出及一键生成合同草稿写入 `crm_contract` |

### 线上实际部署说明（27.40.90.17）

- 运行目录：`/data2/demo/crm/`（`mesdev` 用户级 systemd：`crm-backend.service` 监听 `8123`，`crm-web.service` 通过 `serve-crm.mjs` 监听 `8124` 托管 `/data2/demo/crm/web`，`crm-tunnel.service` 提供 Cloudflare Tunnel 外网入口）
- 配置文件：`/data2/demo/crm/crm.env`；前端静态目录 `/data2/demo/crm/web/` 内含独立子目录 `chat/` 与 `wallpapers/`，发布前端时需保留这两个子目录。

### 语音文件转写配置（可选）

后端 `/api/intake/transcribe` 走 OpenAI 兼容 `/audio/transcriptions` 协议；未单独配置时自动复用当前生效模型配置，如需指定独立语音转写服务（如 Whisper / SenseVoice 兼容网关），可在 `/data2/demo/crm/crm.env` 追加：

```bash
CRM_AI_ASR_BASE_URL=https://your-asr-endpoint/v1
CRM_AI_ASR_API_KEY=***
CRM_AI_ASR_MODEL=whisper-1
```

> 注：浏览器直接调用麦克风实时听写与录音需要 HTTPS 或 `localhost`；通过纯 HTTP 访问时，可直接使用「上传录音文件」功能上传手机/电脑录音转写（若通过 Cloudflare Tunnel HTTPS 访问，浏览器实时听写与录音均可直接启用）。