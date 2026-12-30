<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { clientApi, projectApi, repoApi, documentApi, aiApi } from '@/api'
import { useAuthStore } from '@/stores/auth'
import CodeTab from '@/components/CodeTab.vue'
import ClientProfileTab from '@/components/ClientProfileTab.vue'
import ClientNotesTab from '@/components/ClientNotesTab.vue'
import RequirementTab from '@/components/RequirementTab.vue'
import ContractTab from '@/components/ContractTab.vue'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const clientId = computed(() => Number(route.params.id))
const client = ref(null)
const loading = ref(true)
const activeTab = ref(String(route.query.tab || 'overview'))

const projects = ref([])
const repos = ref([])
const documents = ref([])

const chatFrame = ref(null)
const chatSrc = ref('')
const chatNonce = ref(0)

/** 打开对话前把客户 id 写进 cookie —— chat-demo 的请求路径是构建期固定的，
    没法按客户改 URL，所以用同源 cookie 传递。 */
function prepareChat() {
  // 客户 id 走 cookie：chat-demo 的请求路径是构建期固定的，没法改 URL
  document.cookie = `crm_client=${clientId.value}; path=/; max-age=86400; SameSite=Lax`
  // chat-demo 从 localStorage['chat-demo:api-key'] 取凭证；同源可直接写，
  // 放的是 CRM 的 JWT，不是上游模型 key（key 只在服务端）
  const token = localStorage.getItem('crm_token')
  if (token) {
    localStorage.setItem('chat-demo:api-key', token)
    localStorage.setItem('mes_token', token)
  }
  // chat-demo 的侧栏页头从 mes_user 读名字，不写就会显示「未登录」
  try {
    localStorage.setItem('mes_user', JSON.stringify({
      userName: auth.username,
      displayName: auth.displayName,
      realName: auth.displayName
    }))
  } catch { /* 存储不可用时忽略 */ }
  chatSrc.value = `/chat/?v=${++chatNonce.value}`
}

/**
 * iframe 加载后，隐藏 chat-demo 侧栏里 CRM 用不上的入口，并适配移动端按钮触控区。
 */
function onChatLoad() {
  const f = chatFrame.value
  const doc = f?.contentDocument
  if (!doc || !doc.head || doc.getElementById('crm-chat-cleanup')) return

  const style = doc.createElement('style')
  style.id = 'crm-chat-cleanup'
  style.textContent = `nav[class*="wbNav"], [class*="wbNav"] { display: none !important; }
@media (max-width: 520px) {
  button[aria-label="发送"], button[aria-label="语音输入"], button[aria-label="上传文件"],
  button[aria-label="命令与插件"], button[aria-label="深度思考"], button[aria-label="智能搜索"] {
    min-width: 44px !important;
    min-height: 44px !important;
  }
}`
  doc.head.appendChild(style)
}

function reloadChat() {
  prepareChat()
}

watch(activeTab, (v) => {
  if (v === 'chat' && !chatSrc.value) prepareChat()
})

const aiEnabled = ref(false)
const aiModel = ref('')
const aiState = reactive({ analyzing: false, analysis: '' })
const aiSummary = reactive({ docId: null, loading: false, text: '' })

async function load() {
  loading.value = true
  try {
    const [c, ps, rp, dc] = await Promise.all([
      clientApi.get(clientId.value),
      projectApi.list(clientId.value),
      repoApi.list(clientId.value).catch(() => []),
      documentApi.list(clientId.value).catch(() => [])
    ])
    client.value = c
    projects.value = ps
    repos.value = rp
    documents.value = dc
  } catch (e) {
    ElMessage.error(e.message)
    if (/无权|不存在/.test(e.message)) router.replace('/clients')
  } finally { loading.value = false }
}

async function loadAiStatus() {
  try {
    const s = await aiApi.status()
    aiEnabled.value = s.enabled
    aiModel.value = s.model
  } catch { aiEnabled.value = false }
}

// ===== 项目（客户内） =====
const projDialog = ref(false)
const projSaving = ref(false)
const projForm = ref({})

function openProject(row) {
  projForm.value = row
    ? { ...row }
    : {
        scope: 'CLIENT',
        clientId: clientId.value,
        name: '', phase: '', status: 'ACTIVE',
        progress: 0, goLiveDate: null, remark: ''
      }
  projDialog.value = true
}

async function saveProject() {
  if (!projForm.value.name?.trim()) { ElMessage.warning('请填写项目名称'); return }
  projSaving.value = true
  try {
    if (projForm.value.id) await projectApi.update(projForm.value.id, projForm.value)
    else await projectApi.create({ ...projForm.value, scope: 'CLIENT', clientId: clientId.value })
    ElMessage.success('已保存')
    projDialog.value = false
    projects.value = await projectApi.list(clientId.value)
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    projSaving.value = false
  }
}

