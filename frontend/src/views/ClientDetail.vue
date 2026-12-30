<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { aiApi, clientApi, contractApi, documentApi, proposalApi, repoApi, requirementApi } from '@/api'
import CodeTab from '@/components/CodeTab.vue'
import ClientProfileTab from '@/components/ClientProfileTab.vue'
import ClientNotesTab from '@/components/ClientNotesTab.vue'
import ContractTab from '@/components/ContractTab.vue'
import IntakeWorkbench from '@/views/IntakeWorkbench.vue'

const route = useRoute()
const router = useRouter()

const clientId = computed(() => Number(route.params.id))
const client = ref(null)
const loading = ref(true)

// 兼容旧链接参数映射（profile -> overview, contracts -> documents/contracts, requirements -> intake/open）
function resolveTabFromQuery(q) {
  const raw = String(q?.tab || 'overview')
  if (raw === 'profile' || raw === 'projects' || raw === 'chat') return 'overview'
  if (raw === 'contracts') return 'documents'
  if (raw === 'requirements') return 'intake'
  if (['overview', 'intake', 'documents', 'notes', 'repos', 'ai'].includes(raw)) return raw
  return 'overview'
}

function resolveDocSubFromQuery(q) {
  if (q?.tab === 'contracts' || q?.sub === 'contracts') return 'contracts'
  return 'files'
}

function resolveIntakeStepFromQuery(q) {
  if (q?.tab === 'requirements') return 'open'
  if (['collect', 'open', 'proposal'].includes(String(q?.step || ''))) return String(q.step)
  return 'collect'
}

const activeTab = ref(resolveTabFromQuery(route.query))
const docSubTab = ref(resolveDocSubFromQuery(route.query))
const intakeStep = ref(resolveIntakeStepFromQuery(route.query))

const repos = ref([])
const documents = ref([])
const contractCount = ref(0)
const openReqCount = ref(0)
const proposalCount = ref(0)
const contractRef = ref(null)

const aiEnabled = ref(false)
const aiModel = ref('')
const aiState = reactive({ analyzing: false, analysis: '' })
const aiSummary = reactive({ docId: null, loading: false, text: '' })

watch(
  () => route.query,
  (q) => {
    if (q?.tab) activeTab.value = resolveTabFromQuery(q)
    if (q?.tab === 'contracts' || q?.sub) docSubTab.value = resolveDocSubFromQuery(q)
    if (q?.step || q?.tab === 'requirements') intakeStep.value = resolveIntakeStepFromQuery(q)
  }
)

watch(clientId, async (id, prev) => {
  if (id && id !== prev) {
    await load()
  }
})

async function load() {
  loading.value = true
  try {
    const [c, rp, dc, cts, reqs, propsList] = await Promise.all([
      clientApi.get(clientId.value),
      repoApi.list(clientId.value).catch(() => []),
      documentApi.list(clientId.value).catch(() => []),
      contractApi.list(clientId.value).catch(() => []),
      requirementApi.list(clientId.value).catch(() => []),
      proposalApi.list(clientId.value).catch(() => [])
    ])
    client.value = c
    repos.value = rp || []
    documents.value = dc || []
    contractCount.value = (cts || []).length
    openReqCount.value = (reqs || []).filter((r) => !['DONE', 'DROPPED', 'CLOSED', 'DELIVERED'].includes(r.status)).length
    proposalCount.value = (propsList || []).length
  } catch (e) {
    ElMessage.error(e.message)
    if (/无权|不存在/.test(e.message)) router.replace('/clients')
  } finally {
    loading.value = false
  }
}

async function loadAiStatus() {
  try {
    const s = await aiApi.status()
    aiEnabled.value = s.enabled
    aiModel.value = s.model
  } catch {
    aiEnabled.value = false
  }
}

function onIntakeChanged({ openCount, proposalCount: pCount }) {
  if (typeof openCount === 'number') openReqCount.value = openCount
  if (typeof pCount === 'number') proposalCount.value = pCount
}

function jumpIntake(stepName) {
  intakeStep.value = stepName
  activeTab.value = 'intake'
}

function goContractsInDocs() {
  activeTab.value = 'documents'
  docSubTab.value = 'contracts'
  contractRef.value?.load?.()
}

// ===== 代码仓库新增/编辑 =====
const rpDialog = ref(false)
const rpForm = ref({})

function openRepo(row) {
  rpForm.value = row
    ? { ...row }
    : { clientId: clientId.value, name: '', repoUrl: '', provider: 'GITEA', techStack: '', defaultBranch: 'main', shallowClone: false }
  rpDialog.value = true
}

