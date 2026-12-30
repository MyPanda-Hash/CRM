<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { proposalApi, proposalTemplateApi } from '@/api'
import { filenameFromResponse, printProposalDocument, saveBlob } from '@/utils/download'
import { buildMindmapFromProposal } from '@/utils/mindmap'
import ProposalPptDeckPanel from '@/components/ProposalPptDeckPanel.vue'
import ProposalMindmapPanel from '@/components/ProposalMindmapPanel.vue'
import ProposalA4DocumentPanel from '@/components/ProposalA4DocumentPanel.vue'

const props = defineProps({
  clientId: { type: Number, required: true },
  clientName: { type: String, default: '' },
  projectId: { type: Number, default: null },
  projects: { type: Array, default: () => [] },
  openRequirements: { type: Array, default: () => [] },
  preselectedReqIds: { type: Array, default: () => [] },
  aiEnabled: { type: Boolean, default: true }
})

const emit = defineEmits(['changed', 'contract-created', 'open-templates', 'view-contracts'])
const router = useRouter()

const STATUS_OPTS = [
  { value: 'DRAFT', label: '草稿' },
  { value: 'QUOTED', label: '已报价' },
  { value: 'CONFIRMED', label: '已确认' },
  { value: 'ARCHIVED', label: '已归档' }
]
const COST_TYPES = [
  { value: 'SOFTWARE', label: '软件定制开发' },
  { value: 'HARDWARE', label: '硬件设备集成' },
  { value: 'SERVICE', label: '实施部署服务' }
]
const UNIT_OPTS = ['人日', '台', '套', '项', '模块', '人月']
const NOTE_CATS = ['前置假设', '客户配合', '范围边界', '硬件说明', '验收付款', '风险提示', '其他说明']
const TAX_PRESETS = [0, 3, 6, 9, 13]
const PHASE_COLORS = ['#1677ff', '#13c2c2', '#52c41a', '#faad14', '#722ed1', '#eb2f96']

const templates = ref([])
const versions = ref([])
const loading = ref(false)
const activeId = ref(null)

// 视图切换：a4（A4 多页在线预览与纸面编辑） | form（结构化表单精编） | mindmap（方案结构图） | ppt（同步 PPT 汇报稿）
const viewMode = ref('a4')
// 结构化表单子口径：client（客户交流版） | internal（内部交流版）
const formAudience = ref('client')
const costFilter = ref('') // '' | SOFTWARE | HARDWARE | SERVICE

// 当前方案状态
const form = ref(null)
const sections = ref(emptySections())
const pptSlides = ref([])
const pricingItems = ref([])
const schedule = ref([])
const notes = ref([])

const saving = ref(false)
const cloning = ref(false)
const exporting = ref(false)
const syncingInternal = ref(false)
const syncingPpt = ref(false)
const syncingMindmap = ref(false)

// AI 撰写方案弹窗
const genDialog = ref(false)
const generating = ref(false)
const genForm = ref({
  templateId: null,
  title: '',
  projectId: null,
  requirementIds: [],
  defaultDailyRate: 1500,
  taxRate: 6,
  extraInstructions: '',
  includeInternalSpec: true,
  includePpt: true,
  includeMindmap: true
})

// 一键生成合同草稿弹窗
const contractDialog = ref(false)
const creatingContract = ref(false)
const contractForm = ref({
  title: '',
  projectId: null,
  paymentTerms: '',
  startDate: '',
  endDate: '',
  remark: ''
})

function emptySections() {
  return {
    ch1_background: { industryBackground: '', clientBackground: '' },
    ch2_business_model: { currentModel: '', futureStrategy: '', targetAlignment: '', valueUnderstanding: '' },
    ch3_requirements: { summary: '', keyPainPoints: [], requirementGroups: [] },
    ch4_roadmap: { overallStrategy: '', phases: [] },
    ch5_solution_client: {
      overview: '',
      softwareArchitecture: '',
      businessFlow: '',
      softwareModules: [],
      hardwarePlan: [],
      deliveryBoundary: '',
      pmpGovernance: ''
    },
    ch5_solution_internal: {
      technicalArchitecture: '',
      dataModelDesign: '',
      coreAlgorithmsAndRules: '',
      apiAndIntegrationSpec: '',
      hardwareProtocols: '',
      deploymentTopology: '',
      wbsWorkPackages: '',
      devRisksAndMitigations: ''
    },
    mindmapMarkdown: ''
  }
}

async function loadTemplates() {
  try {
    templates.value = await proposalTemplateApi.list()
  } catch {
    templates.value = []
  }
}

onMounted(loadTemplates)

watch(
  () => props.clientId,
  () => {
    activeId.value = null
    form.value = null
    loadVersions()
  },
  { immediate: true }
)

async function loadVersions(selectId = null) {
  if (!props.clientId) return
  loading.value = true
  try {
    versions.value = await proposalApi.list(props.clientId)
    emit('changed', versions.value.length)
    if (!versions.value.length) {
      activeId.value = null
      form.value = null
      sections.value = emptySections()
      pptSlides.value = []
      pricingItems.value = []
      schedule.value = []
      notes.value = []
      return
    }
    const target = selectId
      ? versions.value.find((v) => v.id === selectId)
      : versions.value.find((v) => v.id === activeId.value) || versions.value[0]
    bindProposal(target || versions.value[0])
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loading.value = false
  }
}

function bindProposal(p) {
  if (!p) return
  activeId.value = p.id
  form.value = {
    id: p.id,
    version: p.version || 1,
    projectId: p.projectId || null,
    templateId: p.templateId || null,
    title: p.title || '',
    status: p.status || 'DRAFT',
    background: p.background || '',
    currency: p.currency || 'CNY',
    taxRate: Number(p.taxRate || 0),
    discountAmount: Number(p.discountAmount || 0),
    paymentTerms: p.paymentTerms || '',
    contractId: p.contractId || null,
    model: p.model || '',
    requirementIdsJson: p.requirementIdsJson || '[]'
  }

  const parsedSec = safeParseObj(p.sectionsJson)
  const base = emptySections()
  sections.value = {
    ch1_background: { ...base.ch1_background, ...(parsedSec.ch1_background || {}) },
    ch2_business_model: { ...base.ch2_business_model, ...(parsedSec.ch2_business_model || {}) },
    ch3_requirements: {
      summary: parsedSec.ch3_requirements?.summary || '',
      keyPainPoints: Array.isArray(parsedSec.ch3_requirements?.keyPainPoints) ? parsedSec.ch3_requirements.keyPainPoints : [],
      requirementGroups: Array.isArray(parsedSec.ch3_requirements?.requirementGroups) ? parsedSec.ch3_requirements.requirementGroups : []
    },
    ch4_roadmap: {
      overallStrategy: parsedSec.ch4_roadmap?.overallStrategy || '',
      phases: Array.isArray(parsedSec.ch4_roadmap?.phases) ? parsedSec.ch4_roadmap.phases : []
    },
    ch5_solution_client: {
      ...base.ch5_solution_client,
      ...(parsedSec.ch5_solution_client || {}),
      softwareModules: Array.isArray(parsedSec.ch5_solution_client?.softwareModules) ? parsedSec.ch5_solution_client.softwareModules : [],
      hardwarePlan: Array.isArray(parsedSec.ch5_solution_client?.hardwarePlan) ? parsedSec.ch5_solution_client.hardwarePlan : []
    },
    ch5_solution_internal: { ...base.ch5_solution_internal, ...(parsedSec.ch5_solution_internal || {}) },
    mindmapMarkdown: typeof parsedSec.mindmapMarkdown === 'string' ? parsedSec.mindmapMarkdown : ''
  }
  if (!sections.value.ch1_background.clientBackground && p.background) {
    sections.value.ch1_background.clientBackground = p.background
  }

  pptSlides.value = safeParseArr(p.pptOutlineJson).map((s, idx) => ({
    id: s.id || `slide-${idx + 1}`,
    pageNo: s.pageNo || idx + 1,
    section: s.section || '方案汇报',
    layout: s.layout || 'CONTENT',
    title: s.title || '',
    subtitle: s.subtitle || '',
    bullets: Array.isArray(s.bullets) ? [...s.bullets] : [],
    highlightMetric: s.highlightMetric || '',
    speakerNotes: s.speakerNotes || ''
  }))

  pricingItems.value = safeParseArr(p.pricingItemsJson).map((it, idx) => ({
    id: it.id || `item-${idx + 1}`,
    costType: it.costType || 'SOFTWARE',
    category: it.category || '核心模块',
    problemPoint: it.problemPoint || '',
    requirementIds: Array.isArray(it.requirementIds) ? it.requirementIds : [],
    itemName: it.itemName || '',
    deliverables: it.deliverables || '',
    quantity: Number(it.quantity ?? 1),
    unit: it.unit || '人日',
    unitPrice: Number(it.unitPrice ?? 0),
    discountRate: Number(it.discountRate ?? 100),
    manualOverride: Boolean(it.manualOverride),
    adjustedAmount: Number(it.adjustedAmount ?? it.finalAmount ?? 0),
    remark: it.remark || ''
  }))
  schedule.value = safeParseArr(p.scheduleJson).map((s, idx) => ({
    id: s.id || `phase-${idx + 1}`,
    phase: s.phase || `阶段${idx + 1}`,
    name: s.name || '',
    period: s.period || '',
    durationDays: Number(s.durationDays ?? 5),
    deliverables: s.deliverables || '',
    owner: s.owner || '双方',
    dependency: s.dependency || ''
  }))
  notes.value = safeParseArr(p.notesJson).map((n, idx) => ({
    id: n.id || `note-${idx + 1}`,
    category: n.category || '注意事项',
    title: n.title || '',
    content: n.content || ''
  }))
}

