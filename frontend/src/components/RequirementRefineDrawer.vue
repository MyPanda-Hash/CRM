<script setup>
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { requirementApi } from '@/api'
import { useVoiceInput } from '@/composables/useVoiceInput'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  requirement: { type: Object, default: null },
  projects: { type: Array, default: () => [] },
  categories: { type: Array, default: () => [] },
  aiEnabled: { type: Boolean, default: true }
})

const emit = defineEmits(['update:modelValue', 'saved'])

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
const PRESET_CATEGORIES = [
  '报价下单', '生产排程', '库存管理', '质量追溯', '财务结算', '数据分析', '系统集成', '权限与基础'
]

const visible = computed({
  get: () => props.modelValue,
  set: (v) => emit('update:modelValue', v)
})

const form = ref({})
const saving = ref(false)

// AI 提问深化状态
const focusNote = ref('')
const asking = ref(false)
const diagnosis = ref('')
const questions = ref([]) // [{ id, dimension, question, why, options, answer }]
const extraSupplement = ref('')
const refining = ref(false)
const previewDraft = ref(null)
const applying = ref(false)

// 语音补充（可用于重点方向或额外补充框）
const voice = useVoiceInput()
const voiceTarget = ref('') // 'focus' | 'extra' | question.id

const allCategories = computed(() => {
  const set = new Set([...PRESET_CATEGORIES, ...(props.categories || [])])
  if (form.value.category) set.add(form.value.category)
  return Array.from(set).filter(Boolean)
})

const qaHistory = computed(() => {
  const raw = props.requirement?.qaHistoryJson || form.value.qaHistoryJson
  if (!raw) return []
  try {
    const arr = JSON.parse(raw)
    return Array.isArray(arr) ? arr : []
  } catch {
    return []
  }
})

watch(
  () => [props.modelValue, props.requirement],
  ([open, req]) => {
    if (!open) {
      voice.stopDictation()
      voiceTarget.value = ''
      return
    }
    if (req) {
      form.value = {
        ...req,
        category: req.category || '',
        painPoint: req.painPoint || '',
        detail: req.detail || '',
        acceptanceCriteria: req.acceptanceCriteria || '',
        workDays: req.workDays != null ? Number(req.workDays) : null,
        nextStep: req.nextStep || '',
        priority: req.priority || 'MEDIUM',
        reqType: req.reqType || 'NEW',
        status: req.status || 'PENDING'
      }
      focusNote.value = ''
      diagnosis.value = ''
      questions.value = []
      extraSupplement.value = ''
      previewDraft.value = null
    }
  },
  { immediate: true }
)

function toggleVoice(target) {
  if (voice.listening.value && voiceTarget.value === target) {
    voice.stopDictation()
    voiceTarget.value = ''
    return
  }
  voiceTarget.value = target
  voice.startDictation(
    (text) => {
      if (target === 'focus') {
        focusNote.value = (focusNote.value ? focusNote.value + ' ' : '') + text
      } else if (target === 'extra') {
        extraSupplement.value = (extraSupplement.value ? extraSupplement.value + '\n' : '') + text
      } else {
        const q = questions.value.find((x) => x.id === target)
        if (q) q.answer = (q.answer ? q.answer + ' ' : '') + text
      }
    },
    (msg) => {
      ElMessage.warning(msg)
      voiceTarget.value = ''
    }
  )
}

function appendOption(q, opt) {
  const cur = (q.answer || '').trim()
  if (!cur) {
    q.answer = opt
  } else if (!cur.includes(opt)) {
    q.answer = cur + '；' + opt
  }
}

async function saveManual() {
  if (!form.value.title || !form.value.title.trim()) {
    ElMessage.warning('请填写需求标题')
    return
  }
  saving.value = true
  try {
    const updated = await requirementApi.update(form.value.id, {
      ...form.value,
      title: form.value.title.trim(),
      workDays: form.value.workDays === '' ? null : form.value.workDays
    })
    ElMessage.success('需求修正已保存')
    emit('saved', updated)
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    saving.value = false
  }
}

async function askAiQuestions() {
  if (!form.value.id) return
  asking.value = true
  previewDraft.value = null
  try {
    // 若销售刚手改了标题/问题点但还没点保存，先落盘再让 AI 提问
    await requirementApi.update(form.value.id, {
      ...form.value,
      workDays: form.value.workDays === '' ? null : form.value.workDays
    })
    const res = await requirementApi.aiQuestions(form.value.id, focusNote.value.trim())
    diagnosis.value = res.diagnosis || ''
    questions.value = (res.questions || []).map((q) => ({ ...q, answer: '' }))
    if (!questions.value.length) {
      ElMessage.info('AI 未生成新的澄清问题')
    }
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    asking.value = false
  }
}