async function saveRepo() {
  if (!rpForm.value.name?.trim()) {
    ElMessage.warning('请填写仓库名称')
    return
  }
  try {
    if (rpForm.value.id) await repoApi.update(rpForm.value.id, rpForm.value)
    else await repoApi.create(rpForm.value)
    ElMessage.success('已保存')
    rpDialog.value = false
    repos.value = await repoApi.list(clientId.value)
  } catch (e) {
    ElMessage.error(e.message)
  }
}

// ===== 资料库文件上传与预览 =====
const uploading = ref(false)
const uploadCategory = ref('CONTRACT')
const CATEGORY_TEXT = {
  CONTRACT: '合同',
  REQUIREMENT: '需求书',
  DESIGN: '方案设计',
  ACCEPTANCE: '验收单',
  WECHAT: '微信聊天',
  OTHER: '其他'
}
const categoryText = (c) => CATEGORY_TEXT[c] || '其他'

async function onFileChange(uploadFile) {
  const fd = new FormData()
  fd.append('file', uploadFile.raw)
  fd.append('clientId', String(clientId.value))
  fd.append('category', uploadCategory.value)
  uploading.value = true
  try {
    await documentApi.upload(fd)
    ElMessage.success('上传成功')
    documents.value = await documentApi.list(clientId.value)
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    uploading.value = false
  }
}

function download(doc) {
  window.open(documentApi.downloadUrl(doc.id), '_blank')
}

const previewDialog = ref(false)
const previewDoc = ref(null)
const previewUrl = ref('')
const previewKind = ref('')
const previewText = ref('')
const previewLoading = ref(false)
const previewError = ref('')

function kindOf(doc) {
  const mime = (doc.mimeType || '').toLowerCase()
  const name = (doc.originalName || doc.title || '').toLowerCase()
  if (mime === 'application/pdf' || name.endsWith('.pdf')) return 'pdf'
  if (mime.startsWith('image/')) return 'image'
  if (mime.startsWith('text/') || /\.(txt|md|csv|json|log|xml|yml|yaml|sql|java|js|vue|py|html|htm)$/.test(name)) return 'text'
  return 'other'
}

function cleanupPreviewUrl() {
  if (previewUrl.value) {
    URL.revokeObjectURL(previewUrl.value)
    previewUrl.value = ''
  }
}

async function openPreview(doc) {
  previewDoc.value = doc
  previewDialog.value = true
  previewLoading.value = true
  previewError.value = ''
  previewText.value = ''
  previewKind.value = kindOf(doc)
  cleanupPreviewUrl()

  try {
    const resp = await fetch(`/api/documents/${doc.id}/preview`, {
      headers: { Authorization: `Bearer ${localStorage.getItem('crm_token')}` }
    })
    if (!resp.ok) throw new Error(`预览失败（HTTP ${resp.status}）`)

    if (previewKind.value === 'text') {
      previewText.value = doc.category === 'WECHAT' && doc.contentText ? doc.contentText : await resp.text()
    } else {
      const blob = await resp.blob()
      previewUrl.value = URL.createObjectURL(blob)
    }
  } catch (e) {
    previewError.value = e.message || '预览失败'
  } finally {
    previewLoading.value = false
  }
}

function cleanupPreview() {
  cleanupPreviewUrl()
  previewDoc.value = null
  previewText.value = ''
  previewError.value = ''
}

async function runSummarize(doc) {
  aiSummary.docId = doc.id
  aiSummary.loading = true
  aiSummary.text = ''
  try {
    const r = await aiApi.summarizeDocument(doc.id)
    aiSummary.text = r.result
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    aiSummary.loading = false
  }
}

async function runAnalyze() {
  aiState.analyzing = true
  aiState.analysis = ''
  try {
    const r = await aiApi.analyzeClient(clientId.value)
    aiState.analysis = r.result
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    aiState.analyzing = false
  }
}

const statusText = (s) => ({ ACTIVE: '进行中', PAUSED: '暂停', ARCHIVED: '已归档' }[s] || s)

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

onMounted(async () => {
  await load()
  await loadAiStatus()
})
</script>

