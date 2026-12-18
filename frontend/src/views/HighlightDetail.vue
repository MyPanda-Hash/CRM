<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { agentDocApi, highlightApi } from '@/api'
import { saveMarkdown } from '@/utils/download'
import { highlightCode } from '@/utils/highlight'

const route = useRoute()
const router = useRouter()

const loading = ref(true)
const item = ref(null)
const uploading = ref(false)
const editOpen = ref(false)
const saving = ref(false)
const edit = ref({})
const fileInput = ref(null)
const activeImage = ref(0)
const captureOpen = ref(false)
const captureUrl = ref('')
const capturing = ref(false)
// 构建时关掉：服务器没有 macOS 的 ego lite，按钮点了只会报错
const captureEnabled = import.meta.env.VITE_CRM_CAPTURE !== '0'

// 给 Agent 用的资料：一条条目 = 一份可加载的 SKILL.md
// 抽屉固定 640px 在手机上会超出视口，按视口收窄
const agentDrawerSize = 'min(640px, 100vw)'
const agentOpen = ref(false)
const agentLoading = ref(false)
const agentDoc = ref(null)

const AREAS = [
  { value: 'FRONTEND', label: '前端' },
  { value: 'BACKEND', label: '后端' },
  { value: 'OTHER', label: '其他' }
]
const AREA_LABEL = { FRONTEND: '前端', BACKEND: '后端', OTHER: '其他' }
function areaLabel(v) {
  return AREA_LABEL[v] || '后端'
}

const codeLines = computed(() => {
  const s = item.value?.snippet || ''
  return s.split('\n')
})
const highlighted = computed(() => highlightCode(item.value?.snippet || '', item.value?.language))
const startLine = computed(() => Math.max(1, Number(item.value?.startLine) || 1))
const images = computed(() => (item.value?.assets || []).filter((a) => a.kind === 'IMAGE'))
const videos = computed(() => (item.value?.assets || []).filter((a) => a.kind === 'VIDEO'))
const imageUrls = computed(() => images.value.map((a) => a.url))

async function load() {
  loading.value = true
  try {
    item.value = await highlightApi.get(Number(route.params.id))
  } catch (e) {
    ElMessage.error(e.message)
    router.replace('/highlights')
  } finally {
    loading.value = false
  }
}

function openEdit() {
  const h = item.value
  edit.value = {
    title: h.title,
    language: h.language || 'text',
    area: h.area || 'BACKEND',
    pattern: h.pattern || '',
    tags: (h.tags || []).join(','),
    reason: h.reason || '',
    snippet: h.snippet || '',
    sourcePath: h.sourcePath || '',
    demoUrl: h.demoUrl || '',
    maskedClient: h.maskedClient || '',
    role: h.role || ''
  }
  editOpen.value = true
}

async function saveEdit() {
  if (!edit.value.title.trim()) {
    ElMessage.warning('请填写标题')
    return
  }
  saving.value = true
  try {
    item.value = await highlightApi.update(item.value.id, {
      title: edit.value.title,
      language: edit.value.language,
      area: edit.value.area,
      pattern: edit.value.pattern || null,
      tags: edit.value.tags.split(',').map((s) => s.trim()).filter(Boolean),
      reason: edit.value.reason,
      snippet: edit.value.snippet,
      sourcePath: edit.value.sourcePath || null,
      demoUrl: edit.value.demoUrl || null,
      maskedClient: edit.value.maskedClient.trim() || null,
      role: edit.value.role
    })
    ElMessage.success('已保存')
    editOpen.value = false
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    saving.value = false
  }
}

async function removeItem() {
  try {
    await ElMessageBox.confirm('删除这条沉淀？附件文件也会一起清理。', '删除条目', {
      type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消'
    })
  } catch { return }
  try {
    await highlightApi.remove(item.value.id)
    ElMessage.success('已删除')
    router.replace('/highlights')
  } catch (e) {
    ElMessage.error(e.message)
  }
}

function pickFile() {
  fileInput.value?.click()
}

async function onFileChange(e) {
  const file = e.target.files?.[0]
  e.target.value = ''
  if (!file) return
  const isVideo = file.type.startsWith('video/')
  const limit = isVideo ? 100 * 1024 * 1024 : 10 * 1024 * 1024
  if (file.size > limit) {
    ElMessage.error(`文件超过上限（${isVideo ? 100 : 10}MB）`)
    return
  }
  uploading.value = true
  try {
    const fd = new FormData()
    fd.append('file', file)
    await highlightApi.uploadAsset(item.value.id, fd)
    ElMessage.success('附件已上传')
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    uploading.value = false
  }
}

