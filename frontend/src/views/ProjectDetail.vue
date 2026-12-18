<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { projectApi, clientApi, repoApi, documentApi, agentApi } from '@/api'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const projectId = computed(() => Number(route.params.id))
const project = ref(null)
const client = ref(null)
const stats = ref({})
const loading = ref(true)
const activeTab = ref('overview')

const repos = ref([])
const documents = ref([])

const DOC_CATEGORIES = [
  { value: 'REQUIREMENT', label: '需求书' },
  { value: 'CONTRACT', label: '合同' },
  { value: 'DESIGN', label: '设计' },
  { value: 'CODE', label: '代码包' },
  { value: 'ACCEPTANCE', label: '验收' },
  { value: 'OTHER', label: '其他' }
]

async function load() {
  loading.value = true
  try {
    const p = await projectApi.get(projectId.value)
    project.value = p
    const fail = (label) => (e) => { console.error('[load]', label, e.message); ElMessage.warning(label + ' 加载失败：' + e.message); return null }
    const [c, s, rp, dc] = await Promise.all([
      clientApi.get(p.clientId).catch(fail('客户')),
      projectApi.stats(projectId.value).catch(fail('统计')),
      repoApi.list(p.clientId).catch(fail('代码库')),
      documentApi.byProject(projectId.value).catch(fail('资料'))
    ])
    client.value = c
    stats.value = s || {}
    const pid = projectId.value
    // 代码库按项目过滤（后端按客户返回，项目维度在前端筛）
    repos.value = (rp || []).filter(r => r.projectId === pid)
    documents.value = dc || []
  } catch (e) {
    ElMessage.error(e.message)
    if (/无权|不存在/.test(e.message)) router.replace('/projects')
  } finally {
    loading.value = false
  }
}

// ===== 进度 =====
const progressEditing = ref(false)
const progressValue = ref(0)

function startProgress() {
  progressValue.value = project.value.progress || 0
  progressEditing.value = true
}

async function saveProgress() {
  try {
    const p = await projectApi.progress(projectId.value, progressValue.value)
    project.value = p
    progressEditing.value = false
    ElMessage.success('进度已更新')
  } catch (e) {
    ElMessage.error(e.message)
  }
}

// ===== 文档上传 =====
const uploading = ref(false)
const uploadCategory = ref('REQUIREMENT')
const uploadTitle = ref('')

async function onFileChange(uploadFile) {
  const fd = new FormData()
  fd.append('file', uploadFile.raw)
  fd.append('clientId', String(project.value.clientId))
  fd.append('projectId', String(projectId.value))
  fd.append('category', uploadCategory.value)
  if (uploadTitle.value.trim()) fd.append('title', uploadTitle.value.trim())
  uploading.value = true
  try {
    await documentApi.upload(fd)
    ElMessage.success('上传成功')
    uploadTitle.value = ''
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    uploading.value = false
  }
}

function download(doc) {
  window.open(documentApi.downloadUrl(doc.id), '_blank')
}

