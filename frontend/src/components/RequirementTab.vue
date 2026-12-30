<script setup>
import { computed, nextTick, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { aiApi, requirementApi, requirementBatchApi } from '@/api'
import RequirementRefineDrawer from '@/components/RequirementRefineDrawer.vue'

const props = defineProps({
  clientId: { type: Number, required: true },
  projects: { type: Array, default: () => [] }
})
const emit = defineEmits(['changed'])
const router = useRouter()

const STATUS = [
  { value: 'PENDING', label: '待处理' },
  { value: 'DOING', label: '进行中' },
  { value: 'DONE', label: '已完成' },
  { value: 'DROPPED', label: '已放弃' }
]
const PRIORITY = [
  { value: 'HIGH', label: '高' },
  { value: 'MEDIUM', label: '中' },
  { value: 'LOW', label: '低' }
]
const TYPES = [
  { value: 'NEW', label: '新增' },
  { value: 'CHANGE', label: '变更' },
  { value: 'DEFECT', label: '缺陷' }
]

const rows = ref([])
const loading = ref(false)
const statusFilter = ref('')
const keyword = ref('')

const dialog = ref(false)
const saving = ref(false)
const form = ref({})

// 统一复用「需求修正 + AI 提问深化」抽屉
const refineOpen = ref(false)
const activeReq = ref(null)

const suggestOpen = ref(false)
const suggesting = ref(false)
const candidates = ref([])
const picked = ref([])
const candTable = ref(null)
const suggestMeta = ref({ scannedDocs: 0, skippedDuplicates: 0, model: '', sourceChars: 0, mode: 'docs' })
const importing = ref(false)
const projectFilter = ref(null)

// AI 需求导入：把零散调研记录整段粘进来，拆成候选再勾选入库
const importOpen = ref(false)
const pasteText = ref('')
const splitting = ref(false)
const pasteFile = ref('')
const textFileInput = ref(null)

const doneCount = computed(() => rows.value.filter((r) => r.status === 'DONE').length)
const categories = computed(() => [...new Set(rows.value.map((r) => r.category).filter(Boolean))])

function qaRounds(r) {
  if (!r?.qaHistoryJson) return 0
  try {
    const a = JSON.parse(r.qaHistoryJson)
    return Array.isArray(a) ? a.length : 0
  } catch { return 0 }
}

function labelOf(list, v) {
  return list.find((x) => x.value === v)?.label || v || '—'
}
function typeTone(v) {
  return { NEW: 'new', CHANGE: 'change', DEFECT: 'defect' }[v] || 'new'
}
function priorityTone(v) {
  return { HIGH: 'high', MEDIUM: 'mid', LOW: 'low' }[v] || 'mid'
}
function statusTone(v) {
  return { PENDING: 'pending', DOING: 'doing', DONE: 'done', DROPPED: 'dropped' }[v] || 'pending'
}

async function load() {
  loading.value = true
  try {
    rows.value = await requirementApi.list(props.clientId, {
      status: statusFilter.value || undefined,
      keyword: keyword.value.trim() || undefined,
      projectId: projectFilter.value || undefined
    })
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loading.value = false
  }
}

function openCreate() {
  form.value = {
    category: '', title: '', painPoint: '', detail: '', acceptanceCriteria: '',
    workDays: null, priority: 'MEDIUM', status: 'PENDING', reqType: 'NEW',
    projectId: projectFilter.value || null, nextStep: '', source: 'MANUAL'
  }
  dialog.value = true
}

function openEdit(row) {
  activeReq.value = row
  refineOpen.value = true
}

async function onRefined(updated) {
  await load()
  if (updated?.id) {
    activeReq.value = rows.value.find((r) => r.id === updated.id) || updated
  }
  emit('changed')
}

function goIntake(step = 'collect') {
  router.push({ path: '/intake', query: { clientId: String(props.clientId), step } })
}

async function submit() {
  if (!form.value.title || !form.value.title.trim()) {
    ElMessage.warning('请填写需求标题')
    return
  }
  saving.value = true
  try {
    const payload = { ...form.value, clientId: props.clientId }
    if (payload.id) await requirementApi.update(payload.id, payload)
    else await requirementApi.create(payload)
    ElMessage.success(payload.id ? '已更新' : '已新增')
    dialog.value = false
    await load()
    emit('changed')
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    saving.value = false
  }
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(`删除需求「${row.title}」？`, '删除需求', {
      type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消'
    })
  } catch { return }
  try {
    await requirementApi.remove(row.id)
    ElMessage.success('已删除')
    await load()
    emit('changed')
  } catch (e) {
    ElMessage.error(e.message)
  }
}

