<script setup>
import { computed, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { proposalTemplateApi } from '@/api'

const props = defineProps({
  modelValue: { type: Boolean, default: false }
})
const emit = defineEmits(['update:modelValue', 'changed'])

const visible = computed({
  get: () => props.modelValue,
  set: (v) => emit('update:modelValue', v)
})

const DEFAULT_SECTIONS = [
  { key: 'ch1_background', order: 1, title: '一、客户背景与行业背景', enabled: true, guidance: '结合行业趋势与客户现状，建立高层共识。' },
  { key: 'ch2_business_model', order: 2, title: '二、业务经营管理模型（现状与未来规划战略）', enabled: true, guidance: '梳理现状模型与未来战略，紧扣「匹配未来目标」与「价值理解」。' },
  { key: 'ch3_requirements', order: 3, title: '三、详细需求梳理和痛点（突出关键痛点）', enabled: true, guidance: '分类梳理开放需求，标星提炼核心关键痛点及经营影响。' },
  { key: 'ch4_roadmap', order: 4, title: '四、建设规划（分期建设、预算概算与持续经营产出）', enabled: true, guidance: '规划一/二/三期演进路线、预算概算与每期持续经营产出 ROI。' },
  { key: 'ch5_solution', order: 5, title: '五、详细方案说明（开发规格说明书框架 · 软件/硬件）', enabled: true, guidance: '客户交流版聚焦软硬件架构、业务闭环与交付边界；内部交流版输出完整技术架构、数据模型、接口契约与 WBS。' },
  { key: 'ch6_quote_time', order: 6, title: '六、报价与实施时间安排', enabled: true, guidance: '区分软件/硬件/实施服务三类收费项，配套 PMP 里程碑排期与注意事项。' }
]
const NOTE_CATS = ['前置假设', '客户配合', '范围边界', '硬件说明', '验收付款', '风险提示']

const templates = ref([])
const loading = ref(false)
const activeId = ref(null)
const form = ref(null)
const sections = ref([])
const defaultNotes = ref([])
const saving = ref(false)

// 三段式聚焦视图：basic（基础与报价）| chapters（章节骨架）| rules（口径与条款）
const editorTab = ref('basic')
// 章节手风琴：一次只展开 1 个章节细编，保持清朗
const openSectionKey = ref('')

const enabledChapterCount = computed(() => sections.value.filter((s) => s.enabled).length)

watch(visible, (open) => {
  if (open) loadList()
})

async function loadList(selectId = null) {
  loading.value = true
  try {
    templates.value = await proposalTemplateApi.list()
    emit('changed', templates.value)
    if (!templates.value.length) {
      startCreate()
      return
    }
    const target = selectId
      ? templates.value.find((t) => t.id === selectId)
      : templates.value.find((t) => t.id === activeId.value) || templates.value[0]
    bindTemplate(target || templates.value[0])
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loading.value = false
  }
}

function bindTemplate(t) {
  activeId.value = t.id
  form.value = {
    id: t.id,
    name: t.name || '',
    industry: t.industry || '',
    description: t.description || '',
    isDefault: Boolean(t.isDefault),
    pmpEnabled: t.pmpEnabled !== false,
    companyIntro: t.companyIntro || '',
    defaultDailyRate: Number(t.defaultDailyRate || 1500),
    defaultTaxRate: Number(t.defaultTaxRate ?? 6),
    defaultPaymentTerms: t.defaultPaymentTerms || '',
    promptRules: t.promptRules || ''
  }
  sections.value = parseArr(t.sectionsJson, DEFAULT_SECTIONS).map((s, idx) => ({
    key: s.key || `ch${idx + 1}`,
    order: s.order || idx + 1,
    title: s.title || '',
    enabled: s.enabled !== false,
    guidance: s.guidance || ''
  }))
  defaultNotes.value = parseArr(t.defaultNotesJson, []).map((n, idx) => ({
    id: n.id || `tn-${idx + 1}`,
    category: n.category || '范围边界',
    title: n.title || '',
    content: n.content || ''
  }))
  openSectionKey.value = sections.value[0]?.key || ''
}

function startCreate() {
  activeId.value = null
  editorTab.value = 'basic'
  form.value = {
    id: null,
    name: '',
    industry: '',
    description: '',
    isDefault: false,
    pmpEnabled: true,
    companyIntro: '遵循 PMP 项目管理体系规范，保障范围可控、按期上线并产生持续经营产出。',
    defaultDailyRate: 1500,
    defaultTaxRate: 6,
    defaultPaymentTerms: '合同签订付 30%，试运行上线付 40%，终验合格付 30%。',
    promptRules: '1. 严格执行 PMP 项目管理体系规范。\n2. 贯穿持续经营进步、匹配未来目标、经营价值理解三条主线。\n3. 客户交流版聚焦业务闭环、能力模块与交付验收边界；内部交流版完整展开技术架构、数据模型、算法规则、接口契约与 WBS。\n4. 报价严格区分软件/硬件/实施服务；正文中不出现任何内部策略性敏感字眼。'
  }
  sections.value = DEFAULT_SECTIONS.map((s) => ({ ...s }))
  defaultNotes.value = [
    { id: 'tn-1', category: '范围边界', title: '变更管控', content: '超出本期清单的新增功能按 PMP 变更流程另行评估人日与费用。' }
  ]
  openSectionKey.value = sections.value[0]?.key || ''
}

function parseArr(raw, fallback) {
  if (!raw) return fallback
  try {
    const a = JSON.parse(raw)
    return Array.isArray(a) && a.length ? a : fallback
  } catch {
    return fallback
  }
}

async function save() {
  if (!form.value?.name?.trim()) {
    editorTab.value = 'basic'
    ElMessage.warning('请先填写模板名称')
    return
  }
  saving.value = true
  try {
    const payload = {
      ...form.value,
      name: form.value.name.trim(),
      sectionsJson: JSON.stringify(sections.value),
      defaultNotesJson: JSON.stringify(defaultNotes.value)
    }
    const saved = form.value.id
      ? await proposalTemplateApi.update(form.value.id, payload)
      : await proposalTemplateApi.create(payload)
    ElMessage.success(form.value.id ? '模板已保存' : '新模板已创建')
    await loadList(saved.id)
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    saving.value = false
  }
}

async function cloneOne(t) {
  try {
    const cloned = await proposalTemplateApi.clone(t.id)
    ElMessage.success(`已复制模板「${cloned.name}」`)
    await loadList(cloned.id)
  } catch (e) {
    ElMessage.error(e.message)
  }
}

async function removeOne(t) {
  try {
    await ElMessageBox.confirm(`确认删除模板「${t.name}」？已使用该模板生成的历史方案不受影响。`, '删除模板', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  try {
    await proposalTemplateApi.remove(t.id)
    ElMessage.success('已删除')
    activeId.value = null
    await loadList()
  } catch (e) {
    ElMessage.error(e.message)
  }
}

function toggleSection(key) {
  openSectionKey.value = openSectionKey.value === key ? '' : key
}

function addDefaultNote() {
  defaultNotes.value.push({ id: `tn-${Date.now()}`, category: '客户配合', title: '', content: '' })
}

function removeDefaultNote(idx) {
  defaultNotes.value.splice(idx, 1)
}
</script>

<template>
  <el-drawer
    v-model="visible"
    title="方案模板管理"
    size="min(1040px, 95vw)"
    class="tpl-drawer"
    destroy-on-close
  >
    <div v-loading="loading" class="tpl-shell">
      <!-- 左侧：精简模板列表 -->
      <aside class="tpl-rail">
        <div class="rail-head">
          <span class="rail-title">全部模板 <b class="num">{{ templates.length }}</b></span>
          <el-button size="small" type="primary" plain @click="startCreate">
            <el-icon><Plus /></el-icon> 新建
          </el-button>
        </div>

        <div class="rail-list">
          <article
            v-for="t in templates"
            :key="t.id"
            class="rail-item"
            :class="{ active: activeId === t.id }"
            @click="bindTemplate(t)"
          >
            <div class="ri-top">
              <strong class="ri-name">{{ t.name }}</strong>
              <span v-if="t.isDefault" class="def-pill">默认</span>
            </div>
            <div class="ri-meta num">
              <span>{{ t.industry || '通用行业' }}</span>
              <span>¥{{ t.defaultDailyRate || 1500 }}/天 · {{ t.defaultTaxRate ?? 6 }}%</span>
            </div>
            <div class="ri-ops" @click.stop>
              <button type="button" class="ri-link" @click="cloneOne(t)">复制</button>
              <button type="button" class="ri-link del" @click="removeOne(t)">删除</button>
            </div>
          </article>
        </div>
      </aside>

      <!-- 右侧：固定头 + 三段式聚焦编辑区 -->
      <section v-if="form" class="tpl-main">
        <!-- 顶部固定主标题与保存条 -->
        <header class="main-head">
          <div class="head-title-wrap">
            <label for="tpl-name-input" class="visually-hidden">模板名称</label>
            <input
              id="tpl-name-input"
              v-model="form.name"
              type="text"
              maxlength="160"
              class="title-input"
              placeholder="输入方案模板名称…"
            />
            <div class="head-flags">
              <button
                type="button"
                class="flag-pill"
                :aria-pressed="form.pmpEnabled"
                @click="form.pmpEnabled = !form.pmpEnabled"
              >
                <span class="dot" aria-hidden="true" />
                PMP 规范{{ form.pmpEnabled ? '已启用' : '未启用' }}
              </button>
              <button
                type="button"
                class="flag-pill"
                :aria-pressed="form.isDefault"
                @click="form.isDefault = !form.isDefault"
              >
                <span class="dot" aria-hidden="true" />
                {{ form.isDefault ? '默认模板' : '设为默认' }}
              </button>
            </div>
          </div>

          <el-button type="primary" :loading="saving" class="save-btn" @click="save">
            保存模板
          </el-button>
        </header>

        <!-- 三段聚焦导航：把 20+ 字段收束为 3 个清晰焦点 -->
        <div class="seg-nav" role="tablist" aria-label="模板配置分组">
          <button
            type="button"
            role="tab"
            class="seg-item"
            :aria-selected="editorTab === 'basic'"
            @click="editorTab = 'basic'"
          >
            基础与报价
          </button>
          <button
            type="button"
            role="tab"
            class="seg-item"
            :aria-selected="editorTab === 'chapters'"
            @click="editorTab = 'chapters'"
          >
            章节骨架 <span class="seg-badge num">{{ enabledChapterCount }}/{{ sections.length }}</span>
          </button>
          <button
            type="button"
            role="tab"
            class="seg-item"
            :aria-selected="editorTab === 'rules'"
            @click="editorTab = 'rules'"
          >
            口径与条款 <span v-if="defaultNotes.length" class="seg-badge num">{{ defaultNotes.length }}</span>
          </button>
        </div>

        <!-- 滚动主体 -->
        <div class="main-body">
          <!-- Tab 1：基础与报价（精简 5 项，重点突出） -->
          <div v-show="editorTab === 'basic'" class="tab-panel">
            <div class="field-group">
              <div class="field-row">
                <label class="fld">
                  <span class="fld-k">适用行业 / 产品线</span>
                  <el-input v-model="form.industry" maxlength="80" placeholder="如：离散制造 MES / ERP / 智能仓储" />
                </label>
                <label class="fld">
                  <span class="fld-k">默认人日单价（元/人日）</span>
                  <el-input-number v-model="form.defaultDailyRate" :min="100" :step="100" controls-position="right" style="width: 100%" />
                </label>
                <label class="fld">
                  <span class="fld-k">默认税率（%）</span>
                  <el-input-number v-model="form.defaultTaxRate" :min="0" :max="50" :step="1" controls-position="right" style="width: 100%" />
                </label>
              </div>

              <label class="fld">
                <span class="fld-k">适用场景说明</span>
                <el-input
                  v-model="form.description"
                  type="textarea"
                  :rows="2"
                  maxlength="500"
                  placeholder="一句话说明此模板适合哪类客户或签约体量"
                />
              </label>

              <label class="fld">
                <span class="fld-k">默认付款节奏建议</span>
                <el-input
                  v-model="form.defaultPaymentTerms"
                  maxlength="500"
                  placeholder="如：合同签订付 30%，试运行上线付 40%，终验合格付 30%"
                />
              </label>
            </div>
          </div>

          <!-- Tab 2：章节骨架（手风琴列表：一眼看清六大模块结构，点击单章展开微调） -->
          <div v-show="editorTab === 'chapters'" class="tab-panel">
            <p class="panel-hint">勾选决定 AI 输出哪些章节；点击任意章节行可展开调整标题与 AI 撰写指引。</p>
            <div class="chapter-list">
              <div
                v-for="(s, idx) in sections"
                :key="s.key"
                class="chapter-row"
                :class="{ open: openSectionKey === s.key, disabled: !s.enabled }"
              >
                <div class="ch-summary" @click="toggleSection(s.key)">
                  <div class="ch-left" @click.stop>
                    <el-checkbox v-model="s.enabled" :aria-label="`启用章节 ${s.title}`" />
                  </div>
                  <span class="ch-num num">0{{ idx + 1 }}</span>
                  <div class="ch-text">
                    <div class="ch-title">{{ s.title || '未命名章节' }}</div>
                    <div v-if="openSectionKey !== s.key && s.guidance" class="ch-preview">{{ s.guidance }}</div>
                  </div>
                  <el-icon class="ch-caret"><ArrowRight /></el-icon>
                </div>

                <div v-if="openSectionKey === s.key" class="ch-detail">
                  <label class="fld">
                    <span class="fld-k">章节标题</span>
                    <el-input v-model="s.title" size="small" />
                  </label>
                  <label class="fld">
                    <span class="fld-k">AI 本章撰写指引</span>
                    <el-input
                      v-model="s.guidance"
                      type="textarea"
                      :rows="3"
                      size="small"
                      placeholder="告诉 AI 这一章重点写什么、站在什么视角、需要输出哪些要点"
                    />
                  </label>
                </div>
              </div>
            </div>
          </div>

          <!-- Tab 3：口径与条款（高级话术 + 预设注意事项） -->
          <div v-show="editorTab === 'rules'" class="tab-panel">
            <div class="field-group">
              <label class="fld">
                <span class="fld-k">公司交付口径 / PMP 治理固定话术</span>
                <el-input v-model="form.companyIntro" type="textarea" :rows="2" />
              </label>

              <label class="fld">
                <span class="fld-k">全局 AI 编写规范（客户交流版 / 内部交流版边界与风格）</span>
                <el-input v-model="form.promptRules" type="textarea" :rows="4" />
              </label>

              <div class="notes-block">
                <div class="notes-head">
                  <span class="fld-k">预设补充注意事项（生成方案时自动带入）</span>
                  <el-button size="small" plain @click="addDefaultNote">+ 添加条款</el-button>
                </div>
                <div v-if="defaultNotes.length" class="notes-list">
                  <div v-for="(n, idx) in defaultNotes" :key="n.id" class="note-card">
                    <div class="note-top">
                      <el-select v-model="n.category" size="small" allow-create filterable style="width: 112px">
                        <el-option v-for="c in NOTE_CATS" :key="c" :label="c" :value="c" />
                      </el-select>
                      <el-input v-model="n.title" size="small" placeholder="条款标题" style="flex: 1" />
                      <button type="button" class="ri-link del" @click="removeDefaultNote(idx)">删除</button>
                    </div>
                    <el-input v-model="n.content" type="textarea" :rows="2" size="small" placeholder="条款正文" class="mt-6" />
                  </div>
                </div>
                <p v-else class="empty-note">暂无预设注意事项，点击右上角可添加常用商务或验收边界条款。</p>
              </div>
            </div>
          </div>
        </div>
      </section>
    </div>
  </el-drawer>
</template>

<style scoped>
.tpl-shell {
  display: grid;
  grid-template-columns: 248px minmax(0, 1fr);
  gap: 20px;
  block-size: calc(100vh - 108px);
  min-block-size: 460px;
}

/* 左侧模板列表：轻淡底色，避免拥挤折行 */
.tpl-rail {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding-inline-end: 16px;
  border-inline-end: 1px solid rgba(15, 23, 42, 0.07);
  overflow-y: auto;
}

.rail-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.rail-title {
  font-size: 13px;
  color: var(--ant-text-secondary);
}

.rail-title b {
  color: var(--ant-text);
  margin-inline-start: 2px;
}

.rail-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.rail-item {
  border: 1px solid rgba(15, 23, 42, 0.08);
  border-radius: 10px;
  padding: 11px 12px;
  background: #ffffff;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.rail-item.active {
  border-color: var(--ant-primary);
  background: #f5f9ff;
}

.ri-top {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
}

.ri-name {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--ant-text);
  line-height: 1.4;
  min-inline-size: 0;
  flex: 1;
}

.def-pill {
  flex: 0 0 auto;
  white-space: nowrap;
  font-size: 11px;
  font-weight: 600;
  line-height: 18px;
  padding: 0 6px;
  border-radius: 4px;
  background: var(--ant-primary);
  color: #ffffff;
}

.ri-meta {
  display: flex;
  flex-direction: column;
  gap: 2px;
  font-size: 12px;
  color: var(--ant-text-tertiary);
}

.ri-ops {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  opacity: 0.72;
}

.rail-item.active .ri-ops,
.rail-item:hover .ri-ops {
  opacity: 1;
}

.ri-link {
  border: 0;
  background: transparent;
  color: var(--ant-primary);
  font-size: 12px;
  cursor: pointer;
  padding: 0;
}

.ri-link.del {
  color: var(--ant-text-tertiary);
}

.ri-link.del:hover {
  color: var(--ant-error);
}

/* 右侧聚焦工作区 */
.tpl-main {
  display: flex;
  flex-direction: column;
  min-inline-size: 0;
  min-block-size: 0;
}

.main-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  padding-block-end: 14px;
  border-block-end: 1px solid rgba(15, 23, 42, 0.07);
}

.head-title-wrap {
  flex: 1;
  min-inline-size: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.title-input {
  inline-size: 100%;
  border: 0;
  border-block-end: 1px solid transparent;
  background: transparent;
  font-family: inherit;
  font-size: 18px;
  font-weight: 600;
  color: var(--ant-text);
  padding: 2px 0 4px;
}

.title-input:hover {
  border-block-end-color: rgba(15, 23, 42, 0.14);
}

.title-input:focus {
  outline: none;
  border-block-end-color: var(--ant-primary);
}

.head-flags {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.flag-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  border: 1px solid rgba(15, 23, 42, 0.12);
  background: #ffffff;
  color: var(--ant-text-secondary);
  font-family: inherit;
  font-size: 12px;
  padding: 3px 10px;
  border-radius: 16px;
  cursor: pointer;
}

.flag-pill .dot {
  inline-size: 6px;
  block-size: 6px;
  border-radius: 50%;
  background: #cbd5e1;
}

.flag-pill[aria-pressed='true'] {
  background: var(--ant-primary-bg);
  border-color: var(--ant-primary-border);
  color: var(--ant-primary-active);
  font-weight: 500;
}

.flag-pill[aria-pressed='true'] .dot {
  background: var(--ant-primary);
}

.save-btn {
  flex: 0 0 auto;
  padding-inline: 18px;
}

/* 三段式导航 */
.seg-nav {
  display: inline-flex;
  align-items: center;
  align-self: flex-start;
  gap: 4px;
  background: rgba(15, 23, 42, 0.05);
  border-radius: 9px;
  padding: 3px;
  margin-block: 14px 16px;
}

.seg-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  border: 1px solid transparent;
  background: transparent;
  color: var(--ant-text-secondary);
  font-family: inherit;
  font-size: 13px;
  font-weight: 500;
  padding: 6px 14px;
  border-radius: 7px;
  cursor: pointer;
}

.seg-item[aria-selected='true'] {
  background: #ffffff;
  color: var(--ant-text);
  font-weight: 600;
  border-color: rgba(15, 23, 42, 0.08);
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.07);
}

