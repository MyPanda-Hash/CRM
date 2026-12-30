<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import {
  buildMindmapFromProposal,
  layoutMindmapTree,
  parseMindmapMarkdown,
  splitLabelPrefix
} from '@/utils/mindmap'

const props = defineProps({
  form: { type: Object, required: true },
  sections: { type: Object, required: true },
  pricingItems: { type: Array, required: true },
  schedule: { type: Array, required: true },
  notes: { type: Array, required: true },
  totals: { type: Object, required: true },
  clientName: { type: String, default: '' },
  saving: { type: Boolean, default: false },
  exporting: { type: Boolean, default: false },
  aiEnabled: { type: Boolean, default: true },
  syncingInternal: { type: Boolean, default: false },
  syncingMindmap: { type: Boolean, default: false }
})

const emit = defineEmits([
  'save',
  'export',
  'regenerate-internal',
  'regenerate-mindmap',
  'open-mindmap'
])

const A4_WIDTH = 794
const A4_HEIGHT = 1123

const COST_TYPES = [
  { value: 'SOFTWARE', label: '软件开发', full: '软件定制开发' },
  { value: 'HARDWARE', label: '硬件集成', full: '硬件设备集成' },
  { value: 'SERVICE', label: '实施服务', full: '实施部署服务' }
]
const UNIT_OPTS = ['人日', '台', '套', '项', '模块', '人月']
const NOTE_CATS = ['前置假设', '客户配合', '范围边界', '硬件说明', '验收付款', '风险提示', '其他说明']
const TAX_PRESETS = [0, 3, 6, 9, 13]
const PHASE_COLORS = ['#1677ff', '#13c2c2', '#52c41a', '#faad14', '#722ed1', '#eb2f96']
const STATUS_LABELS = { DRAFT: '草稿', QUOTED: '已报价', CONFIRMED: '已确认', ARCHIVED: '已归档' }

const INTERNAL_FIELDS = [
  { key: 'technicalArchitecture', label: '1. 技术架构与选型细则', ph: '服务划分、前后端/数据库选型、并发与权限隔离设计' },
  { key: 'dataModelDesign', label: '2. 核心数据模型与库表设计', ph: '核心实体表、主键外键、关键字段与索引策略' },
  { key: 'coreAlgorithmsAndRules', label: '3. 核心算法与业务规则实现', ph: '状态机、计价/排程算法、审批与防错规则' },
  { key: 'apiAndIntegrationSpec', label: '4. 接口契约与第三方系统集成规范', ph: 'ERP/MES/WMS 对接 API、鉴权、幂等与补偿重试' },
  { key: 'hardwareProtocols', label: '5. 硬件通信协议与现场异常处理', ph: 'TCP/MQTT/串口/SDK 接入、离线缓存与重传机制' },
  { key: 'deploymentTopology', label: '6. 部署拓扑、备份与监控方案', ph: '服务器资源、Nginx/容器部署、日志与灾备方案' },
  { key: 'wbsWorkPackages', label: '7. PMP WBS 工作包分解与人日拆分', ph: '细化到前后端研发、测试、联调、现场实施人日包' },
  { key: 'devRisksAndMitigations', label: '8. 研发与实施技术风险及规避预案', ph: '关键难点、客户主数据质量风险、第三方接口延期预案' }
]

// 文档口径：client（客户交流版）| internal（内部交流版）
const audience = ref('client')
// 操作模式：preview（在线预览）| edit（纸面编辑）
const mode = ref('preview')
// 缩放比例：'fit' | 0.75 | 0.9 | 1
const zoomMode = ref('fit')

const deskRef = ref(null)
const deskWidth = ref(920)
const sheetEls = reactive({})
const sheetHeights = reactive({
  cover: A4_HEIGHT,
  context: A4_HEIGHT,
  solution: A4_HEIGHT,
  internal: A4_HEIGHT,
  commercial: A4_HEIGHT
})

let deskObserver = null
const sheetObservers = new Map()

function bindSheetRef(key) {
  return (el) => {
    const prev = sheetEls[key]
    if (prev && prev !== el) {
      const obs = sheetObservers.get(key)
      if (obs) {
        obs.disconnect()
        sheetObservers.delete(key)
      }
    }
    sheetEls[key] = el || null
    if (el) {
      sheetHeights[key] = Math.max(A4_HEIGHT, Math.ceil(el.offsetHeight || A4_HEIGHT))
      if (typeof ResizeObserver !== 'undefined') {
        const obs = new ResizeObserver(() => {
          if (sheetEls[key]) {
            sheetHeights[key] = Math.max(A4_HEIGHT, Math.ceil(sheetEls[key].offsetHeight || A4_HEIGHT))
          }
        })
        obs.observe(el)
        sheetObservers.set(key, obs)
      }
    }
  }
}

onMounted(() => {
  if (deskRef.value) {
    deskWidth.value = deskRef.value.clientWidth || 920
    if (typeof ResizeObserver !== 'undefined') {
      deskObserver = new ResizeObserver((entries) => {
        const w = entries[0]?.contentRect?.width
        if (w && w > 240) deskWidth.value = w
      })
      deskObserver.observe(deskRef.value)
    }
  }
})

onBeforeUnmount(() => {
  if (deskObserver) deskObserver.disconnect()
  for (const obs of sheetObservers.values()) obs.disconnect()
  sheetObservers.clear()
})

// 自适应文本域指令：兼容不支持 CSS field-sizing 的浏览器
function resizeTextarea(el) {
  if (!el) return
  el.style.height = 'auto'
  el.style.height = `${Math.max(26, el.scrollHeight)}px`
}

const vAutosize = {
  mounted(el) {
    nextTick(() => resizeTextarea(el))
    el._autosizeHandler = () => resizeTextarea(el)
    el.addEventListener('input', el._autosizeHandler)
  },
  updated(el) {
    nextTick(() => resizeTextarea(el))
  },
  beforeUnmount(el) {
    if (el._autosizeHandler) el.removeEventListener('input', el._autosizeHandler)
  }
}

const isEdit = computed(() => mode.value === 'edit')
const isInternal = computed(() => audience.value === 'internal')
const currencySymbol = computed(() => (props.form?.currency === 'USD' ? '$' : '¥'))
const todayStr = new Date().toISOString().slice(0, 10)

const effectiveScale = computed(() => {
  if (zoomMode.value === 'fit') {
    const avail = Math.max(320, deskWidth.value - 48)
    return Math.min(1, Math.max(0.52, Number((avail / A4_WIDTH).toFixed(3))))
  }
  return Number(zoomMode.value) || 1
})

const scalePercent = computed(() => Math.round(effectiveScale.value * 100))

function slotStyle(key) {
  const s = effectiveScale.value
  const h = Math.max(A4_HEIGHT, sheetHeights[key] || A4_HEIGHT)
  return {
    width: `${Math.round(A4_WIDTH * s)}px`,
    height: `${Math.round(h * s)}px`
  }
}

const sheetTransformStyle = computed(() => {
  const s = effectiveScale.value
  return s === 1 ? {} : { transform: `scale(${s})` }
})

function pageBreakLines(key) {
  const h = sheetHeights[key] || A4_HEIGHT
  const count = Math.floor((h - 40) / A4_HEIGHT)
  if (count <= 0) return []
  return Array.from({ length: count }, (_, i) => (i + 1) * A4_HEIGHT)
}

const activeSheets = computed(() => {
  const list = [
    { key: 'cover', short: '封面与结构图' },
    { key: 'context', short: '背景与痛点' },
    { key: 'solution', short: '规划与方案' }
  ]
  if (isInternal.value) {
    list.push({ key: 'internal', short: '内部技术规格' })
  }
  list.push({ key: 'commercial', short: '报价与排期' })
  return list
})

const sheetPageMeta = computed(() => {
  let cursor = 1
  const map = {}
  for (const sh of activeSheets.value) {
    const span = Math.max(1, Math.ceil((sheetHeights[sh.key] || A4_HEIGHT) / (A4_HEIGHT + 24)))
    map[sh.key] = { start: cursor, end: cursor + span - 1, span }
    cursor += span
  }
  return { totalPages: cursor - 1, map }
})

function pageFooterText(key) {
  const info = sheetPageMeta.value.map[key]
  const total = sheetPageMeta.value.totalPages
  if (!info) return ''
  return info.span > 1
    ? `第 ${info.start}–${info.end} 页 / 预计共 ${total} 页 A4`
    : `第 ${info.start} 页 / 预计共 ${total} 页 A4`
}

function scrollToSheet(key) {
  const el = sheetEls[key]
  if (el) el.scrollIntoView({ behavior: 'smooth', block: 'start' })
}

// ===== 结构图矢量数据（纯 Vue SVG 渲染） =====
const effectiveMindmapMd = computed(() => {
  const raw = props.sections?.mindmapMarkdown
  if (raw && String(raw).trim()) return String(raw)
  return buildMindmapFromProposal(props.form, props.sections, props.pricingItems, props.schedule)
})

const mindmapLayout = computed(() => {
  const tree = parseMindmapMarkdown(effectiveMindmapMd.value, props.form?.title || '方案全景结构图')
  return layoutMindmapTree(tree, new Set(), {
    padX: 26,
    padY: 20,
    rowGap: 8,
    branchGap: 16,
    maxLeafWidth: 410
  })
})

function nodeLineY(node, idx) {
  const lh = mindmapLayout.value.lineHeight
  return node.y - ((node.lines.length - 1) * lh) / 2 + idx * lh
}

function parseLinePrefix(node, line, idx) {
  if (!node.isRoot && !node.hasChildren && idx === 0) {
    return splitLabelPrefix(line)
  }
  return { prefix: '', body: line }
}

// ===== 价格计算辅助（与 ProposalBuilderPanel 完全一致） =====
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
function toggleItemOverride(it) {
  it.manualOverride = !it.manualOverride
  if (it.manualOverride) {
    it.adjustedAmount = calcItemFinal({ ...it, manualOverride: false })
  }
}