async function runAiRefine() {
  const answers = questions.value
    .filter((q) => q.answer && q.answer.trim())
    .map((q) => ({ dimension: q.dimension, question: q.question, answer: q.answer.trim() }))
  const extra = extraSupplement.value.trim()
  if (!answers.length && !extra) {
    ElMessage.warning('请先回答至少一个 AI 提问，或在下方输入补充说明')
    return
  }
  refining.value = true
  try {
    const res = await requirementApi.aiRefine(form.value.id, {
      answers,
      extraSupplement: extra,
      apply: false
    })
    previewDraft.value = res.draft || null
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    refining.value = false
  }
}

async function applyPreview() {
  if (!previewDraft.value) return
  applying.value = true
  try {
    const answers = questions.value
      .filter((q) => q.answer && q.answer.trim())
      .map((q) => ({ dimension: q.dimension, question: q.question, answer: q.answer.trim() }))
    const updated = await requirementApi.applyRefine(form.value.id, {
      category: previewDraft.value.category,
      title: previewDraft.value.title,
      painPoint: previewDraft.value.painPoint,
      detail: previewDraft.value.detail,
      acceptanceCriteria: previewDraft.value.acceptanceCriteria,
      priority: previewDraft.value.priority,
      reqType: previewDraft.value.reqType,
      workDays: previewDraft.value.workDays,
      nextStep: previewDraft.value.nextStep,
      status: form.value.status,
      answers,
      extraSupplement: extraSupplement.value.trim(),
      changeSummary: previewDraft.value.changeSummary
    })
    form.value = {
      ...updated,
      workDays: updated.workDays != null ? Number(updated.workDays) : null
    }
    previewDraft.value = null
    questions.value = []
    diagnosis.value = ''
    extraSupplement.value = ''
    ElMessage.success('已应用 AI 深化修正并归档本轮问答')
    emit('saved', updated)
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    applying.value = false
  }
}

function fmtTime(v) {
  if (!v) return ''
  const d = new Date(v)
  if (Number.isNaN(d.getTime())) return String(v).slice(0, 16)
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}
</script>