function goProject(p) { router.push(`/projects/${p.id}`) }

const rpDialog = ref(false)
const rpForm = ref({})

function openRepo(row) {
  rpForm.value = row ? { ...row }
    : { clientId: clientId.value, name: '', repoUrl: '', provider: 'GITEA', techStack: '', defaultBranch: 'main', shallowClone: false }
  rpDialog.value = true
}

async function saveRepo() {
  if (!rpForm.value.name?.trim()) { ElMessage.warning('请填写仓库名称'); return }
  try {
    if (rpForm.value.id) await repoApi.update(rpForm.value.id, rpForm.value)
    else await repoApi.create(rpForm.value)
    ElMessage.success('已保存')
    rpDialog.value = false
    repos.value = await repoApi.list(clientId.value)
  } catch (e) { ElMessage.error(e.message) }
}

const uploading = ref(false)
/** 合同等纸质/电子件统一走「上传资料」归档，默认按合同分类 */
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
  } catch (e) { ElMessage.error(e.message) } finally { uploading.value = false }
}

function download(doc) { window.open(documentApi.downloadUrl(doc.id), '_blank') }

// ===== 文件预览 =====
const previewDialog = ref(false)
const previewDoc = ref(null)
const previewUrl = ref('')
const previewKind = ref('')
const previewText = ref('')
const previewLoading = ref(false)
const previewError = ref('')

/** 按 MIME / 扩展名判断用哪种渲染方式 */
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
    // 预览接口要带 Authorization，所以用 fetch 拿 blob，再给 iframe/img 用 blob URL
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
  } finally { aiSummary.loading = false }
}

async function runAnalyze() {
  aiState.analyzing = true
  aiState.analysis = ''
  try {
    const r = await aiApi.analyzeClient(clientId.value)
    aiState.analysis = r.result
  } catch (e) { ElMessage.error(e.message) } finally { aiState.analyzing = false }
}

const statusText = (s) => ({ ACTIVE: '进行中', PAUSED: '暂停', ARCHIVED: '已归档' }[s] || s)
const stat = computed(() => ({
  projects: projects.value.length,
  repos: repos.value.length,
  documents: documents.value.length
}))

function fmtDate(v) {
  if (!v) return '—'
  const d = new Date(v)
  if (Number.isNaN(d.getTime())) return '—'
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}

function fmtAmount(v) {
  if (v == null) return '—'
  return Number(v).toLocaleString('zh-CN', { maximumFractionDigits: 2 })
}

function fmtSize(b) {
  if (!b) return '—'
  if (b < 1024) return b + ' B'
  if (b < 1024 * 1024) return (b / 1024).toFixed(1) + ' KB'
  return (b / 1024 / 1024).toFixed(1) + ' MB'
}

