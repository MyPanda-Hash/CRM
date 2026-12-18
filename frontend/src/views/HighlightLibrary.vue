<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { agentDocApi, clientApi, codeApi, highlightApi } from '@/api'
import { filenameFromResponse, saveBlob } from '@/utils/download'
import { CODE_EXTS, extOf } from '@/utils/highlight'

const router = useRouter()

const items = ref([])
const loading = ref(false)
const filters = reactive({ q: '', language: '', tag: '', pattern: '', area: '' })

const AREAS = [
  { value: 'FRONTEND', label: '前端' },
  { value: 'BACKEND', label: '后端' },
  { value: 'OTHER', label: '其他' }
]
const AREA_LABEL = { FRONTEND: '前端', BACKEND: '后端', OTHER: '其他' }
function areaLabel(v) {
  return AREA_LABEL[v] || '后端'
}

const VERDICT_TEXT = { RECOMMEND: '建议入库', MAYBE: '可参考', SKIP: '不建议' }
function verdictText(v) {
  return VERDICT_TEXT[v] || '可参考'
}
const pickedCount = computed(() => scan.candidates.filter((c) => c.checked).length)

const languages = computed(() => {
  const set = new Set(items.value.map((i) => i.language).filter(Boolean))
  return Array.from(set).sort()
})
const patterns = computed(() => {
  const set = new Set(items.value.map((i) => i.pattern).filter(Boolean))
  return Array.from(set).sort()
})

async function load() {
  loading.value = true
  try {
    items.value = await highlightApi.list({
      q: filters.q.trim() || undefined,
      area: filters.area || undefined,
      language: filters.language || undefined,
      tag: filters.tag.trim() || undefined,
      pattern: filters.pattern || undefined
    })
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loading.value = false
  }
}

function resetFilters() {
  filters.q = ''
  filters.language = ''
  filters.tag = ''
  filters.pattern = ''
  filters.area = ''
  load()
}

function fmtDate(v) {
  if (!v) return '—'
  const d = new Date(v)
  if (Number.isNaN(d.getTime())) return '—'
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}

// ===== 扫描：圈定范围 → 后台分析 → 候选入库 =====
const scanOpen = ref(false)
const scan = reactive({
  step: 1,
  clients: [],
  clientId: null,
  sources: [],
  sourceId: null,
  path: '',
  nodes: [],
  loadingNodes: false,
  selected: [],
  job: null,
  running: false,
  candidates: [],
  picked: [],
  importing: false,
  summary: ''
})
let timer = null

async function openScan() {
  scanOpen.value = true
  scan.step = 1
  scan.clientId = null
  scan.sources = []
  scan.sourceId = null
  scan.path = ''
  scan.nodes = []
  scan.selected = []
  scan.job = null
  scan.candidates = []
  scan.picked = []
  scan.running = false
  scan.summary = ''
  if (!scan.clients.length) {
    try {
      scan.clients = await clientApi.list()
    } catch (e) {
      ElMessage.error(e.message)
    }
  }
}

async function onClientChange() {
  scan.sources = []
  scan.sourceId = null
  scan.nodes = []
  scan.selected = []
  scan.path = ''
  if (!scan.clientId) return
  try {
    scan.sources = await codeApi.sources(scan.clientId)
  } catch (e) {
    ElMessage.error(e.message)
  }
}

async function onSourceChange() {
  scan.selected = []
  scan.nodes = []
  scan.path = ''
  if (!scan.sourceId) return
  await browse('')
}

async function browse(path) {
  scan.loadingNodes = true
  try {
    const nodes = await codeApi.tree(scan.sourceId, path || undefined)
    scan.path = path || ''
    scan.nodes = nodes || []
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    scan.loadingNodes = false
  }
}

function enterDir(node) {
  browse(node.path)
}

function up() {
  if (!scan.path) return
  const idx = scan.path.lastIndexOf('/')
  browse(idx > 0 ? scan.path.slice(0, idx) : '')
}

function isCode(name) {
  return CODE_EXTS.includes(extOf(name))
}

function toggleFile(node) {
  const i = scan.selected.indexOf(node.path)
  if (i >= 0) scan.selected.splice(i, 1)
  else scan.selected.push(node.path)
}

function isSelected(path) {
  return scan.selected.includes(path)
}