<template>
  <el-drawer
    v-model="visible"
    :title="form.id ? `修正与深化需求 · #${form.id}` : '修正需求'"
    size="min(1080px, 95vw)"
    destroy-on-close
  >
    <div v-if="form.id" class="refine-layout">
      <!-- 左侧：需求人工修正表单 -->
      <section class="pane edit-pane">
        <div class="pane-head">
          <h3>需求与问题点内容</h3>
          <el-button type="primary" :loading="saving" @click="saveManual">保存修正</el-button>
        </div>

        <el-form label-position="top" class="edit-form" @submit.prevent="saveManual">
          <el-form-item label="需求标题" required>
            <el-input v-model="form.title" maxlength="300" placeholder="一句话说清要交付的能力" />
          </el-form-item>

          <div class="grid-2">
            <el-form-item label="开放需求分类">
              <el-select
                v-model="form.category"
                filterable
                allow-create
                default-first-option
                placeholder="选择或输入业务分类"
                style="width: 100%"
              >
                <el-option v-for="c in allCategories" :key="c" :label="c" :value="c" />
              </el-select>
            </el-form-item>

            <el-form-item label="预估人日（供报价参考）">
              <el-input-number
                v-model="form.workDays"
                :min="0"
                :max="999"
                :step="0.5"
                :precision="1"
                controls-position="right"
                style="width: 100%"
              />
            </el-form-item>
          </div>

          <el-form-item label="对应客户问题点 / 业务痛点">
            <el-input
              v-model="form.painPoint"
              type="textarea"
              :rows="3"
              placeholder="客户当前遇到了什么具体卡点、造成什么影响（方案按此整理为收费项）"
            />
          </el-form-item>

          <el-form-item label="详细需求与边界说明">
            <el-input
              v-model="form.detail"
              type="textarea"
              :rows="4"
              placeholder="功能范围、业务规则、对接系统、角色权限等"
            />
          </el-form-item>

          <el-form-item label="验收口径 / 交付标准">
            <el-input
              v-model="form.acceptanceCriteria"
              type="textarea"
              :rows="2"
              placeholder="怎样算交付达标，避免实施后期口径不一致"
            />
          </el-form-item>

          <div class="grid-4">
            <el-form-item label="优先级">
              <el-select v-model="form.priority" style="width: 100%">
                <el-option v-for="p in PRIORITY" :key="p.value" :label="p.label" :value="p.value" />
              </el-select>
            </el-form-item>
            <el-form-item label="类型">
              <el-select v-model="form.reqType" style="width: 100%">
                <el-option v-for="t in TYPES" :key="t.value" :label="t.label" :value="t.value" />
              </el-select>
            </el-form-item>
            <el-form-item label="状态">
              <el-select v-model="form.status" style="width: 100%">
                <el-option v-for="s in STATUS" :key="s.value" :label="s.label" :value="s.value" />
              </el-select>
            </el-form-item>
            <el-form-item label="所属项目">
              <el-select v-model="form.projectId" clearable placeholder="不指定" style="width: 100%">
                <el-option v-for="p in projects" :key="p.id" :label="p.name" :value="p.id" />
              </el-select>
            </el-form-item>
          </div>

          <el-form-item label="下一步推进动作">
            <el-input v-model="form.nextStep" maxlength="300" placeholder="谁在什么时候向客户确认什么" />
          </el-form-item>
        </el-form>
      </section>

      <!-- 右侧：AI 提问深化面板 -->
      <section class="pane ai-pane">
        <div class="pane-head">
          <div>
            <h3>AI 提问深化问题点</h3>
            <p class="sub-hint">AI 会反问最影响方案设计与报价的盲区，回答后自动生成深化修订稿</p>
          </div>
          <span v-if="qaHistory.length" class="round-tag">已深化 {{ qaHistory.length }} 轮</span>
        </div>

        <div class="ask-box">
          <label for="ai-focus-note" class="field-label">可选：指定希望 AI 重点深挖的方向</label>
          <div class="focus-row">
            <el-input
              id="ai-focus-note"
              v-model="focusNote"
              placeholder="例如：帮我深挖和金蝶 ERP 的对接方式、并发人数与验收边界"
              clearable
            />
            <el-button
              v-if="voice.speechSupported"
              :type="voice.listening.value && voiceTarget === 'focus' ? 'danger' : 'default'"
              @click="toggleVoice('focus')"
            >
              <el-icon><Microphone /></el-icon>
            </el-button>
          </div>
          <div v-if="voice.listening.value && voiceTarget === 'focus'" class="live-hint" role="status" aria-live="polite">
            正在听写… {{ voice.interimText.value }}
          </div>
          <el-button
            type="primary"
            plain
            :loading="asking"
            :disabled="!aiEnabled"
            class="ask-btn"
            @click="askAiQuestions"
          >
            <el-icon><MagicStick /></el-icon>
            {{ questions.length ? '重新生成 AI 澄清提问' : '让 AI 提问，深化当前问题点' }}
          </el-button>
        </div>

        <!-- AI 诊断与提问清单 -->
        <div v-if="diagnosis || questions.length" class="qa-section">
          <div v-if="diagnosis" class="diagnosis-box" role="status" aria-live="polite">
            <strong>AI 盲区诊断：</strong>{{ diagnosis }}
          </div>

          <div v-for="(q, idx) in questions" :key="q.id" class="q-card">
            <div class="q-top">
              <span class="q-idx">Q{{ idx + 1 }}</span>
              <span class="q-dim">{{ q.dimension }}</span>
              <button
                v-if="voice.speechSupported"
                type="button"
                class="mini-mic"
                :class="{ active: voice.listening.value && voiceTarget === q.id }"
                @click="toggleVoice(q.id)"
              >
                {{ voice.listening.value && voiceTarget === q.id ? '停止听写' : '语音回答' }}
              </button>
            </div>
            <div class="q-title">{{ q.question }}</div>
            <div v-if="q.why" class="q-why">影响说明：{{ q.why }}</div>

            <div v-if="q.options && q.options.length" class="opt-chips">
              <button
                v-for="opt in q.options"
                :key="opt"
                type="button"
                class="opt-chip"
                :class="{ picked: (q.answer || '').includes(opt) }"
                @click="appendOption(q, opt)"
              >
                + {{ opt }}
              </button>
            </div>

            <el-input
              v-model="q.answer"
              type="textarea"
              :rows="2"
              placeholder="点击上方快捷选项，或直接文字/语音输入客户实际情况…"
            />
          </div>

          <div class="extra-box">
            <div class="extra-head">
              <label for="refine-extra" class="field-label">额外补充说明（文字 / 语音）</label>
              <el-button
                v-if="voice.speechSupported"
                size="small"
                :type="voice.listening.value && voiceTarget === 'extra' ? 'danger' : 'default'"
                @click="toggleVoice('extra')"
              >
                <el-icon><Microphone /></el-icon>
                {{ voice.listening.value && voiceTarget === 'extra' ? '停止听写' : '语音补充' }}
              </el-button>
            </div>
            <div v-if="voice.listening.value && voiceTarget === 'extra'" class="live-hint" role="status" aria-live="polite">
              正在听写… {{ voice.interimText.value }}
            </div>
            <el-input
              id="refine-extra"
              v-model="extraSupplement"
              type="textarea"
              :rows="2"
              placeholder="还有其他刚和客户聊到的细节、预算约束或特殊要求？可以直接补充在这里"
            />
          </div>

          <el-button type="primary" :loading="refining" class="full-btn" @click="runAiRefine">
            {{ refining ? 'AI 正在整合回答并深化问题点…' : '根据以上回答，生成深化修订稿' }}
          </el-button>
        </div>

        <!-- 修订预览对比 -->
        <div v-if="previewDraft" class="preview-card">
          <div class="preview-head">
            <strong>AI 深化修订预览</strong>
            <span class="preview-tag">确认后才会覆盖原需求</span>
          </div>
          <p v-if="previewDraft.changeSummary" class="change-summary">
            本轮明确：{{ previewDraft.changeSummary }}
          </p>
          <dl class="preview-dl">
            <dt>分类 / 预估人日</dt>
            <dd>{{ previewDraft.category }} · <b class="num">{{ previewDraft.workDays ?? '—' }}</b> 人日</dd>
            <dt>标题</dt>
            <dd>{{ previewDraft.title }}</dd>
            <dt>深化后问题点</dt>
            <dd>{{ previewDraft.painPoint || '—' }}</dd>
            <dt>完善后详情</dt>
            <dd>{{ previewDraft.detail || '—' }}</dd>
            <dt>验收口径</dt>
            <dd>{{ previewDraft.acceptanceCriteria || '—' }}</dd>
            <dt>下一步</dt>
            <dd>{{ previewDraft.nextStep || '—' }}</dd>
          </dl>
          <div v-if="previewDraft.remainingQuestions?.length" class="remain-box">
            <strong>仍可进一步向客户确认：</strong>
            <ul>
              <li v-for="rq in previewDraft.remainingQuestions" :key="rq">{{ rq }}</li>
            </ul>
          </div>
          <div class="preview-actions">
            <el-button @click="previewDraft = null">暂不采纳</el-button>
            <el-button type="primary" :loading="applying" @click="applyPreview">采纳并保存修正</el-button>
          </div>
        </div>

        <!-- 历史深化记录 -->
        <div v-if="qaHistory.length" class="history-box">
          <div class="history-title">历次 AI 提问深化沉淀（{{ qaHistory.length }} 轮）</div>
          <div v-for="r in [...qaHistory].reverse()" :key="r.round" class="history-round">
            <div class="hr-head">
              <strong>第 {{ r.round }} 轮</strong>
              <span class="dim">{{ r.operator }} · {{ fmtTime(r.createdAt) }}</span>
            </div>
            <p v-if="r.changeSummary" class="hr-summary">{{ r.changeSummary }}</p>
            <div v-for="(item, idx) in r.qa || []" :key="idx" class="hr-qa">
              <div class="hr-q">问：{{ item.question }}</div>
              <div class="hr-a">答：{{ item.answer }}</div>
            </div>
            <div v-if="r.extraSupplement" class="hr-a">补充：{{ r.extraSupplement }}</div>
          </div>
        </div>
      </section>
    </div>
  </el-drawer>