const totalScheduleDays = computed(() =>
  props.schedule.reduce((acc, s) => acc + Math.max(0, Number(s.durationDays || 0)), 0)
)

const hasInternalContent = computed(() => {
  const obj = props.sections?.ch5_solution_internal || {}
  return Object.values(obj).some((v) => v && String(v).trim().length > 0)
})

// ===== 纸面增删行 =====
function addPainPoint() {
  props.sections.ch3_requirements.keyPainPoints.push({
    id: `kp-${Date.now()}`,
    title: '',
    problem: '',
    businessImpact: '',
    severity: 'HIGH'
  })
}
function removePainPoint(idx) {
  props.sections.ch3_requirements.keyPainPoints.splice(idx, 1)
}
function addRoadmapPhase() {
  const n = props.sections.ch4_roadmap.phases.length + 1
  props.sections.ch4_roadmap.phases.push({
    id: `rm-${Date.now()}`,
    phase: `第${n}期`,
    name: '',
    scope: '',
    budgetEstimate: '',
    durationHint: '',
    businessOutcome: '',
    kpiMetrics: ''
  })
}
function removeRoadmapPhase(idx) {
  props.sections.ch4_roadmap.phases.splice(idx, 1)
}
function addSoftwareModule() {
  props.sections.ch5_solution_client.softwareModules.push({
    id: `sw-${Date.now()}`,
    moduleName: '',
    solvedPainPoint: '',
    capabilities: '',
    boundary: ''
  })
}
function removeSoftwareModule(idx) {
  props.sections.ch5_solution_client.softwareModules.splice(idx, 1)
}
function addHardwareItem() {
  props.sections.ch5_solution_client.hardwarePlan.push({
    id: `hw-${Date.now()}`,
    deviceType: '',
    purpose: '',
    specHint: '',
    integrationMode: ''
  })
}
function removeHardwareItem(idx) {
  props.sections.ch5_solution_client.hardwarePlan.splice(idx, 1)
}
function addPricingItem(costType = 'SOFTWARE') {
  props.pricingItems.push({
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
function removePricingItem(idx) {
  props.pricingItems.splice(idx, 1)
}
function movePricingItem(idx, delta) {
  const target = idx + delta
  if (target < 0 || target >= props.pricingItems.length) return
  ;[props.pricingItems[idx], props.pricingItems[target]] = [props.pricingItems[target], props.pricingItems[idx]]
}
function addScheduleRow() {
  const n = props.schedule.length + 1
  props.schedule.push({
    id: `phase-${Date.now()}`,
    phase: `阶段${n}`,
    name: '',
    period: '',
    durationDays: 5,
    deliverables: '',
    owner: '双方',
    dependency: ''
  })
}
function removeScheduleRow(idx) {
  props.schedule.splice(idx, 1)
}
function addNoteRow() {
  props.notes.push({
    id: `note-${Date.now()}`,
    category: '范围边界',
    title: '',
    content: ''
  })
}
function removeNoteRow(idx) {
  props.notes.splice(idx, 1)
}

function fmtMoney(v) {
  const n = Number(v || 0)
  return Number.isFinite(n)
    ? n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
    : '0.00'
}
function costTypeLabel(ct) {
  return COST_TYPES.find((c) => c.value === ct)?.label || '软件开发'
}
function costTypeClass(ct) {
  if (ct === 'HARDWARE') return 'badge-hw'
  if (ct === 'SERVICE') return 'badge-svc'
  return 'badge-sw'
}
function statusText(s) {
  return STATUS_LABELS[s] || s || '草稿'
}
function emitPrintPdf() {
  emit('export', isInternal.value ? 'internal-pdf' : 'client-pdf')
}
function emitExportFormat(fmt) {
  emit('export', `${isInternal.value ? 'internal' : 'client'}-${fmt}`)
}

// 切换模式或内容时重新校准 textarea 高度
watch([mode, audience], () => {
  nextTick(() => {
    if (!deskRef.value) return
    deskRef.value.querySelectorAll('textarea.paper-textarea').forEach((ta) => resizeTextarea(ta))
  })
})
</script>

<template>
  <div class="a4-studio">
    <!-- 顶部操作栏 -->
    <div class="studio-bar" role="toolbar" aria-label="A4 方案预览与编辑工具栏">
      <div class="bar-left">
        <div class="seg-group" role="tablist" aria-label="方案版本口径">
          <button
            type="button"
            role="tab"
            class="seg-btn"
            :class="{ active: audience === 'client' }"
            :aria-selected="audience === 'client'"
            @click="audience = 'client'"
          >客户交流版</button>
          <button
            type="button"
            role="tab"
            class="seg-btn internal"
            :class="{ active: audience === 'internal' }"
            :aria-selected="audience === 'internal'"
            @click="audience = 'internal'"
          >内部交流版</button>
        </div>

        <div class="seg-group" role="tablist" aria-label="阅览与编辑模式">
          <button
            type="button"
            role="tab"
            class="seg-btn"
            :class="{ active: mode === 'preview' }"
            :aria-selected="mode === 'preview'"
            @click="mode = 'preview'"
          >在线预览</button>
          <button
            type="button"
            role="tab"
            class="seg-btn edit-mode"
            :class="{ active: mode === 'edit' }"
            :aria-selected="mode === 'edit'"
            @click="mode = 'edit'"
          >纸面编辑</button>
        </div>

        <span class="page-stat num">A4 竖版 · 预计 {{ sheetPageMeta.totalPages }} 页</span>
      </div>

      <div class="bar-right">
        <div class="zoom-group" aria-label="纸面缩放">
          <button
            v-for="z in [
              { val: 'fit', label: '自适应' },
              { val: 0.75, label: '75%' },
              { val: 0.9, label: '90%' },
              { val: 1, label: '100%' }
            ]"
            :key="String(z.val)"
            type="button"
            class="zoom-btn"
            :class="{ active: zoomMode === z.val }"
            @click="zoomMode = z.val"
          >{{ z.label }}</button>
          <span class="zoom-readout num">{{ scalePercent }}%</span>
        </div>

        <el-button
          size="small"
          :type="isEdit ? 'primary' : 'default'"
          :plain="!isEdit"
          :loading="saving"
          @click="emit('save')"
        >保存修改</el-button>

        <el-button size="small" type="primary" plain @click="emitPrintPdf">
          打印 / 导出 PDF
        </el-button>

        <el-dropdown @command="emitExportFormat">
          <el-button size="small" :loading="exporting">
            导出 <el-icon class="el-icon--right"><ArrowDown /></el-icon>
          </el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="doc">导出 Word (.doc)</el-dropdown-item>
              <el-dropdown-item command="md">导出 Markdown (.md)</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>
    </div>

    <!-- 快捷页码跳转条 -->
    <div class="jump-strip">
      <div class="jump-pills">
        <button
          v-for="(sh, idx) in activeSheets"
          :key="sh.key"
          type="button"
          class="jump-pill"
          @click="scrollToSheet(sh.key)"
        >
          <span class="jump-idx">P{{ idx + 1 }}</span>
          <span>{{ sh.short }}</span>
        </button>
      </div>
      <span class="jump-hint">
        {{ isEdit ? '当前为纸面编辑模式：直接点击正文、表格、金额即可调整，完成后点击「保存修改」' : '标准 A4（210×297mm）多页排布 · 切换「纸面编辑」可直接在纸上修改' }}
      </span>
    </div>

    <!-- A4 多页纸面画布 -->
    <div ref="deskRef" class="a4-desk" :class="{ 'is-editing': isEdit }">
      <!-- ==================== SHEET 1：封面、摘要与全景结构图 ==================== -->
      <div class="a4-sheet-slot" :style="slotStyle('cover')">
        <article
          :ref="bindSheetRef('cover')"
          class="a4-sheet"
          :class="{ 'internal-accent': isInternal }"
          :style="sheetTransformStyle"
        >
          <div
            v-for="y in pageBreakLines('cover')"
            :key="`brk-cover-${y}`"
            class="a4-break-guide"
            :style="{ top: `${y}px` }"
          ><span>A4 分页参考线</span></div>

          <div class="sheet-top-bar" :class="{ internal: isInternal }" />

          <div class="sheet-body cover-body">
            <header class="cover-eyebrow">
              <span class="edition-tag" :class="{ internal: isInternal }">
                {{ isInternal ? '内部交流版 · 技术规格与研发交付' : '客户交流版 · 项目解决方案与报价' }}
              </span>
              <span class="pmp-tag">PMP 项目管理体系规范</span>
              <span class="ver-tag num">V{{ form.version || 1 }}</span>
            </header>

            <div class="cover-title-wrap">
              <textarea
                v-if="isEdit"
                v-model="form.title"
                v-autosize
                rows="1"
                class="paper-textarea cover-title-input"
                placeholder="输入方案标题…"
              />
              <h1 v-else class="cover-title">{{ form.title || '定制数字化解决方案与报价' }}</h1>
            </div>

            <div class="cover-meta-grid">
              <div class="meta-cell">
                <span class="meta-k">客户名称</span>
                <strong class="meta-v">{{ clientName || '未指定客户' }}</strong>
              </div>
              <div class="meta-cell">
                <span class="meta-k">文档版本</span>
                <strong class="meta-v">{{ isInternal ? '内部交流版' : '客户交流版' }} · V{{ form.version || 1 }}</strong>
              </div>
              <div class="meta-cell">
                <span class="meta-k">当前状态</span>
                <strong class="meta-v">{{ statusText(form.status) }}</strong>
              </div>
              <div class="meta-cell">
                <span class="meta-k">编制日期</span>
                <strong class="meta-v num">{{ todayStr }}</strong>
              </div>
            </div>

            <div v-if="isInternal" class="internal-notice">
              内部交流版：包含详细技术架构、数据模型、算法规则、接口契约与 WBS 工作包分解，仅供内部技术评估与实施交付参考。
            </div>

            <!-- 核心报价概览 -->
            <div class="exec-kpi-grid">
              <div class="exec-kpi">
                <span class="ek-label">软件定制开发</span>
                <strong class="ek-val num">{{ currencySymbol }}{{ fmtMoney(totals.softwareSubtotal) }}</strong>
              </div>
              <div class="exec-kpi">
                <span class="ek-label">硬件设备集成</span>
                <strong class="ek-val num">{{ currencySymbol }}{{ fmtMoney(totals.hardwareSubtotal) }}</strong>
              </div>
              <div class="exec-kpi">
                <span class="ek-label">实施部署服务</span>
                <strong class="ek-val num">{{ currencySymbol }}{{ fmtMoney(totals.serviceSubtotal) }}</strong>
              </div>
              <div class="exec-kpi">
                <span class="ek-label">预估工作量</span>
                <strong class="ek-val num">{{ totals.totalDays || 0 }} 人日</strong>
              </div>
              <div class="exec-kpi primary">
                <span class="ek-label">最终含税报价</span>
                <strong class="ek-val num">{{ currencySymbol }}{{ fmtMoney(totals.totalAmount) }}</strong>
              </div>
            </div>

            <!-- 嵌入式纯矢量方案全景结构图 -->
            <section class="paper-block mindmap-section">
              <div class="block-head">
                <h2 class="paper-h2 compact">方案全景结构图</h2>
                <div class="inline-ops">
                  <button
                    v-if="isEdit && aiEnabled"
                    type="button"
                    class="paper-mini-btn"
                    :disabled="syncingMindmap"
                    @click="emit('regenerate-mindmap')"
                  >{{ syncingMindmap ? 'AI 生成中…' : 'AI 刷新结构图' }}</button>
                  <button
                    type="button"
                    class="paper-mini-btn"
                    @click="emit('open-mindmap')"
                  >全屏编辑导图 →</button>
                </div>
              </div>
              <div class="a4-mindmap-frame">
                <svg
                  :viewBox="`0 0 ${mindmapLayout.width} ${mindmapLayout.height}`"
                  class="a4-mindmap-svg"
                  role="img"
                  :aria-label="`${form.title || '方案'} 全景结构图`"
                >
                  <g fill="none" stroke-linecap="round">
                    <path
                      v-for="link in mindmapLayout.links"
                      :key="link.id"
                      :d="link.d"
                      :stroke="link.color"
                      :stroke-width="link.strokeWidth"
                    />
                  </g>
                  <g>
                    <template v-for="b in mindmapLayout.nodes" :key="b.id">
                      <text
                        v-for="(line, lIdx) in b.lines"
                        :key="`${b.id}-l-${lIdx}`"
                        :x="b.textX"
                        :y="nodeLineY(b, lIdx)"
                        :text-anchor="b.isRoot ? 'end' : 'start'"
                        dominant-baseline="central"
                        :font-size="b.fontSize"
                        :font-weight="b.fontWeight"
                        :fill="b.isRoot ? '#0f172a' : b.depth === 1 ? '#111827' : '#334155'"
                      >
                        <template v-if="parseLinePrefix(b, line, lIdx).prefix">
                          <tspan font-weight="600" fill="#111827">{{ parseLinePrefix(b, line, lIdx).prefix }}</tspan>
                          <tspan font-weight="400" fill="#334155">{{ parseLinePrefix(b, line, lIdx).body }}</tspan>
                        </template>
                        <template v-else>{{ line }}</template>
                      </text>
                      <circle
                        v-if="b.isRoot || b.hasChildren"
                        :cx="b.circleX"
                        :cy="b.y"
                        :r="mindmapLayout.circleRadius"
                        fill="#ffffff"
                        :stroke="b.color"
                        stroke-width="1.8"
                      />
                    </template>
                  </g>
                </svg>
              </div>
            </section>

            <!-- 方案目录导览 -->
            <section class="paper-block toc-block">
              <div class="toc-title">文档目录导览</div>
              <div class="toc-grid">
                <button type="button" class="toc-item" @click="scrollToSheet('context')">
                  <span class="toc-no">01</span><span>客户背景与行业背景</span>
                </button>
                <button type="button" class="toc-item" @click="scrollToSheet('context')">
                  <span class="toc-no">02</span><span>业务经营管理模型（现状与未来战略）</span>
                </button>
                <button type="button" class="toc-item" @click="scrollToSheet('context')">
                  <span class="toc-no">03</span><span>详细需求梳理与核心关键痛点 ☆</span>
                </button>
                <button type="button" class="toc-item" @click="scrollToSheet('solution')">
                  <span class="toc-no">04</span><span>分期建设规划、预算与经营产出</span>
                </button>
                <button type="button" class="toc-item" @click="scrollToSheet('solution')">
                  <span class="toc-no">05</span><span>详细方案说明（软件模块 / 硬件协同）</span>
                </button>
                <button v-if="isInternal" type="button" class="toc-item internal" @click="scrollToSheet('internal')">
                  <span class="toc-no">5B</span><span>内部交流版技术实现与开发规格</span>
                </button>
                <button type="button" class="toc-item" @click="scrollToSheet('commercial')">
                  <span class="toc-no">06</span><span>软硬件分列报价、PMP 排期与条款</span>
                </button>
              </div>
            </section>
          </div>

          <footer class="sheet-footer">
            <span>{{ clientName || '客户方案' }} · {{ form.title || '解决方案与报价' }}</span>
            <span class="num">{{ pageFooterText('cover') }}</span>
          </footer>
        </article>
      </div>

      <!-- ==================== SHEET 2：第一～三章（背景、模型、痛点） ==================== -->
      <div class="a4-sheet-slot" :style="slotStyle('context')">
        <article
          :ref="bindSheetRef('context')"
          class="a4-sheet"
          :class="{ 'internal-accent': isInternal }"
          :style="sheetTransformStyle"
        >
          <div
            v-for="y in pageBreakLines('context')"
            :key="`brk-context-${y}`"
            class="a4-break-guide"
            :style="{ top: `${y}px` }"
          ><span>A4 分页参考线</span></div>

          <header class="sheet-running-head">
            <span>{{ form.title || '项目解决方案与报价' }}</span>
            <span>{{ isInternal ? '内部交流版' : '客户交流版' }} · V{{ form.version || 1 }}</span>
          </header>

          <div class="sheet-body">
            <!-- 一、客户背景与行业背景 -->
            <section class="paper-block">
              <h2 class="paper-h2">一、客户背景与行业背景</h2>
              <div class="paper-two-col">
                <div class="prose-box">
                  <h3 class="paper-h3">1.1 行业背景与趋势</h3>
                  <textarea
                    v-if="isEdit"
                    v-model="sections.ch1_background.industryBackground"
                    v-autosize
                    rows="3"
                    class="paper-textarea"
                    placeholder="填写行业竞争格局、数字化升级趋势与共性痛点…"
                  />
                  <p v-else class="paper-p">{{ sections.ch1_background.industryBackground || '（待补充行业背景与趋势）' }}</p>
                </div>
                <div class="prose-box">
                  <h3 class="paper-h3">1.2 客户背景与现状</h3>
                  <textarea
                    v-if="isEdit"
                    v-model="sections.ch1_background.clientBackground"
                    v-autosize
                    rows="3"
                    class="paper-textarea"
                    placeholder="填写客户发展阶段、组织规模与项目启动契机…"
                  />
                  <p v-else class="paper-p">{{ sections.ch1_background.clientBackground || form.background || '（待补充客户背景与现状）' }}</p>
                </div>
              </div>
            </section>

            <!-- 二、业务经营管理模型 -->
            <section class="paper-block">
              <h2 class="paper-h2">二、业务经营管理模型（现状与未来规划战略）</h2>
              <div class="paper-two-col">
                <div class="prose-card">
                  <h3 class="paper-h3">2.1 现状业务经营管理模型</h3>
                  <textarea
                    v-if="isEdit"
                    v-model="sections.ch2_business_model.currentModel"
                    v-autosize
                    rows="3"
                    class="paper-textarea"
                    placeholder="客户当前核心业务流转与管理运行模式…"
                  />
                  <p v-else class="paper-p">{{ sections.ch2_business_model.currentModel || '（待补充）' }}</p>
                </div>
                <div class="prose-card">
                  <h3 class="paper-h3">2.2 未来规划与经营战略</h3>
                  <textarea
                    v-if="isEdit"
                    v-model="sections.ch2_business_model.futureStrategy"
                    v-autosize
                    rows="3"
                    class="paper-textarea"
                    placeholder="客户未来 1–3 年扩产、扩张或管理升级战略…"
                  />
                  <p v-else class="paper-p">{{ sections.ch2_business_model.futureStrategy || '（待补充）' }}</p>
                </div>
                <div class="prose-card">
                  <h3 class="paper-h3">2.3 匹配未来目标</h3>
                  <textarea
                    v-if="isEdit"
                    v-model="sections.ch2_business_model.targetAlignment"
                    v-autosize
                    rows="3"
                    class="paper-textarea"
                    placeholder="本方案如何支撑未来增长、避免重复建设…"
                  />
                  <p v-else class="paper-p">{{ sections.ch2_business_model.targetAlignment || '（待补充）' }}</p>
                </div>
                <div class="prose-card">
                  <h3 class="paper-h3">2.4 经营价值理解</h3>
                  <textarea
                    v-if="isEdit"
                    v-model="sections.ch2_business_model.valueUnderstanding"
                    v-autosize
                    rows="3"
                    class="paper-textarea"
                    placeholder="降本、增效、风控与经营抓手价值阐述…"
                  />
                  <p v-else class="paper-p">{{ sections.ch2_business_model.valueUnderstanding || '（待补充）' }}</p>
                </div>
              </div>
            </section>

            <!-- 三、详细需求梳理和痛点 -->
            <section class="paper-block">
              <div class="block-head">
                <h2 class="paper-h2">三、详细需求梳理和痛点 ☆（突出关键痛点）</h2>
                <button v-if="isEdit" type="button" class="paper-mini-btn primary" @click="addPainPoint">
                  + 新增关键痛点
                </button>
              </div>
              <textarea
                v-if="isEdit"
                v-model="sections.ch3_requirements.summary"
                v-autosize
                rows="2"
                class="paper-textarea mb-10"
                placeholder="本次调研梳理出的需求全景概述…"
              />
              <p v-else-if="sections.ch3_requirements.summary" class="paper-p mb-10">
                {{ sections.ch3_requirements.summary }}
              </p>

              <table v-if="sections.ch3_requirements.keyPainPoints.length || isEdit" class="paper-table">
                <thead>
                  <tr>
                    <th style="width: 34px" class="tc">#</th>
                    <th style="width: 132px">关键痛点</th>
                    <th>现状具体卡点</th>
                    <th style="width: 184px">经营影响 / 损耗</th>
                    <th style="width: 56px" class="tc">级别</th>
                    <th v-if="isEdit" style="width: 38px" class="tc">删</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="(kp, idx) in sections.ch3_requirements.keyPainPoints" :key="kp.id || idx">
                    <td class="tc num">{{ idx + 1 }}</td>
                    <td>
                      <textarea v-if="isEdit" v-model="kp.title" v-autosize rows="1" class="paper-textarea bold" placeholder="痛点标题" />
                      <strong v-else>{{ kp.title }}</strong>
                    </td>
                    <td>
                      <textarea v-if="isEdit" v-model="kp.problem" v-autosize rows="2" class="paper-textarea" placeholder="现状卡点" />
                      <div v-else class="pre-line">{{ kp.problem }}</div>
                    </td>
                    <td>
                      <textarea v-if="isEdit" v-model="kp.businessImpact" v-autosize rows="2" class="paper-textarea" placeholder="经营影响" />
                      <div v-else class="pre-line">{{ kp.businessImpact }}</div>
                    </td>
                    <td class="tc">
                      <select v-if="isEdit" v-model="kp.severity" class="paper-select">
                        <option value="HIGH">高</option>
                        <option value="MEDIUM">中</option>
                      </select>
                      <span v-else class="sev-pill" :class="(kp.severity || 'HIGH').toLowerCase()">
                        {{ kp.severity === 'MEDIUM' ? '中' : '高' }}
                      </span>
                    </td>
                    <td v-if="isEdit" class="tc">
                      <button type="button" class="row-del-btn" title="删除" @click="removePainPoint(idx)">×</button>
                    </td>
                  </tr>
                  <tr v-if="!sections.ch3_requirements.keyPainPoints.length">
                    <td :colspan="isEdit ? 6 : 5" class="paper-empty">暂无关键痛点条目，点击右上角「+ 新增关键痛点」添加</td>
                  </tr>
                </tbody>
              </table>
            </section>
          </div>

          <footer class="sheet-footer">
            <span>一～三章 · 背景分析、经营模型与核心痛点</span>
            <span class="num">{{ pageFooterText('context') }}</span>
          </footer>
        </article>
      </div>

      <!-- ==================== SHEET 3：第四～五章（规划与详细方案） ==================== -->
      <div class="a4-sheet-slot" :style="slotStyle('solution')">
        <article
          :ref="bindSheetRef('solution')"
          class="a4-sheet"
          :class="{ 'internal-accent': isInternal }"
          :style="sheetTransformStyle"
        >
          <div
            v-for="y in pageBreakLines('solution')"
            :key="`brk-solution-${y}`"
            class="a4-break-guide"
            :style="{ top: `${y}px` }"
          ><span>A4 分页参考线</span></div>

          <header class="sheet-running-head">
            <span>{{ form.title || '项目解决方案与报价' }}</span>
            <span>{{ isInternal ? '内部交流版' : '客户交流版' }} · V{{ form.version || 1 }}</span>
          </header>

          <div class="sheet-body">
            <!-- 四、建设规划 -->
            <section class="paper-block">
              <div class="block-head">
                <h2 class="paper-h2">四、建设规划（分期建设 · 预算概算 · 持续经营产出）</h2>
                <button v-if="isEdit" type="button" class="paper-mini-btn primary" @click="addRoadmapPhase">
                  + 新增建设期次
                </button>
              </div>
              <textarea
                v-if="isEdit"
                v-model="sections.ch4_roadmap.overallStrategy"
                v-autosize
                rows="2"
                class="paper-textarea mb-10"
                placeholder="遵循 PMP 渐进明细原则的分期建设总体策略…"
              />
              <p v-else-if="sections.ch4_roadmap.overallStrategy" class="paper-p mb-10">
                {{ sections.ch4_roadmap.overallStrategy }}
              </p>

              <table v-if="sections.ch4_roadmap.phases.length || isEdit" class="paper-table">
                <thead>
                  <tr>
                    <th style="width: 64px">期次</th>
                    <th style="width: 108px">建设主题</th>
                    <th>核心建设范围</th>
                    <th style="width: 82px">预算概算</th>
                    <th style="width: 64px">周期</th>
                    <th style="width: 162px">持续经营产出 / ROI</th>
                    <th v-if="isEdit" style="width: 36px" class="tc">删</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="(ph, idx) in sections.ch4_roadmap.phases" :key="ph.id || idx">
                    <td>
                      <input v-if="isEdit" v-model="ph.phase" class="paper-input bold" placeholder="第一期" />
                      <strong v-else>{{ ph.phase }}</strong>
                    </td>
                    <td>
                      <textarea v-if="isEdit" v-model="ph.name" v-autosize rows="1" class="paper-textarea" placeholder="主题" />
                      <div v-else>{{ ph.name }}</div>
                    </td>
                    <td>
                      <textarea v-if="isEdit" v-model="ph.scope" v-autosize rows="2" class="paper-textarea" placeholder="建设范围" />
                      <div v-else class="pre-line">{{ ph.scope }}</div>
                    </td>
                    <td>
                      <input v-if="isEdit" v-model="ph.budgetEstimate" class="paper-input" placeholder="如8-10万" />
                      <span v-else>{{ ph.budgetEstimate }}</span>
                    </td>
                    <td>
                      <input v-if="isEdit" v-model="ph.durationHint" class="paper-input" placeholder="如6周" />
                      <span v-else>{{ ph.durationHint }}</span>
                    </td>
                    <td>
                      <template v-if="isEdit">
                        <textarea v-model="ph.businessOutcome" v-autosize rows="2" class="paper-textarea" placeholder="经营产出" />
                        <input v-model="ph.kpiMetrics" class="paper-input sub-input" placeholder="量化 ROI 指标" />
                      </template>
                      <template v-else>
                        <div class="pre-line">{{ ph.businessOutcome }}</div>
                        <div v-if="ph.kpiMetrics" class="cell-sub">指标：{{ ph.kpiMetrics }}</div>
                      </template>
                    </td>
                    <td v-if="isEdit" class="tc">
                      <button type="button" class="row-del-btn" title="删除" @click="removeRoadmapPhase(idx)">×</button>
                    </td>
                  </tr>
                  <tr v-if="!sections.ch4_roadmap.phases.length">
                    <td :colspan="isEdit ? 7 : 6" class="paper-empty">暂无分期规划，点击右上角新增</td>
                  </tr>
                </tbody>
              </table>
            </section>

            <!-- 五、详细方案说明 -->
            <section class="paper-block">
              <h2 class="paper-h2">五、详细方案说明（开发规格说明书框架 · 软件 / 硬件）</h2>

              <div class="paper-two-col">
                <div class="prose-box">
                  <h3 class="paper-h3">5.1 软硬件总体架构思路</h3>
                  <textarea
                    v-if="isEdit"
                    v-model="sections.ch5_solution_client.overview"
                    v-autosize
                    rows="3"
                    class="paper-textarea"
                    placeholder="填写软硬件总体架构思路…"
                  />
                  <p v-else class="paper-p">{{ sections.ch5_solution_client.overview || '（待补充）' }}</p>
                </div>
                <div class="prose-box">
                  <h3 class="paper-h3">5.2 核心业务闭环流程</h3>
                  <textarea
                    v-if="isEdit"
                    v-model="sections.ch5_solution_client.businessFlow"
                    v-autosize
                    rows="3"
                    class="paper-textarea"
                    placeholder="填写核心业务闭环流程…"
                  />
                  <p v-else class="paper-p">{{ sections.ch5_solution_client.businessFlow || '（待补充）' }}</p>
                </div>
              </div>

              <div v-if="isEdit || sections.ch5_solution_client.softwareArchitecture" class="prose-box mt-4">
                <h3 class="paper-h3">软件分层与架构说明</h3>
                <textarea
                  v-if="isEdit"
                  v-model="sections.ch5_solution_client.softwareArchitecture"
                  v-autosize
                  rows="2"
                  class="paper-textarea"
                  placeholder="可选：补充软件分层结构、数据交互与扩展性说明…"
                />
                <p v-else class="paper-p">{{ sections.ch5_solution_client.softwareArchitecture }}</p>
              </div>

              <!-- 5.3 软件模块 -->
              <div class="sub-block">
                <div class="block-head">
                  <h3 class="paper-h3">5.3 软件功能模块规格框架</h3>
                  <button v-if="isEdit" type="button" class="paper-mini-btn" @click="addSoftwareModule">
                    + 新增软件模块
                  </button>
                </div>
                <table v-if="sections.ch5_solution_client.softwareModules.length || isEdit" class="paper-table">
                  <thead>
                    <tr>
                      <th style="width: 118px">软件模块</th>
                      <th style="width: 132px">对应痛点</th>
                      <th>核心功能与闭环能力</th>
                      <th style="width: 146px">交付边界</th>
                      <th v-if="isEdit" style="width: 36px" class="tc">删</th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr v-for="(m, idx) in sections.ch5_solution_client.softwareModules" :key="m.id || idx">
                      <td>
                        <textarea v-if="isEdit" v-model="m.moduleName" v-autosize rows="1" class="paper-textarea bold" placeholder="模块名" />
                        <strong v-else>{{ m.moduleName }}</strong>
                      </td>
                      <td>
                        <textarea v-if="isEdit" v-model="m.solvedPainPoint" v-autosize rows="2" class="paper-textarea" placeholder="对应痛点" />
                        <div v-else class="pre-line">{{ m.solvedPainPoint }}</div>
                      </td>
                      <td>
                        <textarea v-if="isEdit" v-model="m.capabilities" v-autosize rows="2" class="paper-textarea" placeholder="核心功能" />
                        <div v-else class="pre-line">{{ m.capabilities }}</div>
                      </td>
                      <td>
                        <textarea v-if="isEdit" v-model="m.boundary" v-autosize rows="2" class="paper-textarea" placeholder="交付边界" />
                        <div v-else class="pre-line">{{ m.boundary }}</div>
                      </td>
                      <td v-if="isEdit" class="tc">
                        <button type="button" class="row-del-btn" title="删除" @click="removeSoftwareModule(idx)">×</button>
                      </td>
                    </tr>
                    <tr v-if="!sections.ch5_solution_client.softwareModules.length">
                      <td :colspan="isEdit ? 5 : 4" class="paper-empty">暂无软件模块条目</td>
                    </tr>
                  </tbody>
                </table>
              </div>

              <!-- 5.4 硬件与外设 -->
              <div v-if="sections.ch5_solution_client.hardwarePlan.length || isEdit" class="sub-block">
                <div class="block-head">
                  <h3 class="paper-h3">5.4 硬件设备与现场外设方案</h3>
                  <button v-if="isEdit" type="button" class="paper-mini-btn" @click="addHardwareItem">
                    + 新增硬件设备
                  </button>
                </div>
                <table class="paper-table">
                  <thead>
                    <tr>
                      <th style="width: 118px">硬件/外设类型</th>
                      <th>应用场景与用途</th>
                      <th style="width: 150px">建议规格参考</th>
                      <th style="width: 146px">与软件协同方式</th>
                      <th v-if="isEdit" style="width: 36px" class="tc">删</th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr v-for="(h, idx) in sections.ch5_solution_client.hardwarePlan" :key="h.id || idx">
                      <td>
                        <textarea v-if="isEdit" v-model="h.deviceType" v-autosize rows="1" class="paper-textarea bold" placeholder="设备类型" />
                        <strong v-else>{{ h.deviceType }}</strong>
                      </td>
                      <td>
                        <textarea v-if="isEdit" v-model="h.purpose" v-autosize rows="2" class="paper-textarea" placeholder="用途与场景" />
                        <div v-else class="pre-line">{{ h.purpose }}</div>
                      </td>
                      <td>
                        <textarea v-if="isEdit" v-model="h.specHint" v-autosize rows="2" class="paper-textarea" placeholder="参考规格" />
                        <div v-else class="pre-line">{{ h.specHint }}</div>
                      </td>
                      <td>
                        <textarea v-if="isEdit" v-model="h.integrationMode" v-autosize rows="2" class="paper-textarea" placeholder="协同方式" />
                        <div v-else class="pre-line">{{ h.integrationMode }}</div>
                      </td>
                      <td v-if="isEdit" class="tc">
                        <button type="button" class="row-del-btn" title="删除" @click="removeHardwareItem(idx)">×</button>
                      </td>
                    </tr>
                    <tr v-if="!sections.ch5_solution_client.hardwarePlan.length">
                      <td :colspan="isEdit ? 5 : 4" class="paper-empty">纯软件项目可留空；涉及扫码枪 / PDA / 看板 / 工控采集时可新增</td>
                    </tr>
                  </tbody>
                </table>
              </div>

              <div class="paper-two-col mt-12">
                <div class="prose-box">
                  <h3 class="paper-h3">5.5 交付边界说明</h3>
                  <textarea
                    v-if="isEdit"
                    v-model="sections.ch5_solution_client.deliveryBoundary"
                    v-autosize
                    rows="2"
                    class="paper-textarea"
                    placeholder="明确本期纳入与不含范围…"
                  />
                  <p v-else class="paper-p">{{ sections.ch5_solution_client.deliveryBoundary || '（待补充）' }}</p>
                </div>
                <div class="prose-box">
                  <h3 class="paper-h3">5.6 PMP 项目治理保障</h3>
                  <textarea
                    v-if="isEdit"
                    v-model="sections.ch5_solution_client.pmpGovernance"
                    v-autosize
                    rows="2"
                    class="paper-textarea"
                    placeholder="范围/进度/质量/风险/变更管控机制…"
                  />
                  <p v-else class="paper-p">{{ sections.ch5_solution_client.pmpGovernance || '（待补充）' }}</p>
                </div>
              </div>
            </section>
          </div>

          <footer class="sheet-footer">
            <span>四～五章 · 分期建设规划与软硬件详细方案</span>
            <span class="num">{{ pageFooterText('solution') }}</span>
          </footer>
        </article>
      </div>

      <!-- ==================== SHEET 4（仅内部交流版）：技术实现与研发交付细则 ==================== -->
      <div v-if="isInternal" class="a4-sheet-slot" :style="slotStyle('internal')">
        <article
          :ref="bindSheetRef('internal')"
          class="a4-sheet internal-accent"
          :style="sheetTransformStyle"
        >
          <div
            v-for="y in pageBreakLines('internal')"
            :key="`brk-internal-${y}`"
            class="a4-break-guide"
            :style="{ top: `${y}px` }"
          ><span>A4 分页参考线</span></div>

          <header class="sheet-running-head internal">
            <span>{{ form.title || '项目解决方案与报价' }} · 内部交流版附篇</span>
            <span>技术架构与开发规格 · V{{ form.version || 1 }}</span>
          </header>

          <div class="sheet-body">
            <section class="paper-block">
              <div class="block-head">
                <h2 class="paper-h2 internal">五（附篇）、内部交流版技术实现与开发规格</h2>
                <button
                  v-if="aiEnabled"
                  type="button"
                  class="paper-mini-btn danger"
                  :disabled="syncingInternal"
                  @click="emit('regenerate-internal')"
                >
                  {{ syncingInternal ? 'AI 生成中…' : hasInternalContent ? 'AI 刷新内部技术规格' : 'AI 一键生成内部技术规格' }}
                </button>
              </div>

              <div v-if="!hasInternalContent && !isEdit" class="internal-empty-box">
                <p>当前方案尚未填写内部交流版技术规格，可点击右上角由 AI 自动补全，或切换到「纸面编辑」直接录入。</p>
              </div>

              <div v-else class="internal-spec-list">
                <div v-for="fld in INTERNAL_FIELDS" :key="fld.key" class="internal-spec-item">
                  <h3 class="paper-h3 internal">{{ fld.label }}</h3>
                  <textarea
                    v-if="isEdit"
                    v-model="sections.ch5_solution_internal[fld.key]"
                    v-autosize
                    rows="3"
                    class="paper-textarea"
                    :placeholder="fld.ph"
                  />
                  <p v-else class="paper-p">{{ sections.ch5_solution_internal[fld.key] || '（待补充）' }}</p>
                </div>
              </div>
            </section>
          </div>

          <footer class="sheet-footer">
            <span>内部交流版附篇 · 仅供内部研发与实施交付参考</span>
            <span class="num">{{ pageFooterText('internal') }}</span>
          </footer>
        </article>
      </div>

      <!-- ==================== FINAL SHEET：第六章（报价明细、PMP 排期、注意事项与签章） ==================== -->
      <div class="a4-sheet-slot" :style="slotStyle('commercial')">
        <article
          :ref="bindSheetRef('commercial')"
          class="a4-sheet"
          :class="{ 'internal-accent': isInternal }"
          :style="sheetTransformStyle"
        >
          <div
            v-for="y in pageBreakLines('commercial')"
            :key="`brk-commercial-${y}`"
            class="a4-break-guide"
            :style="{ top: `${y}px` }"
          ><span>A4 分页参考线</span></div>

          <header class="sheet-running-head">
            <span>{{ form.title || '项目解决方案与报价' }}</span>
            <span>{{ isInternal ? '内部交流版' : '客户交流版' }} · V{{ form.version || 1 }}</span>
          </header>

          <div class="sheet-body">
            <!-- 6.1 收费项与报价明细 -->
            <section class="paper-block">
              <div class="block-head">
                <h2 class="paper-h2">六、报价与实施时间安排 · 6.1 收费项明细</h2>
                <div v-if="isEdit" class="inline-ops">
                  <button type="button" class="paper-mini-btn primary" @click="addPricingItem('SOFTWARE')">+ 软件项</button>
                  <button type="button" class="paper-mini-btn" @click="addPricingItem('HARDWARE')">+ 硬件项</button>
                  <button type="button" class="paper-mini-btn" @click="addPricingItem('SERVICE')">+ 实施服务</button>
                </div>
              </div>

              <table class="paper-table quote-paper-table">
                <thead>
                  <tr>
                    <th style="width: 28px" class="tc">#</th>
                    <th style="width: 96px">费用大类</th>
                    <th style="width: 122px">对应问题点</th>
                    <th>收费项与可验收交付物</th>
                    <th style="width: 78px" class="tr">数量/单位</th>
                    <th style="width: 76px" class="tr">单价({{ currencySymbol }})</th>
                    <th style="width: 96px" class="tr">报价({{ currencySymbol }})</th>
                    <th v-if="isEdit" style="width: 44px" class="tc">操作</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="(it, idx) in pricingItems" :key="it.id || idx">
                    <td class="tc num">{{ idx + 1 }}</td>
                    <td>
                      <template v-if="isEdit">
                        <select v-model="it.costType" class="paper-select">
                          <option v-for="ct in COST_TYPES" :key="ct.value" :value="ct.value">{{ ct.label }}</option>
                        </select>
                        <input v-model="it.category" class="paper-input sub-input" placeholder="模块分类" />
                      </template>
                      <template v-else>
                        <span class="paper-badge" :class="costTypeClass(it.costType)">{{ costTypeLabel(it.costType) }}</span>
                        <div v-if="it.category" class="cell-sub">{{ it.category }}</div>
                      </template>
                    </td>
                    <td>
                      <textarea v-if="isEdit" v-model="it.problemPoint" v-autosize rows="2" class="paper-textarea" placeholder="对应问题点" />
                      <div v-else class="pre-line">{{ it.problemPoint }}</div>
                    </td>
                    <td>
                      <template v-if="isEdit">
                        <input v-model="it.itemName" class="paper-input bold" placeholder="收费项名称" />
                        <textarea v-model="it.deliverables" v-autosize rows="2" class="paper-textarea sub-input" placeholder="具体交付物" />
                        <input v-model="it.remark" class="paper-input sub-input" placeholder="计价说明（可选）" />
                      </template>
                      <template v-else>
                        <strong>{{ it.itemName }}</strong>
                        <div v-if="it.deliverables" class="cell-sub pre-line">{{ it.deliverables }}</div>
                        <div v-if="it.remark" class="cell-sub">说明：{{ it.remark }}</div>
                      </template>
                    </td>
                    <td class="tr num">
                      <template v-if="isEdit">
                        <input v-model.number="it.quantity" type="number" min="0" step="0.5" class="paper-input tr num" />
                        <select v-model="it.unit" class="paper-select sub-input">
                          <option v-for="u in UNIT_OPTS" :key="u" :value="u">{{ u }}</option>
                        </select>
                      </template>
                      <template v-else>{{ it.quantity }} {{ it.unit || '人日' }}</template>
                    </td>
                    <td class="tr num">
                      <input
                        v-if="isEdit"
                        v-model.number="it.unitPrice"
                        type="number"
                        min="0"
                        step="100"
                        class="paper-input tr num"
                      />
                      <span v-else>{{ fmtMoney(it.unitPrice) }}</span>
                    </td>
                    <td class="tr num">
                      <div class="price-strong">{{ fmtMoney(calcItemFinal(it)) }}</div>
                      <div v-if="calcItemFinal(it) !== calcItemList(it)" class="price-orig">
                        原 {{ fmtMoney(calcItemList(it)) }}
                      </div>
                      <div v-if="isEdit" class="price-adj-box">
                        <button type="button" class="adj-toggle" @click="toggleItemOverride(it)">
                          {{ it.manualOverride ? '手调价' : '按折扣%' }}
                        </button>
                        <input
                          v-if="it.manualOverride"
                          v-model.number="it.adjustedAmount"
                          type="number"
                          min="0"
                          step="100"
                          class="paper-input tr num tiny-num"
                        />
                        <input
                          v-else
                          v-model.number="it.discountRate"
                          type="number"
                          min="0"
                          max="200"
                          step="5"
                          class="paper-input tr num tiny-num"
                        />
                      </div>
                      <div v-else-if="it.manualOverride" class="cell-sub">已调价</div>
                    </td>
                    <td v-if="isEdit" class="tc">
                      <div class="mini-stack">
                        <button type="button" class="row-move-btn" :disabled="idx === 0" title="上移" @click="movePricingItem(idx, -1)">↑</button>
                        <button type="button" class="row-move-btn" :disabled="idx === pricingItems.length - 1" title="下移" @click="movePricingItem(idx, 1)">↓</button>
                        <button type="button" class="row-del-btn" title="删除" @click="removePricingItem(idx)">×</button>
                      </div>
                    </td>
                  </tr>
                  <tr v-if="!pricingItems.length">
                    <td :colspan="isEdit ? 8 : 7" class="paper-empty">暂无收费项</td>
                  </tr>
                </tbody>
              </table>

              <!-- 汇总与付款条款 -->
              <div class="commercial-summary">
                <div class="payment-box">
                  <div class="pay-label">付款节奏建议</div>
                  <textarea
                    v-if="isEdit"
                    v-model="form.paymentTerms"
                    v-autosize
                    rows="2"
                    class="paper-textarea"
                    placeholder="如：合同签订付 30%，试运行上线付 40%，终验合格付 30%。"
                  />
                  <p v-else class="paper-p">{{ form.paymentTerms || '合同签订付 30%，试运行上线付 40%，终验合格付 30%。' }}</p>
                </div>

                <table class="totals-table">
                  <tbody>
                    <tr>
                      <td>软件定制开发小计</td>
                      <td class="tr num">{{ currencySymbol }}{{ fmtMoney(totals.softwareSubtotal) }}</td>
                    </tr>
                    <tr>
                      <td>硬件设备集成小计</td>
                      <td class="tr num">{{ currencySymbol }}{{ fmtMoney(totals.hardwareSubtotal) }}</td>
                    </tr>
                    <tr>
                      <td>实施部署服务小计</td>
                      <td class="tr num">{{ currencySymbol }}{{ fmtMoney(totals.serviceSubtotal) }}</td>
                    </tr>
                    <tr>
                      <td><strong>税前合计</strong></td>
                      <td class="tr num"><strong>{{ currencySymbol }}{{ fmtMoney(totals.subtotalAmount) }}</strong></td>
                    </tr>
                    <tr v-if="isEdit || totals.discountAmount > 0">
                      <td>整单优惠</td>
                      <td class="tr num">
                        <template v-if="isEdit">
                          <input
                            v-model.number="form.discountAmount"
                            type="number"
                            min="0"
                            :max="totals.subtotalAmount"
                            step="500"
                            class="paper-input tr num inline-total-input"
                          />
                        </template>
                        <template v-else>-{{ currencySymbol }}{{ fmtMoney(totals.discountAmount) }}</template>
                      </td>
                    </tr>
                    <tr v-if="isEdit || totals.taxRate > 0">
                      <td>
                        <span>税费（{{ totals.taxRate }}%）</span>
                        <div v-if="isEdit" class="tax-inline-chips">
                          <button
                            v-for="r in TAX_PRESETS"
                            :key="r"
                            type="button"
                            class="tax-mini-chip"
                            :class="{ active: Number(form.taxRate) === r }"
                            @click="form.taxRate = r"
                          >{{ r }}%</button>
                        </div>
                      </td>
                      <td class="tr num">{{ currencySymbol }}{{ fmtMoney(totals.taxAmount) }}</td>
                    </tr>
                    <tr class="grand-row">
                      <td>最终含税总报价</td>
                      <td class="tr num">{{ currencySymbol }}{{ fmtMoney(totals.totalAmount) }}</td>
                    </tr>
                  </tbody>
                </table>
              </div>
            </section>

            <!-- 6.2 PMP 具体实施时间安排表 -->
            <section class="paper-block">
              <div class="block-head">
                <h3 class="paper-h3">6.2 具体实施时间安排表（PMP 里程碑 · 共 {{ totalScheduleDays }} 天）</h3>
                <button v-if="isEdit" type="button" class="paper-mini-btn" @click="addScheduleRow">
                  + 新增实施阶段
                </button>
              </div>

              <div v-if="schedule.length && totalScheduleDays > 0" class="paper-gantt">
                <div
                  v-for="(s, idx) in schedule"
                  :key="s.id || idx"
                  class="gantt-piece"
                  :style="{
                    flexGrow: Math.max(1, Number(s.durationDays || 1)),
                    backgroundColor: PHASE_COLORS[idx % PHASE_COLORS.length]
                  }"
                  :title="`${s.phase} ${s.name}（${s.durationDays || 0}天）`"
                >{{ s.phase }} · {{ s.durationDays || 0 }}天</div>
              </div>

              <table v-if="schedule.length || isEdit" class="paper-table">
                <thead>
                  <tr>
                    <th style="width: 64px">阶段</th>
                    <th style="width: 118px">任务名称</th>
                    <th style="width: 78px">时间周期</th>
                    <th style="width: 52px" class="tr">工期</th>
                    <th>核心交付物</th>
                    <th style="width: 62px">责任方</th>
                    <th style="width: 102px">前置依赖</th>
                    <th v-if="isEdit" style="width: 34px" class="tc">删</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="(s, idx) in schedule" :key="s.id || idx">
                    <td>
                      <input v-if="isEdit" v-model="s.phase" class="paper-input bold" />
                      <strong v-else>{{ s.phase }}</strong>
                    </td>
                    <td>
                      <textarea v-if="isEdit" v-model="s.name" v-autosize rows="1" class="paper-textarea" />
                      <div v-else>{{ s.name }}</div>
                    </td>
                    <td>
                      <input v-if="isEdit" v-model="s.period" class="paper-input" />
                      <span v-else>{{ s.period }}</span>
                    </td>
                    <td class="tr num">
                      <input v-if="isEdit" v-model.number="s.durationDays" type="number" min="0" max="365" class="paper-input tr num" />
                      <span v-else>{{ s.durationDays ?? 0 }}天</span>
                    </td>
                    <td>
                      <textarea v-if="isEdit" v-model="s.deliverables" v-autosize rows="2" class="paper-textarea" />
                      <div v-else class="pre-line">{{ s.deliverables }}</div>
                    </td>
                    <td>
                      <input v-if="isEdit" v-model="s.owner" class="paper-input" />
                      <span v-else>{{ s.owner }}</span>
                    </td>
                    <td>
                      <textarea v-if="isEdit" v-model="s.dependency" v-autosize rows="2" class="paper-textarea" />
                      <div v-else class="pre-line">{{ s.dependency }}</div>
                    </td>
                    <td v-if="isEdit" class="tc">
                      <button type="button" class="row-del-btn" title="删除" @click="removeScheduleRow(idx)">×</button>
                    </td>
                  </tr>
                  <tr v-if="!schedule.length">
                    <td :colspan="isEdit ? 8 : 7" class="paper-empty">暂无实施排期</td>
                  </tr>
                </tbody>
              </table>
            </section>

            <!-- 6.3 补充注意事项 -->
            <section v-if="notes.length || isEdit" class="paper-block">
              <div class="block-head">
                <h3 class="paper-h3">6.3 补充注意事项</h3>
                <button v-if="isEdit" type="button" class="paper-mini-btn" @click="addNoteRow">
                  + 新增注意事项
                </button>
              </div>
              <div class="paper-notes">
                <div v-for="(n, idx) in notes" :key="n.id || idx" class="paper-note-card">
                  <div class="pnote-head">
                    <template v-if="isEdit">
                      <select v-model="n.category" class="paper-select note-cat-sel">
                        <option v-for="c in NOTE_CATS" :key="c" :value="c">{{ c }}</option>
                      </select>
                      <input v-model="n.title" class="paper-input bold" style="flex: 1" placeholder="事项标题" />
                      <button type="button" class="row-del-btn" title="删除" @click="removeNoteRow(idx)">×</button>
                    </template>
                    <template v-else>
                      <span v-if="n.category" class="paper-badge badge-sw">{{ n.category }}</span>
                      <strong>{{ n.title }}</strong>
                    </template>
                  </div>
                  <textarea
                    v-if="isEdit"
                    v-model="n.content"
                    v-autosize
                    rows="2"
                    class="paper-textarea mt-4"
                    placeholder="条款详细说明…"
                  />
                  <div v-else class="pnote-body pre-line">{{ n.content }}</div>
                </div>
              </div>
            </section>

            <!-- 双方签章区 -->
            <section class="sign-grid">
              <div class="sign-card">
                <div class="sign-title">客户方确认签字 / 盖章</div>
                <div class="sign-line">代表签字：______________________</div>
                <div class="sign-line">确认日期：______ 年 ____ 月 ____ 日</div>
              </div>
              <div class="sign-card">
                <div class="sign-title">实施方确认签字 / 盖章</div>
                <div class="sign-line">代表签字：______________________</div>
                <div class="sign-line">确认日期：______ 年 ____ 月 ____ 日</div>
              </div>
            </section>
          </div>

          <footer class="sheet-footer">
            <span>第六章 · 报价明细、实施排期与确认条款</span>
            <span class="num">{{ pageFooterText('commercial') }}</span>
          </footer>
        </article>
      </div>
    </div>
  </div>
</template>

<style scoped>
.a4-studio {
  display: flex;
  flex-direction: column;
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  overflow: hidden;
  background: #eef1f6;
}

/* 顶部工具栏 */
.studio-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 10px 14px;
  background: #ffffff;
  border-bottom: 1px solid var(--ant-border-secondary);
}
.bar-left,
.bar-right {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.seg-group {
  display: inline-flex;
  background: #f3f4f6;
  border-radius: 7px;
  padding: 2px;
  gap: 2px;
}
.seg-btn {
  border: 0;
  background: transparent;
  padding: 5px 12px;
  border-radius: 5px;
  font-size: 12.5px;
  font-weight: 500;
  color: var(--ant-text-secondary);
  cursor: pointer;
  white-space: nowrap;
  transition: background 0.12s ease, color 0.12s ease, box-shadow 0.12s ease;
}
.seg-btn:hover { color: var(--ant-text); }
.seg-btn.active {
  background: #ffffff;
  color: var(--ant-primary-active);
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.08);
}
.seg-btn.internal.active {
  color: #a8071a;
  background: #fff2f0;
}
.seg-btn.edit-mode.active {
  background: #1677ff;
  color: #ffffff;
}