/** 候选默认全选：导入零散记录时不该再让人一条条勾 */
function applyCandidates(r, mode) {
  suggestMeta.value = {
    scannedDocs: r.scannedDocs || 0,
    skippedDuplicates: r.skippedDuplicates || 0,
    model: r.model || '',
    sourceChars: r.sourceChars || 0,
    mode
  }
  candidates.value = (r.candidates || []).map((c) => ({
    title: c.title,
    detail: c.detail || '',
    priority: c.priority || 'MEDIUM',
    reqType: c.reqType || 'NEW',
    nextStep: c.nextStep || ''
  }))
  picked.value = []
  suggestOpen.value = true
  nextTick(() => {
    if (!candTable.value) return
    candidates.value.forEach((row) => candTable.value.toggleRowSelection(row, true))
  })
  if (!candidates.value.length) ElMessage.info('AI 没有抽出新需求（可能都已存在）')
}

async function suggest() {
  suggesting.value = true
  candidates.value = []
  picked.value = []
  suggestOpen.value = true
  try {
    const r = await aiApi.suggestRequirements({
      clientId: props.clientId,
      projectId: projectFilter.value || null
    })
    applyCandidates(r, 'docs')
  } catch (e) {
    ElMessage.error(e.message)
    suggestOpen.value = false
  } finally {
    suggesting.value = false
  }
}

function openImport() {
  pasteText.value = ''
  pasteFile.value = ''
  importOpen.value = true
}

function pickTextFile() {
  textFileInput.value?.click()
}

async function onTextFile(e) {
  const file = e.target.files?.[0]
  e.target.value = ''
  if (!file) return
  if (file.size > 2 * 1024 * 1024) {
    ElMessage.error('文件超过 2MB，请直接粘贴关键片段')
    return
  }
  try {
    pasteText.value = await file.text()
    pasteFile.value = file.name
    ElMessage.success('已读取 ' + file.name)
  } catch (err) {
    ElMessage.error('读取失败：' + (err.message || '未知错误'))
  }
}

async function splitPasted() {
  const text = pasteText.value.trim()
  if (!text) {
    ElMessage.warning('先把调研记录粘贴进来，或选择 .txt / .md 文件')
    return
  }
  if (text.length > 40000) {
    ElMessage.warning('内容过长，单次 4 万字以内，建议分两次导入')
    return
  }
  splitting.value = true
  try {
    const r = await aiApi.suggestRequirements({
      clientId: props.clientId,
      projectId: projectFilter.value || null,
      text
    })
    importOpen.value = false
    applyCandidates(r, 'text')
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    splitting.value = false
  }
}

function onPick(sel) {
  picked.value = sel
}

async function importPicked() {
  if (!picked.value.length) {
    ElMessage.warning('先勾选要导入的候选')
    return
  }
  importing.value = true
  try {
    const res = await requirementBatchApi.create({
      clientId: props.clientId,
      projectId: projectFilter.value || null,
      items: picked.value.map((c) => ({
        title: c.title, detail: c.detail, priority: c.priority,
        reqType: c.reqType, nextStep: c.nextStep
      }))
    })
    ElMessage.success(`已导入 ${res.length} 条需求`)
    suggestOpen.value = false
    await load()
    emit('changed')
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    importing.value = false
  }
}

function fmtDate(v) {
  if (!v) return '—'
  const d = new Date(v)
  if (Number.isNaN(d.getTime())) return '—'
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}

onMounted(load)
</script>

