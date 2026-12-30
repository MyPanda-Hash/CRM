<script setup>
import { computed, nextTick, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { intakeApi } from '@/api'
import { useVoiceInput } from '@/composables/useVoiceInput'

const props = defineProps({
  clientId: { type: Number, required: true },
  clientName: { type: String, default: '' },
  projectId: { type: Number, default: null },
  projects: { type: Array, default: () => [] },
  capabilities: {
    type: Object,
    default: () => ({ aiEnabled: true, aiModel: '', asrEnabled: false, asrModel: '' })
  }
})

const emit = defineEmits(['committed'])

const CHANNELS = [
  { value: 'MEETING', label: '现场拜访' },
  { value: 'CALL', label: '电话语音' },
  { value: 'WECHAT', label: '微信沟通' },
  { value: 'DOCUMENT', label: '文档资料' },
  { value: 'OTHER', label: '其他' }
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

const records = ref([])
const loadingList = ref(false)
const historyOpen = ref(false)
const activeId = ref(null)
const form = ref(emptyForm())
const attachments = ref([])
const saving = ref(false)
const analyzing = ref(false)
const uploadingFile = ref(false)
const transcribing = ref(false)
const committing = ref(false)

// 渐进式披露：默认保持单一核心输入画布，按需展开语音区与销售补充区
const voiceExpanded = ref(false)
const extraExpanded = ref(false)

const docInput = ref(null)
const audioInput = ref(null)
const candTable = ref(null)

// AI 分析结构化结果
const analysisSummary = ref('')
const problemPoints = ref([])
const candidates = ref([])
const picked = ref([])
const duplicateCount = ref(0)

const voice = useVoiceInput()

function emptyForm() {
  const now = new Date()
  const pad = (n) => String(n).padStart(2, '0')
  return {
    id: null,
    title: `客户交流收集 ${pad(now.getMonth() + 1)}-${pad(now.getDate())} ${pad(now.getHours())}:${pad(now.getMinutes())}`,
    channel: 'MEETING',
    projectId: props.projectId || null,
    rawText: '',
    voiceText: '',
    extraNotes: '',
    status: 'DRAFT'
  }
}

const totalChars = computed(() =>
  (form.value.rawText || '').length + (form.value.voiceText || '').length + (form.value.extraNotes || '').length
)

const showVoiceArea = computed(() =>
  voiceExpanded.value ||
  voice.listening.value ||
  voice.recording.value ||
  transcribing.value ||
  Boolean(form.value.voiceText && form.value.voiceText.trim())
)

const showExtraArea = computed(() =>
  extraExpanded.value || Boolean(form.value.extraNotes && form.value.extraNotes.trim())
)

watch(
  () => props.clientId,
  () => {
    resetToNew()
    loadList()
  },
  { immediate: true }
)

watch(
  () => props.projectId,
  (pid) => {
    if (!form.value.id) form.value.projectId = pid || null
  }
)

async function loadList() {
  if (!props.clientId) return
  loadingList.value = true
  try {
    records.value = await intakeApi.list(props.clientId)
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loadingList.value = false
  }
}

function resetToNew() {
  voice.cleanup()
  activeId.value = null
  form.value = emptyForm()
  attachments.value = []
  voiceExpanded.value = false
  extraExpanded.value = false
  analysisSummary.value = ''
  problemPoints.value = []
  candidates.value = []
  picked.value = []
  duplicateCount.value = 0
}

function openRecord(rec) {
  voice.cleanup()
  activeId.value = rec.id
  form.value = {
    id: rec.id,
    title: rec.title || '',
    channel: rec.channel || 'MEETING',
    projectId: rec.projectId || null,
    rawText: rec.rawText || '',
    voiceText: rec.voiceText || '',
    extraNotes: rec.extraNotes || '',
    status: rec.status || 'DRAFT'
  }
  voiceExpanded.value = Boolean(rec.voiceText && rec.voiceText.trim())
  extraExpanded.value = Boolean(rec.extraNotes && rec.extraNotes.trim())
  try {
    attachments.value = rec.attachmentsJson ? JSON.parse(rec.attachmentsJson) : []
  } catch {
    attachments.value = []
  }
  applyAnalysisJson(rec.analysisJson, rec.aiSummary)
  historyOpen.value = false
}

function applyAnalysisJson(rawJson, fallbackSummary = '') {
  analysisSummary.value = fallbackSummary || ''
  problemPoints.value = []
  candidates.value = []
  picked.value = []
  duplicateCount.value = 0
  if (!rawJson) return
  try {
    const parsed = typeof rawJson === 'string' ? JSON.parse(rawJson) : rawJson
    analysisSummary.value = parsed.summary || fallbackSummary || ''
    problemPoints.value = Array.isArray(parsed.problemPoints) ? parsed.problemPoints : []
    duplicateCount.value = Number(parsed.duplicateCount || 0)
    candidates.value = (parsed.requirements || []).map((r) => ({
      category: r.category || '通用业务',
      title: r.title || '',
      painPoint: r.painPoint || '',
      detail: r.detail || '',
      acceptanceCriteria: r.acceptanceCriteria || '',
      priority: r.priority || 'MEDIUM',
      reqType: r.reqType || 'NEW',
      workDays: r.workDays != null ? Number(r.workDays) : 2,
      nextStep: r.nextStep || '',
      duplicate: Boolean(r.duplicate)
    }))
    nextTick(() => {
      if (!candTable.value) return
      candidates.value.forEach((row) => {
        candTable.value.toggleRowSelection(row, !row.duplicate)
      })
    })
  } catch {
    /* ignore malformed json */
  }
}

async function saveDraft(silent = false) {
  saving.value = true
  try {
    const payload = {
      clientId: props.clientId,
      projectId: form.value.projectId || props.projectId || null,
      title: form.value.title,
      channel: form.value.channel,
      rawText: form.value.rawText,
      voiceText: form.value.voiceText,
      extraNotes: form.value.extraNotes,
      attachmentsJson: JSON.stringify(attachments.value)
    }
    const saved = form.value.id
      ? await intakeApi.update(form.value.id, payload)
      : await intakeApi.create(payload)
    form.value.id = saved.id
    form.value.status = saved.status
    activeId.value = saved.id
    await loadList()
    if (!silent) ElMessage.success('收集记录已保存')
    return saved
  } catch (e) {
    ElMessage.error(e.message)
    return null
  } finally {
    saving.value = false
  }
}

async function removeRecord(rec) {
  try {
    await ElMessageBox.confirm(`删除收集记录「${rec.title}」？已归类入库的开放需求不受影响。`, '删除记录', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  try {
    await intakeApi.remove(rec.id)
    if (activeId.value === rec.id) resetToNew()
    await loadList()
    ElMessage.success('已删除')
  } catch (e) {
    ElMessage.error(e.message)
  }
}

// ===== 文档上传 =====
async function onDocFileChange(e) {
  const file = e.target.files?.[0]
  e.target.value = ''
  if (!file) return
  uploadingFile.value = true
  try {
    const res = await intakeApi.uploadFile(props.clientId, file)
    if (res.attachment) attachments.value.push(res.attachment)
    if (res.extractedText) {
      const sep = form.value.rawText?.trim() ? '\n\n' : ''
      form.value.rawText = `${form.value.rawText || ''}${sep}【文档：${file.name}】\n${res.extractedText}`
      ElMessage.success(`已上传并提取「${file.name}」正文`)
    } else {
      ElMessage.info(res.note || '附件已保存')
    }
  } catch (err) {
    ElMessage.error(err.message)
  } finally {
    uploadingFile.value = false
  }
}

// ===== 语音实时听写 / 麦克风录音转写 / 上传录音文件 =====
function toggleDictation() {
  voiceExpanded.value = true
  if (voice.listening.value) {
    voice.stopDictation()
    return
  }
  voice.startDictation(
    (seg) => {
      const cur = (form.value.voiceText || '').trim()
      form.value.voiceText = cur ? `${cur}\n${seg}` : seg
    },
    (msg) => ElMessage.warning(msg)
  )
}

async function toggleRecording() {
  voiceExpanded.value = true
  if (voice.recording.value) {
    const file = await voice.stopRecording()
    if (file) await uploadAndTranscribe(file)
    return
  }
  await voice.startRecording((msg) => ElMessage.warning(msg))
}

function handleVoiceMenu(cmd) {
  if (cmd === 'record') {
    toggleRecording()
  } else if (cmd === 'upload') {
    voiceExpanded.value = true
    audioInput.value?.click()
  } else if (cmd === 'toggle') {
    voiceExpanded.value = !voiceExpanded.value
  }
}

async function onAudioFileChange(e) {
  const file = e.target.files?.[0]
  e.target.value = ''
  if (!file) return
  voiceExpanded.value = true
  await uploadAndTranscribe(file)
}

async function uploadAndTranscribe(file) {
  transcribing.value = true
  try {
    const res = await intakeApi.transcribe(props.clientId, file)
    if (res.attachment) attachments.value.push(res.attachment)
    if (res.transcribed && res.text) {
      const cur = (form.value.voiceText || '').trim()
      form.value.voiceText = cur
        ? `${cur}\n【录音：${file.name}】${res.text}`
        : `【录音：${file.name}】${res.text}`
      ElMessage.success('语音转写完成，已追加到语音补充区')
    } else if (res.warning) {
      ElMessage.warning(res.warning)
    }
  } catch (err) {
    ElMessage.error(err.message)
  } finally {
    transcribing.value = false
  }
}

function removeAttachment(idx) {
  attachments.value.splice(idx, 1)
}

// ===== AI 分析问题点与需求 =====
async function runAnalyze() {
  if (totalChars.value === 0) {
    ElMessage.warning('请先粘贴客户交流信息、上传文档或补充语音/文字')
    return
  }
  analyzing.value = true
  try {
    const saved = await saveDraft(true)
    if (!saved) return
    const res = await intakeApi.analyze(saved.id)
    if (res.record) {
      form.value.status = res.record.status
    }
    applyAnalysisJson(res.analysis, res.record?.aiSummary)
    await loadList()
    ElMessage.success(`AI 已梳理 ${problemPoints.value.length} 个问题点、${candidates.value.length} 条开放需求`)
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    analyzing.value = false
  }
}

function onPickChange(sel) {
  picked.value = sel
}

function addManualCandidate() {
  const row = {
    category: '通用业务',
    title: '',
    painPoint: '',
    detail: '',
    acceptanceCriteria: '',
    priority: 'MEDIUM',
    reqType: 'NEW',
    workDays: 2,
    nextStep: '',
    duplicate: false
  }
  candidates.value.push(row)
  nextTick(() => candTable.value?.toggleRowSelection(row, true))
}

async function commitPicked() {
  if (!form.value.id) return
  const valid = picked.value.filter((c) => c.title && c.title.trim())
  if (!valid.length) {
    ElMessage.warning('请至少勾选一条带标题的需求')
    return
  }
  committing.value = true
  try {
    const created = await intakeApi.commit(form.value.id, {
      projectId: form.value.projectId || props.projectId || null,
      items: valid.map((c) => ({
        category: c.category,
        title: c.title.trim(),
        painPoint: c.painPoint,
        detail: c.detail,
        acceptanceCriteria: c.acceptanceCriteria,
        priority: c.priority,
        reqType: c.reqType,
        workDays: c.workDays,
        nextStep: c.nextStep
      }))
    })
    form.value.status = 'IMPORTED'
    await loadList()
    ElMessage.success(`已归类入库 ${created.length} 条到客户开放需求`)
    emit('committed', created)
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    committing.value = false
  }
}

function statusLabel(s) {
  return { DRAFT: '草稿', ANALYZED: '已分析', IMPORTED: '已入库' }[s] || s
}

function channelLabel(c) {
  return CHANNELS.find((x) => x.value === c)?.label || '其他'
}

function severityLabel(s) {
  return { HIGH: '高痛点', MEDIUM: '中痛点', LOW: '一般' }[s] || s
}

function fmtSize(b) {
  if (!b) return ''
  if (b < 1024) return b + 'B'
  if (b < 1024 * 1024) return (b / 1024).toFixed(1) + 'KB'
  return (b / 1024 / 1024).toFixed(1) + 'MB'
}

function fmtTime(v) {
  if (!v) return ''
  const d = new Date(v)
  if (Number.isNaN(d.getTime())) return ''
  const p = (n) => String(n).padStart(2, '0')
  return `${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

function onComposerKeydown(e) {
  if (e.isComposing) return
  if ((e.metaKey || e.ctrlKey) && e.key === 'Enter') {
    e.preventDefault()
    if (props.capabilities.aiEnabled && !analyzing.value) {
      runAnalyze()
    }
  }
}
</script>

<template>
  <div class="collect-wrap">
    <!-- 单一核心聚焦画布：居中舒展，去除右侧空侧栏与多层嵌套框 -->
    <form class="composer" aria-labelledby="composer-heading" @submit.prevent="runAnalyze">
      <h2 id="composer-heading" class="visually-hidden">客户交流信息收集与分析</h2>

      <!-- 顶部轻元信息栏：状态 + 渠道轻切换 + 历史抽屉入口 -->
      <div class="composer-top">
        <div class="top-left">
          <span class="status-tag" :class="'st-' + (form.status || 'draft').toLowerCase()">
            <span class="status-dot" aria-hidden="true" />
            {{ statusLabel(form.status) }}
          </span>

          <div class="channel-pills" role="radiogroup" aria-label="沟通渠道">
            <button
              v-for="c in CHANNELS"
              :key="c.value"
              type="button"
              role="radio"
              class="ch-pill"
              :class="{ active: form.channel === c.value }"
              :aria-checked="form.channel === c.value"
              @click="form.channel = c.value"
            >
              {{ c.label }}
            </button>
          </div>
        </div>

        <div class="top-right">
          <el-button text size="small" class="quiet-btn" @click="historyOpen = true">
            <el-icon><Clock /></el-icon>
            历史记录
            <span v-if="records.length" class="mini-count num">{{ records.length }}</span>
          </el-button>
          <el-button text size="small" class="quiet-btn" @click="resetToNew">
            <el-icon><Plus /></el-icon> 新建
          </el-button>
        </div>
      </div>

      <!-- 文档式无框标题 -->
      <div class="title-field">
        <label for="intake-title" class="visually-hidden">沟通主题</label>
        <input
          id="intake-title"
          v-model="form.title"
          type="text"
          maxlength="200"
          class="doc-title-input"
          placeholder="输入本次交流主题，如：12.30 仓库与报价需求调研纪要"
        />
      </div>

      <!-- 唯一视觉主焦点：客户交流正文输入区 -->
      <div class="primary-canvas">
        <label for="intake-raw" class="visually-hidden">客户交流信息</label>
        <textarea
          id="intake-raw"
          v-model="form.rawText"
          maxlength="30000"
          class="hero-textarea"
          placeholder="把微信聊天记录、会议纪要、客户痛点或需求文档内容直接粘贴到这里，也可以在下方上传文档或语音口述…"
          @keydown="onComposerKeydown"
        />
      </div>

      <!-- 渐进展开 1：语音听写 / 录音转写区（仅在录音、听写或已有内容时呈现） -->
      <section v-if="showVoiceArea" class="addon-panel">
        <div class="addon-head">
          <label for="intake-voice" class="addon-title">
            <el-icon><Microphone /></el-icon> 语音听写与转写文本
          </label>
          <div class="addon-ops">
            <el-button
              v-if="voice.recording.value"
              size="small"
              type="danger"
              :loading="transcribing"
              @click="toggleRecording"
            >
              停止并转写 ({{ voice.recordSeconds.value }}s)
            </el-button>
            <el-button
              v-if="!form.voiceText?.trim() && !voice.listening.value && !voice.recording.value"
              text
              size="small"
              @click="voiceExpanded = false"
            >
              收起
            </el-button>
          </div>
        </div>

        <div v-if="voice.listening.value" class="voice-live" role="status" aria-live="polite">
          <span class="pulse-dot" aria-hidden="true" />
          <span>正在实时听写（中文）… {{ voice.interimText.value || '请直接说话' }}</span>
          <button type="button" class="live-stop" @click="toggleDictation">停止</button>
        </div>
        <div v-else-if="transcribing" class="voice-live calm" role="status" aria-live="polite">
          <el-icon class="is-loading"><Loading /></el-icon>
          <span>正在将音频转写为文字…</span>
        </div>
        <p v-else-if="!voice.isSecureContext" class="addon-hint">
          当前为非 HTTPS 环境，浏览器会限制麦克风实时听写；可直接点下方「音频」→「上传音频文件」转写手机/电脑录音。
        </p>

        <textarea
          id="intake-voice"
          v-model="form.voiceText"
          rows="3"
          class="sub-textarea"
          placeholder="实时听写或录音转写的文字会落在这里，可直接修改校对…"
        />
      </section>

      <!-- 渐进展开 2：销售现场判断与补充线索（默认收起，保持页面清爽） -->
      <section v-if="showExtraArea" class="addon-panel">
        <div class="addon-head">
          <label for="intake-extra" class="addon-title">
            <el-icon><EditPen /></el-icon> 销售补充（预算线索、决策人关注点、上线周期）
          </label>
          <el-button
            v-if="!form.extraNotes?.trim()"
            text
            size="small"
            @click="extraExpanded = false"
          >
            收起
          </el-button>
        </div>
        <textarea
          id="intake-extra"
          v-model="form.extraNotes"
          rows="3"
          class="sub-textarea"
          placeholder="例如：客户老板最在意月底对账别出错；一期预算控制在 12–15 万，希望下月底能上线试运行…"
        />
      </section>

      <!-- 已关联附件条（有附件才出现） -->
      <div v-if="attachments.length" class="attach-strip">
        <span v-for="(a, i) in attachments" :key="a.storagePath || i" class="attach-chip">
          <el-icon><component :is="a.kind === 'AUDIO' ? 'Headset' : 'Document'" /></el-icon>
          <span class="chip-name">{{ a.name }}</span>
          <span v-if="a.sizeBytes" class="dim">{{ fmtSize(a.sizeBytes) }}</span>
          <button type="button" class="chip-del" aria-label="移除附件" @click="removeAttachment(i)">×</button>
        </span>
      </div>

      <!-- 隐藏原生文件选择器（保留可访问性） -->
      <input
        ref="docInput"
        type="file"
        accept=".txt,.md,.csv,.docx,.json,.log,.xml,.pdf"
        class="visually-hidden"
        @change="onDocFileChange"
      />
      <input
        ref="audioInput"
        type="file"
        accept=".mp3,.wav,.m4a,.webm,.ogg,.aac,.flac,.mp4,audio/*"
        class="visually-hidden"
        @change="onAudioFileChange"
      />

      <!-- 底部一体化操作坞：左侧工具收纳，右侧唯一高对比主行动按钮 -->
      <footer class="composer-dock">
        <div class="dock-tools">
          <button
            type="button"
            class="dock-btn"
            :disabled="uploadingFile"
            @click="docInput?.click()"
          >
            <el-icon><Upload /></el-icon>
            <span>{{ uploadingFile ? '提取中…' : '上传文档' }}</span>
          </button>

          <button
            type="button"
            class="dock-btn"
            :class="{ recording: voice.listening.value }"
            @click="toggleDictation"
          >
            <el-icon><Microphone /></el-icon>
            <span>{{ voice.listening.value ? '停止听写' : '语音听写' }}</span>
          </button>

          <el-dropdown trigger="click" @command="handleVoiceMenu">
            <button type="button" class="dock-btn" :class="{ active: voice.recording.value }">
              <el-icon><Headset /></el-icon>
              <span>{{ voice.recording.value ? `录音中 ${voice.recordSeconds.value}s` : '录音 / 音频' }}</span>
              <el-icon class="caret"><ArrowDown /></el-icon>
            </button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="record">
                  {{ voice.recording.value ? '停止录音并转写' : '麦克风录音后上传转写' }}
                </el-dropdown-item>
                <el-dropdown-item command="upload">上传本地录音文件 (.mp3 / .m4a / .wav)</el-dropdown-item>
                <el-dropdown-item command="toggle" divided>
                  {{ showVoiceArea ? '收起语音文本框' : '打开语音文本框' }}
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>

          <button
            type="button"
            class="dock-btn"
            :class="{ active: showExtraArea }"
            @click="extraExpanded = !extraExpanded"
          >
            <el-icon><EditPen /></el-icon>
            <span>{{ showExtraArea ? '已展开销售补充' : '销售补充' }}</span>
          </button>
        </div>

        <div class="dock-submit">
          <span class="dock-meta num">
            <span>{{ totalChars }} 字</span>
            <template v-if="capabilities.aiEnabled && capabilities.aiModel">
              <span class="sep" aria-hidden="true">·</span>
              <span>{{ capabilities.aiModel }}</span>
            </template>
            <template v-else-if="!capabilities.aiEnabled">
              <span class="sep" aria-hidden="true">·</span>
              <span class="warn-text">AI 未配置</span>
            </template>
          </span>

          <el-button type="default" :loading="saving" @click="saveDraft(false)">
            保存草稿
          </el-button>
          <el-button
            native-type="submit"
            type="primary"
            class="primary-cta"
            :loading="analyzing"
            :disabled="!capabilities.aiEnabled"
          >
            <el-icon><MagicStick /></el-icon>
            {{ analyzing ? '正在分析…' : 'AI 分析问题点与需求' }}
          </el-button>
        </div>
      </footer>
    </form>

    <!-- 下方：AI 问题点与开放需求分析结果（分析完成后展开全宽展示表格） -->
    <section v-if="analysisSummary || problemPoints.length || candidates.length" class="result-surface">
      <div class="result-head">
        <div class="result-title-box">
          <h3>AI 梳理结果</h3>
          <p v-if="analysisSummary" class="ai-summary">{{ analysisSummary }}</p>
        </div>
        <div class="result-actions">
          <el-button size="small" @click="addManualCandidate">+ 补一条需求</el-button>
          <el-button
            type="primary"
            :loading="committing"
            :disabled="!picked.length"
            @click="commitPicked"
          >
            归类入库到开放需求（{{ picked.length }} 条）
          </el-button>
        </div>
      </div>

      <!-- 问题点卡片 -->
      <div v-if="problemPoints.length" class="problems-wrap">
        <div class="sub-title">核心问题点 <span class="num dim">({{ problemPoints.length }})</span></div>
        <div class="problem-grid">
          <article v-for="p in problemPoints" :key="p.index" class="problem-card">
            <div class="prob-top">
              <span class="prob-num num">#{{ p.index }}</span>
              <span class="cat-pill">{{ p.category }}</span>
              <span class="sev" :class="'sev-' + (p.severity || 'medium').toLowerCase()">
                {{ severityLabel(p.severity) }}
              </span>
            </div>
            <div class="prob-text">{{ p.problem }}</div>
            <div v-if="p.impact" class="prob-impact">影响：{{ p.impact }}</div>
          </article>
        </div>
      </div>

      <!-- 候选开放需求表格 -->
      <div class="cand-wrap">
        <div class="sub-title">
          建议归类的开放需求 <span class="num dim">({{ candidates.length }} 条)</span>
          <span v-if="duplicateCount" class="dup-hint">
            已识别 {{ duplicateCount }} 条可能重复项并取消默认勾选
          </span>
        </div>
        <el-table
          ref="candTable"
          :data="candidates"
          border
          @selection-change="onPickChange"
        >
          <el-table-column type="selection" width="42" />
          <el-table-column label="业务归类" width="120">
            <template #default="{ row }">
              <el-input v-model="row.category" size="small" maxlength="64" />
            </template>
          </el-table-column>
          <el-table-column label="需求标题 & 对应问题点" min-width="260">
            <template #default="{ row }">
              <div class="cand-title-row">
                <el-input v-model="row.title" size="small" maxlength="300" placeholder="需求标题" />
                <span v-if="row.duplicate" class="dup-tag">疑似重复</span>
              </div>
              <el-input
                v-model="row.painPoint"
                size="small"
                type="textarea"
                :rows="1"
                autosize
                placeholder="对应客户问题点"
                class="mt-6"
              />
            </template>
          </el-table-column>
          <el-table-column label="需求详情 & 验收口径" min-width="260">
            <template #default="{ row }">
              <el-input
                v-model="row.detail"
                size="small"
                type="textarea"
                :rows="2"
                autosize
                placeholder="具体要求与边界"
              />
              <el-input
                v-model="row.acceptanceCriteria"
                size="small"
                placeholder="初步验收口径"
                class="mt-6"
              />
            </template>
          </el-table-column>
          <el-table-column label="优先级 / 类型" width="110">
            <template #default="{ row }">
              <el-select v-model="row.priority" size="small" style="width: 100%">
                <el-option v-for="p in PRIORITY" :key="p.value" :label="p.label" :value="p.value" />
              </el-select>
              <el-select v-model="row.reqType" size="small" style="width: 100%" class="mt-6">
                <el-option v-for="t in TYPES" :key="t.value" :label="t.label" :value="t.value" />
              </el-select>
            </template>
          </el-table-column>
          <el-table-column label="初估人日" width="96">
            <template #default="{ row }">
              <el-input-number
                v-model="row.workDays"
                size="small"
                :min="0"
                :max="999"
                :step="0.5"
                :precision="1"
                controls-position="right"
                style="width: 100%"
              />
            </template>
          </el-table-column>
        </el-table>
      </div>
    </section>

    <!-- 历史收集记录：按需呼出的侧滑抽屉，不长期挤压主画布 -->
    <el-drawer
      v-model="historyOpen"
      :title="`历史收集记录（${records.length}）`"
      size="min(420px, 92vw)"
    >
      <div class="drawer-head-ops">
        <el-button size="small" type="primary" plain @click="resetToNew(); historyOpen = false">
          + 新建收集记录
        </el-button>
        <el-button text size="small" :loading="loadingList" @click="loadList">刷新</el-button>
      </div>

      <div v-loading="loadingList" class="rec-list">
        <div
          v-for="r in records"
          :key="r.id"
          class="rec-item"
          :class="{ active: activeId === r.id }"
          @click="openRecord(r)"
        >
          <div class="rec-top">
            <span class="rec-title">{{ r.title }}</span>
            <span class="status-tag small" :class="'st-' + (r.status || 'draft').toLowerCase()">
              {{ statusLabel(r.status) }}
            </span>
          </div>
          <p v-if="r.aiSummary" class="rec-summary">{{ r.aiSummary }}</p>
          <div class="rec-foot">
            <span class="dim num">{{ channelLabel(r.channel) }} · {{ fmtTime(r.updatedAt) }}</span>
            <button type="button" class="text-del" @click.stop="removeRecord(r)">删除</button>
          </div>
        </div>
        <el-empty v-if="!records.length && !loadingList" description="暂无历史收集记录" :image-size="60" />
      </div>
    </el-drawer>
  </div>
</template>

<style scoped>
.collect-wrap {
  display: flex;
  flex-direction: column;
  gap: 20px;
}

/* 核心收集卡片：与顶部工作台对齐，单一纸面焦点 + 柔和焦点光晕 */
.composer {
  inline-size: 100%;
  background: #ffffff;
  border: 1px solid rgba(15, 23, 42, 0.08);
  border-radius: 14px;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.035), 0 8px 24px rgba(15, 23, 42, 0.03);
  overflow: clip;
  display: flex;
  flex-direction: column;
  transition: border-color 0.18s ease, box-shadow 0.18s ease;
}

.composer:has(.hero-textarea:focus, .doc-title-input:focus) {
  border-color: rgba(22, 119, 255, 0.36);
  box-shadow: 0 0 0 3px rgba(22, 119, 255, 0.08), 0 8px 24px rgba(15, 23, 42, 0.04);
}

.composer-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 13px 24px 11px;
  border-block-end: 1px solid rgba(15, 23, 42, 0.055);
}

.top-left {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
  min-inline-size: 0;
}

.top-right {
  display: flex;
  align-items: center;
  gap: 4px;
}

.quiet-btn {
  color: var(--ant-text-secondary);
}

.quiet-btn:hover {
  color: var(--ant-text);
}

.mini-count {
  margin-inline-start: 4px;
  font-size: 11px;
  background: rgba(15, 23, 42, 0.07);
  color: var(--ant-text-secondary);
  border-radius: 10px;
  padding: 0 6px;
  line-height: 17px;
}

/* 状态标签：柔和圆点 + 文字 */
.status-tag {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  font-weight: 500;
  padding: 2px 9px;
  border-radius: 20px;
  white-space: nowrap;
}

.status-tag.small {
  font-size: 11.5px;
  padding: 1px 7px;
}

.status-dot {
  inline-size: 6px;
  block-size: 6px;
  border-radius: 50%;
  background: currentColor;
}

.st-draft {
  background: #f3f4f6;
  color: #6b7280;
}

.st-analyzed {
  background: #e6f4ff;
  color: #0958d9;
}

.st-imported {
  background: #f6ffed;
  color: #237804;
}

/* 渠道轻切换：去掉生硬边框，柔和选中态 */
.channel-pills {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  flex-wrap: wrap;
}

.ch-pill {
  border: 0;
  background: transparent;
  color: var(--ant-text-tertiary);
  font-family: inherit;
  font-size: 12.5px;
  padding: 4px 10px;
  border-radius: 6px;
  cursor: pointer;
  transition: background-color 0.14s ease, color 0.14s ease;
}

.ch-pill:hover {
  color: var(--ant-text);
  background: rgba(15, 23, 42, 0.04);
}

.ch-pill:focus-visible {
  outline: 2px solid var(--ant-primary);
  outline-offset: 1px;
}

.ch-pill.active {
  background: rgba(22, 119, 255, 0.1);
  color: var(--ant-primary-active);
  font-weight: 600;
}

/* 文档式无框标题 */
.title-field {
  padding: 18px 28px 0;
}

.doc-title-input {
  inline-size: 100%;
  border: 0;
  border-block-end: 1px solid rgba(15, 23, 42, 0.06);
  background: transparent;
  font-family: inherit;
  font-size: 18px;
  font-weight: 600;
  letter-spacing: -0.01em;
  color: var(--ant-text);
  padding: 2px 0 12px;
  transition: border-color 0.15s ease;
}

.doc-title-input::placeholder {
  color: rgba(15, 23, 42, 0.3);
  font-weight: 500;
}

.doc-title-input:hover {
  border-block-end-color: rgba(15, 23, 42, 0.14);
}

.doc-title-input:focus {
  outline: none;
  border-block-end-color: var(--ant-primary);
}

/* 主输入画布：无嵌套框，直接写在干净纸面上 */
.primary-canvas {
  padding: 12px 28px 18px;
}

.hero-textarea {
  display: block;
  inline-size: 100%;
  min-block-size: 260px;
  resize: vertical;
  border: 0;
  background: transparent;
  padding: 4px 0;
  font-family: inherit;
  font-size: 14.5px;
  line-height: 1.8;
  color: var(--ant-text);
}

.hero-textarea::placeholder {
  color: rgba(15, 23, 42, 0.36);
}

.hero-textarea:focus {
  outline: none;
}

/* 渐进式附加输入面板：淡灰柔面，无刺眼彩色描边 */
.addon-panel {
  margin: 0 28px 16px;
  padding: 12px 14px;
  background: #f8fafc;
  border: 1px solid rgba(15, 23, 42, 0.06);
  border-radius: 10px;
}

.addon-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-block-end: 8px;
}

.addon-title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ant-text-secondary);
}

.addon-ops {
  display: flex;
  align-items: center;
  gap: 6px;
}

.addon-hint {
  margin: 0 0 8px;
  font-size: 12px;
  color: #8c5a00;
  background: #fffbe6;
  border-radius: 6px;
  padding: 6px 10px;
}

.voice-live {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12.5px;
  color: #cf1322;
  background: #fff2f0;
  border-radius: 6px;
  padding: 6px 10px;
  margin-block-end: 8px;
}

.voice-live.calm {
  color: var(--ant-primary-active);
  background: var(--ant-primary-bg);
}

.live-stop {
  margin-inline-start: auto;
  border: 0;
  background: rgba(207, 19, 34, 0.12);
  color: #cf1322;
  font-size: 12px;
  font-weight: 600;
  padding: 2px 10px;
  border-radius: 4px;
  cursor: pointer;
}

.pulse-dot {
  inline-size: 8px;
  block-size: 8px;
  border-radius: 50%;
  background: #ff4d4f;
  flex: none;
  animation: pulse 1.2s infinite;
}

@keyframes pulse {
  0%, 100% { opacity: 1; transform: scale(1); }
  50% { opacity: 0.4; transform: scale(0.8); }
}

.sub-textarea {
  display: block;
  inline-size: 100%;
  resize: vertical;
  border: 1px solid rgba(15, 23, 42, 0.09);
  border-radius: 8px;
  background: #ffffff;
  padding: 10px 12px;
  font-family: inherit;
  font-size: 13.5px;
  line-height: 1.65;
  color: var(--ant-text);
}

.sub-textarea:focus {
  outline: none;
  border-color: rgba(22, 119, 255, 0.55);
  box-shadow: 0 0 0 2px rgba(22, 119, 255, 0.1);
}

/* 附件条 */
.attach-strip {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  padding: 0 28px 16px;
}

.attach-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  color: var(--ant-text-secondary);
  background: #f3f4f6;
  border-radius: 16px;
  padding: 3px 10px;
}

.chip-name {
  max-inline-size: 200px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.chip-del {
  border: 0;
  background: transparent;
  color: var(--ant-text-tertiary);
  cursor: pointer;
  padding: 0 2px;
  font-size: 14px;
  line-height: 1;
}

.chip-del:hover {
  color: var(--ant-error);
}

/* 底部一体化操作坞 */
.composer-dock {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 12px 24px;
  background: #fafbfc;
  border-block-start: 1px solid rgba(15, 23, 42, 0.06);
}

.dock-tools {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-wrap: wrap;
}

.dock-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  border: 1px solid transparent;
  background: transparent;
  color: var(--ant-text-secondary);
  font-family: inherit;
  font-size: 13px;
  padding: 6px 10px;
  border-radius: 7px;
  cursor: pointer;
  transition: background-color 0.14s ease, color 0.14s ease, border-color 0.14s ease;
}

.dock-btn:hover:not(:disabled) {
  background: rgba(15, 23, 42, 0.055);
  color: var(--ant-text);
}

.dock-btn:focus-visible {
  outline: 2px solid var(--ant-primary);
  outline-offset: 1px;
}

.dock-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.dock-btn.active {
  background: rgba(22, 119, 255, 0.1);
  color: var(--ant-primary-active);
}

.dock-btn.recording {
  background: #fff2f0;
  color: #cf1322;
  border-color: #ffccc7;
}

.dock-btn .caret {
  font-size: 11px;
  opacity: 0.6;
}

.dock-submit {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-inline-start: auto;
}

.dock-meta {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--ant-text-tertiary);
}

.dock-meta .sep {
  opacity: 0.45;
}

.warn-text {
  color: #ad6800;
}

.primary-cta {
  font-weight: 600;
  padding-inline: 18px;
}

/* 下方 AI 分析结果区 */
.result-surface {
  background: #ffffff;
  border: 1px solid rgba(15, 23, 42, 0.08);
  border-radius: 14px;
  padding: 20px 24px;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04), 0 8px 24px rgba(15, 23, 42, 0.03);
}

.result-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
  margin-block-end: 18px;
}

.result-title-box {
  flex: 1;
  min-inline-size: 240px;
}

.result-head h3 {
  margin: 0;
  font-size: 15.5px;
  font-weight: 600;
}

.ai-summary {
  margin: 8px 0 0;
  font-size: 13.5px;
  line-height: 1.6;
  color: var(--ant-text-secondary);
}

.result-actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

.sub-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--ant-text);
  margin-block-end: 10px;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.dup-hint {
  font-size: 12px;
  font-weight: 400;
  color: #ad6800;
}

.problems-wrap {
  margin-block-end: 20px;
}

.problem-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(260px, 1fr));
  gap: 10px;
}

.problem-card {
  border: 1px solid rgba(15, 23, 42, 0.07);
  border-radius: 10px;
  padding: 12px 14px;
  background: #f9fafb;
}

.prob-top {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-block-end: 6px;
}

.prob-num {
  font-size: 11.5px;
  font-weight: 700;
  color: var(--ant-text-tertiary);
}

.cat-pill {
  font-size: 11.5px;
  background: #e6f4ff;
  color: #0958d9;
  border-radius: 4px;
  padding: 0 6px;
  line-height: 19px;
}

.sev {
  margin-inline-start: auto;
  font-size: 11px;
  padding: 0 6px;
  border-radius: 4px;
  line-height: 18px;
}

.sev-high { background: #fff2f0; color: #a8071a; }
.sev-medium { background: #fffbe6; color: #ad6800; }
.sev-low { background: #f3f4f6; color: var(--ant-text-tertiary); }

.prob-text {
  font-size: 13.5px;
  font-weight: 500;
  color: var(--ant-text);
  line-height: 1.5;
}

.prob-impact {
  margin-block-start: 4px;
  font-size: 12px;
  color: var(--ant-text-tertiary);
}

.cand-title-row {
  display: flex;
  align-items: center;
  gap: 6px;
}

.dup-tag {
  flex: none;
  font-size: 11px;
  color: #ad6800;
  background: #fffbe6;
  border-radius: 4px;
  padding: 0 5px;
  line-height: 20px;
}

.mt-6 {
  margin-block-start: 6px;
}

/* 历史抽屉 */
.drawer-head-ops {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-block-end: 14px;
}

.rec-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  overscroll-behavior: contain;
}

.rec-item {
  border: 1px solid rgba(15, 23, 42, 0.08);
  border-radius: 10px;
  padding: 11px 13px;
  cursor: pointer;
  background: #ffffff;
  transition: border-color 0.14s ease, background-color 0.14s ease;
}

.rec-item:hover {
  border-color: rgba(22, 119, 255, 0.35);
  background: #fafcff;
}

.rec-item.active {
  border-color: var(--ant-primary);
  background: #f0f7ff;
}

.rec-top {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
}

.rec-title {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--ant-text);
  line-height: 1.4;
}

.rec-summary {
  margin: 5px 0 0;
  font-size: 12.5px;
  color: var(--ant-text-secondary);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  line-clamp: 2;
  overflow: clip;
}

.rec-foot {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-block-start: 8px;
}

.text-del {
  border: 0;
  background: transparent;
  color: var(--ant-text-tertiary);
  font-size: 12px;
  cursor: pointer;
}

.text-del:hover {
  color: var(--ant-error);
}

.dim {
  color: var(--ant-text-tertiary);
  font-size: 12px;
}

.visually-hidden {
  position: absolute;
  clip-path: inset(50%);
  overflow: hidden;
  width: 1px;
  height: 1px;
  margin: -1px;
  padding: 0;
  border: 0;
  white-space: nowrap;
}

@media (max-width: 768px) {
  .composer-top,
  .title-field,
  .primary-canvas,
  .composer-dock {
    padding-inline: 14px;
  }
  .addon-panel {
    margin-inline: 14px;
  }
  .dock-submit {
    inline-size: 100%;
    justify-content: flex-end;
  }
}
</style>
