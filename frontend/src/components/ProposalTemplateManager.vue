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
}

function startCreate() {
  activeId.value = null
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
    ElMessage.warning('请填写模板名称')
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
    ElMessage.success(form.value.id ? '模板已更新' : '新模板已创建')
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
    title="方案模板管理（PMP 六大模块骨架与 AI 编写口径）"
    size="min(1140px, 96vw)"
    destroy-on-close
  >
    <div v-loading="loading" class="tpl-layout">
      <!-- 左侧模板列表 -->
      <aside class="tpl-sidebar">
        <div class="side-top">
          <strong>模板库（{{ templates.length }}）</strong>
          <el-button size="small" type="primary" @click="startCreate">+ 新建模板</el-button>
        </div>
        <div class="tpl-list">
          <article
            v-for="t in templates"
            :key="t.id"
            class="tpl-card"
            :class="{ active: activeId === t.id }"
            @click="bindTemplate(t)"
          >
            <div class="tc-head">
              <strong class="tc-name">{{ t.name }}</strong>
              <span v-if="t.isDefault" class="def-badge">默认</span>
            </div>
            <div class="tc-meta">
              <span v-if="t.industry">{{ t.industry }}</span>
              <span class="num">¥{{ t.defaultDailyRate || 1500 }}/人日 · 税{{ t.defaultTaxRate ?? 6 }}%</span>
            </div>
            <p v-if="t.description" class="tc-desc">{{ t.description }}</p>
            <div class="tc-ops" @click.stop>
              <button type="button" class="link-btn" @click="cloneOne(t)">复制</button>
              <button type="button" class="link-btn del" @click="removeOne(t)">删除</button>
            </div>
          </article>
        </div>
      </aside>

      <!-- 右侧模板编辑区 -->
      <section v-if="form" class="tpl-editor">
        <div class="ed-head">
          <h3>{{ form.id ? '编辑方案模板' : '新建方案模板' }}</h3>
          <el-button type="primary" :loading="saving" @click="save">保存模板</el-button>
        </div>

        <el-form label-position="top">
          <div class="grid-2">
            <el-form-item label="模板名称" required>
              <el-input v-model="form.name" maxlength="160" placeholder="如：PMP 咨询式制造业软硬件标准模板" />
            </el-form-item>
            <el-form-item label="适用行业 / 产品线">
              <el-input v-model="form.industry" maxlength="80" placeholder="如：离散制造 MES/ERP / 智能仓储 WMS" />
            </el-form-item>
          </div>

          <el-form-item label="模板用途说明">
            <el-input v-model="form.description" maxlength="500" placeholder="一句话说明适用什么类型的客户或签约场景" />
          </el-form-item>

          <div class="grid-4">
            <el-form-item label="默认人日单价（元）">
              <el-input-number v-model="form.defaultDailyRate" :min="100" :step="100" controls-position="right" style="width: 100%" />
            </el-form-item>
            <el-form-item label="默认税率（%）">
              <el-input-number v-model="form.defaultTaxRate" :min="0" :max="50" :step="1" controls-position="right" style="width: 100%" />
            </el-form-item>
            <el-form-item label="PMP 管理体系规范">
              <el-switch v-model="form.pmpEnabled" active-text="启用 PMP" inactive-text="常规" />
            </el-form-item>
            <el-form-item label="设为默认模板">
              <el-switch v-model="form.isDefault" active-text="默认选用" inactive-text="否" />
            </el-form-item>
          </div>

          <el-form-item label="默认付款节奏建议">
            <el-input v-model="form.defaultPaymentTerms" maxlength="500" />
          </el-form-item>

          <el-form-item label="公司交付口径 / PMP 治理固定话术">
            <el-input v-model="form.companyIntro" type="textarea" :rows="2" />
          </el-form-item>

          <!-- 六大模块章节指引 -->
          <div class="sub-block">
            <div class="sub-head">
              <strong>六大模块章节结构与 AI 撰写指引</strong>
              <span class="dim">AI 生成方案时会逐章读取这些标题与撰写要求</span>
            </div>
            <div v-for="s in sections" :key="s.key" class="sec-item">
              <div class="sec-top">
                <el-checkbox v-model="s.enabled" />
                <el-input v-model="s.title" size="small" class="sec-title-inp" />
              </div>
              <el-input
                v-model="s.guidance"
                type="textarea"
                :rows="2"
                size="small"
                placeholder="给 AI 的本章撰写指引"
                class="mt-6"
              />
            </div>
          </div>

          <el-form-item label="双版本编写口径与全局提示词规范" class="mt-12">
            <el-input v-model="form.promptRules" type="textarea" :rows="4" />
          </el-form-item>

          <!-- 预设注意事项 -->
          <div class="sub-block">
            <div class="sub-head">
              <strong>预设补充注意事项（新建/生成方案自动带入）</strong>
              <el-button size="small" @click="addDefaultNote">+ 添加条款</el-button>
            </div>
            <div v-for="(n, idx) in defaultNotes" :key="n.id" class="note-item">
              <div class="note-top">
                <el-select v-model="n.category" size="small" allow-create filterable style="width: 120px">
                  <el-option v-for="c in NOTE_CATS" :key="c" :label="c" :value="c" />
                </el-select>
                <el-input v-model="n.title" size="small" placeholder="条款标题" style="flex: 1" />
                <button type="button" class="link-btn del" @click="removeDefaultNote(idx)">删除</button>
              </div>
              <el-input v-model="n.content" type="textarea" :rows="2" size="small" placeholder="条款正文" class="mt-6" />
            </div>
          </div>
        </el-form>
      </section>
    </div>
  </el-drawer>
</template>

<style scoped>
.tpl-layout {
  display: grid;
  grid-template-columns: 300px minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}

.tpl-sidebar {
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  padding: 12px;
  background: #fafafa;
}

.side-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
}