async function removeDoc(doc) {
  try {
    await documentApi.remove(doc.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  }
}

// ===== 代码仓库挂载 =====
const repoDialog = ref(false)
const repoForm = ref({})

function openRepo(row) {
  repoForm.value = row ? { ...row } : {
    clientId: project.value.clientId,
    projectId: projectId.value,
    name: '', repoUrl: '', techStack: '', defaultBranch: 'main', provider: 'GITEA'
  }
  repoDialog.value = true
}

async function saveRepo() {
  if (!repoForm.value.name?.trim()) { ElMessage.warning('请填写仓库名称'); return }
  try {
    if (repoForm.value.id) await repoApi.update(repoForm.value.id, repoForm.value)
    else await repoApi.create(repoForm.value)
    ElMessage.success('已保存')
    repoDialog.value = false
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  }
}

// ===== AI =====
const aiQuestion = ref('')
const aiAnswer = ref('')
const aiBusy = ref(false)
const aiHistory = ref([])

async function askAi() {
  const q = aiQuestion.value.trim()
  if (!q) return
  aiBusy.value = true
  aiAnswer.value = ''
  try {
    const r = await agentApi.chat(project.value.clientId, q, aiHistory.value)
    aiAnswer.value = r.text
    aiHistory.value.push({ role: 'user', content: q }, { role: 'assistant', content: r.text })
    aiQuestion.value = ''
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    aiBusy.value = false
  }
}

// ===== 展示辅助 =====
const statusText = (s) => ({ ACTIVE: '进行中', PAUSED: '暂停', ARCHIVED: '已归档' }[s] || s)
const catText = (c) => DOC_CATEGORIES.find(x => x.value === c)?.label || c

function fmtDate(v) {
  if (!v) return '—'
  const d = new Date(v)
  if (Number.isNaN(d.getTime())) return '—'
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}

function fmtSize(b) {
  if (!b) return '—'
  if (b < 1024) return b + ' B'
  if (b < 1024 * 1024) return (b / 1024).toFixed(1) + ' KB'
  return (b / 1024 / 1024).toFixed(1) + ' MB'
}

function fmtAmount(v) {
  if (v == null) return '—'
  return Number(v).toLocaleString('zh-CN', { maximumFractionDigits: 2 })
}

onMounted(load)
</script>

<template>
  <div v-loading="loading" class="detail">
    <template v-if="project">
      <header class="head">
        <div class="head-left">
          <div class="icon"><el-icon><FolderOpened /></el-icon></div>
          <div>
            <div class="head-title">
              <h2>{{ project.name }}</h2>
              <span class="status" :class="'status-' + project.status.toLowerCase()">{{ statusText(project.status) }}</span>
            </div>
            <p class="head-meta">
              <span>{{ client?.name || '未知客户' }}</span>
              <template v-if="project.phase"><span class="dot">·</span><span>{{ project.phase }}</span></template>
              <template v-if="project.goLiveDate"><span class="dot">·</span><span class="num">计划上线 {{ fmtDate(project.goLiveDate) }}</span></template>
            </p>
          </div>
        </div>
        <div class="head-acts">
          <el-button @click="router.push('/projects')"><el-icon><ArrowLeft /></el-icon> 返回</el-button>
        </div>
      </header>

      <!-- 进度条 -->
      <section class="card progress-card">
        <div class="progress-head">
          <span class="label">项目进度</span>
          <div class="progress-actions">
            <template v-if="!progressEditing">
              <span class="value num">{{ project.progress || 0 }}%</span>
              <el-button text size="small" @click="startProgress">调整</el-button>
            </template>
            <template v-else>
              <el-slider v-model="progressValue" :min="0" :max="100" :step="5" style="width:180px" />
              <el-button size="small" type="primary" @click="saveProgress">保存</el-button>
              <el-button size="small" @click="progressEditing = false">取消</el-button>
            </template>
          </div>
        </div>
        <div class="progress-bar">
          <div class="progress-fill" :style="{ width: (project.progress || 0) + '%' }" />
        </div>
      </section>

      <!-- 指标 -->
      <div class="stats">
        <div class="stat"><span class="stat-label">资料</span><span class="stat-value num">{{ documents.length }}</span></div>
        <div class="stat"><span class="stat-label">代码库</span><span class="stat-value num">{{ repos.length }}</span></div>
        <div class="stat"><span class="stat-label">存储占用</span><span class="stat-value num">{{ fmtSize(stats.storage_bytes) }}</span></div>
        <div class="stat"><span class="stat-label">预算</span><span class="stat-value num">{{ fmtAmount(project.budget) }}</span></div>
      </div>

      <el-tabs v-model="activeTab" class="tabs">
        <el-tab-pane label="概览" name="overview">
          <div class="two-col">
            <section class="card">
              <h3 class="card-title">项目信息</h3>
              <dl class="kv">
                <dt>所属客户</dt><dd>{{ client?.name || '—' }}</dd>
                <dt>阶段</dt><dd>{{ project.phase || '—' }}</dd>
                <dt>状态</dt><dd>{{ statusText(project.status) }}</dd>
                <dt>开始日期</dt><dd class="num">{{ fmtDate(project.startDate) }}</dd>
                <dt>计划上线</dt><dd class="num">{{ fmtDate(project.goLiveDate) }}</dd>
                <dt>实际完成</dt><dd class="num">{{ fmtDate(project.actualEndDate) }}</dd>
                <dt>预算</dt><dd class="num">{{ fmtAmount(project.budget) }}</dd>
              </dl>
            </section>
            <section class="card">
              <h3 class="card-title">资料与代码</h3>
              <dl class="kv">
                <dt>资料</dt><dd>{{ documents.length }} 份（需求书 / 合同 / 设计 / 验收都在「资料」页）</dd>
                <dt>代码库</dt><dd>{{ repos.length }} 个</dd>
              </dl>
            </section>
          </div>
          <section class="card mt">
            <h3 class="card-title">备注</h3>
            <p class="remark">{{ project.remark || '暂无备注' }}</p>
          </section>
        </el-tab-pane>

        <el-tab-pane :label="`资料 ${documents.length}`" name="documents">
          <div class="panel-bar">
            <div class="upload-group">
              <el-select v-model="uploadCategory" size="small" style="width:110px">
                <el-option v-for="c in DOC_CATEGORIES" :key="c.value" :label="c.label" :value="c.value" />
              </el-select>
              <el-input v-model="uploadTitle" size="small" placeholder="标题（可留空，默认用文件名）" style="width:260px" />
              <el-upload :show-file-list="false" :auto-upload="false" :on-change="onFileChange" :disabled="uploading">
                <el-button type="primary" :loading="uploading"><el-icon><Upload /></el-icon> 上传</el-button>
              </el-upload>
            </div>
            <span class="chip">共 {{ documents.length }} 份</span>
          </div>

          <section class="card">
            <el-table v-if="documents.length" :data="documents" :row-style="{ height: '52px' }">
              <el-table-column label="文件名" min-width="240">
                <template #default="{ row }">
                  <div class="doc-cell">
                    <el-icon class="doc-icon"><Document /></el-icon>
                    <span class="strong">{{ row.title }}</span>
                  </div>
                </template>
              </el-table-column>
              <el-table-column label="分类" width="90">
                <template #default="{ row }"><span class="dim">{{ catText(row.category) }}</span></template>
              </el-table-column>
              <el-table-column label="大小" width="100" align="right">
                <template #default="{ row }"><span class="num dim">{{ fmtSize(row.sizeBytes) }}</span></template>
              </el-table-column>
              <el-table-column label="上传" width="110">
                <template #default="{ row }"><span class="num dim">{{ fmtDate(row.createdAt) }}</span></template>
              </el-table-column>
              <el-table-column label="操作" width="180" align="right">
                <template #default="{ row }">
                  <el-button text size="small" @click="openPreview(row)">预览</el-button>
                  <el-button text size="small" @click="download(row)">下载</el-button>
                  <el-button text size="small" type="danger" @click="removeDoc(row)">删除</el-button>
                </template>
              </el-table-column>
            </el-table>
            <el-empty v-else description="还没有上传资料" :image-size="70" />
          </section>
        </el-tab-pane>

        <el-tab-pane :label="`代码 ${repos.length}`" name="repos">
          <div class="panel-bar">
            <span class="chip">仓库 {{ repos.length }}</span>
            <el-button type="primary" @click="openRepo(null)"><el-icon><Plus /></el-icon> 挂载代码仓库</el-button>
          </div>
          <section v-if="repos.length" class="repo-grid">
            <article v-for="r in repos" :key="r.id" class="card repo-card">
              <div class="repo-head">
                <el-icon class="repo-icon"><FolderOpened /></el-icon>
                <span class="repo-name">{{ r.name }}</span>
                <el-button text size="small" @click="openRepo(r)">编辑</el-button>
              </div>
              <dl class="kv small">
                <dt>技术栈</dt><dd>{{ r.techStack || '—' }}</dd>
                <dt>分支</dt><dd class="mono">{{ r.defaultBranch || 'main' }}</dd>
                <dt>地址</dt>
                <dd class="ellipsis">
                  <a v-if="r.repoUrl" :href="r.repoUrl" target="_blank" rel="noopener">{{ r.repoUrl }}</a>
                  <span v-else>—</span>
                </dd>
              </dl>
            </article>
          </section>
          <el-empty v-else description="这个项目还没有挂载代码仓库" :image-size="70">
            <el-button type="primary" @click="openRepo(null)">挂载仓库</el-button>
          </el-empty>
        </el-tab-pane>

        <el-tab-pane label="AI 对话" name="ai">
          <section class="card ai-card">
            <div class="ai-bar">
              <span class="chip hint">问的是「{{ client?.name }}」的数据，模型是 qwen-plus</span>
            </div>
            <div class="ai-thread">
              <div v-if="!aiHistory.length && !aiAnswer" class="ai-empty">
                <el-icon><MagicStick /></el-icon>
                <p>可以问：这个项目有哪些资料？代码在哪个仓库？</p>
              </div>
              <div v-for="(m, i) in aiHistory" :key="i" class="ai-msg" :class="'ai-' + m.role">
                <span class="ai-role">{{ m.role === 'user' ? '你' : 'AI' }}</span>
                <pre class="ai-text">{{ m.content }}</pre>
              </div>
              <div v-if="aiBusy" class="ai-msg ai-assistant">
                <span class="ai-role">AI</span>
                <pre class="ai-text">正在查询…</pre>
              </div>
            </div>
            <div class="ai-input">
              <el-input
                v-model="aiQuestion"
                type="textarea"
                :rows="2"
                placeholder="输入问题，回车发送"
                @keyup.enter.exact.prevent="askAi"
              />
              <el-button type="primary" :loading="aiBusy" @click="askAi">发送</el-button>
            </div>
          </section>
        </el-tab-pane>
      </el-tabs>
    </template>

    <!-- 文件预览 -->
    <el-dialog
      v-model="previewDialog"
      :title="previewDoc?.title || '预览'"
      width="90%"
      top="4vh"
      destroy-on-close
      @closed="cleanupPreview"
    >
      <div class="preview-body">
        <div v-if="previewLoading" class="preview-loading">
          <el-icon class="is-loading"><Loading /></el-icon><span>加载中…</span>
        </div>
        <el-empty v-else-if="previewError" :description="previewError" :image-size="70">
          <el-button type="primary" @click="previewDoc && download(previewDoc)">下载到本地查看</el-button>
        </el-empty>
        <iframe v-else-if="previewKind === 'pdf'" :src="previewUrl" class="preview-frame" title="PDF 预览" />
        <img v-else-if="previewKind === 'image'" :src="previewUrl" class="preview-image" alt="图片预览" />
        <pre v-else-if="previewKind === 'text'" class="preview-text">{{ previewText }}</pre>
        <el-empty v-else description="这种格式不支持在线预览" :image-size="70">
          <el-button type="primary" @click="previewDoc && download(previewDoc)">下载到本地查看</el-button>
        </el-empty>
      </div>
      <template #footer>
        <span class="preview-meta">{{ previewDoc?.originalName }} · {{ fmtSize(previewDoc?.sizeBytes) }}</span>
        <el-button @click="previewDialog = false">关闭</el-button>
        <el-button type="primary" @click="previewDoc && download(previewDoc)">下载</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="repoDialog" :title="repoForm.id ? '编辑仓库' : '挂载代码仓库'" width="560px" :close-on-click-modal="false">
      <el-form :model="repoForm" label-width="96px">
        <el-form-item label="仓库名称" required><el-input v-model="repoForm.name" placeholder="mes-core" /></el-form-item>
        <el-form-item label="仓库地址"><el-input v-model="repoForm.repoUrl" placeholder="https://git.example.com/team/mes-core" /></el-form-item>
        <el-form-item label="技术栈"><el-input v-model="repoForm.techStack" placeholder="Vue3 + Spring Boot + PostgreSQL" /></el-form-item>
        <el-form-item label="默认分支"><el-input v-model="repoForm.defaultBranch" placeholder="main" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="repoDialog = false">取消</el-button>
        <el-button type="primary" @click="saveRepo">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.detail { display: flex; flex-direction: column; gap: 16px; }

.head {
  display: flex; align-items: flex-start; justify-content: space-between; gap: 16px;
  background: var(--ant-bg-container);
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  padding: 16px;
}
.head-left { display: flex; align-items: center; gap: 12px; }
.icon {
  width: 44px; height: 44px; flex: 0 0 44px;
  border-radius: var(--radius);
  background: var(--ant-primary-bg); color: var(--ant-primary);
  font-size: 20px; display: grid; place-items: center;
}
.head-title { display: flex; align-items: center; gap: 10px; }
.head-title h2 { margin: 0; font-size: 18px; font-weight: 600; line-height: 26px; }
.head-meta {
  margin: 4px 0 0; font-size: 12px; color: var(--ant-text-tertiary);
  display: flex; align-items: center; gap: 6px; flex-wrap: wrap;
}
.dot { color: var(--ant-border); }

.status {
  font-size: 12px; line-height: 20px; padding: 0 8px;
  border-radius: var(--radius-sm); border: 1px solid transparent; font-weight: 500;
}
.status-active { color: #237804; background: var(--ant-success-bg); border-color: var(--ant-success-border); }
.status-paused { color: #ad6800; background: var(--ant-warning-bg); border-color: var(--ant-warning-border); }
.status-archived { color: var(--ant-text-secondary); background: var(--ant-bg-layout); border-color: var(--ant-border-secondary); }

.card {
  background: var(--ant-bg-container);
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  padding: 16px;
}
.card-title { margin: 0 0 12px; font-size: 14px; font-weight: 600; }

.progress-card { padding: 14px 16px; }
.progress-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 10px; }
.progress-head .label { font-size: 13px; color: var(--ant-text-secondary); }
.progress-actions { display: flex; align-items: center; gap: 10px; }
.progress-actions .value { font-size: 15px; font-weight: 600; }
.progress-bar { height: 8px; border-radius: 4px; background: var(--ant-bg-layout); overflow: hidden; }
.progress-fill { height: 100%; background: var(--ant-primary); transition: width 0.2s ease; }

.stats {
  display: grid; grid-template-columns: repeat(6, 1fr); gap: 1px;
  background: var(--ant-border-secondary);
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius); overflow: hidden;
}
.stat { background: var(--ant-bg-container); padding: 12px 16px; display: flex; flex-direction: column; gap: 2px; }
.stat-label { font-size: 12px; color: var(--ant-text-tertiary); }
.stat-value { font-size: 20px; font-weight: 600; line-height: 28px; }

.two-col { display: grid; grid-template-columns: 320px minmax(0, 1fr); gap: 16px; }
.mt { margin-top: 16px; }

.kv {
  margin: 0; display: grid; grid-template-columns: 84px minmax(0, 1fr);
  row-gap: 10px; column-gap: 12px; font-size: 13px;
}
.kv.small { font-size: 12.5px; row-gap: 8px; grid-template-columns: 64px minmax(0, 1fr); }
.kv dt { color: var(--ant-text-tertiary); }
.kv dd { margin: 0; word-break: break-word; }

.remark { margin: 0; font-size: 13px; color: var(--ant-text-secondary); line-height: 22px; white-space: pre-wrap; }
.empty-hint { margin: 0; font-size: 13px; color: var(--ant-text-tertiary); }

.panel-bar { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 12px; flex-wrap: wrap; }
.upload-group { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.chip {
  font-size: 12px; line-height: 22px; padding: 0 10px; border-radius: var(--radius-sm);
  background: var(--ant-bg-container); border: 1px solid var(--ant-border-secondary);
  color: var(--ant-text-secondary);
}
.chip.hint { color: var(--ant-text-tertiary); }

.doc-cell { display: flex; align-items: center; gap: 8px; }
.doc-icon { color: var(--ant-text-tertiary); }
.strong { font-weight: 500; }
.dim { color: var(--ant-text-secondary); }

.repo-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(300px, 1fr)); gap: 16px; }
.repo-card { display: flex; flex-direction: column; gap: 10px; }
.repo-head { display: flex; align-items: center; gap: 8px; }
.repo-icon { color: var(--ant-primary); font-size: 16px; }
.repo-name { flex: 1; font-weight: 600; font-size: 14px; }
.ellipsis { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ellipsis a { color: var(--ant-primary); }

.ai-card { padding: 0; overflow: hidden; }
.ai-bar { padding: 10px 16px; border-bottom: 1px solid var(--ant-border-secondary); }
.ai-thread { padding: 16px; min-height: 260px; max-height: 460px; overflow-y: auto; display: flex; flex-direction: column; gap: 12px; }
.ai-empty { display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 8px; color: var(--ant-text-tertiary); font-size: 13px; min-height: 200px; }
.ai-empty .el-icon { font-size: 26px; }
.ai-msg { display: flex; gap: 10px; align-items: flex-start; }
.ai-role {
  flex: 0 0 32px; font-size: 12px; line-height: 22px; text-align: center;
  border-radius: var(--radius-sm); background: var(--ant-bg-layout); color: var(--ant-text-tertiary);
}
.ai-user .ai-role { background: var(--ant-primary-bg); color: var(--ant-primary); }
.ai-text {
  margin: 0; flex: 1; font-family: inherit; font-size: 13px; line-height: 22px;
  white-space: pre-wrap; word-break: break-word;
}
.ai-user .ai-text { color: var(--ant-text-secondary); }
.ai-input { display: flex; gap: 8px; align-items: flex-end; padding: 12px 16px; border-top: 1px solid var(--ant-border-secondary); }

@media (max-width: 900px) {
  .two-col { grid-template-columns: 1fr; }
  .stats { grid-template-columns: repeat(3, 1fr); }
}
@media (max-width: 560px) {
  .stats { grid-template-columns: repeat(2, 1fr); }
}

/* ===== 文件预览 ===== */
.preview-body {
  height: 76vh;
  min-height: 420px;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--ant-bg-layout);
  border-radius: var(--radius);
  overflow: hidden;
}
.preview-frame { width: 100%; height: 100%; border: 0; background: #fff; }
.preview-image { max-width: 100%; max-height: 100%; object-fit: contain; display: block; }
.preview-text {
  width: 100%;
  height: 100%;
  margin: 0;
  padding: 16px 20px;
  overflow: auto;
  background: #fff;
  font-family: ui-monospace, SFMono-Regular, "SF Mono", Menlo, monospace;
  font-size: 12.5px;
  line-height: 21px;
  color: var(--ant-text);
  white-space: pre-wrap;
  word-break: break-word;
}
.preview-loading {
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--ant-text-secondary);
  font-size: 13px;
}
.preview-meta {
  float: left;
  font-size: 12px;
  color: var(--ant-text-tertiary);
  line-height: 32px;
}
</style>