<template>
  <div v-loading="loading" class="detail">
    <template v-if="client">
      <header class="head">
        <div class="head-left">
          <div class="avatar">{{ (client.shortName || client.name).charAt(0) }}</div>
          <div>
            <div class="head-title">
              <h2>{{ client.name }}</h2>
              <span class="status" :class="'status-' + client.status.toLowerCase()">{{ statusText(client.status) }}</span>
            </div>
            <p class="head-meta">
              <span class="mono">{{ client.code }}</span>
              <template v-if="client.industry"><span class="dot">·</span><span>{{ client.industry }}</span></template>
            </p>
          </div>
        </div>
        <div class="head-actions">
          <el-button @click="router.push('/clients')"><el-icon><ArrowLeft /></el-icon> 返回列表</el-button>
        </div>
      </header>

      <!-- 4 列等宽指标条：无空白缺口，点击直达对应二级目录 -->
      <div class="stats">
        <button type="button" class="stat" @click="jumpIntake('open')">
          <span class="stat-label">开放需求</span>
          <span class="stat-value num">{{ openReqCount }}</span>
        </button>
        <button type="button" class="stat" @click="jumpIntake('proposal')">
          <span class="stat-label">方案版本</span>
          <span class="stat-value num">{{ proposalCount }}</span>
        </button>
        <button type="button" class="stat" @click="activeTab = 'documents'">
          <span class="stat-label">资料与合同</span>
          <span class="stat-value num">{{ documents.length + contractCount }}</span>
        </button>
        <button type="button" class="stat" @click="activeTab = 'repos'">
          <span class="stat-label">代码仓库</span>
          <span class="stat-value num">{{ repos.length }}</span>
        </button>
      </div>

      <!-- 精简 6 项客户内二级目录：概览（含画像） / 需求与方案 / 资料库（含合同） / 备忘录 / 代码 / AI 分析 -->
      <el-tabs v-model="activeTab" class="tabs">
        <!-- 1. 概览（客户基本信息 + 备注 + 客户画像） -->
        <el-tab-pane label="概览" name="overview">
          <div class="overview-top">
            <section class="card">
              <h3 class="card-title">客户信息</h3>
              <dl class="kv">
                <dt>客户编号</dt><dd class="mono">{{ client.code }}</dd>
                <dt>客户名称</dt><dd>{{ client.name }}</dd>
                <dt>简称</dt><dd>{{ client.shortName || '—' }}</dd>
                <dt>行业</dt><dd>{{ client.industry || '—' }}</dd>
                <dt>状态</dt><dd>{{ statusText(client.status) }}</dd>
                <dt>创建时间</dt><dd class="num">{{ fmtDate(client.createdAt) }}</dd>
              </dl>
            </section>
            <section class="card">
              <h3 class="card-title">客户备注</h3>
              <p class="remark">{{ client.remark || '暂无备注' }}</p>
            </section>
          </div>

          <section class="profile-section mt">
            <div class="section-divider">
              <h3>客户画像</h3>
              <span class="dim">从客户资料与沟通记录中归纳核心业务特征、痛点与决策链</span>
            </div>
            <ClientProfileTab :key="clientId" :client-id="clientId" />
          </section>
        </el-tab-pane>

        <!-- 2. 需求与方案（客户专属的需求收集、开放需求池深化、方案与结构图） -->
        <el-tab-pane :label="openReqCount ? `需求与方案 ${openReqCount}` : '需求与方案'" name="intake">
          <IntakeWorkbench
            :key="clientId"
            :embedded-client-id="clientId"
            :embedded-client-name="client.name"
            :initial-step="intakeStep"
            @changed="onIntakeChanged"
            @view-contracts="goContractsInDocs"
          />
        </el-tab-pane>

        <!-- 3. 资料库（合并文件资料与合同台账） -->
        <el-tab-pane :label="`资料库 ${documents.length + contractCount}`" name="documents">
          <div class="sub-switch-bar" role="tablist" aria-label="资料库分类切换">
            <button
              type="button"
              role="tab"
              class="sub-switch-btn"
              :aria-selected="docSubTab === 'files'"
              @click="docSubTab = 'files'"
            >
              文件资料 <span class="sub-count num">{{ documents.length }}</span>
            </button>
            <button
              type="button"
              role="tab"
              class="sub-switch-btn"
              :aria-selected="docSubTab === 'contracts'"
              @click="docSubTab = 'contracts'"
            >
              合同台账 <span class="sub-count num">{{ contractCount }}</span>
            </button>
          </div>

          <!-- 3.1 文件资料 -->
          <div v-show="docSubTab === 'files'" class="doc-pane">
            <div class="panel-bar">
              <div class="chips">
                <span class="chip">文件 <b>{{ documents.length }}</b></span>
                <span class="chip hint">纯文本类支持正文检索与 AI 总结</span>
              </div>
              <div class="bar-ops">
                <el-select v-model="uploadCategory" style="width: 118px" :disabled="uploading">
                  <el-option value="CONTRACT" label="合同" />
                  <el-option value="REQUIREMENT" label="需求书" />
                  <el-option value="DESIGN" label="方案设计" />
                  <el-option value="ACCEPTANCE" label="验收单" />
                  <el-option value="WECHAT" label="微信聊天" />
                  <el-option value="OTHER" label="其他" />
                </el-select>
                <el-upload :show-file-list="false" :auto-upload="false" :on-change="onFileChange" :disabled="uploading">
                  <el-button type="primary" :loading="uploading"><el-icon><Upload /></el-icon> 上传资料</el-button>
                </el-upload>
              </div>
            </div>
            <section class="card">
              <el-table v-if="documents.length" :data="documents" :row-style="{ height: '52px' }">
                <el-table-column label="文件名" min-width="220">
                  <template #default="{ row }">
                    <div class="doc-cell">
                      <el-icon class="doc-icon"><Document /></el-icon>
                      <span class="strong">{{ row.title }}</span>
                    </div>
                  </template>
                </el-table-column>
                <el-table-column label="分类" width="90">
                  <template #default="{ row }"><span class="dim">{{ categoryText(row.category) }}</span></template>
                </el-table-column>
                <el-table-column label="大小" width="100" align="right">
                  <template #default="{ row }"><span class="num dim">{{ fmtSize(row.sizeBytes) }}</span></template>
                </el-table-column>
                <el-table-column label="上传" width="110">
                  <template #default="{ row }"><span class="num dim">{{ fmtDate(row.createdAt) }}</span></template>
                </el-table-column>
                <el-table-column label="操作" width="210" align="right">
                  <template #default="{ row }">
                    <el-button text size="small" @click="openPreview(row)">预览</el-button>
                    <el-button text size="small" @click="download(row)">下载</el-button>
                    <el-button text size="small" :disabled="!aiEnabled || !row.contentText" @click="runSummarize(row)">AI 总结</el-button>
                  </template>
                </el-table-column>
              </el-table>
              <el-empty v-else description="还没有上传资料" :image-size="70" />
            </section>

            <section v-if="aiSummary.text || aiSummary.loading" class="card mt">
              <div class="card-head-row">
                <h3 class="card-title">AI 总结</h3>
                <el-button text size="small" @click="aiSummary.text = ''; aiSummary.docId = null">关闭</el-button>
              </div>
              <div v-if="aiSummary.loading" class="ai-loading">
                <el-icon class="is-loading"><Loading /></el-icon><span>正在阅读文档…</span>
              </div>
              <pre v-else class="ai-output">{{ aiSummary.text }}</pre>
            </section>
          </div>

          <!-- 3.2 合同台账 -->
          <div v-show="docSubTab === 'contracts'" class="doc-pane">
            <ContractTab
              ref="contractRef"
              :key="clientId"
              :client-id="clientId"
              @changed="(n) => (contractCount = n)"
            />
          </div>
        </el-tab-pane>

        <!-- 4. 备忘录 -->
        <el-tab-pane label="备忘录" name="notes">
          <ClientNotesTab :key="clientId" :client-id="clientId" />
        </el-tab-pane>

        <!-- 5. 代码仓库 -->
        <el-tab-pane :label="`代码 ${repos.length}`" name="repos">
          <CodeTab
            :key="clientId"
            :client-id="clientId"
            :repos="repos"
            @add="openRepo(null)"
            @edit="openRepo"
            @changed="load"
          />
        </el-tab-pane>

        <!-- 6. AI 分析 -->
        <el-tab-pane label="AI 分析" name="ai">
          <div class="panel-bar">
            <div class="chips">
              <span v-if="aiEnabled" class="chip ok">模型 <b>{{ aiModel }}</b></span>
              <span v-else class="chip off">AI 未配置</span>
            </div>
            <el-button type="primary" :loading="aiState.analyzing" :disabled="!aiEnabled" @click="runAnalyze">
              <el-icon><MagicStick /></el-icon> 生成客户分析
            </el-button>
          </div>
          <section class="card">
            <div v-if="aiState.analyzing" class="ai-loading">
              <el-icon class="is-loading"><Loading /></el-icon>
              <span>正在汇总该客户的代码与资料…</span>
            </div>
            <pre v-else-if="aiState.analysis" class="ai-output">{{ aiState.analysis }}</pre>
            <el-empty v-else description="点击右上按钮，AI 会通读这个客户的全部资料给出分析" :image-size="70" />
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
        <iframe
          v-else-if="previewKind === 'pdf'"
          :src="previewUrl"
          class="preview-frame"
          title="PDF 预览"
        />
        <img
          v-else-if="previewKind === 'image'"
          :src="previewUrl"
          class="preview-image"
          alt="图片预览"
        />
        <pre v-else-if="previewKind === 'text'" class="preview-text">{{ previewText }}</pre>
        <el-empty v-else description="这种格式不支持在线预览" :image-size="70">
          <el-button type="primary" @click="previewDoc && download(previewDoc)">下载到本地查看</el-button>
        </el-empty>
      </div>
      <template #footer>
        <span class="preview-meta">
          {{ previewDoc?.originalName }} · {{ fmtSize(previewDoc?.sizeBytes) }}
        </span>
        <el-button @click="previewDialog = false">关闭</el-button>
        <el-button type="primary" @click="previewDoc && download(previewDoc)">下载</el-button>
      </template>
    </el-dialog>

    <!-- 代码仓库新增/编辑 -->
    <el-dialog v-model="rpDialog" :title="rpForm.id ? '编辑仓库' : '添加仓库'" width="520px" :close-on-click-modal="false">
      <el-form :model="rpForm" label-width="90px">
        <el-form-item label="仓库名称" required><el-input v-model="rpForm.name" placeholder="mes-core" /></el-form-item>
        <el-form-item label="仓库地址"><el-input v-model="rpForm.repoUrl" placeholder="https://git.example.com/team/mes-core" /></el-form-item>
        <el-form-item label="技术栈"><el-input v-model="rpForm.techStack" placeholder="Vue3 + Spring Boot + PostgreSQL" /></el-form-item>
        <el-form-item label="默认分支"><el-input v-model="rpForm.defaultBranch" placeholder="main" /></el-form-item>
        <el-form-item label="拉取方式">
          <el-checkbox v-model="rpForm.shallowClone">
            浅克隆（只拉最新一版源码，不保留历史）
          </el-checkbox>
          <div class="hint-line">大仓库或网速慢时勾上，体积小一个数量级；不勾则镜像完整历史。</div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="rpDialog = false">取消</el-button>
        <el-button type="primary" @click="saveRepo">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.detail { display: flex; flex-direction: column; gap: 16px; }