.seg-badge {
  font-size: 11px;
  padding: 0 6px;
  line-height: 17px;
  border-radius: 10px;
  background: rgba(15, 23, 42, 0.07);
  color: var(--ant-text-secondary);
}

.seg-item[aria-selected='true'] .seg-badge {
  background: var(--ant-primary-bg);
  color: var(--ant-primary-active);
}

.main-body {
  flex: 1;
  overflow-y: auto;
  padding-inline-end: 4px;
}

.tab-panel {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.field-group {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.field-row {
  display: grid;
  grid-template-columns: minmax(0, 1.5fr) minmax(0, 1fr) minmax(0, 0.85fr);
  gap: 14px;
}

.fld {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.fld-k {
  font-size: 12.5px;
  font-weight: 500;
  color: var(--ant-text-secondary);
}

.panel-hint {
  margin: 0;
  font-size: 12.5px;
  color: var(--ant-text-tertiary);
}

/* 章节手风琴 */
.chapter-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.chapter-row {
  border: 1px solid rgba(15, 23, 42, 0.08);
  border-radius: 10px;
  background: #ffffff;
  overflow: hidden;
}

.chapter-row.open {
  border-color: rgba(22, 119, 255, 0.4);
  box-shadow: 0 2px 10px rgba(15, 23, 42, 0.04);
}

.chapter-row.disabled .ch-title,
.chapter-row.disabled .ch-preview {
  opacity: 0.48;
  text-decoration: line-through;
}

.ch-summary {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 11px 14px;
  cursor: pointer;
}

.ch-num {
  font-size: 12px;
  font-weight: 700;
  color: var(--ant-primary);
  background: var(--ant-primary-bg);
  border-radius: 5px;
  padding: 1px 6px;
  flex: none;
}

.ch-text {
  flex: 1;
  min-inline-size: 0;
}

.ch-title {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--ant-text);
}

.ch-preview {
  margin-block-start: 2px;
  font-size: 12px;
  color: var(--ant-text-tertiary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.ch-caret {
  color: var(--ant-text-tertiary);
  transition: transform 0.16s ease;
}

.chapter-row.open .ch-caret {
  transform: rotate(90deg);
  color: var(--ant-primary);
}

.ch-detail {
  padding: 12px 14px 14px;
  border-block-start: 1px solid rgba(15, 23, 42, 0.06);
  background: #fafbfc;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

/* 条款列表 */
.notes-block {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.notes-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.notes-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.note-card {
  border: 1px solid rgba(15, 23, 42, 0.08);
  border-radius: 8px;
  padding: 10px 12px;
  background: #fafbfc;
}

.note-top {
  display: flex;
  align-items: center;
  gap: 8px;
}

.mt-6 {
  margin-block-start: 6px;
}

.empty-note {
  margin: 0;
  font-size: 12.5px;
  color: var(--ant-text-tertiary);
  padding: 14px;
  text-align: center;
  border: 1px dashed rgba(15, 23, 42, 0.12);
  border-radius: 8px;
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

@media (hover: hover) {
  .rail-item:hover:not(.active) {
    border-color: rgba(22, 119, 255, 0.35);
    background: #fafcff;
  }
  .ch-summary:hover {
    background: #fafcff;
  }
}

@media (max-width: 820px) {
  .tpl-shell {
    grid-template-columns: minmax(0, 1fr);
    block-size: auto;
  }
  .tpl-rail {
    border-inline-end: 0;
    border-block-end: 1px solid rgba(15, 23, 42, 0.07);
    padding-inline-end: 0;
    padding-block-end: 14px;
  }
  .field-row {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