onMounted(async () => { await load(); await loadAiStatus() })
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
        <div style="display: flex; gap: 8px">
          <el-button type="primary" plain @click="router.push({ path: '/intake', query: { clientId: String(clientId) } })">
            <el-icon><EditPen /></el-icon> 需求收集与方案
          </el-button>
          <el-button @click="router.push('/clients')"><el-icon><ArrowLeft /></el-icon> 返回</el-button>
        </div>
      </header>

      <div class="stats">
        <div class="stat"><span class="stat-label">项目</span><span class="stat-value num">{{ stat.projects }}</span></div>
        <div class="stat"><span class="stat-label">代码库</span><span class="stat-value num">{{ stat.repos }}</span></div>
        <div class="stat"><span class="stat-label">资料</span><span class="stat-value num">{{ stat.documents }}</span></div>
      </div>

      <el-tabs v-model="activeTab" class="tabs">
        <el-tab-pane label="概览" name="overview">
          <div class="two-col">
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
              <h3 class="card-title">项目</h3>
              <el-table v-if="projects.length" :data="projects" size="small" :row-style="{ height: '44px' }">
                <el-table-column prop="name" label="项目" min-width="140" />
                <el-table-column prop="phase" label="阶段" width="100" />
                <el-table-column label="上线" width="110">
                  <template #default="{ row }"><span class="num">{{ fmtDate(row.goLiveDate) }}</span></template>
                </el-table-column>
              </el-table>
              <p v-else class="empty-hint">还没有项目</p>
            </section>
          </div>
          <section class="card mt">
            <h3 class="card-title">备注</h3>
            <p class="remark">{{ client.remark || '暂无备注' }}</p>
          </section>
        </el-tab-pane>

        <el-tab-pane :label="`项目 ${projects.length}`" name="projects">
          <div class="panel-bar">
            <div class="chips">
              <span class="chip">项目 <b>{{ projects.length }}</b></span>
              <span class="chip hint">客户专属项目，不与其他客户混在一起</span>
            </div>
            <el-button type="primary" @click="openProject(null)">
              <el-icon><Plus /></el-icon> 新建项目
            </el-button>
          </div>

          <section v-if="projects.length" class="proj-grid">
            <article v-for="p in projects" :key="p.id" class="card proj-card" @click="goProject(p)">
              <header class="proj-head">
                <h4 class="proj-name">{{ p.name }}</h4>
                <span class="status" :class="'status-' + (p.status || 'active').toLowerCase()">{{ statusText(p.status) }}</span>
              </header>
              <p class="proj-meta">
                <template v-if="p.phase">{{ p.phase }}</template>
                <template v-else>未标阶段</template>
              </p>
              <div class="progress-row">
                <div class="progress-bar"><div class="progress-fill" :style="{ width: (p.progress || 0) + '%' }" /></div>
                <span class="progress-text num">{{ p.progress || 0 }}%</span>
              </div>
              <footer class="proj-foot">
                <span class="num">{{ fmtDate(p.goLiveDate) }}</span>
                <span class="enter">进入 <el-icon><ArrowRight /></el-icon></span>
              </footer>
            </article>
          </section>
          <el-empty v-else description="这个客户还没有项目" :image-size="70">
            <el-button type="primary" @click="openProject(null)">新建项目</el-button>
          </el-empty>
        </el-tab-pane>

        <el-tab-pane :label="`代码 ${repos.length}`" name="repos">
          <CodeTab
            :client-id="clientId"
            :repos="repos"
            @add="openRepo(null)"
            @edit="openRepo"
            @changed="load"
          />
        </el-tab-pane>

        <el-tab-pane :label="`资料库 ${documents.length}`" name="documents">
          <div class="panel-bar">
            <div class="chips">
              <span class="chip">文件 <b>{{ documents.length }}</b></span>
              <span class="chip hint">纯文本类支持正文检索与 AI 总结</span>
            </div>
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
        </el-tab-pane>

        <el-tab-pane label="备忘录" name="notes">
          <ClientNotesTab :client-id="clientId" />
        </el-tab-pane>

        <el-tab-pane label="画像" name="profile">
          <ClientProfileTab :client-id="clientId" />
        </el-tab-pane>

        <el-tab-pane label="需求" name="requirements">
          <RequirementTab :client-id="clientId" :projects="projects" @changed="load" />
        </el-tab-pane>

        <el-tab-pane label="合同" name="contracts">
          <ContractTab :client-id="clientId" :projects="projects" />
        </el-tab-pane>

        <el-tab-pane label="AI 对话" name="chat">
          <section class="card chat-card">
            <div class="chat-bar">
              <span class="chat-scope">
                <el-icon class="scope-icon"><Lock /></el-icon>
                Panda Crm 模型 · 仅能查看「{{ client.name }}」的数据
              </span>
              <el-button text size="small" @click="reloadChat">刷新</el-button>
            </div>
            <iframe
              v-if="activeTab === 'chat'"
              ref="chatFrame"
              class="chat-frame"
              :src="chatSrc"
              title="AI 对话"
              @load="onChatLoad"
            />
          </section>
        </el-tab-pane>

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

    <el-dialog v-model="projDialog" :title="projForm.id ? '编辑项目' : '新建项目'" width="560px" :close-on-click-modal="false">
      <el-form :model="projForm" label-width="96px">
        <el-form-item label="项目名称" required>
          <el-input v-model="projForm.name" placeholder="例如：MES 一期实施" />
        </el-form-item>
        <el-form-item label="阶段">
          <el-input v-model="projForm.phase" placeholder="一期 / 二期 / 运维" />
        </el-form-item>
        <el-form-item label="预计上线">
          <el-date-picker v-model="projForm.goLiveDate" type="date" value-format="YYYY-MM-DD" style="width:100%" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="projForm.remark" type="textarea" :rows="3" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="projDialog = false">取消</el-button>
        <el-button type="primary" :loading="projSaving" @click="saveProject">保存</el-button>
      </template>
    </el-dialog>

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

.two-col { display: grid; grid-template-columns: 320px minmax(0, 1fr); gap: 16px; }

.head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  background: var(--ant-bg-container);
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  padding: 16px 18px;
}

.head-left { display: flex; align-items: center; gap: 12px; }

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
  margin-top: 7px;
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

.card-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 4px; }
.card-head h3 { margin-bottom: 8px; }