</template>

<style scoped>
.refine-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.05fr);
  gap: 18px;
  align-items: start;
}

.pane {
  background: var(--ant-bg-container);
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  padding: 14px 16px;
}

.ai-pane {
  background: #fafcff;
  border-color: var(--ant-primary-border);
}

.pane-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 12px;
}

.pane-head h3 {
  margin: 0;
  font-size: 14.5px;
  font-weight: 600;
  color: var(--ant-text);
}

.sub-hint {
  margin: 3px 0 0;
  font-size: 12px;
  color: var(--ant-text-tertiary);
}

.round-tag {
  font-size: 11.5px;
  background: var(--ant-primary-bg);
  color: var(--ant-primary-active);
  border: 1px solid var(--ant-primary-border);
  border-radius: 12px;
  padding: 2px 8px;
  white-space: nowrap;
}

.grid-2 {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 12px;
}

.grid-4 {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 12px;
}

.field-label {
  display: block;
  font-size: 12.5px;
  color: var(--ant-text-secondary);
  margin-bottom: 5px;
}

.ask-box {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-bottom: 14px;
}

.focus-row {
  display: flex;
  gap: 6px;
}

.ask-btn,
.full-btn {
  width: 100%;
}

.live-hint {
  font-size: 12px;
  color: #cf1322;
  background: #fff2f0;
  border: 1px solid #ffccc7;
  border-radius: 4px;
  padding: 4px 8px;
}