.overview-top { display: grid; grid-template-columns: 360px minmax(0, 1fr); gap: 16px; }

.head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  background: var(--ant-bg-container);
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  padding: 16px 18px;
}

.head-left { display: flex; align-items: center; gap: 12px; }
.head-actions { display: flex; gap: 8px; }

.avatar {
  width: 44px;
  height: 44px;
  flex: 0 0 44px;
  border-radius: var(--radius);
  background: var(--ant-primary-bg);
  color: var(--ant-primary);
  font-weight: 600;
  font-size: 18px;
  display: grid;
  place-items: center;
}

.head-title { display: flex; align-items: center; gap: 10px; }
.head-title h2 { margin: 0; font-size: 18px; font-weight: 650; letter-spacing: -0.2px; }

.head-meta {
  margin: 6px 0 0;
  font-size: 12.5px;
  color: var(--ant-text-secondary);
  display: flex;
  align-items: center;
  gap: 7px;
  flex-wrap: wrap;
}

.dot { color: var(--ant-border); }

.card {
  background: var(--ant-bg-container);
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  padding: 14px 16px 16px;
}

.card h3 {
  margin: 0 0 12px;
  font-size: 13px;
  font-weight: 600;
  color: var(--ant-text-secondary);
  letter-spacing: 0.3px;
}