function safeParseArr(raw) {
  if (!raw) return []
  try {
    const a = JSON.parse(raw)
    return Array.isArray(a) ? a : []
  } catch { return [] }
}

function safeParseObj(raw) {
  if (!raw) return {}
  try {
    const o = JSON.parse(raw)
    return o && typeof o === 'object' && !Array.isArray(o) ? o : {}
  } catch { return {} }
}

// ===== 实时三类分列报价计算（与后端 ProposalPricing 保持完全一致）=====
function round2(n) {
  return Math.round((Number(n || 0) + Number.EPSILON) * 100) / 100
}

function calcItemList(it) {
  return round2(Math.max(0, Number(it.quantity || 0)) * Math.max(0, Number(it.unitPrice || 0)))
}

function calcItemFinal(it) {
  if (it.manualOverride) return round2(Math.max(0, Number(it.adjustedAmount || 0)))
  const list = calcItemList(it)
  const rate = Math.min(200, Math.max(0, Number(it.discountRate ?? 100)))
  return round2((list * rate) / 100)
}

function onToggleOverride(it) {
  if (it.manualOverride) {
    it.adjustedAmount = round2((calcItemList(it) * Math.min(200, Math.max(0, Number(it.discountRate ?? 100)))) / 100)
  }
}

const DAY_UNITS = new Set(['人日', '人天', '天', '工作日', 'day', 'days'])

const totals = computed(() => {
  let softwareSubtotal = 0
  let hardwareSubtotal = 0
  let serviceSubtotal = 0
  let subtotal = 0
  let totalDays = 0
  for (const it of pricingItems.value) {
    const f = calcItemFinal(it)
    subtotal += f
    if (it.costType === 'HARDWARE') hardwareSubtotal += f
    else if (it.costType === 'SERVICE') serviceSubtotal += f
    else softwareSubtotal += f
    if (DAY_UNITS.has((it.unit || '').trim().toLowerCase()) || DAY_UNITS.has((it.unit || '').trim())) {
      totalDays += Math.max(0, Number(it.quantity || 0))
    }
  }
  softwareSubtotal = round2(softwareSubtotal)
  hardwareSubtotal = round2(hardwareSubtotal)
  serviceSubtotal = round2(serviceSubtotal)
  subtotal = round2(subtotal)
  const discount = round2(Math.min(subtotal, Math.max(0, Number(form.value?.discountAmount || 0))))
  const taxable = round2(Math.max(0, subtotal - discount))
  const taxRate = Math.min(50, Math.max(0, Number(form.value?.taxRate || 0)))
  const taxAmount = round2((taxable * taxRate) / 100)
  const totalAmount = round2(taxable + taxAmount)
  return {
    softwareSubtotal,
    hardwareSubtotal,
    serviceSubtotal,
    subtotalAmount: subtotal,
    discountAmount: discount,
    taxableAmount: taxable,
    taxRate,
    taxAmount,
    totalAmount,
    totalDays: Math.round(totalDays * 10) / 10
  }
})

const filteredPricingEntries = computed(() =>
  pricingItems.value
    .map((item, index) => ({ item, index }))
    .filter(({ item }) => !costFilter.value || item.costType === costFilter.value)
)

const totalScheduleDays = computed(() =>
  schedule.value.reduce((acc, s) => acc + Math.max(0, Number(s.durationDays || 0)), 0)
)

const hasInternalSpec = computed(() => {
  const i = sections.value?.ch5_solution_internal || {}
  return Object.values(i).some((v) => v && String(v).trim().length > 0)
})

const hasAiMindmap = computed(() => Boolean(sections.value?.mindmapMarkdown?.trim()))

const fallbackMindmap = computed(() =>
  form.value ? buildMindmapFromProposal(form.value, sections.value, pricingItems.value, schedule.value) : ''
)

// ===== AI 生成弹窗 =====
async function openGenerateDialog(customReqIds = null) {
  await loadTemplates()
  const defTpl = templates.value.find((t) => t.isDefault) || templates.value[0] || null
  const defaultIds = Array.isArray(customReqIds) && customReqIds.length
    ? [...customReqIds]
    : props.preselectedReqIds?.length
      ? [...props.preselectedReqIds]
      : props.openRequirements.map((r) => r.id)
  genForm.value = {
    templateId: defTpl?.id || null,
    title: `${props.clientName || '客户'} 信息化解决方案与报价`,
    projectId: props.projectId || null,
    requirementIds: defaultIds,
    defaultDailyRate: Number(defTpl?.defaultDailyRate || 1500),
    taxRate: Number(defTpl?.defaultTaxRate ?? 6),
    extraInstructions: '',
    includeInternalSpec: true,
    includePpt: true,
    includeMindmap: true
  }
  genDialog.value = true
}

function onTemplatePick(tid) {
  const tpl = templates.value.find((t) => t.id === tid)
  if (!tpl) return
  if (tpl.defaultDailyRate != null) genForm.value.defaultDailyRate = Number(tpl.defaultDailyRate)
  if (tpl.defaultTaxRate != null) genForm.value.taxRate = Number(tpl.defaultTaxRate)
}

defineExpose({ openGenerateDialog, loadVersions, loadTemplates })

async function runGenerate() {
  if (!genForm.value.requirementIds.length && !props.openRequirements.length) {
    ElMessage.warning('该客户目前没有开放需求，请先在第 ①/② 步整理并入库需求')
    return
  }
  generating.value = true
  try {
    const created = await proposalApi.generate({
      clientId: props.clientId,
      projectId: genForm.value.projectId || null,
      templateId: genForm.value.templateId || null,
      requirementIds: genForm.value.requirementIds,
      title: genForm.value.title,
      defaultDailyRate: genForm.value.defaultDailyRate,
      taxRate: genForm.value.taxRate,
      extraInstructions: genForm.value.extraInstructions,
      includeInternalSpec: genForm.value.includeInternalSpec,
      includePpt: genForm.value.includePpt,
      includeMindmap: genForm.value.includeMindmap
    })
    genDialog.value = false
    await loadVersions(created.id)
    ElMessage.success(`AI 已生成六大模块方案 V${created.version}（含客户交流版、方案结构图、内部交流版与同步 PPT）`)
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    generating.value = false
  }
}

async function createBlankProposal() {
  const defTpl = templates.value.find((t) => t.isDefault) || templates.value[0] || null
  try {
    const created = await proposalApi.createManual(props.clientId, {
      projectId: props.projectId || null,
      templateId: defTpl?.id || null,
      title: `${props.clientName || '客户'} 实施方案与报价`,
      pricingItemsJson: JSON.stringify([
        {
          id: 'item-1', costType: 'SOFTWARE', category: '核心模块', problemPoint: '',
          itemName: '核心业务软件模块', deliverables: '', quantity: 5, unit: '人日',
          unitPrice: Number(defTpl?.defaultDailyRate || 1500), discountRate: 100, manualOverride: false, remark: ''
        },
        {
          id: 'item-2', costType: 'SERVICE', category: '实施服务', problemPoint: '上线与培训保障',
          itemName: '部署联调与现场培训', deliverables: '环境部署、数据初始化与关键用户培训', quantity: 2, unit: '人日',
          unitPrice: Number(defTpl?.defaultDailyRate || 1500), discountRate: 100, manualOverride: false, remark: ''
        }
      ]),
      scheduleJson: JSON.stringify([
        { id: 'phase-1', phase: '阶段一', name: '启动与需求蓝图（PMP 范围基线）', period: '第1周', durationDays: 5, deliverables: '项目章程、需求蓝图确认单', owner: '双方', dependency: '客户接口人到位' }
      ]),
      taxRate: Number(defTpl?.defaultTaxRate ?? 6),
      discountAmount: 0
    })
    await loadVersions(created.id)
    ElMessage.success(`已基于模板新建方案 V${created.version}`)
  } catch (e) {
    ElMessage.error(e.message)
  }
}

// ===== 保存 / 另存版本 / 单独刷新内部规格、PPT 或结构图 =====
function buildSavePayload() {
  const normalizedItems = pricingItems.value.map((it, idx) => ({
    ...it,
    id: it.id || `item-${idx + 1}`,
    listAmount: calcItemList(it),
    finalAmount: calcItemFinal(it),
    adjustedAmount: calcItemFinal(it)
  }))
  return {
    projectId: form.value.projectId || null,
    templateId: form.value.templateId || null,
    title: form.value.title,
    status: form.value.status,
    background: sections.value.ch1_background.clientBackground || form.value.background,
    sectionsJson: JSON.stringify(sections.value),
    pptOutlineJson: JSON.stringify(pptSlides.value),
    requirementIdsJson: form.value.requirementIdsJson,
    pricingItemsJson: JSON.stringify(normalizedItems),
    scheduleJson: JSON.stringify(schedule.value),
    notesJson: JSON.stringify(notes.value),
    currency: form.value.currency,
    taxRate: form.value.taxRate,
    discountAmount: form.value.discountAmount,
    paymentTerms: form.value.paymentTerms
  }
}