.page-stat {
  font-size: 12px;
  color: var(--ant-text-tertiary);
  white-space: nowrap;
}

.zoom-group {
  display: inline-flex;
  align-items: center;
  background: #f8fafc;
  border: 1px solid var(--ant-border-secondary);
  border-radius: 6px;
  padding: 2px 4px;
  gap: 2px;
}
.zoom-btn {
  border: 0;
  background: transparent;
  padding: 3px 7px;
  border-radius: 4px;
  font-size: 11.5px;
  color: var(--ant-text-secondary);
  cursor: pointer;
}
.zoom-btn:hover { color: var(--ant-text); }
.zoom-btn.active {
  background: #ffffff;
  color: var(--ant-primary-active);
  font-weight: 600;
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.06);
}
.zoom-readout {
  font-size: 11px;
  color: var(--ant-text-tertiary);
  padding: 0 5px 0 4px;
  border-left: 1px solid var(--ant-border-secondary);
}

/* 页码跳转条 */
.jump-strip {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 8px 14px;
  background: #f8fafc;
  border-bottom: 1px solid #e2e8f0;
}
.jump-pills {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.jump-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  border: 1px solid #dbe2ea;
  background: #ffffff;
  color: #334155;
  border-radius: 999px;
  padding: 3px 10px 3px 5px;
  font-size: 12px;
  cursor: pointer;
  transition: border-color 0.12s ease, color 0.12s ease;
}
.jump-pill:hover {
  border-color: var(--ant-primary);
  color: var(--ant-primary-active);
}
.jump-idx {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 22px;
  height: 18px;
  padding: 0 5px;
  border-radius: 999px;
  background: #eef4ff;
  color: #1d4ed8;
  font-size: 10.5px;
  font-weight: 700;
}
.jump-hint {
  font-size: 11.5px;
  color: #64748b;
}