.tpl-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.tpl-card {
  background: #fff;
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius-sm);
  padding: 10px;
  cursor: pointer;
  transition: border-color 0.12s ease;
}

.tpl-card:hover { border-color: var(--ant-primary-border); }
.tpl-card.active { border-color: var(--ant-primary); background: var(--ant-primary-bg); }

.tc-head { display: flex; align-items: center; justify-content: space-between; gap: 6px; }
.tc-name { font-size: 13px; color: var(--ant-text); }
.def-badge {
  font-size: 11px; background: var(--ant-primary); color: #fff;
  border-radius: 4px; padding: 0 5px; line-height: 18px;
}
.tc-meta {
  display: flex; flex-direction: column; gap: 2px;
  margin-top: 4px; font-size: 11.5px; color: var(--ant-text-secondary);
}
.tc-desc {
  margin: 5px 0 0; font-size: 11.5px; color: var(--ant-text-tertiary);
  display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden;
}
.tc-ops { display: flex; gap: 10px; margin-top: 6px; justify-content: flex-end; }
.link-btn { border: 0; background: transparent; color: var(--ant-primary); font-size: 12px; cursor: pointer; padding: 0; }
.link-btn.del { color: var(--ant-text-tertiary); }
.link-btn.del:hover { color: var(--ant-error); }

.tpl-editor {
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  padding: 16px;
  background: #fff;
}

.ed-head {
  display: flex; align-items: center; justify-content: space-between;
  margin-bottom: 12px; padding-bottom: 10px; border-bottom: 1px solid var(--ant-border-secondary);
}
.ed-head h3 { margin: 0; font-size: 15px; }

.grid-2 { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0 12px; }
.grid-4 { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 0 12px; }

.sub-block {
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius-sm);
  padding: 12px;
  background: #fafafa;
}
.sub-head {
  display: flex; align-items: center; justify-content: space-between; gap: 8px; margin-bottom: 10px; flex-wrap: wrap;
}
.sec-item, .note-item {
  background: #fff; border: 1px solid var(--ant-border-secondary);
  border-radius: 4px; padding: 8px 10px; margin-bottom: 8px;
}
.sec-top, .note-top { display: flex; align-items: center; gap: 8px; }
.sec-title-inp { flex: 1; }
.mt-6 { margin-top: 6px; }
.mt-12 { margin-top: 12px; }
.dim { color: var(--ant-text-tertiary); font-size: 12px; }

@media (max-width: 900px) {
  .tpl-layout, .grid-2, .grid-4 { grid-template-columns: minmax(0, 1fr); }
}
</style>