async function saveCurrent(silent = false) {
  if (!form.value?.id) return null
  if (!form.value.title?.trim()) {
    ElMessage.warning('请填写方案标题')
    return null
  }
  saving.value = true
  try {
    const saved = await proposalApi.save(form.value.id, buildSavePayload())
    await loadVersions(saved.id)
    if (!silent) ElMessage.success(`方案 V${saved.version} 已保存`)
    return saved
  } catch (e) {
    ElMessage.error(e.message)
    return null
  } finally {
    saving.value = false
  }
}

async function regenerateInternalSpec() {
  if (!form.value?.id) return
  syncingInternal.value = true
  try {
    await saveCurrent(true)
    const updated = await proposalApi.generateInternalSpec(form.value.id)
    await loadVersions(updated.id)
    ElMessage.success('已生成/刷新内部交流版技术规格')
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    syncingInternal.value = false
  }
}

async function regeneratePpt() {
  if (!form.value?.id) return
  syncingPpt.value = true
  try {
    await saveCurrent(true)
    const updated = await proposalApi.generatePpt(form.value.id)
    await loadVersions(updated.id)
    ElMessage.success('已按最新方案与报价同步刷新 PPT 大纲')
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    syncingPpt.value = false
  }
}

async function regenerateMindmap() {
  if (!form.value?.id) return
  syncingMindmap.value = true
  try {
    await saveCurrent(true)
    const updated = await proposalApi.generateMindmap(form.value.id)
    await loadVersions(updated.id)
    ElMessage.success('已由 AI 按最新方案重新生成全景结构图')
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    syncingMindmap.value = false
  }
}

async function cloneAsNewVersion() {
  if (!form.value?.id) return
  cloning.value = true
  try {
    await saveCurrent(true)
    const cloned = await proposalApi.cloneVersion(form.value.id)
    await loadVersions(cloned.id)
    ElMessage.success(`已另存为新版本 V${cloned.version}`)
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    cloning.value = false
  }
}

async function removeCurrent() {
  if (!form.value?.id) return
  try {
    await ElMessageBox.confirm(`确认删除方案 V${form.value.version}「${form.value.title}」？`, '删除方案', {
      type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消'
    })
  } catch { return }
  try {
    await proposalApi.remove(form.value.id)
    ElMessage.success('已删除方案')
    activeId.value = null
    await loadVersions()
  } catch (e) {
    ElMessage.error(e.message)
  }
}

// ===== 六大模块子项增删 =====
function addPainPoint() {
  sections.value.ch3_requirements.keyPainPoints.push({
    id: `kp-${Date.now()}`, title: '', problem: '', businessImpact: '', severity: 'HIGH'
  })
}
function addRoadmapPhase() {
  const n = sections.value.ch4_roadmap.phases.length + 1
  sections.value.ch4_roadmap.phases.push({
    id: `rm-${Date.now()}`, phase: `第${n}期`, name: '', scope: '', budgetEstimate: '', durationHint: '', businessOutcome: '', kpiMetrics: ''
  })
}
function addSoftwareModule() {
  sections.value.ch5_solution_client.softwareModules.push({
    id: `sw-${Date.now()}`, moduleName: '', solvedPainPoint: '', capabilities: '', boundary: ''
  })
}
function addHardwareItem() {
  sections.value.ch5_solution_client.hardwarePlan.push({
    id: `hw-${Date.now()}`, deviceType: '', purpose: '', specHint: '', integrationMode: ''
  })
}

function addPricingItem(costType = 'SOFTWARE') {
  pricingItems.value.push({
    id: `item-${Date.now()}`,
    costType,
    category: costType === 'HARDWARE' ? '硬件设备' : costType === 'SERVICE' ? '实施服务' : '核心模块',
    problemPoint: '',
    requirementIds: [],
    itemName: '',
    deliverables: '',
    quantity: costType === 'HARDWARE' ? 1 : 2,
    unit: costType === 'HARDWARE' ? '台' : '人日',
    unitPrice: costType === 'HARDWARE' ? 2000 : 1500,
    discountRate: 100,
    manualOverride: false,
    adjustedAmount: costType === 'HARDWARE' ? 2000 : 3000,
    remark: ''
  })
}
function movePricingItem(idx, delta) {
  const target = idx + delta
  if (target < 0 || target >= pricingItems.value.length) return
  const arr = pricingItems.value
  ;[arr[idx], arr[target]] = [arr[target], arr[idx]]
}
function removePricingItem(idx) { pricingItems.value.splice(idx, 1) }

function addScheduleRow() {
  const next = schedule.value.length + 1
  schedule.value.push({ id: `phase-${Date.now()}`, phase: `阶段${next}`, name: '', period: '', durationDays: 5, deliverables: '', owner: '双方', dependency: '' })
}
function removeScheduleRow(idx) { schedule.value.splice(idx, 1) }

function addNoteRow() {
  notes.value.push({ id: `note-${Date.now()}`, category: '范围边界', title: '', content: '' })
}
function removeNoteRow(idx) { notes.value.splice(idx, 1) }

// ===== 双版本导出 + 真 .pptx 下载 =====
async function handleExport(cmd) {
  if (!form.value?.id) return
  if (cmd === 'client-pdf' || cmd === 'internal-pdf') {
    const audience = cmd === 'internal-pdf' ? 'internal' : 'client'
    try {
      printProposalDocument(
        {
          ...form.value,
          ...totals.value,
          sections: sections.value,
          pricingItems: pricingItems.value.map((it) => ({
            ...it, listAmount: calcItemList(it), finalAmount: calcItemFinal(it)
          })),
          schedule: schedule.value,
          notes: notes.value
        },
        props.clientName,
        audience
      )
    } catch (e) { ElMessage.error(e.message) }
    return
  }
  const map = {
    'client-doc': ['doc', 'client'],
    'client-md': ['md', 'client'],
    'internal-doc': ['doc', 'internal'],
    'internal-md': ['md', 'internal'],
    pptx: ['pptx', 'client']
  }
  const [format, audience] = map[cmd] || ['md', 'client']
  exporting.value = true
  try {
    await saveCurrent(true)
    const res = await proposalApi.exportFile(form.value.id, format, audience)
    const name = filenameFromResponse(res, format)
    saveBlob(res.data, name)
    ElMessage.success('已开始下载 ' + name)
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    exporting.value = false
  }
}

// ===== 一键生成合同草稿 =====
function openContractModal() {
  if (!form.value?.id) return
  contractForm.value = {
    title: form.value.title,
    projectId: form.value.projectId || props.projectId || null,
    paymentTerms: form.value.paymentTerms || '',
    startDate: '',
    endDate: '',
    remark: ''
  }
  contractDialog.value = true
}

async function submitCreateContract() {
  if (!form.value?.id) return
  creatingContract.value = true
  try {
    await saveCurrent(true)
    const res = await proposalApi.createContract(form.value.id, {
      title: contractForm.value.title,
      projectId: contractForm.value.projectId || null,
      paymentTerms: contractForm.value.paymentTerms,
      startDate: contractForm.value.startDate || null,
      endDate: contractForm.value.endDate || null,
      remark: contractForm.value.remark || null
    })
    contractDialog.value = false
    if (res.proposal) await loadVersions(res.proposal.id)
    ElMessage.success(`已生成合同草稿「${res.contract?.code || res.contract?.title}」`)
    emit('contract-created', res.contract)
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    creatingContract.value = false
  }
}

function goClientContracts() {
  emit('view-contracts')
  router.push({ path: `/clients/${props.clientId}`, query: { tab: 'documents', sub: 'contracts' } })
}

function fmtMoney(v) {
  const n = Number(v || 0)
  return Number.isFinite(n)
    ? n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
    : '0.00'
}

function statusLabel(s) {
  return STATUS_OPTS.find((x) => x.value === s)?.label || s || '草稿'
}
</script>