.section-divider {
  display: flex;
  align-items: baseline;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}

.section-divider h3 {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  color: var(--ant-text);
}

dl {
  margin: 0;
  display: grid;
  grid-template-columns: 76px minmax(0, 1fr);
  row-gap: 9px;
  column-gap: 10px;
  font-size: 13px;
}

dt { color: var(--ant-text-tertiary); }
dd { margin: 0; color: var(--ant-text); word-break: break-word; }

.remark {
  margin: 0;
  font-size: 13px;
  color: var(--ant-text-secondary);
  line-height: 1.65;
  white-space: pre-wrap;
}

.status {
  display: inline-block;
  font-size: 12px;
  line-height: 20px;
  padding: 0 8px;
  border-radius: 4px;
  border: 1px solid transparent;
  font-weight: 500;
}
.status-active { color: #237804; background: var(--ant-success-bg); border-color: var(--ant-success-border); }
.status-paused { color: #ad6800; background: var(--ant-warning-bg); border-color: var(--ant-warning-border); }
.status-archived { color: var(--ant-text-secondary); background: var(--ant-bg-layout); border-color: var(--ant-border-secondary); }

/* 4 列均衡指标条 */
.stats {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 1px;
  background: var(--ant-border-secondary);
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  overflow: hidden;
}

.stat {
  border: 0;
  text-align: left;
  font-family: inherit;
  background: var(--ant-bg-container);
  padding: 12px 16px;
  display: flex;
  flex-direction: column;
  gap: 2px;
  cursor: pointer;
  transition: background-color 0.14s ease;
}

.stat:hover { background: #fafcff; }
.stat:focus-visible { outline: 2px solid var(--ant-primary); outline-offset: -2px; }
.stat-label { font-size: 12px; color: var(--ant-text-tertiary); }
.stat-value { font-size: 20px; font-weight: 600; line-height: 28px; color: var(--ant-text); }

/* 资料库内「文件资料 / 合同台账」分段切换 */
.sub-switch-bar {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  background: rgba(15, 23, 42, 0.05);
  border-radius: 9px;
  padding: 3px;
  margin-bottom: 14px;
}

.sub-switch-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  border: 1px solid transparent;
  background: transparent;
  color: var(--ant-text-secondary);
  font-family: inherit;
  font-size: 13px;
  font-weight: 500;
  padding: 5px 14px;
  border-radius: 7px;
  cursor: pointer;
}

.sub-switch-btn[aria-selected='true'] {
  background: #ffffff;
  color: var(--ant-text);
  font-weight: 600;
  border-color: rgba(15, 23, 42, 0.08);
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.07);
}

.sub-count {
  font-size: 11.5px;
  background: rgba(15, 23, 42, 0.07);
  color: var(--ant-text-secondary);
  border-radius: 10px;
  padding: 0 6px;
  line-height: 17px;
}

.sub-switch-btn[aria-selected='true'] .sub-count {
  background: var(--ant-primary-bg);
  color: var(--ant-primary-active);
}

.card-title { margin: 0 0 12px; font-size: 14px; font-weight: 600; color: var(--ant-text); }
.card-head-row { display: flex; align-items: center; justify-content: space-between; margin-bottom: 8px; }
.card-head-row .card-title { margin: 0; }
.mt { margin-top: 16px; }

.panel-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
  flex-wrap: wrap;
}