function addCurrentDir() {
  if (!scan.path) {
    ElMessage.warning('已经在根目录；根目录通常文件太多，请进入具体子目录再选')
    return
  }
  if (!scan.selected.includes(scan.path)) scan.selected.push(scan.path)
}

function removeSelected(p) {
  const i = scan.selected.indexOf(p)
  if (i >= 0) scan.selected.splice(i, 1)
}

async function startScan() {
  if (!scan.sourceId || !scan.selected.length) {
    ElMessage.warning('先选代码来源，再圈定目录或文件')
    return
  }
  scan.running = true
  scan.job = null
  scan.candidates = []
  scan.picked = []
  scan.summary = ''
  scan.step = 2
  try {
    const job = await highlightApi.scanStart({ codeSourceId: scan.sourceId, paths: scan.selected })
    scan.job = job
    pollJob(job.id)
  } catch (e) {
    ElMessage.error(e.message)
    scan.running = false
    scan.step = 1
  }
}

function pollJob(id) {
  stopPoll()
  timer = setInterval(async () => {
    try {
      const job = await highlightApi.scanGet(id)
      scan.job = job
      if (job.status === 'READY') {
        stopPoll()
        scan.running = false
        scan.step = 3
        try {
          const parsed = JSON.parse(job.resultJson || '{}')
          const list = Array.isArray(parsed) ? parsed : (parsed.candidates || [])
          scan.summary = Array.isArray(parsed) ? '' : (parsed.summary || '')
          scan.candidates = list.map((c) => ({
            ...c,
            verdict: c.verdict || 'MAYBE',
            checked: c.verdict === 'RECOMMEND'
          }))
        } catch {
          scan.candidates = []
          scan.summary = ''
        }
        if (!scan.candidates.length && !scan.summary) {
          ElMessage.info('没有发现值得入库的亮点，可以换个范围再试')
        }
      } else if (job.status === 'FAILED') {
        stopPoll()
        scan.running = false
        ElMessage.error(job.message || '扫描失败')
      }
    } catch {
      /* 单次轮询失败忽略，下一轮再试 */
    }
  }, 2500)
}

function stopPoll() {
  if (timer) {
    clearInterval(timer)
    timer = null
  }
}

function joinTags(tags) {
  return Array.isArray(tags) ? tags.join(',') : (tags || '')
}

async function importPicked() {
  const chosen = scan.candidates.filter((c) => c.checked)
  if (!chosen.length) {
    ElMessage.warning('先勾选要入库的候选')
    return
  }
  scan.importing = true
  try {
    for (const c of chosen) {
      await highlightApi.create({
        clientId: scan.clientId,
        codeSourceId: scan.sourceId,
        sourcePath: c.path,
        language: c.language || extOf(c.path),
        title: c.title,
        snippet: c.snippet,
        startLine: c.startLine || null,
        reason: c.reason,
        role: c.role || null,
        pattern: c.pattern,
        tags: joinTags(c.tags).split(',').map((s) => s.trim()).filter(Boolean)
      })
    }
    ElMessage.success(`已入库 ${chosen.length} 条`)
    scanOpen.value = false
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    scan.importing = false
  }
}

// ===== 手动新增 =====
const manualOpen = ref(false)
const manualSaving = ref(false)
const manual = reactive({ clients: [], clientId: null, title: '', language: 'java', area: 'AUTO', pattern: '', tags: '', reason: '', snippet: '', sourcePath: '', demoUrl: '', maskedClient: '' })

async function openManual() {
  manualOpen.value = true
  manual.title = ''
  manual.pattern = ''
  manual.tags = ''
  manual.reason = ''
  manual.snippet = ''
  manual.sourcePath = ''
  manual.demoUrl = ''
  manual.maskedClient = ''
  manual.area = 'AUTO'
  if (!manual.clients.length) {
    try {
      manual.clients = await clientApi.list()
    } catch (e) {
      ElMessage.error(e.message)
    }
  }
}

async function saveManual() {
  if (!manual.title.trim()) {
    ElMessage.warning('请填写标题')
    return
  }
  manualSaving.value = true
  try {
    await highlightApi.create({
      clientId: manual.clientId || null,
      title: manual.title,
      language: manual.language,
      pattern: manual.pattern || null,
      tags: manual.tags.split(',').map((s) => s.trim()).filter(Boolean),
      reason: manual.reason,
      snippet: manual.snippet,
      sourcePath: manual.sourcePath || null,
      demoUrl: manual.demoUrl || null,
      maskedClient: manual.maskedClient.trim() || null,
      area: manual.area === 'AUTO' ? null : manual.area
    })
    ElMessage.success('已入库')
    manualOpen.value = false
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    manualSaving.value = false
  }
}