.count {
  font-size: 11.5px;
  color: var(--ant-text-tertiary);
  background: var(--ant-bg-layout);
  border-radius: 10px;
  padding: 1px 7px;
  margin-left: 4px;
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
  line-height: 1.6;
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

.placeholder-note {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px dashed var(--ant-border-secondary);
  font-size: 12px;
  color: var(--ant-text-tertiary);
}

@media (max-width: 900px) {
}

/* ===== 指标条 ===== */
.stats {
  display: grid;
  grid-template-columns: repeat(6, 1fr);
  gap: 1px;
  background: var(--ant-border-secondary);
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  overflow: hidden;
}
.stat {
  background: var(--ant-bg-container);
  padding: 12px 16px;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.stat-label { font-size: 12px; color: var(--ant-text-tertiary); }
.stat-value { font-size: 20px; font-weight: 600; line-height: 28px; color: var(--ant-text); }
.stat-value.warn { color: var(--ant-warning); }

/* ===== 区块标题/横向栏 ===== */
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

.hint-line {
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--ant-text-tertiary);
}
.chip.ok { background: var(--ant-success-bg); border-color: var(--ant-success-border); color: #237804; }
.chip.off { background: var(--ant-error-bg); border-color: var(--ant-error-border); color: #a8071a; }

/* ===== 代码仓库卡 ===== */
.repo-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(300px, 1fr)); gap: 16px; }
.repo-card { display: flex; flex-direction: column; gap: 10px; }
.repo-head { display: flex; align-items: center; gap: 8px; }
.repo-icon { color: var(--ant-primary); font-size: 16px; }
.repo-name { flex: 1; font-weight: 600; font-size: 14px; }
.ellipsis { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ellipsis a { color: var(--ant-primary); }

.doc-cell { display: flex; align-items: center; gap: 8px; }
.doc-icon { color: var(--ant-text-tertiary); }

/* ===== AI 输出 ===== */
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
.dim { color: var(--ant-text-secondary); }
.faint { color: rgba(0, 0, 0, 0.25); }

.form-row { display: grid; grid-template-columns: 1fr 1fr; gap: 0 12px; }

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

.preview-frame {
  width: 100%;
  height: 100%;
  border: 0;
  background: #fff;
}

.preview-image {
  max-width: 100%;
  max-height: 100%;
  object-fit: contain;
  display: block;
}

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

/* 客户内项目卡 */
.proj-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(280px, 1fr)); gap: 16px; }
.proj-card { display: flex; flex-direction: column; gap: 10px; cursor: pointer; transition: border-color 0.15s ease, box-shadow 0.15s ease; }
.proj-card:hover { border-color: var(--ant-primary-border); box-shadow: 0 2px 8px rgba(0, 0, 0, 0.08); }
.proj-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 8px; }
.proj-name {
  margin: 0; font-size: 14.5px; font-weight: 600; line-height: 22px;
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap; flex: 1;
}
.proj-meta { margin: 0; font-size: 12px; color: var(--ant-text-tertiary); }
.proj-foot {
  margin-top: auto; padding-top: 10px;
  border-top: 1px solid var(--ant-border-secondary);
  display: flex; align-items: center; justify-content: space-between;
  font-size: 12px; color: var(--ant-text-tertiary);
}

.chat-card { padding: 0; overflow: hidden; }
.chat-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 16px;
  border-bottom: 1px solid var(--ant-border-secondary);
}

/* 数据范围提示：像系统提示而非广告，靠锁图标 + 中性色传达约束 */
.chat-scope {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  line-height: 20px;
  color: var(--ant-text-secondary);
}

.scope-icon {
  font-size: 13px;
  color: var(--ant-text-tertiary);
}
.chat-frame {
  display: block;
  width: 100%;
  /* 撑满视口剩余高度：顶栏 56 + 内容区 padding + 客户头 + 指标条 + 页签 + 对话条 */
  height: calc(100vh - 430px);
  min-height: 560px;
  border: 0;
  background: #fff;
}
@media (max-width: 768px) {
  .chat-frame { height: calc(100vh - 380px); min-height: 460px; }
}

.tabs :deep(.el-tabs__header) { margin-bottom: 16px; }
.tabs :deep(.el-tabs__nav-wrap::after) { height: 1px; background: var(--ant-border-secondary); }

@media (max-width: 900px) {
  .two-col { grid-template-columns: 1fr; }
  .stats { grid-template-columns: repeat(3, 1fr); }
}

@media (max-width: 560px) {
  .stats { grid-template-columns: repeat(2, 1fr); }
  .form-row { grid-template-columns: 1fr; }
}
</style>