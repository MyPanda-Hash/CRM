<script setup>
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { aiApi, clientProfileApi } from '@/api'

const props = defineProps({
  clientId: { type: Number, required: true }
})
const emit = defineEmits(['saved'])

const loading = ref(true)
const drafting = ref(false)
const saving = ref(false)
const current = ref(null)
const versions = ref([])
const versionOpen = ref(false)

const listFields = [
  { key: 'businessTraits', label: '业务特点', hint: '例如：多品种小批量、交期紧' },
  { key: 'techStack', label: '技术栈', hint: '例如：Spring Boot、Vue、PostgreSQL' },
  { key: 'painPoints', label: '痛点', hint: '例如：排产靠 Excel、追溯靠纸单' },
  { key: 'decisionChain', label: '决策链', hint: '例如：老板拍预算 / 生产经理定流程' },
  { key: 'risks', label: '交付风险', hint: '例如：现场无网络、缺少基础数据' }
]

function emptyForm() {
  return {
    summary: '', industry: '', scale: '',
    businessTraits: [], techStack: [], painPoints: [], decisionChain: [], risks: []
  }
}
const form = ref(emptyForm())

function toForm(p) {
  const parse = (raw) => {
    if (!raw) return []
    try {
      const v = JSON.parse(raw)
      return Array.isArray(v) ? v : []
    } catch {
      return String(raw).split(/[,，;\n]/).map((s) => s.trim()).filter(Boolean)
    }
  }
  return {
    summary: p.summary || '',
    industry: p.industry || '',
    scale: p.scale || '',
    businessTraits: parse(p.businessTraits),
    techStack: parse(p.techStack),
    painPoints: parse(p.painPoints),
    decisionChain: parse(p.decisionChain),
    risks: parse(p.risks)
  }
}

async function load() {
  loading.value = true
  try {
    const [cur, vs] = await Promise.all([
      clientProfileApi.current(props.clientId).catch(() => null),
      clientProfileApi.versions(props.clientId).catch(() => [])
    ])
    current.value = cur
    versions.value = vs || []
    form.value = cur ? toForm(cur) : emptyForm()
  } finally {
    loading.value = false
  }
}

function hasContent() {
  const f = form.value
  return Boolean(f.summary || f.industry || f.scale ||
    listFields.some((x) => (f[x.key] || []).length))
}

async function draft() {
  if (hasContent()) {
    try {
      await ElMessageBox.confirm('AI 生成的结果会覆盖当前编辑区内容（未保存的修改会丢失），继续？', '生成画像草稿', {
        type: 'warning', confirmButtonText: '生成', cancelButtonText: '取消'
      })
    } catch { return }
  }
  drafting.value = true
  try {
    const d = await aiApi.profileDraft(props.clientId)
    form.value = {
      summary: d.summary || '',
      industry: d.industry || '',
      scale: d.scale || '',
      businessTraits: d.businessTraits || [],
      techStack: d.techStack || [],
      painPoints: d.painPoints || [],
      decisionChain: d.decisionChain || [],
      risks: d.risks || []
    }
    ElMessage.success(`已生成草稿（${d.model || 'AI'}），确认后点「保存为新版本」`)
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    drafting.value = false
  }
}

async function save() {
  saving.value = true
  try {
    const saved = await clientProfileApi.save(props.clientId, { ...form.value, origin: 'MANUAL' })
    current.value = saved
    ElMessage.success(`已保存为 v${saved.version}`)
    versions.value = await clientProfileApi.versions(props.clientId)
    emit('saved', saved)
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    saving.value = false
  }
}

function loadVersion(v) {
  form.value = toForm(v)
  versionOpen.value = false
  ElMessage.info(`已把 v${v.version} 载入编辑区，保存才会生效`)
}

