<script setup>
import { computed, nextTick, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { intakeApi } from '@/api'
import { useVoiceInput } from '@/composables/useVoiceInput'

const props = defineProps({
  clientId: { type: Number, required: true },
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
const activeId = ref(null)
const form = ref(emptyForm())
const attachments = ref([])
const saving = ref(false)
const analyzing = ref(false)
const uploadingFile = ref(false)
const transcribing = ref(false)
const committing = ref(false)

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
  try {
    attachments.value = rec.attachmentsJson ? JSON.parse(rec.attachmentsJson) : []
  } catch {
    attachments.value = []
  }
  applyAnalysisJson(rec.analysisJson, rec.aiSummary)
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
        // 默认选中非重复项，避免重复导入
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
  if (voice.recording.value) {
    const file = await voice.stopRecording()
    if (file) await uploadAndTranscribe(file)
    return
  }
  await voice.startRecording((msg) => ElMessage.warning(msg))
}

async function onAudioFileChange(e) {
  const file = e.target.files?.[0]
  e.target.value = ''
  if (!file) return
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
      ElMessage.success('语音转写完成，已追加到语音补充框')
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
    ElMessage.warning('请先在收集框输入客户交流信息、上传文档或补充语音/文字')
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
</script>

<template>
  <div class="collect-wrap">
    <div class="collect-grid">
      <!-- 左侧：收集框主体 -->
      <section class="card main-card">
        <div class="card-head">
          <div class="head-meta">
            <h3>交流信息收集框</h3>
            <span class="pill" :class="'st-' + (form.status || 'draft').toLowerCase()">
              {{ statusLabel(form.status) }}
            </span>
            <span class="dim num">累计 {{ totalChars }} 字</span>
          </div>
          <div class="head-actions">
            <el-button size="small" @click="resetToNew">+ 新建收集记录</el-button>
          </div>
        </div>

        <div class="meta-row">
          <el-input v-model="form.title" maxlength="200" placeholder="沟通主题（如：12.30 仓库与报价需求拜访纪要）" class="title-input" />
          <el-select v-model="form.projectId" clearable placeholder="关联项目（可选）" class="proj-select">
            <el-option v-for="p in projects" :key="p.id" :label="p.name" :value="p.id" />
          </el-select>
        </div>

        <div class="channel-row" role="radiogroup" aria-label="沟通来源">
          <span class="row-label">沟通渠道：</span>
          <el-radio-group v-model="form.channel" size="small">
            <el-radio-button v-for="c in CHANNELS" :key="c.value" :value="c.value">
              {{ c.label }}
            </el-radio-button>
          </el-radio-group>
        </div>

        <!-- 收集区 1：原始交流信息 + 文档上传 -->
        <div class="block">
          <div class="block-head">
            <label for="intake-raw" class="block-title">1. 客户交流信息（粘贴聊天/纪要，或上传文档）</label>
            <div class="block-tools">
              <input
                ref="docInput"
                type="file"
                accept=".txt,.md,.csv,.docx,.json,.log,.xml,.pdf"
                class="visually-hidden"
                @change="onDocFileChange"
              />
              <el-button size="small" :loading="uploadingFile" @click="docInput?.click()">
                <el-icon><Upload /></el-icon> 上传文档 (.txt / .md / .docx)
              </el-button>
            </div>
          </div>
          <el-input
            id="intake-raw"
            v-model="form.rawText"
            type="textarea"
            :rows="6"
            maxlength="30000"
            show-word-limit
            placeholder="把微信聊天记录、会议纪要、客户发来的痛点列表或需求文档内容直接粘贴或上传到这里…"
          />
        </div>

        <!-- 收集区 2：语音补充（实时听写 + 麦克风录音转写 + 上传录音文件） -->
        <div class="block voice-block">
          <div class="block-head">
            <label for="intake-voice" class="block-title">2. 语音补充（口述听写 / 录音转文字）</label>
            <div class="block-tools">
              <el-button
                size="small"
                :type="voice.listening.value ? 'danger' : 'primary'"
                plain
                @click="toggleDictation"
              >
                <el-icon><Microphone /></el-icon>
                {{ voice.listening.value ? '停止实时听写' : '麦克风实时转文字' }}
              </el-button>
              <el-button
                size="small"
                :type="voice.recording.value ? 'danger' : 'default'"
                :loading="transcribing"
                @click="toggleRecording"
              >
                {{ voice.recording.value ? `停止并转写 (${voice.recordSeconds.value}s)` : '录音上传转写' }}
              </el-button>
              <input
                ref="audioInput"
                type="file"
                accept=".mp3,.wav,.m4a,.webm,.ogg,.aac,.flac,.mp4,audio/*"
                class="visually-hidden"
                @change="onAudioFileChange"
              />
              <el-button size="small" :loading="transcribing" @click="audioInput?.click()">
                <el-icon><Headset /></el-icon> 上传录音文件
              </el-button>
            </div>
          </div>

          <div v-if="voice.listening.value" class="voice-live" role="status" aria-live="polite">
            <span class="pulse-dot" />
            正在实时听写（中文）… {{ voice.interimText.value || '请直接说话' }}
          </div>
          <div v-else-if="!voice.isSecureContext" class="voice-tip">
            当前为 HTTP 非安全上下文，浏览器会限制直接调用麦克风；可直接点击右侧「上传录音文件」（支持手机微信/录音机导出的 mp3/m4a/wav），或通过 HTTPS 访问以开启麦克风听写。
          </div>

          <el-input
            id="intake-voice"
            v-model="form.voiceText"
            type="textarea"
            :rows="3"
            placeholder="实时语音听写或录音转写后的文字会出现在这里，可直接校对修改…"
          />
        </div>

        <!-- 收集区 3：销售文字补充 -->
        <div class="block">
          <label for="intake-extra" class="block-title">3. 文字补充（销售现场判断、预算线索、隐性诉求与上线周期）</label>
          <el-input
            id="intake-extra"
            v-model="form.extraNotes"
            type="textarea"
            :rows="3"
            placeholder="例如：客户老板最在意月底对账别出错；一期预算控制在 12~15 万，希望下月底能上线试运行…"
          />
        </div>

        <!-- 已上传附件 -->
        <div v-if="attachments.length" class="attach-strip">
          <span class="dim">已关联附件：</span>
          <span v-for="(a, i) in attachments" :key="a.storagePath || i" class="attach-chip">
            <el-icon><component :is="a.kind === 'AUDIO' ? 'Headset' : 'Document'" /></el-icon>
            {{ a.name }}
            <span v-if="a.sizeBytes" class="dim">({{ fmtSize(a.sizeBytes) }})</span>
            <button type="button" class="chip-del" aria-label="移除附件" @click="removeAttachment(i)">×</button>
          </span>
        </div>

        <div class="submit-bar">
          <span class="dim">
            <template v-if="capabilities.aiEnabled">当前模型：<b>{{ capabilities.aiModel }}</b></template>
            <template v-else>AI 尚未配置（需设置 CRM_AI_BASE_URL / CRM_AI_API_KEY）</template>
          </span>
          <div class="submit-actions">
            <el-button :loading="saving" @click="saveDraft(false)">保存草稿</el-button>
            <el-button
              type="primary"
              :loading="analyzing"
              :disabled="!capabilities.aiEnabled"
              @click="runAnalyze"
            >
              <el-icon><MagicStick /></el-icon>
              {{ analyzing ? '大模型正在拆解问题点与需求…' : 'AI 分析问题点与需求' }}
            </el-button>
          </div>
        </div>
      </section>

      <!-- 右侧：历史收集记录 -->
      <aside class="card side-card">
        <div class="card-head">
          <h3>历史收集记录 <span class="num dim">({{ records.length }})</span></h3>
          <el-button text size="small" @click="loadList">刷新</el-button>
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
              <span class="pill" :class="'st-' + (r.status || 'draft').toLowerCase()">{{ statusLabel(r.status) }}</span>
            </div>
            <p v-if="r.aiSummary" class="rec-summary">{{ r.aiSummary }}</p>
            <div class="rec-foot">
              <span class="dim num">{{ fmtTime(r.updatedAt) }}</span>
              <button type="button" class="text-del" @click.stop="removeRecord(r)">删除</button>
            </div>
          </div>
          <el-empty v-if="!records.length && !loadingList" description="暂无收集记录" :image-size="56" />
        </div>
      </aside>
    </div>

    <!-- 下方：AI 问题点与开放需求分析结果 -->
    <section v-if="analysisSummary || problemPoints.length || candidates.length" class="card result-card">
      <div class="result-head">
        <div>
          <h3>AI 问题点与开放需求分析结果</h3>
          <p v-if="analysisSummary" class="ai-summary">{{ analysisSummary }}</p>
        </div>
        <div class="result-actions">
          <el-button size="small" @click="addManualCandidate">+ 手动补一条</el-button>
          <el-button
            type="primary"
            :loading="committing"
            :disabled="!picked.length"
            @click="commitPicked"
          >
            归类入库到客户开放需求（{{ picked.length }} 条）
          </el-button>
        </div>
      </div>

      <!-- 问题点卡片 -->
      <div v-if="problemPoints.length" class="problems-wrap">
        <div class="sub-title">已梳理的客户问题点（{{ problemPoints.length }} 项）</div>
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
            <div v-if="p.impact" class="prob-impact">业务影响：{{ p.impact }}</div>
          </article>
        </div>
      </div>

      <!-- 候选开放需求表格（可改、默认勾选非重复项） -->
      <div class="cand-wrap">
        <div class="sub-title">
          建议归类的客户开放需求（{{ candidates.length }} 条
          <template v-if="duplicateCount"> · 检测到 {{ duplicateCount }} 条可能与已有需求重复，已自动取消默认勾选</template>
          ）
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
  </div>
</template>

<style scoped>
.collect-wrap {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.collect-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 300px;
  gap: 14px;
  align-items: start;
}

.card {
  background: var(--ant-bg-container);
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  padding: 16px;
}

.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 12px;
}

.card-head h3 {
  margin: 0;
  font-size: 14.5px;
  font-weight: 600;
}

.head-meta {
  display: flex;
  align-items: center;
  gap: 8px;
}

.meta-row {
  display: flex;
  gap: 10px;
  margin-bottom: 10px;
}

.title-input {
  flex: 1;
}

.proj-select {
  width: 200px;
}

.channel-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 14px;
  flex-wrap: wrap;
}

.row-label {
  font-size: 12.5px;
  color: var(--ant-text-secondary);
}

.block {
  margin-bottom: 14px;
}

.block-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 6px;
  flex-wrap: wrap;
}