.bar-ops { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.chips { display: flex; gap: 8px; flex-wrap: wrap; }
.chip {
  font-size: 12px;
  line-height: 22px;
  padding: 0 10px;
  border-radius: var(--radius-sm);
  background: var(--ant-bg-container);
  border: 1px solid var(--ant-border-secondary);
  color: var(--ant-text-secondary);
}
.chip b { color: var(--ant-text); font-variant-numeric: tabular-nums; }
.chip.hint { color: var(--ant-text-tertiary); }
.chip.ok { background: var(--ant-success-bg); border-color: var(--ant-success-border); color: #237804; }
.chip.off { background: var(--ant-error-bg); border-color: var(--ant-error-border); color: #a8071a; }

.hint-line {
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--ant-text-tertiary);
}

.doc-cell { display: flex; align-items: center; gap: 8px; }
.doc-icon { color: var(--ant-text-tertiary); }

.ai-output {
  margin: 0;
  font-family: inherit;
  font-size: 13px;
  line-height: 22px;
  color: var(--ant-text);
  white-space: pre-wrap;
  word-break: break-word;
}

.ai-loading {
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--ant-text-secondary);
  font-size: 13px;
}

.strong { font-weight: 500; }
.dim { color: var(--ant-text-secondary); font-size: 12.5px; }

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
.preview-loading { display: flex; align-items: center; gap: 8px; color: var(--ant-text-secondary); font-size: 13px; }
.preview-meta { float: left; font-size: 12px; color: var(--ant-text-tertiary); line-height: 32px; }

.tabs :deep(.el-tabs__header) { margin-bottom: 16px; }
.tabs :deep(.el-tabs__nav-wrap::after) { height: 1px; background: var(--ant-border-secondary); }

@media (max-width: 900px) {
  .overview-top { grid-template-columns: 1fr; }
  .stats { grid-template-columns: repeat(2, 1fr); }
}
</style>