// ===== 导出 Agent 开发资料：勾选条目 → zip / 索引 md / bundle.json / 一键落盘 =====
// 固定 640px 在手机上会被裁掉右半边，用 min() 让它跟着视口收
const agentDialogWidth = 'min(640px, calc(100vw - 24px))'
const agentOpen = ref(false)
const agentPicked = ref([])
const agentAll = ref(true)
const downloadingAgent = ref(false)
const installingAgent = ref(false)
const installResult = ref(null)

function openAgentKit() {
  agentOpen.value = true
  installResult.value = null
  agentAll.value = true
  agentPicked.value = items.value.map((i) => i.id)
}

function toggleAgentAll(val) {
  agentPicked.value = val ? items.value.map((i) => i.id) : []
}

async function downloadKit(format) {
  if (!agentPicked.value.length) return
  downloadingAgent.value = true
  try {
    const res = await agentDocApi.kit({ ids: agentPicked.value.join(','), format })
    const name = filenameFromResponse(res, format)
    saveBlob(res.data, name)
    ElMessage.success('已开始下载 ' + name)
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    downloadingAgent.value = false
  }
}

async function installAgentKit() {
  if (!agentPicked.value.length) return
  installingAgent.value = true
  try {
    installResult.value = await agentDocApi.install(agentPicked.value)
    ElMessage.success('已写入 ' + installResult.value.count + ' 个技能')
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    installingAgent.value = false
  }
}

onMounted(load)
onBeforeUnmount(stopPoll)
</script>