.block-title {
  display: block;
  font-size: 13px;
  font-weight: 600;
  color: var(--ant-text);
  margin-bottom: 6px;
}

.block-head .block-title {
  margin-bottom: 0;
}

.block-tools {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}

.voice-block {
  background: #fafcff;
  border: 1px solid var(--ant-primary-border);
  border-radius: var(--radius);
  padding: 12px;
}

.voice-live {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12.5px;
  color: #cf1322;
  background: #fff2f0;
  border: 1px solid #ffccc7;
  border-radius: 4px;
  padding: 6px 10px;
  margin-bottom: 8px;
}

.pulse-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #ff4d4f;
  animation: pulse 1.2s infinite;
}

@keyframes pulse {
  0%, 100% { opacity: 1; transform: scale(1); }
  50% { opacity: 0.4; transform: scale(0.8); }
}

.voice-tip {
  font-size: 12px;
  color: #ad6800;
  background: var(--ant-warning-bg);
  border: 1px solid var(--ant-warning-border);
  border-radius: 4px;
  padding: 6px 10px;
  margin-bottom: 8px;
}

.attach-strip {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 12px;
  padding: 8px 10px;
  background: #fafafa;
  border-radius: var(--radius-sm);
}

.attach-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 12px;
  background: #fff;
  border: 1px solid var(--ant-border);
  border-radius: 14px;
  padding: 2px 9px;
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