/* A4 纸面桌面背景 */
.a4-desk {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 22px;
  padding: 24px 20px 36px;
  overflow-x: auto;
  background: #eef1f6;
}
.a4-sheet-slot {
  position: relative;
  flex: 0 0 auto;
}
.a4-sheet {
  position: relative;
  width: 794px;
  min-height: 1123px;
  background: #ffffff;
  color: #1f2937;
  border: 1px solid #d5dce4;
  border-radius: 3px;
  box-shadow: 0 6px 24px rgba(15, 23, 42, 0.08), 0 1px 3px rgba(15, 23, 42, 0.05);
  transform-origin: top left;
  display: flex;
  flex-direction: column;
  font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", "Hiragino Sans GB", "Microsoft YaHei", sans-serif;
  font-size: 12.5px;
  line-height: 1.65;
}

/* 超出一页 A4 时的分页参考虚线 */
.a4-break-guide {
  position: absolute;
  left: 0;
  right: 0;
  height: 0;
  border-top: 1.5px dashed rgba(22, 119, 255, 0.34);
  pointer-events: none;
  z-index: 4;
}
.a4-break-guide span {
  position: absolute;
  right: 12px;
  top: -10px;
  background: #eef4ff;
  color: #2563eb;
  font-size: 10px;
  padding: 1px 6px;
  border-radius: 999px;
}