function fmtTime(v) {
  if (!v) return '—'
  const d = new Date(v)
  if (Number.isNaN(d.getTime())) return '—'
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

onMounted(load)
</script>

<template>
  <div v-loading="loading" class="profile-tab">
    <div class="panel-bar">
      <div class="chips">
        <span v-if="current" class="chip">当前 <b class="num">v{{ current.version }}</b></span>
        <span v-else class="chip">还没有画像</span>
        <span class="chip hint">
          {{ current ? `${current.origin === 'AI' ? 'AI 草稿' : '人工编辑'} · ${fmtTime(current.createdAt)}` : '先让 AI 从资料里生成一版草稿，再人工确认' }}
        </span>
      </div>
      <div class="bar-actions">
        <el-button :disabled="!versions.length" @click="versionOpen = true">版本历史</el-button>
        <el-button :loading="drafting" @click="draft">AI 生成草稿</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存为新版本</el-button>
      </div>
    </div>

    <section class="card">
      <div class="grid">
        <label class="field span-2">
          <span class="field-label">一句话画像</span>
          <el-input
            v-model="form.summary"
            type="textarea"
            :rows="2"
            maxlength="200"
            show-word-limit
            placeholder="例如：离散型五金加工企业，MES 一期关注排产与追溯，现场基础数据薄弱"
          />
        </label>
        <label class="field">
          <span class="field-label">行业</span>
          <el-input v-model="form.industry" placeholder="例如：金属加工" />
        </label>
        <label class="field">
          <span class="field-label">规模</span>
          <el-input v-model="form.scale" placeholder="例如：2 条产线 / 120 人" />
        </label>
        <label v-for="f in listFields" :key="f.key" class="field">
          <span class="field-label">{{ f.label }}</span>
          <el-select
            v-model="form[f.key]"
            multiple
            filterable
            allow-create
            default-first-option
            :reserve-keyword="false"
            :placeholder="f.hint"
          >
            <el-option v-for="v in form[f.key]" :key="v" :label="v" :value="v" />
          </el-select>
        </label>
      </div>
      <p class="tip">AI 只依据本客户的资料归纳；每次保存都会新增一个版本，历史版本不会被覆盖。</p>
    </section>

    <el-drawer v-model="versionOpen" title="画像版本" size="440px">
      <el-empty v-if="!versions.length" description="还没有保存过版本" :image-size="60" />
      <ul v-else class="version-list">
        <li v-for="v in versions" :key="v.id">
          <div class="version-main">
            <b class="num">v{{ v.version }}</b>
            <span class="dim">{{ v.origin === 'AI' ? 'AI 草稿' : '人工编辑' }} · {{ fmtTime(v.createdAt) }}</span>
            <p v-if="v.summary" class="version-summary">{{ v.summary }}</p>
          </div>
          <el-button text size="small" @click="loadVersion(v)">载入编辑区</el-button>
        </li>
      </ul>
    </el-drawer>
  </div>
</template>

<style scoped>
.profile-tab { display: flex; flex-direction: column; gap: 12px; }

.panel-bar {
  display: flex; align-items: center; justify-content: space-between;
  gap: 12px; flex-wrap: wrap;
}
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
  padding: 16px;
}

.grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px; }
.span-2 { grid-column: 1 / -1; }
.field { display: flex; flex-direction: column; gap: 6px; min-width: 0; }
.field-label { font-size: 12.5px; color: var(--ant-text-tertiary); }
.tip { margin: 14px 0 0; font-size: 12.5px; color: var(--ant-text-tertiary); }

.version-list { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 8px; }
.version-list li {
  display: flex; align-items: flex-start; justify-content: space-between; gap: 12px;
  border: 1px solid var(--ant-border-secondary); border-radius: var(--radius); padding: 10px 12px;
}
.version-main { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.version-main b { font-size: 13px; }
.version-summary { margin: 4px 0 0; font-size: 12.5px; color: var(--ant-text-secondary); }
.dim { color: var(--ant-text-tertiary); font-size: 12px; }

@media (max-width: 768px) {
  .grid { grid-template-columns: minmax(0, 1fr); }
}
</style>