.submit-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  padding-top: 10px;
  border-top: 1px solid var(--ant-border-secondary);
}

.submit-actions {
  display: flex;
  gap: 8px;
}

.side-card {
  max-height: 690px;
  display: flex;
  flex-direction: column;
}

.rec-list {
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.rec-item {
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius-sm);
  padding: 9px 10px;
  cursor: pointer;
  transition: border-color 0.12s ease, background 0.12s ease;
}

.rec-item:hover {
  border-color: var(--ant-primary-border);
  background: #fafcff;
}

.rec-item.active {
  border-color: var(--ant-primary);
  background: var(--ant-primary-bg);
}

.rec-top {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 6px;
}

.rec-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--ant-text);
  line-height: 1.35;
}

.rec-summary {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--ant-text-secondary);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.rec-foot {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-top: 6px;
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

.result-card {
  border-color: var(--ant-primary-border);
}

.result-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}

.result-head h3 {
  margin: 0;
  font-size: 15px;
}

.ai-summary {
  margin: 6px 0 0;
  font-size: 13px;
  color: var(--ant-primary-active);
  background: var(--ant-primary-bg);
  border-radius: var(--radius-sm);
  padding: 6px 10px;
}

.result-actions {
  display: flex;
  gap: 8px;
}

.sub-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--ant-text);
  margin-bottom: 10px;
}