/* 顶部装饰条与页眉页脚 */
.sheet-top-bar {
  height: 7px;
  background: linear-gradient(90deg, #0f2942 0%, #1677ff 100%);
  border-radius: 2px 2px 0 0;
  flex: 0 0 auto;
}
.sheet-top-bar.internal {
  background: linear-gradient(90deg, #7f1d1d 0%, #cf1322 100%);
}

.sheet-running-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 18px 50px 10px;
  border-bottom: 1px solid #e5e7eb;
  font-size: 11px;
  color: #64748b;
  flex: 0 0 auto;
}
.sheet-running-head.internal {
  color: #991b1b;
  border-bottom-color: #fecaca;
}

.sheet-body {
  flex: 1 1 auto;
  padding: 24px 50px 26px;
  display: flex;
  flex-direction: column;
  gap: 18px;
}
.cover-body {
  padding-top: 34px;
}

.sheet-footer {
  flex: 0 0 auto;
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 12px 50px 18px;
  border-top: 1px solid #eef2f6;
  font-size: 11px;
  color: #94a3b8;
}

/* 封面排版 */
.cover-eyebrow {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.edition-tag {
  display: inline-flex;
  align-items: center;
  padding: 2px 10px;
  border-radius: 999px;
  font-size: 11.5px;
  font-weight: 600;
  background: #e6f4ff;
  color: #0958d9;
}
.edition-tag.internal {
  background: #fff2f0;
  color: #a8071a;
}
.pmp-tag {
  display: inline-flex;
  align-items: center;
  padding: 2px 9px;
  border-radius: 999px;
  font-size: 11px;
  background: #f1f5f9;
  color: #475569;
}
.ver-tag {
  margin-left: auto;
  font-size: 12px;
  font-weight: 600;
  color: #64748b;
}

.cover-title-wrap {
  border-bottom: 2px solid #0f2942;
  padding-bottom: 14px;
}
.internal-accent .cover-title-wrap {
  border-bottom-color: #991b1b;
}
.cover-title {
  margin: 0;
  font-size: 24px;
  line-height: 1.35;
  font-weight: 700;
  color: #0f172a;
  letter-spacing: -0.01em;
}
.cover-title-input {
  font-size: 23px !important;
  font-weight: 700 !important;
  color: #0f172a !important;
  line-height: 1.35 !important;
}

.cover-meta-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 6px;
  padding: 11px 14px;
}
.meta-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.meta-k { font-size: 11px; color: #64748b; }
.meta-v { font-size: 12.5px; color: #0f172a; font-weight: 600; }

.internal-notice {
  background: #fff2f0;
  border: 1px solid #ffccc7;
  color: #a8071a;
  border-radius: 6px;
  padding: 9px 12px;
  font-size: 12px;
  font-weight: 500;
}

.exec-kpi-grid {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 8px;
}
.exec-kpi {
  border: 1px solid #e2e8f0;
  border-radius: 6px;
  padding: 10px 10px;
  background: #ffffff;
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.exec-kpi.primary {
  background: #eff6ff;
  border-color: #93c5fd;
}
.ek-label { font-size: 10.5px; color: #64748b; }
.ek-val { font-size: 14px; font-weight: 700; color: #0f172a; }
.exec-kpi.primary .ek-val { color: #1d4ed8; font-size: 15px; }

/* 嵌入式结构图 */
.a4-mindmap-frame {
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  padding: 10px 8px;
  background: #ffffff;
  overflow: hidden;
}
.a4-mindmap-svg {
  display: block;
  width: 100%;
  height: auto;
  max-height: 410px;
}

/* 封面目录 */
.toc-block {
  margin-top: auto;
  padding-top: 12px;
  border-top: 1px solid #e2e8f0;
}
.toc-title {
  font-size: 11.5px;
  font-weight: 700;
  color: #475569;
  letter-spacing: 0.04em;
  margin-bottom: 8px;
}
.toc-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 6px 14px;
}
.toc-item {
  display: flex;
  align-items: center;
  gap: 8px;
  border: 0;
  background: #f8fafc;
  border-radius: 5px;
  padding: 6px 9px;
  font-size: 12px;
  color: #334155;
  text-align: left;
  cursor: pointer;
  transition: background 0.12s ease, color 0.12s ease;
}
.toc-item:hover { background: #eff6ff; color: #1d4ed8; }
.toc-item.internal { background: #fff2f0; color: #a8071a; }
.toc-no {
  font-size: 10.5px;
  font-weight: 700;
  color: #1d4ed8;
  font-variant-numeric: tabular-nums;
}
.toc-item.internal .toc-no { color: #cf1322; }

/* 章节排版 */
.paper-block { display: flex; flex-direction: column; gap: 8px; }
.sub-block { display: flex; flex-direction: column; gap: 6px; margin-top: 6px; }
.block-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.inline-ops { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }

.paper-h2 {
  margin: 0;
  font-size: 14.5px;
  font-weight: 700;
  color: #0f2942;
  border-left: 3.5px solid #1677ff;
  padding-left: 9px;
  line-height: 1.35;
}
.paper-h2.compact { font-size: 13.5px; }
.paper-h2.internal {
  color: #8c1d18;
  border-left-color: #cf1322;
}
.paper-h3 {
  margin: 0 0 4px;
  font-size: 12.5px;
  font-weight: 600;
  color: #1e293b;
}
.paper-h3.internal { color: #991b1b; }

.paper-p {
  margin: 0;
  color: #334155;
  white-space: pre-line;
  word-break: break-word;
}
.pre-line { white-space: pre-line; word-break: break-word; }

.paper-two-col {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px 16px;
}
.prose-card {
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 6px;
  padding: 10px 12px;
}
.prose-box {
  display: flex;
  flex-direction: column;
}

/* 纸面表格 */
.paper-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 11.5px;
  line-height: 1.5;
  table-layout: fixed;
}
.paper-table th {
  background: #0f2942;
  color: #ffffff;
  font-weight: 600;
  text-align: left;
  padding: 6px 7px;
  border: 1px solid #0f2942;
}
.paper-table td {
  padding: 6px 7px;
  border: 1px solid #e2e8f0;
  vertical-align: top;
  word-break: break-word;
}
.paper-table tbody tr:nth-child(even) td {
  background: #fafbfc;
}
.paper-empty {
  text-align: center;
  color: #94a3b8;
  padding: 16px !important;
}
.cell-sub {
  font-size: 10.5px;
  color: #64748b;
  margin-top: 3px;
}

.tc { text-align: center !important; }
.tr { text-align: right !important; }
.num { font-variant-numeric: tabular-nums; }
.mb-10 { margin-bottom: 6px; }
.mt-4 { margin-top: 4px; }
.mt-12 { margin-top: 10px; }

.paper-badge {
  display: inline-block;
  border-radius: 4px;
  padding: 0 5px;
  font-size: 10px;
  line-height: 17px;
  font-weight: 600;
  white-space: nowrap;
}
.badge-sw { background: #e6f4ff; color: #0958d9; border: 1px solid #91caff; }
.badge-hw { background: #fff7e6; color: #ad4e00; border: 1px solid #ffd591; }
.badge-svc { background: #f6ffed; color: #237804; border: 1px solid #b7eb8f; }

.sev-pill {
  display: inline-block;
  padding: 0 6px;
  border-radius: 4px;
  font-size: 10.5px;
  font-weight: 600;
  line-height: 18px;
}
.sev-pill.high { background: #fff2f0; color: #cf1322; border: 1px solid #ffa39e; }
.sev-pill.medium { background: #fffbe6; color: #ad6800; border: 1px solid #ffe58f; }

/* 纸面内联输入控件（纸面编辑模式） */
.paper-textarea,
.paper-input,
.paper-select {
  width: 100%;
  font: inherit;
  color: #0f172a;
  background: rgba(239, 246, 255, 0.45);
  border: 1px dashed rgba(22, 119, 255, 0.35);
  border-radius: 4px;
  padding: 3px 6px;
  outline: none;
  transition: border-color 0.12s ease, background 0.12s ease;
}
.paper-textarea {
  resize: none;
  overflow: hidden;
  field-sizing: content;
  display: block;
}
.paper-textarea:hover,
.paper-input:hover,
.paper-select:hover {
  border-color: rgba(22, 119, 255, 0.65);
  background: rgba(239, 246, 255, 0.72);
}
.paper-textarea:focus,
.paper-input:focus,
.paper-select:focus {
  border: 1px solid #1677ff;
  background: #ffffff;
  box-shadow: 0 0 0 2px rgba(22, 119, 255, 0.12);
}
.paper-textarea.bold,
.paper-input.bold { font-weight: 600; }
.sub-input { margin-top: 4px; font-size: 11px; }
.tiny-num { width: 72px; margin-left: auto; margin-top: 3px; }
.inline-total-input { width: 96px; }
.note-cat-sel { width: 106px; flex: 0 0 auto; }

.paper-mini-btn {
  border: 1px solid #cbd5e1;
  background: #ffffff;
  color: #334155;
  border-radius: 5px;
  padding: 2px 9px;
  font-size: 11.5px;
  line-height: 20px;
  cursor: pointer;
  white-space: nowrap;
}
.paper-mini-btn:hover:not(:disabled) { border-color: #1677ff; color: #1677ff; }
.paper-mini-btn.primary { border-color: #93c5fd; background: #eff6ff; color: #1d4ed8; }
.paper-mini-btn.danger { border-color: #ffa39e; background: #fff2f0; color: #cf1322; }
.paper-mini-btn:disabled { opacity: 0.5; cursor: not-allowed; }

.row-del-btn,
.row-move-btn {
  border: 1px solid #e2e8f0;
  background: #ffffff;
  color: #64748b;
  border-radius: 4px;
  width: 22px;
  height: 20px;
  line-height: 18px;
  padding: 0;
  font-size: 12px;
  cursor: pointer;
}
.row-del-btn:hover { border-color: #ef4444; color: #ef4444; background: #fff2f0; }
.row-move-btn:hover:not(:disabled) { border-color: #1677ff; color: #1677ff; }
.row-move-btn:disabled { opacity: 0.35; cursor: not-allowed; }
.mini-stack { display: flex; flex-direction: column; align-items: center; gap: 3px; }

.price-strong { font-weight: 700; color: #0f172a; }
.price-orig { font-size: 10px; color: #94a3b8; text-decoration: line-through; }
.price-adj-box {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  margin-top: 4px;
}
.adj-toggle {
  border: 0;
  background: #eef4ff;
  color: #1d4ed8;
  border-radius: 3px;
  padding: 1px 5px;
  font-size: 10px;
  cursor: pointer;
}

/* 汇总与付款 */
.commercial-summary {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 290px;
  gap: 18px;
  align-items: start;
  margin-top: 6px;
}
.payment-box {
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 6px;
  padding: 10px 12px;
}
.pay-label {
  font-size: 11.5px;
  font-weight: 600;
  color: #475569;
  margin-bottom: 4px;
}
.totals-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 11.5px;
}
.totals-table td {
  padding: 4px 6px;
  border-bottom: 1px solid #eef2f6;
  color: #334155;
}
.totals-table tr.grand-row td {
  padding-top: 8px;
  border-top: 2px solid #0f2942;
  border-bottom: 0;
  font-size: 13.5px;
  font-weight: 700;
  color: #1d4ed8;
}
.tax-inline-chips {
  display: flex;
  gap: 3px;
  margin-top: 3px;
}
.tax-mini-chip {
  border: 1px solid #cbd5e1;
  background: #ffffff;
  color: #475569;
  border-radius: 3px;
  padding: 0 4px;
  font-size: 10px;
  line-height: 16px;
  cursor: pointer;
}
.tax-mini-chip.active {
  background: #1677ff;
  border-color: #1677ff;
  color: #ffffff;
}

/* 甘特条 */
.paper-gantt {
  display: flex;
  gap: 3px;
  border-radius: 5px;
  overflow: hidden;
  margin-bottom: 4px;
}
.gantt-piece {
  min-width: 54px;
  padding: 4px 7px;
  color: #ffffff;
  font-size: 10.5px;
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

/* 注意事项 */
.paper-notes {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.paper-note-card {
  border: 1px solid #e2e8f0;
  border-radius: 6px;
  padding: 8px 10px;
  background: #fcfcfd;
}
.pnote-head {
  display: flex;
  align-items: center;
  gap: 7px;
}
.pnote-body {
  margin-top: 3px;
  font-size: 11.5px;
  color: #475569;
}

/* 内部规格 */
.internal-empty-box {
  border: 1px dashed #ffa39e;
  background: #fff2f0;
  border-radius: 6px;
  padding: 24px 18px;
  text-align: center;
  color: #a8071a;
}
.internal-spec-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.internal-spec-item {
  border: 1px solid #f1f5f9;
  background: #fcfcfd;
  border-radius: 6px;
  padding: 10px 12px;
}

/* 签章区 */
.sign-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
  margin-top: auto;
  padding-top: 12px;
}
.sign-card {
  border: 1px solid #cbd5e1;
  border-radius: 6px;
  padding: 12px 14px;
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.sign-title { font-size: 12px; font-weight: 700; color: #0f172a; }
.sign-line { font-size: 11.5px; color: #64748b; }
</style>