async function openAgent() {
  agentOpen.value = true
  if (agentDoc.value) return
  agentLoading.value = true
  try {
    agentDoc.value = await agentDocApi.one(item.value.id)
  } catch (e) {
    ElMessage.error(e.message)
    agentOpen.value = false
  } finally {
    agentLoading.value = false
  }
}

async function copyAgentDoc() {
  const text = agentDoc.value?.markdown
  if (!text) return
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success('已复制 SKILL.md 全文')
  } catch {
    // 非安全上下文时 clipboard API 不可用，退回 execCommand
    const ta = document.createElement('textarea')
    ta.value = text
    ta.style.position = 'fixed'
    ta.style.opacity = '0'
    document.body.appendChild(ta)
    ta.select()
    document.execCommand('copy')
    ta.remove()
    ElMessage.success('已复制 SKILL.md 全文')
  }
}

function downloadAgentDoc() {
  if (!agentDoc.value) return
  saveMarkdown('SKILL.md', agentDoc.value.markdown)
}

function openCapture() {
  captureUrl.value = item.value?.demoUrl || ''
  captureOpen.value = true
}

async function doCapture() {
  if (!captureUrl.value.trim()) {
    ElMessage.warning('请填写要截图的地址')
    return
  }
  capturing.value = true
  try {
    await highlightApi.capture(item.value.id, { url: captureUrl.value.trim() })
    ElMessage.success('已截图并加入演示素材')
    captureOpen.value = false
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    capturing.value = false
  }
}