<template>
  <div class="req-tab">
    <div class="panel-bar">
      <div class="chips">
        <span class="chip">需求 <b class="num">{{ rows.length }}</b></span>
        <span class="chip">已完成 <b class="num">{{ doneCount }}</b></span>
        <span class="chip hint">零散记录整段粘进来，AI 拆成候选；从资料库抽也可以</span>
      </div>
      <div class="bar-actions">
        <el-button type="primary" plain @click="goIntake('collect')">需求收集 / 语音导入</el-button>
        <el-button @click="goIntake('proposal')">AI 撰写报价方案</el-button>
        <el-button @click="openImport">快速粘贴拆分</el-button>
        <el-button :loading="suggesting" @click="suggest">从资料库抽取</el-button>
        <el-button type="primary" @click="openCreate">新建需求</el-button>
      </div>
    </div>

    <section class="card">
      <div class="filters">
        <el-input
          v-model="keyword"
          placeholder="搜索标题 / 问题点 / 分类 / 详情"
          clearable
          class="search"
          @keyup.enter="load"
          @clear="load"
        >
          <template #prefix><el-icon><Search /></el-icon></template>
        </el-input>
        <el-select v-model="statusFilter" placeholder="全部状态" clearable class="status" @change="load">
          <el-option v-for="s in STATUS" :key="s.value" :label="s.label" :value="s.value" />
        </el-select>
        <el-select v-model="projectFilter" placeholder="全部项目" clearable class="status" @change="load">
          <el-option v-for="p in projects" :key="p.id" :label="p.name" :value="p.id" />
        </el-select>
        <el-button @click="load">刷新</el-button>
      </div>

      <el-table v-if="rows.length" v-loading="loading" :data="rows" :row-style="{ height: '54px', cursor: 'pointer' }" @row-click="openEdit">
        <el-table-column label="业务归类" width="110">
          <template #default="{ row }">
            <span class="pill pill-cat">{{ row.category || '未分类' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="需求 & 对应问题点" min-width="280">
          <template #default="{ row }">
            <div class="req-title">
              {{ row.title }}
              <span v-if="qaRounds(row)" class="pill pill-ai">AI深化{{ qaRounds(row) }}轮</span>
            </div>
            <div v-if="row.painPoint" class="req-pain">问题点：{{ row.painPoint }}</div>
            <div v-else-if="row.detail" class="req-detail">{{ row.detail }}</div>
          </template>
        </el-table-column>
        <el-table-column label="人日" width="72" align="right">
          <template #default="{ row }"><span class="num">{{ row.workDays ?? '—' }}</span></template>
        </el-table-column>
        <el-table-column label="类型" width="76">
          <template #default="{ row }">
            <span class="pill" :class="'pill-' + typeTone(row.reqType)">{{ labelOf(TYPES, row.reqType) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="优先级" width="76">
          <template #default="{ row }">
            <span class="prio" :class="'prio-' + priorityTone(row.priority)">{{ labelOf(PRIORITY, row.priority) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="88">
          <template #default="{ row }">
            <span class="pill" :class="'pill-' + statusTone(row.status)">{{ labelOf(STATUS, row.status) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="更新时间" width="104">
          <template #default="{ row }"><span class="num dim">{{ fmtDate(row.updatedAt) }}</span></template>
        </el-table-column>
        <el-table-column label="操作" width="160" align="right">
          <template #default="{ row }">
            <el-button text size="small" type="primary" @click.stop="openEdit(row)">AI 深化修正</el-button>
            <el-button text size="small" @click.stop="remove(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-else v-loading="loading" description="还没有需求条目" :image-size="70">
        <div class="empty-actions">
          <el-button type="primary" @click="goIntake('collect')">前往需求收集工作台</el-button>
          <el-button @click="openImport">粘贴调研记录，AI 拆分</el-button>
          <el-button @click="suggest">从资料库抽取</el-button>
          <el-button @click="openCreate">手工新建</el-button>
        </div>
      </el-empty>
    </section>

    <RequirementRefineDrawer
      v-model="refineOpen"
      :requirement="activeReq"
      :projects="projects"
      :categories="categories"
      @saved="onRefined"
    />

    <!-- 新建 -->
    <el-dialog v-model="dialog" :title="form.id ? '编辑需求' : '新建需求'" width="580px">
      <el-form label-position="top" class="form">
        <div class="form-grid">
          <el-form-item label="业务归类">
            <el-select v-model="form.category" filterable allow-create default-first-option placeholder="例如：报价下单 / 生产排程" style="width: 100%">
              <el-option v-for="c in categories" :key="c" :label="c" :value="c" />
            </el-select>
          </el-form-item>
          <el-form-item label="预估人日">
            <el-input-number v-model="form.workDays" :min="0" :max="999" :step="0.5" :precision="1" controls-position="right" style="width: 100%" />
          </el-form-item>
        </div>
        <el-form-item label="标题" required>
          <el-input v-model="form.title" maxlength="300" placeholder="一句话说清要做什么" />
        </el-form-item>
        <el-form-item label="对应客户问题点">
          <el-input v-model="form.painPoint" type="textarea" :rows="2" placeholder="客户当前遇到什么卡点或痛点" />
        </el-form-item>
        <el-form-item label="详情">
          <el-input v-model="form.detail" type="textarea" :rows="3" placeholder="具体要求、边界、验收口径" />
        </el-form-item>
        <div class="form-grid">
          <el-form-item label="优先级">
            <el-select v-model="form.priority">
              <el-option v-for="p in PRIORITY" :key="p.value" :label="p.label" :value="p.value" />
            </el-select>
          </el-form-item>
          <el-form-item label="类型">
            <el-select v-model="form.reqType">
              <el-option v-for="t in TYPES" :key="t.value" :label="t.label" :value="t.value" />
            </el-select>
          </el-form-item>
          <el-form-item label="状态">
            <el-select v-model="form.status">
              <el-option v-for="s in STATUS" :key="s.value" :label="s.label" :value="s.value" />
            </el-select>
          </el-form-item>
          <el-form-item label="所属项目">
            <el-select v-model="form.projectId" clearable placeholder="不指定">
              <el-option v-for="p in projects" :key="p.id" :label="p.name" :value="p.id" />
            </el-select>
          </el-form-item>
        </div>
        <el-form-item label="下一步">
          <el-input v-model="form.nextStep" maxlength="300" placeholder="谁在什么时候做什么" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">保存</el-button>
      </template>
    </el-dialog>

    <!-- AI 需求导入：粘贴调研记录 -->
    <el-dialog v-model="importOpen" title="AI 需求导入" width="720px" top="6vh">
      <p class="suggest-meta">
        把零散的调研记录整段粘进来（编号、口语、混在一起的都行），AI 会拆成一条条需求候选，
        逐条可改，确认后才入库。客户背景、联系人这类信息不会变成需求。
      </p>
      <input
        ref="textFileInput"
        type="file"
        accept=".txt,.md,.csv,text/plain"
        class="hidden-input"
        @change="onTextFile"
      />
      <div class="import-tools">
        <el-button size="small" @click="pickTextFile">读取 .txt / .md 文件</el-button>
        <span v-if="pasteFile" class="dim">已读取 {{ pasteFile }}</span>
        <span class="dim num">已粘贴 {{ pasteText.length }} 字</span>
      </div>
      <el-input
        v-model="pasteText"
        type="textarea"
        :rows="12"
        maxlength="40000"
        show-word-limit
        placeholder="例：11.24 鸿源华辉电子，PCB 板，老厂要搬到新厂…（后面接你的零散条目）"
      />
      <template #footer>
        <el-button @click="importOpen = false">取消</el-button>
        <el-button type="primary" :loading="splitting" @click="splitPasted">
          {{ splitting ? '正在拆分…' : '拆成需求候选' }}
        </el-button>
      </template>
    </el-dialog>

    <!-- AI 候选 -->
    <el-dialog
      v-model="suggestOpen"
      :title="suggestMeta.mode === 'text' ? 'AI 从调研记录拆出的需求候选' : 'AI 抽取的需求候选'"
      width="860px"
      top="6vh"
    >
      <div v-loading="suggesting" class="suggest-wrap">
        <p class="suggest-meta">
          <template v-if="suggesting">正在读资料并抽取…</template>
          <template v-else>
            <template v-if="suggestMeta.mode === 'text'">
              拆自粘贴内容 {{ suggestMeta.sourceChars }} 字，去重 {{ suggestMeta.skippedDuplicates }} 条
            </template>
            <template v-else>
              读了 {{ suggestMeta.scannedDocs }} 份资料，去重 {{ suggestMeta.skippedDuplicates }} 条
            </template>
            <span v-if="suggestMeta.model" class="dim">· 模型 {{ suggestMeta.model }}</span>
            <span class="dim">· 已默认全选，取消勾选可跳过</span>
          </template>
        </p>
        <el-table
          v-if="candidates.length"
          ref="candTable"
          :data="candidates"
          :row-style="{ height: '52px' }"
          @selection-change="onPick"
        >
          <el-table-column type="selection" width="42" />
          <el-table-column label="标题（可改）" min-width="220">
            <template #default="{ row }">
              <el-input v-model="row.title" size="small" maxlength="300" />
            </template>
          </el-table-column>
          <el-table-column label="详情" min-width="240">
            <template #default="{ row }">
              <el-input v-model="row.detail" size="small" type="textarea" :rows="1" autosize />
            </template>
          </el-table-column>
          <el-table-column label="优先级" width="100">
            <template #default="{ row }">
              <el-select v-model="row.priority" size="small">
                <el-option v-for="p in PRIORITY" :key="p.value" :label="p.label" :value="p.value" />
              </el-select>
            </template>
          </el-table-column>
          <el-table-column label="类型" width="100">
            <template #default="{ row }">
              <el-select v-model="row.reqType" size="small">
                <el-option v-for="t in TYPES" :key="t.value" :label="t.label" :value="t.value" />
              </el-select>
            </template>
          </el-table-column>
        </el-table>
        <el-empty v-else-if="!suggesting" description="没有抽到新需求" :image-size="60" />
      </div>
      <template #footer>
        <el-button @click="suggestOpen = false">取消</el-button>
        <el-button type="primary" :disabled="!picked.length" :loading="importing" @click="importPicked">
          导入选中 {{ picked.length ? `（${picked.length}）` : '' }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.req-tab { display: flex; flex-direction: column; gap: 12px; }

.panel-bar { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.chips { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.chip {
  font-size: 12.5px; color: var(--ant-text-secondary);
  border: 1px solid var(--ant-border-secondary); background: var(--ant-bg-container);
  border-radius: 20px; padding: 3px 10px; min-height: 26px; display: inline-flex; align-items: center;
}
.chip b { color: var(--ant-text); font-weight: 600; margin: 0 2px; }
.chip.hint { color: var(--ant-text-tertiary); border-style: dashed; }
.bar-actions { display: flex; gap: 8px; }

.card {
  background: var(--ant-bg-container);
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  padding: 14px 16px;
}
.filters { display: flex; gap: 8px; margin-bottom: 12px; flex-wrap: wrap; }
.search { width: 260px; }
.status { width: 140px; }

.req-title { font-size: 13.5px; color: var(--ant-text); display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.req-pain {
  font-size: 12px; color: #ad4e00; margin-top: 2px;
  display: -webkit-box; -webkit-line-clamp: 1; -webkit-box-orient: vertical; overflow: hidden;
}
.req-detail {
  font-size: 12.5px; color: var(--ant-text-tertiary); margin-top: 2px;
  display: -webkit-box; -webkit-line-clamp: 1; -webkit-box-orient: vertical; overflow: hidden;
}
.dim { color: var(--ant-text-tertiary); font-size: 12px; }

.pill {
  display: inline-block; font-size: 12px; line-height: 20px; padding: 0 8px; border-radius: 4px;
  border: 1px solid transparent;
}
.pill-cat { background: #f0f5ff; color: #1d39c4; border-color: #d6e4ff; }
.pill-ai { background: var(--ant-primary-bg); color: var(--ant-primary-active); border-color: var(--ant-primary-border); font-size: 11px; line-height: 18px; padding: 0 5px; }
.pill-new { background: var(--ant-primary-bg); color: var(--ant-primary-active); border-color: var(--ant-primary-border); }
.pill-change { background: var(--ant-warning-bg); color: #ad6800; border-color: var(--ant-warning-border); }
.pill-defect { background: var(--ant-error-bg); color: #a8071a; border-color: var(--ant-error-border); }
.pill-pending { background: #fafafa; color: var(--ant-text-secondary); border-color: var(--ant-border); }
.pill-doing { background: var(--ant-primary-bg); color: var(--ant-primary-active); border-color: var(--ant-primary-border); }
.pill-done { background: var(--ant-success-bg); color: #237804; border-color: var(--ant-success-border); }
.pill-dropped { background: #fafafa; color: var(--ant-text-tertiary); border-color: var(--ant-border-secondary); }

.prio { font-size: 12.5px; }
.prio-high { color: #cf1322; font-weight: 600; }
.prio-mid { color: var(--ant-text-secondary); }
.prio-low { color: var(--ant-text-tertiary); }

.form { display: flex; flex-direction: column; }
.form-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0 16px; }
.suggest-wrap { min-height: 180px; }
.import-tools { display: flex; align-items: center; gap: 10px; margin: 0 0 8px; flex-wrap: wrap; }
.hidden-input { display: none; }
.suggest-meta { margin: 0 0 10px; font-size: 12.5px; color: var(--ant-text-secondary); }
.empty-actions { display: flex; gap: 8px; }

@media (max-width: 768px) {
  .search { width: 100%; }
  .form-grid { grid-template-columns: minmax(0, 1fr); }
}
</style>