<template>
  <div v-loading="loading" class="proposal-wrap">
    <!-- 顶部版本与操作条 -->
    <section class="card version-bar">
      <div class="vb-left">
        <el-select
          v-if="versions.length"
          :model-value="activeId"
          placeholder="选择方案版本"
          class="ver-select"
          @change="(id) => bindProposal(versions.find((v) => v.id === id))"
        >
          <el-option
            v-for="v in versions"
            :key="v.id"
            :label="`V${v.version} · ${v.title}（${statusLabel(v.status)} · ¥${fmtMoney(v.totalAmount)}）`"
            :value="v.id"
          />
        </el-select>
        <el-select v-if="form" v-model="form.status" class="status-select">
          <el-option v-for="s in STATUS_OPTS" :key="s.value" :label="s.label" :value="s.value" />
        </el-select>
        <button v-if="form?.contractId" type="button" class="contract-badge" @click="goClientContracts">
          已生成合同草稿 #{{ form.contractId }} → 查看
        </button>
      </div>

      <div class="vb-actions">
        <el-button @click="emit('open-templates')">
          <el-icon><Setting /></el-icon> 方案模板管理
        </el-button>
        <el-button type="primary" :disabled="!aiEnabled" @click="openGenerateDialog()">
          <el-icon><MagicStick /></el-icon> AI 撰写新方案
        </el-button>
        <el-button @click="createBlankProposal">+ 空白方案</el-button>
        <template v-if="form">
          <el-button :loading="cloning" @click="cloneAsNewVersion">另存新版本</el-button>
          <el-button type="primary" plain :loading="saving" @click="saveCurrent(false)">保存修改</el-button>
          <el-dropdown @command="handleExport">
            <el-button :loading="exporting">
              双版本导出 / PPT <el-icon class="el-icon--right"><ArrowDown /></el-icon>
            </el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="client-pdf">客户交流版 · 打印 / PDF</el-dropdown-item>
                <el-dropdown-item command="client-doc">客户交流版 · Word (.doc)</el-dropdown-item>
                <el-dropdown-item command="client-md">客户交流版 · Markdown (.md)</el-dropdown-item>
                <el-dropdown-item command="internal-pdf" divided>内部交流版 · 打印 / PDF</el-dropdown-item>
                <el-dropdown-item command="internal-doc">内部交流版 · Word (.doc)</el-dropdown-item>
                <el-dropdown-item command="internal-md">内部交流版 · Markdown (.md)</el-dropdown-item>
                <el-dropdown-item command="pptx" divided>汇报演示文稿 · PowerPoint (.pptx)</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
          <el-button type="success" plain @click="openContractModal">
            {{ form.contractId ? '再生成合同草稿' : '生成合同草稿' }}
          </el-button>
          <el-button text type="danger" @click="removeCurrent">删除</el-button>
        </template>
      </div>
    </section>

    <!-- 空状态 -->
    <section v-if="!form && !loading" class="card empty-card">
      <el-empty description="该客户还没有生成过 PMP 六大模块方案" :image-size="76">
        <div class="empty-btns">
          <el-button type="primary" :disabled="!aiEnabled" @click="openGenerateDialog()">
            <el-icon><MagicStick /></el-icon> 选择模板，让 AI 撰写六大模块方案 + 同步 PPT
          </el-button>
          <el-button @click="createBlankProposal">基于模板新建空白方案</el-button>
          <el-button @click="emit('open-templates')">管理方案模板</el-button>
        </div>
      </el-empty>
    </section>

    <!-- 方案编辑区 -->
    <template v-if="form">
      <!-- 四视角切换栏：A4 方案文档 / 结构化表单 / 方案结构图 / PPT 汇报演示稿 -->
      <div class="mode-bar" role="tablist" aria-label="方案输出视角切换">
        <button
          type="button"
          role="tab"
          class="mode-btn"
          :class="{ active: viewMode === 'a4' }"
          :aria-selected="viewMode === 'a4'"
          @click="viewMode = 'a4'"
        >
          <strong>A4 方案文档（预览与直编）</strong>
          <span>标准 A4 多页排布 · 客户/内部双版切换与纸面调整</span>
        </button>
        <button
          type="button"
          role="tab"
          class="mode-btn"
          :class="{ active: viewMode === 'form' }"
          :aria-selected="viewMode === 'form'"
          @click="viewMode = 'form'"
        >
          <strong>结构化表单（精细录入）</strong>
          <span>按章节逐项精编客户交流版 / 内部技术规格与报价明细</span>
        </button>
        <button
          type="button"
          role="tab"
          class="mode-btn"
          :class="{ active: viewMode === 'mindmap' }"
          :aria-selected="viewMode === 'mindmap'"
          @click="viewMode = 'mindmap'"
        >
          <strong>方案结构图（思维导图）</strong>
          <span>{{ hasAiMindmap ? '已由 AI 生成：支持预览/代码切换与导出图' : '已按方案自动提炼：支持编辑与导出高清图' }}</span>
        </button>
        <button
          type="button"
          role="tab"
          class="mode-btn"
          :class="{ active: viewMode === 'ppt' }"
          :aria-selected="viewMode === 'ppt'"
          @click="viewMode = 'ppt'"
        >
          <strong>PPT 汇报演示稿（{{ pptSlides.length + 3 }} 页）</strong>
          <span>同步大纲、16:9 实时预览、演讲词与 .pptx 下载</span>
        </button>
      </div>

      <!-- ==================== 视角 1（默认）：标准 A4 多页在线预览与纸面编辑 ==================== -->
      <ProposalA4DocumentPanel
        v-if="viewMode === 'a4'"
        :form="form"
        :sections="sections"
        :pricing-items="pricingItems"
        :schedule="schedule"
        :notes="notes"
        :totals="totals"
        :client-name="clientName"
        :saving="saving"
        :exporting="exporting"
        :ai-enabled="aiEnabled"
        :syncing-internal="syncingInternal"
        :syncing-mindmap="syncingMindmap"
        @save="saveCurrent(false)"
        @export="handleExport"
        @regenerate-internal="regenerateInternalSpec"
        @regenerate-mindmap="regenerateMindmap"
        @open-mindmap="viewMode = 'mindmap'"
      />

      <!-- ==================== 视角 2：结构化表单精编（客户交流版 / 内部交流版） ==================== -->
      <template v-if="viewMode === 'form'">
        <!-- 客户/内部子口径切换条 -->
        <div class="form-audience-bar">
          <div class="fa-tabs" role="tablist" aria-label="表单编辑口径">
            <button
              type="button"
              role="tab"
              class="fa-tab"
              :class="{ active: formAudience === 'client' }"
              :aria-selected="formAudience === 'client'"
              @click="formAudience = 'client'"
            >客户交流版（六大模块与报价）</button>
            <button
              type="button"
              role="tab"
              class="fa-tab internal"
              :class="{ active: formAudience === 'internal' }"
              :aria-selected="formAudience === 'internal'"
              @click="formAudience = 'internal'"
            >内部交流版（{{ hasInternalSpec ? '已生成技术规格' : '待补全技术规格' }}）</button>
          </div>
          <el-button size="small" plain type="primary" @click="viewMode = 'a4'">
            回到 A4 多页预览 →
          </el-button>
        </div>

        <!-- 汇总 KPI 栏（软/硬/服分列 + 税率 + 含税总报价） -->
        <div class="kpi-strip">
          <div class="kpi-card">
            <span class="kpi-label">软件定制开发</span>
            <strong class="kpi-val num">¥{{ fmtMoney(totals.softwareSubtotal) }}</strong>
          </div>
          <div class="kpi-card">
            <span class="kpi-label">硬件设备集成</span>
            <strong class="kpi-val num">¥{{ fmtMoney(totals.hardwareSubtotal) }}</strong>
          </div>
          <div class="kpi-card">
            <span class="kpi-label">实施部署服务</span>
            <strong class="kpi-val num">¥{{ fmtMoney(totals.serviceSubtotal) }}</strong>
          </div>
          <div class="kpi-card">
            <span class="kpi-label">整单优惠（¥）· 预估 {{ totals.totalDays }} 人日</span>
            <el-input-number
              v-model="form.discountAmount"
              size="small"
              :min="0"
              :max="totals.subtotalAmount"
              :step="500"
              :precision="2"
              controls-position="right"
              style="width: 100%"
            />
          </div>
          <div class="kpi-card">
            <span class="kpi-label">税率（%） · 税额 ¥{{ fmtMoney(totals.taxAmount) }}</span>
            <div class="tax-row">
              <el-input-number
                v-model="form.taxRate"
                size="small"
                :min="0"
                :max="50"
                :step="1"
                :precision="1"
                controls-position="right"
                style="width: 88px"
              />
              <div class="tax-presets">
                <button
                  v-for="r in TAX_PRESETS"
                  :key="r"
                  type="button"
                  class="tax-chip"
                  :class="{ active: Number(form.taxRate) === r }"
                  @click="form.taxRate = r"
                >{{ r }}%</button>
              </div>
            </div>
          </div>
          <div class="kpi-card kpi-total">
            <span class="kpi-label">最终含税总报价</span>
            <strong class="kpi-val num">¥{{ fmtMoney(totals.totalAmount) }}</strong>
          </div>
        </div>
      </template>

      <!-- 表单子视角：客户交流版（PMP 六大模块） -->
      <template v-if="viewMode === 'form' && formAudience === 'client'">
        <!-- 方案全景结构图（紧凑直出预览，点击右上角可进入全屏结构图工作室） -->
        <ProposalMindmapPanel
          v-model="sections.mindmapMarkdown"
          :fallback-markdown="fallbackMindmap"
          :proposal-title="form.title"
          :compact="true"
          :regenerating="syncingMindmap"
          :saving="saving"
          :ai-enabled="aiEnabled"
          @regenerate="regenerateMindmap"
          @save="saveCurrent(false)"
          @open-full="viewMode = 'mindmap'"
        />

        <!-- 基础元信息 + 一、客户背景与行业背景 -->
        <section class="card">
          <div class="sec-head">
            <div>
              <h3>一、客户背景与行业背景</h3>
              <p class="sub-hint">遵循 PMP 项目管理规范 · 建立行业与企业现状共识</p>
            </div>
            <span v-if="form.model" class="dim">生成模型：{{ form.model }}</span>
          </div>
          <div>
            <label class="fld-label">方案标题</label>
            <el-input v-model="form.title" maxlength="300" />
          </div>
          <div class="grid-2 mt-10">
            <div>
              <label class="fld-label">1.1 行业背景与趋势</label>
              <el-input v-model="sections.ch1_background.industryBackground" type="textarea" :rows="3" placeholder="行业竞争格局、数字化升级趋势与共性痛点" />
            </div>
            <div>
              <label class="fld-label">1.2 客户背景与现状</label>
              <el-input v-model="sections.ch1_background.clientBackground" type="textarea" :rows="3" placeholder="客户自身发展阶段、组织规模与项目启动契机" />
            </div>
          </div>
        </section>

        <!-- 二、业务经营管理模型（现状、未来规划战略、匹配未来目标、价值理解） -->
        <section class="card">
          <div class="sec-head">
            <div>
              <h3>二、业务经营管理模型（现状与未来规划战略）</h3>
              <p class="sub-hint">核心心法：持续经营进步 · 匹配未来目标 · 价值理解</p>
            </div>
          </div>
          <div class="grid-2">
            <div>
              <label class="fld-label">2.1 现状业务经营管理模型</label>
              <el-input v-model="sections.ch2_business_model.currentModel" type="textarea" :rows="3" placeholder="客户当前核心业务流转与管理运行模式" />
            </div>
            <div>
              <label class="fld-label">2.2 未来规划与经营战略</label>
              <el-input v-model="sections.ch2_business_model.futureStrategy" type="textarea" :rows="3" placeholder="客户未来 1–3 年扩产、扩张或管理升级战略" />
            </div>
            <div class="mt-10">
              <label class="fld-label">2.3 匹配未来目标</label>
              <el-input v-model="sections.ch2_business_model.targetAlignment" type="textarea" :rows="3" placeholder="本方案如何支撑客户未来增长，避免短视重复建设" />
            </div>
            <div class="mt-10">
              <label class="fld-label">2.4 经营价值理解</label>
              <el-input v-model="sections.ch2_business_model.valueUnderstanding" type="textarea" :rows="3" placeholder="把系统能力翻译成降本、增效、风控与经营抓手" />
            </div>
          </div>
        </section>

        <!-- 三、详细需求梳理和痛点 ☆（突出关键痛点） -->
        <section class="card">
          <div class="sec-head">
            <div>
              <h3>三、详细需求梳理和痛点 ☆（突出关键痛点）</h3>
              <p class="sub-hint">承接调研收集与开放需求池，聚焦最影响老板决策的关键痛点</p>
            </div>
            <el-button size="small" type="primary" plain @click="addPainPoint">+ 新增关键痛点</el-button>
          </div>
          <el-input
            v-model="sections.ch3_requirements.summary"
            type="textarea"
            :rows="2"
            placeholder="本次调研梳理出的需求全景概述"
            class="mb-10"
          />
          <div v-if="sections.ch3_requirements.keyPainPoints.length" class="pain-grid">
            <div v-for="(kp, idx) in sections.ch3_requirements.keyPainPoints" :key="kp.id || idx" class="pain-card">
              <div class="pain-top">
                <span class="star-idx">★ 痛点 {{ idx + 1 }}</span>
                <el-input v-model="kp.title" size="small" placeholder="关键痛点标题" style="flex: 1" />
                <el-select v-model="kp.severity" size="small" style="width: 78px">
                  <el-option value="HIGH" label="高" />
                  <el-option value="MEDIUM" label="中" />
                </el-select>
                <button type="button" class="op-btn del" @click="sections.ch3_requirements.keyPainPoints.splice(idx, 1)">删</button>
              </div>
              <el-input v-model="kp.problem" size="small" type="textarea" :rows="2" placeholder="现状具体卡点" class="mt-6" />
              <el-input v-model="kp.businessImpact" size="small" placeholder="造成的经营影响/成本损耗" class="mt-6" />
            </div>
          </div>
        </section>

        <!-- 四、建设规划（分期建设 · 预算概算 · 持续经营产出） -->
        <section class="card">
          <div class="sec-head">
            <div>
              <h3>四、建设规划（分期建设 · 预算概算 · 持续经营产出）</h3>
              <p class="sub-hint">面向决策层的分期路线图与 ROI 预期（第六章落本次签约期逐项明细）</p>
            </div>
            <el-button size="small" type="primary" plain @click="addRoadmapPhase">+ 新增建设期次</el-button>
          </div>
          <el-input
            v-model="sections.ch4_roadmap.overallStrategy"
            type="textarea"
            :rows="2"
            placeholder="遵循 PMP 渐进明细原则的分期建设总体策略"
            class="mb-10"
          />
          <div class="table-wrapper" tabindex="0" role="region" aria-label="分期建设规划表">
            <table class="quote-table">
              <thead>
                <tr>
                  <th style="width: 110px">期次</th>
                  <th style="min-width: 140px">建设主题</th>
                  <th style="min-width: 210px">核心建设范围</th>
                  <th style="width: 110px">预算概算</th>
                  <th style="width: 96px">周期预期</th>
                  <th style="min-width: 220px">持续经营产出 / ROI 指标</th>
                  <th style="width: 52px">操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(ph, idx) in sections.ch4_roadmap.phases" :key="ph.id || idx">
                  <td><el-input v-model="ph.phase" size="small" /></td>
                  <td><el-input v-model="ph.name" size="small" /></td>
                  <td><el-input v-model="ph.scope" size="small" type="textarea" :rows="2" /></td>
                  <td><el-input v-model="ph.budgetEstimate" size="small" placeholder="如：8-10万" /></td>
                  <td><el-input v-model="ph.durationHint" size="small" placeholder="如：6周" /></td>
                  <td>
                    <el-input v-model="ph.businessOutcome" size="small" type="textarea" :rows="2" placeholder="持续经营产出" />
                    <el-input v-model="ph.kpiMetrics" size="small" placeholder="可量化 ROI 指标" class="mt-6" />
                  </td>
                  <td class="center">
                    <button type="button" class="op-btn del" @click="sections.ch4_roadmap.phases.splice(idx, 1)">删</button>
                  </td>
                </tr>
                <tr v-if="!sections.ch4_roadmap.phases.length">
                  <td colspan="7" class="empty-row">暂无分期规划，可点击右上角新增一期/二期路线</td>
                </tr>
              </tbody>
            </table>
          </div>
        </section>

        <!-- 五、详细方案说明（客户交流版 · 软件/硬件） -->
        <section class="card">
          <div class="sec-head">
            <div>
              <h3>五、详细方案说明（开发规格说明书框架 · 软件 / 硬件）</h3>
              <p class="sub-hint">清晰展示模块能力、硬件集成与验收边界（完整底层实现细则见上方「内部交流版」）</p>
            </div>
            <el-button size="small" plain type="primary" @click="formAudience = 'internal'">
              切换查看内部交流版 →
            </el-button>
          </div>
          <div class="grid-2">
            <div>
              <label class="fld-label">5.1 软硬件总体架构思路</label>
              <el-input v-model="sections.ch5_solution_client.overview" type="textarea" :rows="3" />
            </div>
            <div>
              <label class="fld-label">5.2 核心业务闭环流程</label>
              <el-input v-model="sections.ch5_solution_client.businessFlow" type="textarea" :rows="3" />
            </div>
          </div>

          <!-- 5.3 软件模块框架 -->
          <div class="sub-sec">
            <div class="sub-sec-head">
              <strong>5.3 软件功能模块规格框架</strong>
              <el-button size="small" @click="addSoftwareModule">+ 新增软件模块</el-button>
            </div>
            <div class="table-wrapper">
              <table class="quote-table">
                <thead>
                  <tr>
                    <th style="width: 150px">软件模块</th>
                    <th style="width: 170px">对应痛点</th>
                    <th style="min-width: 220px">核心功能与闭环能力</th>
                    <th style="min-width: 170px">交付边界</th>
                    <th style="width: 50px">操作</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="(m, idx) in sections.ch5_solution_client.softwareModules" :key="m.id || idx">
                    <td><el-input v-model="m.moduleName" size="small" /></td>
                    <td><el-input v-model="m.solvedPainPoint" size="small" type="textarea" :rows="2" /></td>
                    <td><el-input v-model="m.capabilities" size="small" type="textarea" :rows="2" /></td>
                    <td><el-input v-model="m.boundary" size="small" type="textarea" :rows="2" /></td>
                    <td class="center"><button type="button" class="op-btn del" @click="sections.ch5_solution_client.softwareModules.splice(idx, 1)">删</button></td>
                  </tr>
                  <tr v-if="!sections.ch5_solution_client.softwareModules.length">
                    <td colspan="5" class="empty-row">暂无软件模块条目</td>
                  </tr>
                </tbody>
              </table>
            </div>
          </div>

          <!-- 5.4 硬件与外设方案 -->
          <div class="sub-sec">
            <div class="sub-sec-head">
              <strong>5.4 硬件设备与现场外设方案（扫码枪 / PDA / 看板 / 工控采集等）</strong>
              <el-button size="small" @click="addHardwareItem">+ 新增硬件设备</el-button>
            </div>
            <div class="table-wrapper">
              <table class="quote-table">
                <thead>
                  <tr>
                    <th style="width: 150px">硬件/外设类型</th>
                    <th style="min-width: 180px">应用场景与用途</th>
                    <th style="min-width: 170px">建议规格参考</th>
                    <th style="min-width: 160px">与软件协同方式</th>
                    <th style="width: 50px">操作</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="(h, idx) in sections.ch5_solution_client.hardwarePlan" :key="h.id || idx">
                    <td><el-input v-model="h.deviceType" size="small" /></td>
                    <td><el-input v-model="h.purpose" size="small" type="textarea" :rows="2" /></td>
                    <td><el-input v-model="h.specHint" size="small" type="textarea" :rows="2" /></td>
                    <td><el-input v-model="h.integrationMode" size="small" type="textarea" :rows="2" /></td>
                    <td class="center"><button type="button" class="op-btn del" @click="sections.ch5_solution_client.hardwarePlan.splice(idx, 1)">删</button></td>
                  </tr>
                  <tr v-if="!sections.ch5_solution_client.hardwarePlan.length">
                    <td colspan="5" class="empty-row">纯软件项目可留空；涉及现场硬件外设请点击右上角新增</td>
                  </tr>
                </tbody>
              </table>
            </div>
          </div>

          <div class="grid-2 mt-10">
            <div>
              <label class="fld-label">5.5 交付边界说明</label>
              <el-input v-model="sections.ch5_solution_client.deliveryBoundary" type="textarea" :rows="2" />
            </div>
            <div>
              <label class="fld-label">5.6 PMP 项目治理保障（范围/进度/质量/风险/变更）</label>
              <el-input v-model="sections.ch5_solution_client.pmpGovernance" type="textarea" :rows="2" />
            </div>
          </div>
        </section>

        <!-- 六、报价与实施时间安排（软硬件分列收费项 + 排期 + 注意事项） -->
        <section class="card">
          <div class="sec-head">
            <div>
              <h3>六、报价与实施时间安排 · 6.1 收费项明细（区分软件 / 硬件 / 实施服务）</h3>
              <p class="sub-hint">按问题点拆解收费项，支持公式折扣与手动调价双模式，自动按软件/硬件/服务分列汇总</p>
            </div>
            <div class="quote-tools">
              <el-radio-group v-model="costFilter" size="small">
                <el-radio-button value="">全部 ({{ pricingItems.length }})</el-radio-button>
                <el-radio-button value="SOFTWARE">软件开发</el-radio-button>
                <el-radio-button value="HARDWARE">硬件集成</el-radio-button>
                <el-radio-button value="SERVICE">实施服务</el-radio-button>
              </el-radio-group>
              <el-button size="small" type="primary" plain @click="addPricingItem('SOFTWARE')">+ 软件项</el-button>
              <el-button size="small" plain @click="addPricingItem('HARDWARE')">+ 硬件项</el-button>
              <el-button size="small" plain @click="addPricingItem('SERVICE')">+ 实施服务项</el-button>
            </div>
          </div>

          <div class="table-wrapper" tabindex="0" role="region" aria-label="收费项报价明细表">
            <table class="quote-table">
              <thead>
                <tr>
                  <th style="width: 40px">#</th>
                  <th style="width: 132px">费用大类 & 模块</th>
                  <th style="min-width: 165px">对应问题点</th>
                  <th style="min-width: 210px">收费项名称 & 具体交付内容</th>
                  <th style="width: 124px">数量 / 单位</th>
                  <th style="width: 110px">单价 (¥)</th>
                  <th style="width: 142px">折扣 / 手动调价</th>
                  <th style="width: 120px" class="align-right">最终报价 (¥)</th>
                  <th style="width: 74px">操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="({ item: it, index: idx }) in filteredPricingEntries" :key="it.id">
                  <td class="num center">{{ idx + 1 }}</td>
                  <td>
                    <el-select v-model="it.costType" size="small" style="width: 100%">
                      <el-option v-for="ct in COST_TYPES" :key="ct.value" :label="ct.label" :value="ct.value" />
                    </el-select>
                    <el-input v-model="it.category" size="small" placeholder="模块分类" class="mt-6" />
                  </td>
                  <td>
                    <el-input v-model="it.problemPoint" size="small" type="textarea" :rows="3" placeholder="对应的客户问题点" />
                  </td>
                  <td>
                    <el-input v-model="it.itemName" size="small" placeholder="收费项名称" />
                    <el-input v-model="it.deliverables" size="small" type="textarea" :rows="2" placeholder="解决方案与可验收交付物" class="mt-6" />
                    <el-input v-model="it.remark" size="small" placeholder="计价说明（可选）" class="mt-6" />
                  </td>
                  <td>
                    <el-input-number v-model="it.quantity" size="small" :min="0" :max="9999" :step="0.5" controls-position="right" style="width: 100%" />
                    <el-select v-model="it.unit" size="small" allow-create filterable style="width: 100%" class="mt-6">
                      <el-option v-for="u in UNIT_OPTS" :key="u" :label="u" :value="u" />
                    </el-select>
                  </td>
                  <td>
                    <el-input-number v-model="it.unitPrice" size="small" :min="0" :step="100" :precision="2" controls-position="right" style="width: 100%" />
                  </td>
                  <td>
                    <div class="adj-mode">
                      <el-switch v-model="it.manualOverride" size="small" inline-prompt active-text="手调" inactive-text="公式" @change="onToggleOverride(it)" />
                      <span class="dim">{{ it.manualOverride ? '直接定价' : '按折扣%' }}</span>
                    </div>
                    <el-input-number
                      v-if="it.manualOverride"
                      v-model="it.adjustedAmount"
                      size="small" :min="0" :step="500" :precision="2" controls-position="right" style="width: 100%" class="mt-6"
                    />
                    <el-input-number
                      v-else
                      v-model="it.discountRate"
                      size="small" :min="0" :max="200" :step="5" :precision="0" controls-position="right" style="width: 100%" class="mt-6"
                    />
                  </td>
                  <td class="align-right">
                    <div class="final-price num">¥{{ fmtMoney(calcItemFinal(it)) }}</div>
                    <div v-if="calcItemFinal(it) !== calcItemList(it)" class="orig-price num">原价 ¥{{ fmtMoney(calcItemList(it)) }}</div>
                    <span v-if="it.manualOverride" class="override-pill">已调价</span>
                  </td>
                  <td>
                    <div class="row-ops">
                      <button type="button" class="op-btn" :disabled="idx === 0" title="上移" @click="movePricingItem(idx, -1)">↑</button>
                      <button type="button" class="op-btn" :disabled="idx === pricingItems.length - 1" title="下移" @click="movePricingItem(idx, 1)">↓</button>
                      <button type="button" class="op-btn del" title="删除" @click="removePricingItem(idx)">删</button>
                    </div>
                  </td>
                </tr>
                <tr v-if="!filteredPricingEntries.length">
                  <td colspan="9" class="empty-row">当前分类下暂无收费项</td>
                </tr>
              </tbody>
            </table>
          </div>

          <div class="mt-10">
            <label class="fld-label">付款节奏建议（一键生成合同草稿时自动带入）</label>
            <el-input v-model="form.paymentTerms" maxlength="500" />
          </div>
        </section>

        <!-- 6.2 PMP 具体实施时间安排表 -->
        <section class="card">
          <div class="sec-head">
            <div>
              <h3>6.2 具体实施时间安排表（PMP 里程碑）</h3>
              <p class="sub-hint">共 {{ schedule.length }} 个实施阶段，排期合计 <b class="num">{{ totalScheduleDays }}</b> 天</p>
            </div>
            <el-button size="small" type="primary" plain @click="addScheduleRow">+ 新增实施阶段</el-button>
          </div>
          <div v-if="schedule.length && totalScheduleDays > 0" class="gantt-bar" aria-label="实施阶段时长分布">
            <div
              v-for="(s, idx) in schedule"
              :key="s.id"
              class="gantt-seg"
              :style="{ flexGrow: Math.max(1, Number(s.durationDays || 1)), backgroundColor: PHASE_COLORS[idx % PHASE_COLORS.length] }"
              :title="`${s.phase} ${s.name}（${s.durationDays || 0}天）`"
            >
              <span>{{ s.phase }} · {{ s.durationDays || 0 }}天</span>
            </div>
          </div>
          <div class="table-wrapper" tabindex="0" role="region" aria-label="实施时间安排表">
            <table class="quote-table">
              <thead>
                <tr>
                  <th style="width: 96px">阶段</th>
                  <th style="min-width: 150px">阶段任务名称</th>
                  <th style="width: 118px">时间周期</th>
                  <th style="width: 86px">工期(天)</th>
                  <th style="min-width: 190px">核心交付物</th>
                  <th style="width: 94px">责任方</th>
                  <th style="min-width: 140px">前置依赖 / 客户配合</th>
                  <th style="width: 52px">操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(s, idx) in schedule" :key="s.id">
                  <td><el-input v-model="s.phase" size="small" /></td>
                  <td><el-input v-model="s.name" size="small" /></td>
                  <td><el-input v-model="s.period" size="small" /></td>
                  <td><el-input-number v-model="s.durationDays" size="small" :min="0" :max="365" controls-position="right" style="width: 100%" /></td>
                  <td><el-input v-model="s.deliverables" size="small" type="textarea" :rows="2" /></td>
                  <td><el-input v-model="s.owner" size="small" /></td>
                  <td><el-input v-model="s.dependency" size="small" type="textarea" :rows="2" /></td>
                  <td class="center"><button type="button" class="op-btn del" @click="removeScheduleRow(idx)">删</button></td>
                </tr>
                <tr v-if="!schedule.length">
                  <td colspan="8" class="empty-row">暂无实施排期</td>
                </tr>
              </tbody>
            </table>
          </div>
        </section>

        <!-- 6.3 补充注意事项 -->
        <section class="card">
          <div class="sec-head">
            <h3>6.3 补充注意事项（前置假设 / 客户配合 / 范围边界 / 硬件说明 / 验收付款）</h3>
            <el-button size="small" type="primary" plain @click="addNoteRow">+ 新增注意事项</el-button>
          </div>
          <div class="notes-list">
            <div v-for="(n, idx) in notes" :key="n.id" class="note-row">
              <div class="note-meta">
                <el-select v-model="n.category" size="small" allow-create filterable style="width: 120px">
                  <el-option v-for="c in NOTE_CATS" :key="c" :label="c" :value="c" />
                </el-select>
                <el-input v-model="n.title" size="small" placeholder="事项标题" class="note-title-input" />
                <button type="button" class="op-btn del" @click="removeNoteRow(idx)">删除</button>
              </div>
              <el-input v-model="n.content" type="textarea" :rows="2" size="small" placeholder="详细条款说明" />
            </div>
            <el-empty v-if="!notes.length" description="暂无补充注意事项" :image-size="48" />
          </div>
        </section>
      </template>

      <!-- 表单子视角：内部交流版（技术架构与研发交付细则） -->
      <section v-if="viewMode === 'form' && formAudience === 'internal'" class="card internal-card">
        <div class="secret-banner">
          <div>
            <strong>内部交流版（技术架构与研发交付细则）</strong>
            <p>供内部研发与实施团队技术评估与交付实施使用；导出「客户交流版」时不包含本视角内容。</p>
          </div>
          <div class="secret-ops">
            <el-button type="primary" plain :loading="syncingInternal" :disabled="!aiEnabled" @click="regenerateInternalSpec">
              <el-icon><MagicStick /></el-icon> {{ hasInternalSpec ? 'AI 重新生成内部交流版' : 'AI 一键生成内部交流版' }}
            </el-button>
            <el-button size="small" @click="handleExport('internal-doc')">导出内部交流版 Word</el-button>
            <el-button size="small" @click="handleExport('internal-pdf')">打印内部交流版 PDF</el-button>
          </div>
        </div>

        <div class="grid-2">
          <div>
            <label class="fld-label">1. 技术架构与选型细则</label>
            <el-input v-model="sections.ch5_solution_internal.technicalArchitecture" type="textarea" :rows="4" placeholder="服务划分、前后端/数据库选型、并发与权限隔离设计" />
          </div>
          <div>
            <label class="fld-label">2. 核心数据模型与库表设计</label>
            <el-input v-model="sections.ch5_solution_internal.dataModelDesign" type="textarea" :rows="4" placeholder="核心实体表、主键外键、关键字段与索引策略" />
          </div>
          <div class="mt-10">
            <label class="fld-label">3. 核心算法与业务规则实现</label>
            <el-input v-model="sections.ch5_solution_internal.coreAlgorithmsAndRules" type="textarea" :rows="4" placeholder="状态机、计价/排程算法、审批与防错规则" />
          </div>
          <div class="mt-10">
            <label class="fld-label">4. 接口契约与第三方系统集成规范</label>
            <el-input v-model="sections.ch5_solution_internal.apiAndIntegrationSpec" type="textarea" :rows="4" placeholder="ERP/MES/WMS 对接 API、鉴权、幂等与补偿重试" />
          </div>
          <div class="mt-10">
            <label class="fld-label">5. 硬件通信协议与现场异常处理</label>
            <el-input v-model="sections.ch5_solution_internal.hardwareProtocols" type="textarea" :rows="3" placeholder="TCP/MQTT/串口/SDK 接入、离线缓存与重传机制" />
          </div>
          <div class="mt-10">
            <label class="fld-label">6. 部署拓扑、备份与监控方案</label>
            <el-input v-model="sections.ch5_solution_internal.deploymentTopology" type="textarea" :rows="3" placeholder="服务器资源、Nginx/容器部署、日志与灾备方案" />
          </div>
          <div class="mt-10">
            <label class="fld-label">7. PMP WBS 工作包分解与人日拆分</label>
            <el-input v-model="sections.ch5_solution_internal.wbsWorkPackages" type="textarea" :rows="4" placeholder="细化到前后端研发、测试、联调、现场实施人日包" />
          </div>
          <div class="mt-10">
            <label class="fld-label">8. 研发与实施技术风险及规避预案</label>
            <el-input v-model="sections.ch5_solution_internal.devRisksAndMitigations" type="textarea" :rows="4" placeholder="关键难点、客户主数据质量风险、第三方接口延期预案" />
          </div>
        </div>
      </section>

      <!-- ==================== 视角 2（独立全尺寸）：方案结构图（思维导图） ==================== -->
      <ProposalMindmapPanel
        v-if="viewMode === 'mindmap'"
        v-model="sections.mindmapMarkdown"
        :fallback-markdown="fallbackMindmap"
        :proposal-title="form.title"
        :compact="false"
        :regenerating="syncingMindmap"
        :saving="saving"
        :ai-enabled="aiEnabled"
        @regenerate="regenerateMindmap"
        @save="saveCurrent(false)"
      />

      <!-- ==================== 视角 4：同步 PPT 汇报演示稿 ==================== -->
      <ProposalPptDeckPanel
        v-if="viewMode === 'ppt'"
        v-model:slides="pptSlides"
        :proposal-title="form.title"
        :client-name="clientName"
        :total-amount="totals.totalAmount"
        :total-days="totals.totalDays"
        :version="form.version"
        :syncing="syncingPpt"
        :exporting="exporting"
        :ai-enabled="aiEnabled"
        @sync-ai="regeneratePpt"
        @save="saveCurrent(false)"
        @download-pptx="handleExport('pptx')"
      />
    </template>

    <!-- AI 撰写新方案弹窗（支持选模板 + 勾选同步输出） -->
    <el-dialog v-model="genDialog" title="AI 按 PMP 模板撰写方案（双版本 + 结构图 + PPT）" width="720px" top="5vh">
      <el-form label-position="top">
        <el-form-item label="选用方案模板">
          <el-select v-model="genForm.templateId" placeholder="默认 PMP 标准模板" style="width: 100%" @change="onTemplatePick">
            <el-option
              v-for="t in templates"
              :key="t.id"
              :label="`${t.name}${t.isDefault ? '（默认）' : ''}`"
              :value="t.id"
            />
          </el-select>
        </el-form-item>

        <el-form-item label="方案标题">
          <el-input v-model="genForm.title" maxlength="300" />
        </el-form-item>

        <div class="gen-grid">
          <el-form-item label="参考人日单价（元/人日）">
            <el-input-number v-model="genForm.defaultDailyRate" :min="100" :step="100" style="width: 100%" />
          </el-form-item>
          <el-form-item label="默认税率（%）">
            <el-input-number v-model="genForm.taxRate" :min="0" :max="50" :step="1" style="width: 100%" />
          </el-form-item>
          <el-form-item label="同步输出选项">
            <div class="sync-checks">
              <el-checkbox v-model="genForm.includeMindmap">同步生成方案全景结构图</el-checkbox>
              <el-checkbox v-model="genForm.includeInternalSpec">同步生成内部交流版（技术细则）</el-checkbox>
              <el-checkbox v-model="genForm.includePpt">同步生成汇报 PPT 大纲</el-checkbox>
            </div>
          </el-form-item>
        </div>

        <el-form-item :label="`纳入本次方案的开放需求（已选 ${genForm.requirementIds.length} / ${openRequirements.length} 条）`">
          <div class="req-pick-box">
            <el-checkbox-group v-model="genForm.requirementIds" class="req-check-list">
              <label v-for="r in openRequirements" :key="r.id" class="req-check-item">
                <el-checkbox :value="r.id">
                  <span class="chk-cat">{{ r.category || '通用' }}</span>
                  <span class="chk-title">{{ r.title }}</span>
                  <span v-if="r.workDays" class="dim num">（{{ r.workDays }}人日）</span>
                </el-checkbox>
                <div v-if="r.painPoint" class="chk-pain">问题点：{{ r.painPoint }}</div>
              </label>
            </el-checkbox-group>
            <p v-if="!openRequirements.length" class="dim">暂无开放需求，请先在第 ①/② 步整理并归类客户需求。</p>
          </div>
        </el-form-item>

        <el-form-item label="补充撰写要求（可选）">
          <el-input
            v-model="genForm.extraInstructions"
            type="textarea"
            :rows="2"
            placeholder="例如：一期总预算控制在 15 万以内；现场需配 3 台工业 PDA 与 1 块车间大屏；重点突出月底对账效率提升"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="genDialog = false">取消</el-button>
        <el-button type="primary" :loading="generating" :disabled="!genForm.requirementIds.length" @click="runGenerate">
          {{ generating ? 'AI 正在生成六大模块方案、结构图、内部规格与 PPT（约 20-50 秒）…' : '开始撰写全套方案' }}
        </el-button>
      </template>
    </el-dialog>

    <!-- 一键生成合同草稿弹窗 -->
    <el-dialog v-model="contractDialog" title="由方案生成合同草稿" width="540px">
      <div class="contract-preview">
        <span>方案版本：<b>V{{ form?.version }}</b>（软件 ¥{{ fmtMoney(totals.softwareSubtotal) }} / 硬件 ¥{{ fmtMoney(totals.hardwareSubtotal) }} / 服务 ¥{{ fmtMoney(totals.serviceSubtotal) }}）</span>
        <strong class="num primary-txt">¥{{ fmtMoney(totals.totalAmount) }}</strong>
      </div>
      <el-form label-position="top">
        <el-form-item label="合同标题" required>
          <el-input v-model="contractForm.title" maxlength="300" />
        </el-form-item>
        <div class="grid-2">
          <el-form-item label="预计开始日期">
            <el-date-picker v-model="contractForm.startDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
          </el-form-item>
          <el-form-item label="预计结束日期">
            <el-date-picker v-model="contractForm.endDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
          </el-form-item>
        </div>
        <el-form-item label="付款条款">
          <el-input v-model="contractForm.paymentTerms" maxlength="500" />
        </el-form-item>
        <el-form-item label="合同备注（留空自动汇总方案版本与软硬件分列金额）">
          <el-input v-model="contractForm.remark" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="contractDialog = false">取消</el-button>
        <el-button type="primary" :loading="creatingContract" @click="submitCreateContract">确认生成合同草稿</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.proposal-wrap { display: flex; flex-direction: column; gap: 14px; }