async function removeAsset(a) {
  try {
    await ElMessageBox.confirm('删除这个附件？', '删除附件', {
      type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消'
    })
  } catch { return }
  try {
    await highlightApi.removeAsset(item.value.id, a.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  }
}

function fmtDate(v) {
  if (!v) return '—'
  const d = new Date(v)
  if (Number.isNaN(d.getTime())) return '—'
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}
function fmtSize(n) {
  if (!n) return '—'
  if (n > 1024 * 1024) return (n / 1024 / 1024).toFixed(1) + ' MB'
  if (n > 1024) return (n / 1024).toFixed(0) + ' KB'
  return n + ' B'
}

onMounted(load)
</script>

<template>
  <div v-loading="loading" class="detail">
    <template v-if="item">
      <header class="head">
        <div class="head-left">
          <el-button text @click="router.push('/highlights')"><el-icon><ArrowLeft /></el-icon> 代码库</el-button>
          <h2 class="title">{{ item.title }}</h2>
          <div class="meta">
            <span class="pill pill-area">{{ areaLabel(item.area) }}</span>
            <span class="pill">{{ item.language || 'text' }}</span>
            <span v-if="item.pattern" class="pill pill-plain">{{ item.pattern }}</span>
            <span class="masked">{{ item.maskedClient || '某客户' }}</span>
            <span v-if="item.sourceClient" class="dim">来源：{{ item.sourceClient }}</span>
            <span class="dim num">{{ fmtDate(item.createdAt) }}</span>
          </div>
        </div>
        <div class="head-actions">
          <el-button @click="openAgent">给 Agent 用</el-button>
          <el-button v-if="item.demoUrl" tag="a" :href="item.demoUrl" target="_blank" rel="noopener">打开演示</el-button>
          <template v-if="item.canEdit">
            <el-button @click="openEdit">编辑</el-button>
            <el-button @click="removeItem">删除</el-button>
          </template>
        </div>
      </header>

      <section class="card">
        <div class="card-head">
          <h3 class="card-title">代码片段</h3>
          <span v-if="item.sourcePath" class="path mono">{{ item.sourcePath }}<template v-if="startLine">:{{ startLine }}</template></span>
        </div>
        <div class="code">
          <div class="gutter">
            <span v-for="(_, i) in codeLines" :key="i">{{ startLine + i }}</span>
          </div>
          <pre class="code-body"><code v-html="highlighted"></code></pre>
        </div>
      </section>

      <section v-if="item.role" class="card">
        <h3 class="card-title">在系统里负责什么</h3>
        <p class="role-text">{{ item.role }}</p>
      </section>

      <section v-if="item.reason" class="card">
        <h3 class="card-title">为什么值得学</h3>
        <p class="reason">{{ item.reason }}</p>
        <div v-if="item.tags && item.tags.length" class="tags">
          <span v-for="t in item.tags" :key="t" class="tag">{{ t }}</span>
        </div>
      </section>

      <section class="card">
        <div class="card-head">
          <h3 class="card-title">演示效果</h3>
          <div class="head-actions">
            <input ref="fileInput" type="file" accept="image/*,video/*" class="hidden-input" @change="onFileChange" />
            <el-button v-if="captureEnabled" :loading="capturing" @click="openCapture">自动截图</el-button>
            <el-button :loading="uploading" @click="pickFile">上传图片 / 视频</el-button>
          </div>
        </div>

        <div v-if="images.length || videos.length" class="demos">
          <div v-if="images.length" class="gallery">
            <el-image
              v-for="(a, i) in images"
              :key="a.id"
              :src="a.url"
              :preview-src-list="imageUrls"
              :initial-index="i"
              fit="cover"
              class="shot"
              preview-teleported
            >
              <template #error><div class="shot-fallback">图片加载失败</div></template>
            </el-image>
            <p v-if="images.length > 1" class="dim">共 {{ images.length }} 张，点击可左右翻看</p>
          </div>
          <div v-for="v in videos" :key="v.id" class="video-wrap">
            <video :src="v.url" controls playsinline preload="metadata" class="video" />
            <div class="video-meta">
              <span class="dim">{{ v.caption || '演示视频' }} · {{ fmtSize(v.sizeBytes) }}</span>
              <el-button v-if="item.canEdit" text size="small" @click="removeAsset(v)">删除</el-button>
            </div>
          </div>
          <div v-if="item.canEdit && images.length" class="asset-foot">
            <el-button
              v-for="a in images"
              :key="'del-' + a.id"
              text
              size="small"
              @click="removeAsset(a)"
            >删除图片 {{ fmtSize(a.sizeBytes) }}</el-button>
          </div>
        </div>
        <el-empty v-else description="还没有演示素材：可上传录屏/截图，或按条目里的演示地址自动截图" :image-size="60">
          <el-button :loading="uploading" @click="pickFile">上传第一个素材</el-button>
        </el-empty>
      </section>

      <el-dialog v-model="captureOpen" title="按演示地址自动截图" width="520px">
        <el-form label-position="top">
          <el-form-item label="页面地址">
            <el-input v-model="captureUrl" placeholder="https://…" />
          </el-form-item>
        </el-form>
        <p class="dim">
          后端会用本机无头浏览器渲染该地址并保存为截图。只对能匿名访问的 Web 页面有效；
          需要登录的系统、内网地址与桌面端界面请改用「上传图片 / 视频」。
        </p>
        <template #footer>
          <el-button @click="captureOpen = false">取消</el-button>
          <el-button type="primary" :loading="capturing" @click="doCapture">开始截图</el-button>
        </template>
      </el-dialog>

      <el-drawer v-model="agentOpen" title="给 Agent 用的开发资料" :size="agentDrawerSize">
        <div v-loading="agentLoading" class="agent-wrap">
          <template v-if="agentDoc">
            <p class="dim">
              这是一份技能加载器可直接读取的 SKILL.md：什么时候用、硬规则、可复制的实现、反例、验证清单都在里面。
              放进技能目录后，Agent 在任务与描述匹配时自动加载，不需要每次把它贴进提示词。
            </p>
            <div class="agent-file mono">skills/{{ agentDoc.slug }}/SKILL.md</div>
            <pre class="agent-preview">{{ agentDoc.markdown }}</pre>
          </template>
          <el-empty v-else description="正在生成…" :image-size="60" />
        </div>
        <template #footer>
          <el-button :disabled="!agentDoc" @click="copyAgentDoc">复制全文</el-button>
          <el-button type="primary" :disabled="!agentDoc" @click="downloadAgentDoc">下载 SKILL.md</el-button>
        </template>
      </el-drawer>

      <el-dialog v-model="editOpen" title="编辑代码亮点" width="720px" top="5vh">
        <el-form label-position="top">
          <el-form-item label="标题" required>
            <el-input v-model="edit.title" maxlength="300" />
          </el-form-item>
          <div class="form-grid">
            <el-form-item label="语言">
              <el-input v-model="edit.language" />
            </el-form-item>
            <el-form-item label="区域">
              <el-select v-model="edit.area">
                <el-option v-for="a in AREAS" :key="a.value" :label="a.label" :value="a.value" />
              </el-select>
            </el-form-item>
            <el-form-item label="设计手法">
              <el-input v-model="edit.pattern" />
            </el-form-item>
            <el-form-item label="标签（逗号分隔）">
              <el-input v-model="edit.tags" />
            </el-form-item>
            <el-form-item label="文件路径">
              <el-input v-model="edit.sourcePath" />
            </el-form-item>
            <el-form-item label="展示标签（有来源客户时忽略）">
              <el-input v-model="edit.maskedClient" maxlength="40" placeholder="例如：本团队内部实现" />
            </el-form-item>
          </div>
          <el-form-item label="在系统里负责什么">
            <el-input v-model="edit.role" type="textarea" :rows="2" />
          </el-form-item>
          <el-form-item label="为什么值得学">
            <el-input v-model="edit.reason" type="textarea" :rows="3" />
          </el-form-item>
          <el-form-item label="代码片段">
            <el-input v-model="edit.snippet" type="textarea" :rows="10" class="mono" />
          </el-form-item>
          <el-form-item label="演示地址">
            <el-input v-model="edit.demoUrl" placeholder="https://…" />
          </el-form-item>
        </el-form>
        <template #footer>
          <el-button @click="editOpen = false">取消</el-button>
          <el-button type="primary" :loading="saving" @click="saveEdit">保存</el-button>
        </template>
      </el-dialog>
    </template>
  </div>
</template>

<style scoped>
.detail { display: flex; flex-direction: column; gap: 12px; max-width: 1080px; }

.head { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.head-left { display: flex; flex-direction: column; gap: 6px; min-width: 0; }
.title { margin: 0; font-size: 18px; font-weight: 650; color: var(--ant-text); }
.meta { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.head-actions { display: flex; gap: 8px; align-items: center; }

.pill {
  font-size: 11.5px; line-height: 20px; padding: 0 8px; border-radius: 4px;
  background: var(--ant-primary-bg); color: var(--ant-primary-active); border: 1px solid var(--ant-primary-border);
}
.pill-plain { background: #fafafa; color: var(--ant-text-secondary); border-color: var(--ant-border-secondary); }
.pill-area { background: #f6ffed; color: #237804; border-color: var(--ant-success-border); }
.masked {
  font-size: 11.5px; color: var(--ant-text-tertiary);
  border: 1px dashed var(--ant-border); border-radius: 20px; padding: 1px 8px;
}
.dim { color: var(--ant-text-tertiary); font-size: 12px; }

.card {
  background: var(--ant-bg-container);
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  padding: 14px 16px;
}
.card-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 10px; }
.card-title { margin: 0; font-size: 13px; font-weight: 600; color: var(--ant-text); }
.path { font-size: 12px; color: var(--ant-text-tertiary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 60%; }

.code { display: flex; background: #fafafa; border: 1px solid var(--ant-border-secondary); border-radius: var(--radius-sm); overflow: auto; max-height: 520px; }
.gutter {
  flex: 0 0 auto; padding: 10px 8px 10px 12px; text-align: right;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px; line-height: 20px; color: var(--ant-text-tertiary);
  background: #f5f5f5; border-right: 1px solid var(--ant-border-secondary); user-select: none;
}
.gutter span { display: block; }
.code-body { margin: 0; padding: 10px 14px; font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: 12px; line-height: 20px; color: var(--ant-text); }
.code-body code { white-space: pre; }

.reason { margin: 8px 0 0; font-size: 13.5px; line-height: 22px; color: var(--ant-text-secondary); white-space: pre-wrap; }
.role-text { margin: 8px 0 0; font-size: 13.5px; line-height: 22px; color: var(--ant-text); white-space: pre-wrap; }
.tags { display: flex; gap: 6px; flex-wrap: wrap; margin-top: 10px; }
.tag { font-size: 11.5px; color: var(--ant-text-tertiary); background: #fafafa; border-radius: 3px; padding: 1px 6px; }

.demos { display: flex; flex-direction: column; gap: 12px; }
.gallery { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
.shot { width: 180px; height: 120px; border-radius: var(--radius-sm); border: 1px solid var(--ant-border-secondary); cursor: zoom-in; }
.shot-fallback { display: flex; align-items: center; justify-content: center; height: 100%; font-size: 12px; color: var(--ant-text-tertiary); }
.video-wrap { display: flex; flex-direction: column; gap: 6px; }
.video { width: 100%; max-height: 520px; border-radius: var(--radius-sm); background: #000; }
.video-meta { display: flex; align-items: center; justify-content: space-between; }
.asset-foot { display: flex; gap: 4px; flex-wrap: wrap; }
.hidden-input { display: none; }

.form-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0 14px; }

.agent-wrap { min-height: 200px; }
.agent-file {
  margin: 8px 0; padding: 6px 10px; font-size: 12px; color: var(--ant-text-secondary);
  background: #fafafa; border: 1px solid var(--ant-border-secondary); border-radius: 4px;
}
.agent-preview {
  margin: 0; padding: 12px 14px; max-height: calc(100vh - 260px); overflow: auto;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px; line-height: 20px; white-space: pre-wrap; word-break: break-word;
  color: var(--ant-text); background: #fafafa; border-radius: 4px;
}
.mono { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; }

@media (max-width: 768px) {
  .shot { width: 100%; height: 160px; }
  .form-grid { grid-template-columns: minmax(0, 1fr); }
}
</style>

<style>
/* v-html 注入的高亮内容不带 scoped 属性，token 颜色单独声明 */
.code-body .tok-kw { color: #0958d9; }
.code-body .tok-str { color: #237804; }
.code-body .tok-com { color: #8c8c8c; font-style: italic; }
.code-body .tok-num { color: #ad6800; }
</style>