.diagnosis-box {
  font-size: 12.5px;
  color: var(--ant-primary-active);
  background: var(--ant-primary-bg);
  border: 1px solid var(--ant-primary-border);
  border-radius: var(--radius-sm);
  padding: 8px 10px;
  margin-bottom: 10px;
}

.qa-section {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.q-card {
  background: #fff;
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.q-top {
  display: flex;
  align-items: center;
  gap: 6px;
}

.q-idx {
  font-size: 11px;
  font-weight: 700;
  color: #fff;
  background: var(--ant-primary);
  border-radius: 4px;
  padding: 0 6px;
  line-height: 18px;
}

.q-dim {
  font-size: 12px;
  color: var(--ant-text-secondary);
  font-weight: 500;
}

.mini-mic {
  margin-left: auto;
  border: 1px solid var(--ant-border);
  background: #fff;
  color: var(--ant-text-secondary);
  border-radius: 4px;
  padding: 1px 7px;
  font-size: 11.5px;
  cursor: pointer;
}

.mini-mic.active {
  border-color: #ff4d4f;
  color: #cf1322;
  background: #fff2f0;
}

.q-title {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--ant-text);
}

.q-why {
  font-size: 12px;
  color: var(--ant-text-tertiary);
}

.opt-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.opt-chip {
  font-size: 12px;
  border: 1px solid var(--ant-border);
  background: #fafafa;
  color: var(--ant-text-secondary);
  border-radius: 14px;
  padding: 2px 9px;
  cursor: pointer;
  transition: all 0.12s ease;
}

.opt-chip:hover {
  border-color: var(--ant-primary);
  color: var(--ant-primary);
}

.opt-chip.picked {
  background: var(--ant-primary-bg);
  border-color: var(--ant-primary);
  color: var(--ant-primary-active);
}

.extra-box {
  background: #fff;
  border: 1px dashed var(--ant-border);
  border-radius: var(--radius);
  padding: 10px 12px;
}

.extra-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 6px;
}

.preview-card {
  margin-top: 14px;
  background: #fff;
  border: 1.5px solid var(--ant-success-border);
  border-radius: var(--radius);
  padding: 12px 14px;
}

.preview-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 6px;
}

.preview-tag {
  font-size: 11.5px;
  color: #237804;
  background: var(--ant-success-bg);
  border: 1px solid var(--ant-success-border);
  border-radius: 4px;
  padding: 1px 6px;
}

.change-summary {
  margin: 0 0 10px;
  font-size: 12.5px;
  color: #237804;
  background: var(--ant-success-bg);
  padding: 6px 9px;
  border-radius: 4px;
}

.preview-dl {
  margin: 0;
  display: grid;
  grid-template-columns: 92px minmax(0, 1fr);
  gap: 6px 10px;
  font-size: 12.5px;
}

.preview-dl dt {
  color: var(--ant-text-tertiary);
}

.preview-dl dd {
  margin: 0;
  color: var(--ant-text);
  white-space: pre-wrap;
}

.remain-box {
  margin-top: 10px;
  padding: 8px 10px;
  background: var(--ant-warning-bg);
  border: 1px solid var(--ant-warning-border);
  border-radius: 4px;
  font-size: 12px;
}

.remain-box ul {
  margin: 4px 0 0 16px;
  padding: 0;
}

.preview-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 12px;
}

.history-box {
  margin-top: 16px;
  border-top: 1px solid var(--ant-border-secondary);
  padding-top: 12px;
}

.history-title {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ant-text-secondary);
  margin-bottom: 8px;
}

.history-round {
  background: #fff;
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius-sm);
  padding: 8px 10px;
  margin-bottom: 8px;
  font-size: 12px;
}

.hr-head {
  display: flex;
  justify-content: space-between;
  margin-bottom: 4px;
}

.hr-summary {
  margin: 0 0 6px;
  color: var(--ant-primary-active);
}

.hr-qa {
  margin-bottom: 4px;
}

.hr-q {
  color: var(--ant-text-secondary);
}

.hr-a {
  color: var(--ant-text);
  padding-left: 8px;
}

.dim {
  color: var(--ant-text-tertiary);
}

@media (max-width: 900px) {
  .refine-layout {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