.card {
  background: var(--ant-bg-container);
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  padding: 16px;
}

.version-bar { display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap; padding: 12px 16px; }
.vb-left { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.ver-select { width: 320px; }
.status-select { width: 104px; }
.contract-badge {
  border: 1px solid var(--ant-success-border); background: var(--ant-success-bg);
  color: #237804; font-size: 12px; padding: 4px 10px; border-radius: 16px; cursor: pointer;
}
.vb-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }

.mode-bar { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 10px; }
.mode-btn {
  display: flex; flex-direction: column; align-items: flex-start; gap: 2px; text-align: left;
  background: #fff; border: 1px solid var(--ant-border-secondary); border-radius: var(--radius);
  padding: 10px 14px; cursor: pointer; transition: border-color 0.12s ease, background 0.12s ease;
}
.mode-btn strong { font-size: 13.5px; color: var(--ant-text); }
.mode-btn span { font-size: 11.5px; color: var(--ant-text-tertiary); }
.mode-btn:hover { border-color: var(--ant-primary-border); }
.mode-btn.active { border-color: var(--ant-primary); background: var(--ant-primary-bg); }
.mode-btn.active strong { color: var(--ant-primary-active); }
.mode-btn.internal-tab.active { border-color: #ff4d4f; background: #fff2f0; }
.mode-btn.internal-tab.active strong { color: #a8071a; }

.form-audience-bar {
  display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap;
  background: var(--ant-bg-container); border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius); padding: 8px 12px;
}
.fa-tabs {
  display: inline-flex; background: #f3f4f6; border-radius: 7px; padding: 2px; gap: 2px;
}
.fa-tab {
  border: 0; background: transparent; padding: 5px 12px; border-radius: 5px;
  font-size: 12.5px; font-weight: 500; color: var(--ant-text-secondary); cursor: pointer;
}
.fa-tab:hover { color: var(--ant-text); }
.fa-tab.active {
  background: #ffffff; color: var(--ant-primary-active); box-shadow: 0 1px 2px rgba(0, 0, 0, 0.08);
}
.fa-tab.internal.active { background: #fff2f0; color: #a8071a; }

.empty-card { padding: 36px 16px; }
.empty-btns { display: flex; gap: 10px; justify-content: center; flex-wrap: wrap; }

.kpi-strip { display: grid; grid-template-columns: repeat(6, minmax(0, 1fr)); gap: 10px; }
.kpi-card {
  background: var(--ant-bg-container); border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius); padding: 10px 12px; display: flex; flex-direction: column; gap: 4px;
}
.kpi-total { background: var(--ant-primary-bg); border-color: var(--ant-primary-border); }
.kpi-total .kpi-val { color: var(--ant-primary-active); font-size: 19px; }
.kpi-label { font-size: 11.5px; color: var(--ant-text-tertiary); }
.kpi-val { font-size: 16px; font-weight: 700; color: var(--ant-text); }

.tax-row { display: flex; flex-direction: column; gap: 4px; }
.tax-presets { display: flex; gap: 4px; flex-wrap: wrap; }
.tax-chip {
  border: 1px solid var(--ant-border); background: #fff; border-radius: 4px;
  padding: 0 5px; font-size: 11px; line-height: 18px; cursor: pointer; color: var(--ant-text-secondary);
}
.tax-chip.active { background: var(--ant-primary); border-color: var(--ant-primary); color: #fff; }

.sec-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 10px; margin-bottom: 12px; flex-wrap: wrap; }
.sec-head h3 { margin: 0; font-size: 14.5px; font-weight: 600; }
.sub-hint { margin: 3px 0 0; font-size: 12px; color: var(--ant-text-tertiary); }
.quote-tools { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }

.grid-2 { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0 14px; }
.fld-label { display: block; font-size: 12.5px; color: var(--ant-text-secondary); margin-bottom: 5px; font-weight: 500; }
.mt-6 { margin-top: 6px; }
.mt-10 { margin-top: 10px; }
.mb-10 { margin-bottom: 10px; }

.pain-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(300px, 1fr)); gap: 10px; }
.pain-card { border: 1px solid var(--ant-warning-border); background: #fffdf5; border-radius: var(--radius-sm); padding: 10px 12px; }
.pain-top { display: flex; align-items: center; gap: 6px; }
.star-idx { font-size: 12px; font-weight: 700; color: #ad4e00; white-space: nowrap; }

.sub-sec { margin-top: 14px; }
.sub-sec-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 8px; }

.internal-card { border-color: #ffccc7; }
.secret-banner {
  display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap;
  background: #fff2f0; border: 1px solid #ffccc7; border-radius: var(--radius-sm);
  padding: 10px 14px; margin-bottom: 14px; color: #a8071a;
}
.secret-banner p { margin: 3px 0 0; font-size: 12px; color: #cf1322; }
.secret-ops { display: flex; gap: 8px; flex-wrap: wrap; }

.table-wrapper { overflow-x: auto; max-inline-size: 100%; border: 1px solid var(--ant-border-secondary); border-radius: var(--radius-sm); }
.quote-table { width: 100%; border-collapse: separate; border-spacing: 0; font-size: 13px; }
.quote-table thead th {
  position: sticky; inset-block-start: 0; z-index: 1; background: #fafafa;
  color: var(--ant-text-secondary); font-weight: 600; font-size: 12px; text-align: left;
  padding: 9px 8px; border-bottom: 1px solid var(--ant-border-secondary); white-space: nowrap;
}
.quote-table tbody td { padding: 9px 8px; border-bottom: 1px solid var(--ant-border-secondary); vertical-align: top; }
.quote-table tbody tr:last-child td { border-bottom: 0; }
.align-right { text-align: right; }
.center { text-align: center; }

.adj-mode { display: flex; align-items: center; gap: 6px; }
.final-price { font-size: 14px; font-weight: 700; color: var(--ant-text); }
.orig-price { font-size: 11.5px; color: var(--ant-text-tertiary); text-decoration: line-through; margin-top: 2px; }
.override-pill {
  display: inline-block; margin-top: 4px; font-size: 11px; color: #ad6800;
  background: var(--ant-warning-bg); border: 1px solid var(--ant-warning-border);
  border-radius: 4px; padding: 0 5px; line-height: 18px;
}

.row-ops { display: flex; gap: 4px; flex-wrap: wrap; }
.op-btn {
  border: 1px solid var(--ant-border); background: #fff; color: var(--ant-text-secondary);
  border-radius: 4px; padding: 2px 6px; font-size: 12px; cursor: pointer;
}
.op-btn:hover:not(:disabled) { border-color: var(--ant-primary); color: var(--ant-primary); }
.op-btn:disabled { opacity: 0.4; cursor: not-allowed; }
.op-btn.del:hover { border-color: var(--ant-error); color: var(--ant-error); }
.empty-row { text-align: center; color: var(--ant-text-tertiary); padding: 22px !important; }

.gantt-bar { display: flex; gap: 4px; margin-bottom: 12px; overflow: hidden; border-radius: var(--radius-sm); }
.gantt-seg {
  min-width: 64px; padding: 5px 8px; color: #fff; font-size: 11.5px; font-weight: 500;
  white-space: nowrap; overflow: hidden; text-overflow: ellipsis; border-radius: 4px;
}

.notes-list { display: flex; flex-direction: column; gap: 10px; }
.note-row {
  border: 1px solid var(--ant-border-secondary); border-radius: var(--radius-sm);
  padding: 10px 12px; background: #fafafa; display: flex; flex-direction: column; gap: 6px;
}
.note-meta { display: flex; gap: 8px; align-items: center; }
.note-title-input { flex: 1; }

.gen-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 0 12px; }
.sync-checks { display: flex; flex-direction: column; gap: 2px; }

.req-pick-box {
  width: 100%; max-height: 220px; overflow-y: auto; border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius-sm); padding: 10px 12px; background: #fafafa;
}
.req-check-list { display: flex; flex-direction: column; gap: 8px; }
.req-check-item { display: block; padding-bottom: 6px; border-bottom: 1px dashed var(--ant-border-secondary); }
.req-check-item:last-child { border-bottom: 0; padding-bottom: 0; }
.chk-cat { display: inline-block; font-size: 11px; background: var(--ant-primary-bg); color: var(--ant-primary-active); border-radius: 4px; padding: 0 5px; margin-right: 6px; }
.chk-title { font-weight: 500; color: var(--ant-text); }
.chk-pain { font-size: 12px; color: var(--ant-text-tertiary); padding-left: 24px; margin-top: 2px; }

.contract-preview {
  display: flex; justify-content: space-between; align-items: center; gap: 10px;
  padding: 10px 12px; background: var(--ant-primary-bg); border: 1px solid var(--ant-primary-border);
  border-radius: var(--radius-sm); margin-bottom: 14px; font-size: 12.5px;
}
.primary-txt { color: var(--ant-primary-active); font-size: 16px; white-space: nowrap; }
.dim { color: var(--ant-text-tertiary); font-size: 12px; }

@media (max-width: 1240px) {
  .kpi-strip { grid-template-columns: repeat(3, minmax(0, 1fr)); }
  .mode-bar { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 820px) {
  .kpi-strip, .mode-bar, .grid-2, .gen-grid { grid-template-columns: minmax(0, 1fr); }
  .ver-select { width: 100%; }
}
</style>