<template>
  <section class="page">
    <div class="toolbar">
      <div class="toolbar-left">
        <el-input
          v-model="filters.q"
          placeholder="搜索标题 / 说明 / 片段"
          clearable
          class="search"
          @keyup.enter="load"
          @clear="load"
        >
          <template #prefix><el-icon><Search /></el-icon></template>
        </el-input>
        <el-select v-model="filters.area" placeholder="全部区域" clearable class="sel" @change="load">
          <el-option v-for="a in AREAS" :key="a.value" :label="a.label" :value="a.value" />
        </el-select>
        <el-select v-model="filters.language" placeholder="全部语言" clearable class="sel" @change="load">
          <el-option v-for="l in languages" :key="l" :label="l" :value="l" />
        </el-select>
        <el-select v-model="filters.pattern" placeholder="全部手法" clearable class="sel" @change="load">
          <el-option v-for="p in patterns" :key="p" :label="p" :value="p" />
        </el-select>
        <el-input v-model="filters.tag" placeholder="标签" clearable class="tag-input" @keyup.enter="load" @clear="load" />
        <el-button @click="load">搜索</el-button>
        <el-button v-if="filters.q || filters.language || filters.tag || filters.pattern || filters.area" text @click="resetFilters">清空</el-button>
      </div>
      <div class="toolbar-right">
        <span v-if="!loading" class="count">{{ items.length }} 条沉淀</span>
        <el-button @click="openAgentKit">导出 Agent 资料</el-button>
        <el-button @click="openManual">手动新增</el-button>
        <el-button type="primary" @click="openScan">从客户代码挖掘</el-button>
      </div>
    </div>

    <div v-loading="loading" class="grid-wrap">
      <div v-if="items.length" class="grid">
        <article
          v-for="h in items"
          :key="h.id"
          class="card hl-card"
          @click="router.push(`/highlights/${h.id}`)"
        >
          <header class="hl-head">
            <h3 class="hl-title">{{ h.title }}</h3>
            <span class="masked">{{ h.maskedClient || '某客户' }}</span>
          </header>
          <p class="hl-meta">
            <span class="pill pill-area">{{ areaLabel(h.area) }}</span>
            <span class="pill">{{ h.language || 'text' }}</span>
            <span v-if="h.pattern" class="pill pill-plain">{{ h.pattern }}</span>
            <span v-if="h.startLine" class="num dim">L{{ h.startLine }}</span>
          </p>
          <p v-if="h.reason" class="hl-reason">{{ h.reason }}</p>
          <div v-if="h.tags && h.tags.length" class="hl-tags">
            <span v-for="t in h.tags" :key="t" class="tag">{{ t }}</span>
          </div>
          <footer class="hl-foot">
            <span class="num dim">{{ fmtDate(h.createdAt) }}</span>
            <span class="enter">查看 <el-icon><ArrowRight /></el-icon></span>
          </footer>
        </article>
      </div>
      <el-empty v-else-if="!loading" description="还没有沉淀的代码亮点" :image-size="80">
        <el-button type="primary" @click="openScan">从客户代码里挖一批</el-button>
      </el-empty>
    </div>

    <!-- 扫描抽屉 -->
    <el-drawer v-model="scanOpen" title="从客户代码挖掘亮点" size="760px" @closed="stopPoll">
      <div class="scan">
        <div class="scan-row">
          <label class="scan-field">
            <span>客户</span>
            <el-select v-model="scan.clientId" placeholder="选择客户" @change="onClientChange">
              <el-option v-for="c in scan.clients" :key="c.id" :label="c.name" :value="c.id" />
            </el-select>
          </label>
          <label class="scan-field">
            <span>代码来源</span>
            <el-select v-model="scan.sourceId" placeholder="选择代码来源" :disabled="!scan.sources.length" @change="onSourceChange">
              <el-option
                v-for="s in scan.sources"
                :key="s.id"
                :label="`${s.name}（${s.kind === 'PULLED' ? '仓库' : '上传'}，${s.fileCount || 0} 文件）`"
                :value="s.id"
              />
            </el-select>
          </label>
        </div>

        <template v-if="scan.sourceId && scan.step === 1">
          <div class="browse-bar">
            <el-button text :disabled="!scan.path" @click="up"><el-icon><ArrowLeft /></el-icon> 上一级</el-button>
            <span class="path mono">/{{ scan.path }}</span>
            <div class="browse-actions">
              <el-button size="small" @click="addCurrentDir">把当前目录加入范围</el-button>
            </div>
          </div>
          <div v-loading="scan.loadingNodes" class="nodes">
            <div
              v-for="n in scan.nodes"
              :key="n.path"
              class="node"
              :class="{ dir: n.dir, picked: isSelected(n.path), muted: !n.dir && !isCode(n.name) }"
            >
              <template v-if="n.dir">
                <span class="node-name" @click="enterDir(n)">
                  <el-icon><Folder /></el-icon> {{ n.name }}
                </span>
                <el-button text size="small" @click="scan.selected.push(n.path)">选此目录</el-button>
              </template>
              <template v-else>
                <el-checkbox
                  :model-value="isSelected(n.path)"
                  :disabled="!isCode(n.name)"
                  @change="toggleFile(n)"
                >
                  <span class="node-name">{{ n.name }}</span>
                </el-checkbox>
                <span v-if="!isCode(n.name)" class="dim">非代码</span>
              </template>
            </div>
            <p v-if="!scan.nodes.length" class="dim">空目录</p>
          </div>

          <div class="selected-box">
            <div class="selected-head">
              <span>已圈定 <b class="num">{{ scan.selected.length }}</b> 项（单次最多 12 个文件）</span>
              <el-button size="small" :disabled="!scan.selected.length" @click="scan.selected = []">清空</el-button>
            </div>
            <div class="selected-chips">
              <el-tag
                v-for="p in scan.selected"
                :key="p"
                closable
                size="small"
                @close="removeSelected(p)"
              >{{ p }}</el-tag>
              <span v-if="!scan.selected.length" class="dim">还没有圈定范围</span>
            </div>
          </div>

          <div class="scan-foot">
            <span class="dim">分析成本与范围成正比：目录越大越慢，建议先挑核心模块。</span>
            <el-button type="primary" :disabled="!scan.selected.length" :loading="scan.running" @click="startScan">
              开始分析
            </el-button>
          </div>
        </template>

        <template v-if="scan.step === 2">
          <div class="job-status">
            <el-icon class="is-loading"><Loading /></el-icon>
            <div>
              <p class="job-title">{{ scan.job?.message || '正在分析…' }}</p>
              <p class="dim">模型 {{ scan.job?.model || '—' }} · 文件 {{ scan.job?.fileCount || 0 }} 个 · 通常 30–90 秒</p>
            </div>
          </div>
        </template>

        <template v-if="scan.step === 3">
          <div class="scan-summary">
            <div class="summary-head">
              <span class="summary-title">这批代码在系统里做什么</span>
              <span class="dim">{{ scan.job?.message }}</span>
            </div>
            <p class="summary-text">{{ scan.summary || '模型没有给出总结' }}</p>
          </div>

          <el-table v-if="scan.candidates.length" :data="scan.candidates" :row-style="{ height: '56px' }">
            <el-table-column width="42">
              <template #default="{ row }"><el-checkbox v-model="row.checked" /></template>
            </el-table-column>
            <el-table-column label="建议" width="92">
              <template #default="{ row }">
                <span class="verdict" :class="'verdict-' + row.verdict.toLowerCase()">{{ verdictText(row.verdict) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="标题（可改）" min-width="180">
              <template #default="{ row }"><el-input v-model="row.title" size="small" /></template>
            </el-table-column>
            <el-table-column label="在系统里的职责 / 影响" min-width="260">
              <template #default="{ row }">
                <p class="cell-role">{{ row.role || '—' }}</p>
                <p class="cell-impact">影响：{{ row.impact || '—' }}</p>
              </template>
            </el-table-column>
            <el-table-column label="理由 / 手法" min-width="220">
              <template #default="{ row }">
                <p class="cell-impact">{{ row.verdictReason || row.reason }}</p>
                <el-input v-model="row.pattern" size="small" placeholder="设计手法" class="mt6" />
              </template>
            </el-table-column>
          </el-table>
          <el-empty
            v-else
            :image-size="50"
            :description="scan.summary ? '这次没有达到入库标准的代码，原因见上方总结' : '没有产生候选'"
          />
          <div class="scan-foot">
            <span class="dim">只有「建议入库」的候选默认勾选；入库时客户名会自动脱敏。</span>
            <el-button type="primary" :disabled="!pickedCount" :loading="scan.importing" @click="importPicked">
              入库选中{{ pickedCount ? `（${pickedCount}）` : '' }}
            </el-button>
          </div>
        </template>
      </div>
    </el-drawer>

    <!-- 手动新增 -->
    <el-dialog v-model="agentOpen" title="导出为 Agent 开发资料" :width="agentDialogWidth" top="6vh">
      <p class="dim">
        每条亮点会生成一份 SKILL.md：什么时候用、硬规则、可直接复制的实现、反例、验证清单。
        产物结构是 <span class="mono">skills/&lt;name&gt;/SKILL.md</span>，整目录放进技能目录后，
        Agent 会在任务与描述匹配时自动加载，不用每次贴提示词。
      </p>
      <div class="agent-pick">
        <div class="agent-pick-head">
          <el-checkbox v-model="agentAll" @change="toggleAgentAll">全选（当前 {{ items.length }} 条）</el-checkbox>
          <span class="dim">已选 {{ agentPicked.length }} 条</span>
        </div>
        <el-checkbox-group v-model="agentPicked" class="agent-list">
          <el-checkbox v-for="it in items" :key="it.id" :value="it.id" class="agent-item">
            <span class="agent-item-title">{{ it.title }}</span>
            <span class="dim">{{ areaLabel(it.area) }} · {{ it.language || 'text' }}</span>
          </el-checkbox>
        </el-checkbox-group>
      </div>
      <div class="agent-where">
        <div class="agent-where-row"><span class="mono">~/.dsh/skills/</span><span class="dim">DSH</span></div>
        <div class="agent-where-row"><span class="mono">~/.claude/skills/</span><span class="dim">Claude Code</span></div>
        <p class="dim mt6">拷完重新加载会话即可生效；不想装技能就把索引 md 追加到项目的 AGENTS.md。</p>
      </div>
      <div v-if="installResult" class="agent-done">
        已写入 {{ installResult.count }} 个技能到
        <span class="mono">{{ installResult.dir }}</span>
      </div>
      <template #footer>
        <el-button :disabled="!agentPicked.length" @click="downloadKit('md')">索引 md</el-button>
        <el-button :disabled="!agentPicked.length" @click="downloadKit('json')">bundle.json</el-button>
        <el-button :loading="installingAgent" :disabled="!agentPicked.length" @click="installAgentKit">一键落盘到本机</el-button>
        <el-button type="primary" :loading="downloadingAgent" :disabled="!agentPicked.length" @click="downloadKit('zip')">下载 zip</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="manualOpen" title="手动新增代码亮点" width="620px">
      <el-form label-position="top">
        <div class="form-grid">
          <el-form-item label="标题" required>
            <el-input v-model="manual.title" maxlength="300" placeholder="这条设计叫什么" />
          </el-form-item>
          <el-form-item label="来源客户（脱敏用）">
            <el-select v-model="manual.clientId" clearable placeholder="不指定">
              <el-option v-for="c in manual.clients" :key="c.id" :label="c.name" :value="c.id" />
            </el-select>
          </el-form-item>
          <el-form-item label="语言">
            <el-input v-model="manual.language" placeholder="java / vue / sql" />
          </el-form-item>
          <el-form-item label="区域">
            <el-select v-model="manual.area">
              <el-option value="AUTO" label="自动（按语言判断）" />
              <el-option v-for="a in AREAS" :key="a.value" :label="a.label" :value="a.value" />
            </el-select>
          </el-form-item>
          <el-form-item label="设计手法">
            <el-input v-model="manual.pattern" placeholder="策略模式 / 幂等 / 索引优化" />
          </el-form-item>
          <el-form-item label="展示标签（无来源客户时生效）">
            <el-input v-model="manual.maskedClient" maxlength="40" placeholder="例如：本团队内部实现" />
          </el-form-item>
        </div>
        <el-form-item label="标签（逗号分隔）">
          <el-input v-model="manual.tags" placeholder="并发,缓存,可测试" />
        </el-form-item>
        <el-form-item label="为什么值得学">
          <el-input v-model="manual.reason" type="textarea" :rows="2" />
        </el-form-item>
        <el-form-item label="代码片段">
          <el-input v-model="manual.snippet" type="textarea" :rows="8" class="mono" />
        </el-form-item>
        <el-form-item label="演示地址（可选）">
          <el-input v-model="manual.demoUrl" placeholder="https://…" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="manualOpen = false">取消</el-button>
        <el-button type="primary" :loading="manualSaving" @click="saveManual">入库</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>
.page { display: flex; flex-direction: column; gap: 14px; }

.toolbar { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.toolbar-left { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.toolbar-right { display: flex; align-items: center; gap: 8px; }
.search { width: 240px; }
.sel { width: 130px; }
.tag-input { width: 110px; }
.count { font-size: 12.5px; color: var(--ant-text-tertiary); }

.grid-wrap { min-height: 220px; }
.grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(300px, 1fr)); gap: 12px; }

.hl-card {
  background: var(--ant-bg-container);
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  padding: 14px;
  display: flex; flex-direction: column; gap: 8px;
  cursor: pointer;
  transition: border-color 0.12s ease, box-shadow 0.12s ease;
}
.hl-card:hover { border-color: var(--ant-primary-border); box-shadow: 0 2px 8px rgba(0, 0, 0, 0.06); }

.hl-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 8px; }
.hl-title {
  margin: 0; font-size: 14px; font-weight: 600; line-height: 22px; color: var(--ant-text);
  display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden;
}
.masked {
  flex: 0 0 auto; font-size: 11.5px; color: var(--ant-text-tertiary);
  border: 1px dashed var(--ant-border); border-radius: 20px; padding: 1px 8px; white-space: nowrap;
}

.hl-meta { margin: 0; display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.pill {
  font-size: 11.5px; line-height: 19px; padding: 0 7px; border-radius: 4px;
  background: var(--ant-primary-bg); color: var(--ant-primary-active); border: 1px solid var(--ant-primary-border);
}
.pill-plain { background: #fafafa; color: var(--ant-text-secondary); border-color: var(--ant-border-secondary); }
.pill-area { background: #f6ffed; color: #237804; border-color: var(--ant-success-border); }

.hl-reason {
  margin: 0; font-size: 12.5px; color: var(--ant-text-secondary); line-height: 20px;
  display: -webkit-box; -webkit-line-clamp: 3; -webkit-box-orient: vertical; overflow: hidden;
}
.hl-tags { display: flex; gap: 6px; flex-wrap: wrap; }
.tag { font-size: 11.5px; color: var(--ant-text-tertiary); background: #fafafa; border-radius: 3px; padding: 1px 6px; }

.hl-foot {
  margin-top: auto; padding-top: 8px; border-top: 1px solid var(--ant-border-secondary);
  display: flex; align-items: center; justify-content: space-between;
  font-size: 12px; color: var(--ant-text-tertiary);
}
.enter { display: inline-flex; align-items: center; gap: 2px; color: var(--ant-primary); }
.dim { color: var(--ant-text-tertiary); font-size: 12px; }

/* 扫描抽屉 */
.scan { display: flex; flex-direction: column; gap: 12px; }
.scan-row { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.scan-field { display: flex; flex-direction: column; gap: 6px; font-size: 12.5px; color: var(--ant-text-tertiary); }

.browse-bar { display: flex; align-items: center; gap: 8px; }
.path { flex: 1; font-size: 12px; color: var(--ant-text-secondary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.nodes { border: 1px solid var(--ant-border-secondary); border-radius: var(--radius); max-height: 280px; overflow: auto; }
.node {
  display: flex; align-items: center; justify-content: space-between; gap: 8px;
  padding: 7px 12px; border-bottom: 1px solid var(--ant-border-secondary); font-size: 13px;
}
.node:last-child { border-bottom: 0; }
.node.picked { background: var(--ant-primary-bg); }
.node.muted .node-name { color: var(--ant-text-tertiary); }
.node-name { display: inline-flex; align-items: center; gap: 6px; cursor: pointer; }
.node.dir .node-name { font-weight: 500; }

.selected-box { border: 1px solid var(--ant-border-secondary); border-radius: var(--radius); padding: 10px 12px; }
.selected-head { display: flex; align-items: center; justify-content: space-between; font-size: 12.5px; color: var(--ant-text-secondary); margin-bottom: 8px; }
.selected-chips { display: flex; flex-wrap: wrap; gap: 6px; }

.scan-foot { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.job-status { display: flex; align-items: flex-start; gap: 10px; padding: 16px 4px; }
.job-title { margin: 0 0 4px; font-size: 13.5px; color: var(--ant-text); }

.scan-summary {
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  background: #fafafa;
  padding: 10px 12px;
  margin-bottom: 10px;
}
.summary-head { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.summary-title { font-size: 12.5px; font-weight: 600; color: var(--ant-text-secondary); }
.summary-text { margin: 6px 0 0; font-size: 13px; line-height: 20px; color: var(--ant-text); white-space: pre-wrap; }

.verdict {
  display: inline-block; font-size: 12px; line-height: 20px; padding: 0 8px;
  border-radius: 4px; border: 1px solid transparent; white-space: nowrap;
}
.verdict-recommend { background: var(--ant-success-bg); color: #237804; border-color: var(--ant-success-border); }
.verdict-maybe { background: #fafafa; color: var(--ant-text-secondary); border-color: var(--ant-border); }
.verdict-skip { background: var(--ant-error-bg); color: #a8071a; border-color: var(--ant-error-border); }

.cell-role { margin: 0; font-size: 12.5px; line-height: 18px; color: var(--ant-text); }
.cell-impact { margin: 2px 0 0; font-size: 12px; line-height: 18px; color: var(--ant-text-tertiary); }
.mt6 { margin-top: 6px; }

.form-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0 14px; }

.agent-pick { margin-top: 10px; border: 1px solid var(--ant-border-secondary); border-radius: 4px; }
.agent-pick-head {
  display: flex; align-items: center; justify-content: space-between;
  padding: 6px 12px; background: #fafafa; border-bottom: 1px solid var(--ant-border-secondary);
}
/* 高度跟视口走：手机上固定 300px 会把底部按钮挤到屏幕外 */
.agent-list { display: block; max-height: min(300px, 34vh); overflow: auto; padding: 6px 12px; }
.agent-item { display: flex; align-items: center; width: 100%; height: 30px; }
.agent-item-title { margin-right: 8px; font-size: 13px; color: var(--ant-text); }
.agent-where { margin-top: 10px; }
.agent-where-row { display: flex; align-items: baseline; gap: 8px; font-size: 12.5px; line-height: 20px; }
.agent-done {
  margin-top: 10px; padding: 8px 10px; font-size: 12.5px; line-height: 20px;
  color: #237804; background: var(--ant-success-bg); border: 1px solid var(--ant-success-border); border-radius: 4px;
}
.mono { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; }

@media (max-width: 768px) {
  .search, .sel, .tag-input { width: 100%; }
  .scan-row, .form-grid { grid-template-columns: minmax(0, 1fr); }
  .grid { grid-template-columns: minmax(0, 1fr); }
}
</style>