.problems-wrap {
  margin-bottom: 16px;
}

.problem-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(260px, 1fr));
  gap: 10px;
}

.problem-card {
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius-sm);
  padding: 10px 12px;
  background: #fafafa;
}

.prob-top {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 6px;
}

.prob-num {
  font-size: 11.5px;
  font-weight: 700;
  color: var(--ant-text-secondary);
}

.cat-pill {
  font-size: 11.5px;
  background: var(--ant-primary-bg);
  color: var(--ant-primary-active);
  border-radius: 4px;
  padding: 0 6px;
  line-height: 19px;
}

.sev {
  margin-left: auto;
  font-size: 11px;
  padding: 0 6px;
  border-radius: 4px;
  line-height: 18px;
}

.sev-high {
  background: var(--ant-error-bg);
  color: #a8071a;
  border: 1px solid var(--ant-error-border);
}

.sev-medium {
  background: var(--ant-warning-bg);
  color: #ad6800;
  border: 1px solid var(--ant-warning-border);
}

.sev-low {
  background: #f5f5f5;
  color: var(--ant-text-tertiary);
}

.prob-text {
  font-size: 13px;
  font-weight: 500;
  color: var(--ant-text);
}

.prob-impact {
  margin-top: 4px;
  font-size: 12px;
  color: var(--ant-text-tertiary);
}

.cand-title-row {
  display: flex;
  align-items: center;
  gap: 6px;
}

.dup-tag {
  flex: 0 0 auto;
  font-size: 11px;
  color: #ad6800;
  background: var(--ant-warning-bg);
  border: 1px solid var(--ant-warning-border);
  border-radius: 4px;
  padding: 0 5px;
  line-height: 20px;
}

.mt-6 {
  margin-top: 6px;
}

.pill {
  display: inline-block;
  font-size: 11.5px;
  line-height: 19px;
  padding: 0 7px;
  border-radius: 4px;
  border: 1px solid transparent;
  white-space: nowrap;
}

.st-draft {
  background: #fafafa;
  color: var(--ant-text-secondary);
  border-color: var(--ant-border);
}

.st-analyzed {
  background: var(--ant-primary-bg);
  color: var(--ant-primary-active);
  border-color: var(--ant-primary-border);
}

.st-imported {
  background: var(--ant-success-bg);
  color: #237804;
  border-color: var(--ant-success-border);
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

@media (max-width: 1024px) {
  .collect-grid {
    grid-template-columns: minmax(0, 1fr);
  }
  .meta-row {
    flex-direction: column;
  }
  .proj-select {
    width: 100%;
  }
}
</style>
