<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  buildStandaloneSvg,
  collectBranchIds,
  countTreeNodes,
  layoutMindmapTree,
  parseMindmapMarkdown,
  renderMindmapPngBlob,
  splitLabelPrefix
} from '@/utils/mindmap'
import { saveBlob, saveMarkdown } from '@/utils/download'

const props = defineProps({
  modelValue: { type: String, default: '' },
  fallbackMarkdown: { type: String, default: '' },
  proposalTitle: { type: String, default: '方案全景结构图' },
  compact: { type: Boolean, default: false },
  regenerating: { type: Boolean, default: false },
  saving: { type: Boolean, default: false },
  aiEnabled: { type: Boolean, default: true }
})

const emit = defineEmits(['update:modelValue', 'regenerate', 'save', 'open-full'])

// 视图模式：preview（预览）| code（代码）
const activeTab = ref('preview')
const fullscreenOpen = ref(false)
const collapsedIds = ref(new Set())
const statusMessage = ref('')
const toolbarRef = ref(null)

// 画布平移与缩放状态
const stageRef = ref(null)
const scale = ref(1)
const tx = ref(0)
const ty = ref(0)
const dragging = ref(false)
let dragStart = { x: 0, y: 0, tx: 0, ty: 0 }
let resizeObserver = null

const isUsingFallback = computed(() => !props.modelValue?.trim())
const effectiveMarkdown = computed(() =>
  props.modelValue?.trim() ? props.modelValue : props.fallbackMarkdown || `# ${props.proposalTitle}`
)

const codeDraft = computed({
  get: () => effectiveMarkdown.value,
  set: (val) => emit('update:modelValue', val)
})

const tree = computed(() => parseMindmapMarkdown(effectiveMarkdown.value, props.proposalTitle))
const stats = computed(() => countTreeNodes(tree.value))
const layout = computed(() =>
  layoutMindmapTree(tree.value, collapsedIds.value, {
    padX: 36,
    padY: 32,
    rowGap: 10,
    branchGap: 20,
    maxLeafWidth: 440
  })
)

const allBranchIds = computed(() => collectBranchIds(tree.value, 1))
const allCollapsed = computed(
  () => allBranchIds.value.length > 0 && allBranchIds.value.every((id) => collapsedIds.value.has(id))
)

const scalePercent = computed(() => Math.round(scale.value * 100))

function fitToView() {
  const el = stageRef.value
  if (!el) return
  const cw = el.clientWidth
  const ch = el.clientHeight
  if (!cw || !ch) return
  const lw = layout.value.width
  const lh = layout.value.height
  const pad = 24
  const fitScale = Math.min((cw - pad) / lw, (ch - pad) / lh, 1.15)
  const clamped = Math.max(0.35, Math.min(1.15, fitScale))
  scale.value = clamped
  tx.value = Math.round((cw - lw * clamped) / 2)
  ty.value = Math.round((ch - lh * clamped) / 2)
}

function zoomBy(factor, anchorX = null, anchorY = null) {
  const el = stageRef.value
  const next = Math.max(0.3, Math.min(2.4, scale.value * factor))
  if (el) {
    const cx = anchorX ?? el.clientWidth / 2
    const cy = anchorY ?? el.clientHeight / 2
    const ratio = next / scale.value
    tx.value = cx - (cx - tx.value) * ratio
    ty.value = cy - (cy - ty.value) * ratio
  }
  scale.value = next
}

function toggleNode(nodeId) {
  const next = new Set(collapsedIds.value)
  if (next.has(nodeId)) next.delete(nodeId)
  else next.add(nodeId)
  collapsedIds.value = next
}

function toggleCollapseAll() {
  if (allCollapsed.value) {
    collapsedIds.value = new Set()
  } else {
    collapsedIds.value = new Set(allBranchIds.value)
  }
  nextTick(fitToView)
}

function onPointerDown(e) {
  if (e.button !== 0) return
  if (e.target.closest('[data-node-toggle="true"]')) return
  dragging.value = true
  dragStart = { x: e.clientX, y: e.clientY, tx: tx.value, ty: ty.value }
  stageRef.value?.setPointerCapture?.(e.pointerId)
}

function onPointerMove(e) {
  if (!dragging.value) return
  tx.value = dragStart.tx + (e.clientX - dragStart.x)
  ty.value = dragStart.ty + (e.clientY - dragStart.y)
}

function onPointerUp(e) {
  if (!dragging.value) return
  dragging.value = false
  stageRef.value?.releasePointerCapture?.(e.pointerId)
}

function onWheel(e) {
  // 嵌入式紧凑预览不劫持页面正常滚屏，仅在按住 Ctrl/Cmd 或全屏/独立工作室模式响应滚轮缩放
  if (props.compact && !fullscreenOpen.value && !e.ctrlKey && !e.metaKey) return
  e.preventDefault()
  const rect = stageRef.value?.getBoundingClientRect()
  const cx = rect ? e.clientX - rect.left : null
  const cy = rect ? e.clientY - rect.top : null
  const factor = e.deltaY < 0 ? 1.1 : 0.91
  zoomBy(factor, cx, cy)
}

function onToolbarKeydown(e) {
  // 仅在浏览器尚不支持原生 focusgroup 时启用 roving focus 键盘方向键兜底
  if ('focusGroup' in HTMLElement.prototype) return
  const bar = toolbarRef.value
  if (!bar) return
  const items = Array.from(bar.querySelectorAll('button:not([disabled])'))
  const idx = items.indexOf(document.activeElement)
  if (idx < 0) return
  let nextIdx = -1
  if (e.key === 'ArrowRight') nextIdx = (idx + 1) % items.length
  else if (e.key === 'ArrowLeft') nextIdx = (idx - 1 + items.length) % items.length
  else if (e.key === 'Home') nextIdx = 0
  else if (e.key === 'End') nextIdx = items.length - 1
  if (nextIdx >= 0) {
    e.preventDefault()
    items[nextIdx]?.focus()
  }
}

function announce(msg) {
  statusMessage.value = ''
  nextTick(() => {
    statusMessage.value = msg
  })
}

function safeFileBase() {
  return String(props.proposalTitle || '方案结构图')
    .replace(/[\\/:*?"<>|\r\n]+/g, '-')
    .trim()
    .slice(0, 60) || '方案结构图'
}

async function copyCode() {
  try {
    await navigator.clipboard.writeText(effectiveMarkdown.value)
    ElMessage.success('已复制结构图 Markdown 大纲')
    announce('已复制结构图 Markdown 大纲')
  } catch {
    ElMessage.warning('浏览器限制了剪贴板权限，请在「代码」标签页手动复制')
    announce('复制失败')
  }
}

async function downloadPng() {
  try {
    const fullLayout = layoutMindmapTree(tree.value, new Set(), {
      padX: 44,
      padY: 36,
      rowGap: 10,
      branchGap: 20,
      maxLeafWidth: 460
    })
    const blob = await renderMindmapPngBlob(fullLayout, 2.5)
    saveBlob(blob, `${safeFileBase()}-结构图.png`)
    ElMessage.success('已下载高清结构图 PNG')
    announce('已下载高清结构图 PNG')
  } catch (e) {
    ElMessage.error(e.message || '图片导出失败')
  }
}

function downloadSvg() {
  const fullLayout = layoutMindmapTree(tree.value, new Set(), {
    padX: 44,
    padY: 36,
    rowGap: 10,
    branchGap: 20,
    maxLeafWidth: 460
  })
  const svgText = buildStandaloneSvg(fullLayout, { background: '#ffffff', title: props.proposalTitle })
  saveBlob(new Blob([svgText], { type: 'image/svg+xml;charset=utf-8' }), `${safeFileBase()}-结构图.svg`)
  ElMessage.success('已下载矢量结构图 SVG')
  announce('已下载矢量结构图 SVG')
}

function downloadMd() {
  saveMarkdown(`${safeFileBase()}-结构图大纲.md`, effectiveMarkdown.value)
  ElMessage.success('已下载结构图 Markdown 大纲')
}

function handleExportCommand(cmd) {
  if (cmd === 'png') downloadPng()
  else if (cmd === 'svg') downloadSvg()
  else if (cmd === 'copy') copyCode()
  else if (cmd === 'md') downloadMd()
}

function resetFromFallback() {
  if (!props.fallbackMarkdown) return
  emit('update:modelValue', props.fallbackMarkdown)
  collapsedIds.value = new Set()
  ElMessage.success('已按当前方案六大模块重新提取结构图大纲')
  nextTick(fitToView)
}

function lineParts(b, line, idx) {
  if (!b.isRoot && !b.hasChildren && idx === 0) {
    return splitLabelPrefix(line)
  }
  return { prefix: '', body: line }
}

watch(
  () => [effectiveMarkdown.value, activeTab.value],
  () => {
    if (activeTab.value === 'preview') {
      nextTick(fitToView)
    }
  }
)

watch(
  () => props.modelValue,
  () => {
    collapsedIds.value = new Set()
  }
)

onMounted(() => {
  nextTick(fitToView)
  if (typeof ResizeObserver !== 'undefined' && stageRef.value) {
    resizeObserver = new ResizeObserver(() => {
      if (activeTab.value === 'preview') fitToView()
    })
    resizeObserver.observe(stageRef.value)
  }
})

onBeforeUnmount(() => {
  resizeObserver?.disconnect()
})
</script>

<template>
  <section class="mindmap-surface" :class="{ compact }">
    <!-- 顶部工作室栏：左标题 + 中「预览 | 代码」分段切换 + 右工具栏 -->
    <header class="mm-bar">
      <div class="mm-brand">
        <div class="mm-title-row">
          <h3>方案全景结构图</h3>
          <span class="mm-source-pill" :class="{ ai: !isUsingFallback }">
            {{ isUsingFallback ? '方案自动提炼' : 'AI 生成' }}
          </span>
        </div>
        <span class="mm-stats num">{{ stats.branches }} 大主干 · {{ stats.total }} 个节点</span>
      </div>

      <!-- 居中分段开关：对齐截图的「预览 | 代码」体验 -->
      <div
        class="seg-tabs"
        role="tablist"
        focusgroup="tablist nomemory"
        aria-label="结构图视图切换"
      >
        <button
          id="mm-tab-preview"
          type="button"
          role="tab"
          class="seg-btn"
          :aria-selected="activeTab === 'preview'"
          @click="activeTab = 'preview'"
        >
          预览
        </button>
        <button
          id="mm-tab-code"
          type="button"
          role="tab"
          class="seg-btn"
          :aria-selected="activeTab === 'code'"
          @click="activeTab = 'code'"
        >
          代码
        </button>
      </div>

      <!-- 右侧操作工具栏 -->
      <div
        ref="toolbarRef"
        role="toolbar"
        focusgroup="toolbar wrap"
        aria-label="结构图画布操作"
        class="mm-toolbar"
        @keydown="onToolbarKeydown"
      >
        <div v-if="activeTab === 'preview'" role="group" aria-label="视图缩放" class="tool-group">
          <button type="button" class="icon-btn" aria-label="缩小" title="缩小" @click="zoomBy(0.86)">
            <el-icon><ZoomOut /></el-icon>
          </button>
          <button type="button" class="text-btn num" aria-label="重置居中" title="双击画布或点击此处自适应居中" @click="fitToView">
            {{ scalePercent }}%
          </button>
          <button type="button" class="icon-btn" aria-label="放大" title="放大" @click="zoomBy(1.16)">
            <el-icon><ZoomIn /></el-icon>
          </button>
          <button
            type="button"
            class="icon-btn"
            :aria-pressed="allCollapsed"
            :aria-label="allCollapsed ? '展开全部节点' : '仅看一级主干'"
            :title="allCollapsed ? '展开全部节点' : '折叠二级节点，仅看主干'"
            @click="toggleCollapseAll"
          >
            <el-icon><Operation /></el-icon>
          </button>
        </div>

        <span v-if="activeTab === 'preview'" role="separator" aria-orientation="vertical" class="tb-sep" />

        <div role="group" aria-label="生成与导出" class="tool-group">
          <el-button
            size="small"
            plain
            :loading="regenerating"
            :disabled="!aiEnabled"
            @click="emit('regenerate')"
          >
            <el-icon><MagicStick /></el-icon>
            {{ compact ? 'AI 刷新' : 'AI 重新生成结构图' }}
          </el-button>

          <el-dropdown trigger="click" @command="handleExportCommand">
            <el-button size="small" plain>
              <el-icon><Download /></el-icon>
              导出
              <el-icon class="el-icon--right"><ArrowDown /></el-icon>
            </el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="png">下载高清图片 (.png)</el-dropdown-item>
                <el-dropdown-item command="svg">下载矢量图 (.svg)</el-dropdown-item>
                <el-dropdown-item command="copy" divided>复制 Markdown 大纲</el-dropdown-item>
                <el-dropdown-item command="md">下载 Markdown (.md)</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>

          <el-button
            v-if="!compact"
            size="small"
            type="primary"
            plain
            :loading="saving"
            @click="emit('save')"
          >
            保存大纲
          </el-button>
          <button
            v-if="compact"
            type="button"
            class="icon-btn"
            aria-label="全屏编辑结构图"
            title="进入全尺寸结构图视图"
            @click="emit('open-full')"
          >
            <el-icon><FullScreen /></el-icon>
          </button>
        </div>
      </div>
    </header>

    <!-- 屏幕阅读器状态播报区（工具栏外） -->
    <p role="status" class="visually-hidden">{{ statusMessage }}</p>

    <!-- 预览面板：交互式纯 SVG Markmap 画布 -->
    <div
      v-show="activeTab === 'preview'"
      role="tabpanel"
      aria-labelledby="mm-tab-preview"
      class="mm-stage-shell"
    >
      <div
        ref="stageRef"
        class="mm-stage"
        :class="{ dragging, compact }"
        @pointerdown="onPointerDown"
        @pointermove="onPointerMove"
        @pointerup="onPointerUp"
        @pointercancel="onPointerUp"
        @wheel="onWheel"
        @dblclick="fitToView"
      >
        <svg
          class="mm-svg"
          role="img"
          :aria-label="`${proposalTitle} 方案全景结构图`"
          width="100%"
          height="100%"
        >
          <g :transform="`translate(${tx}, ${ty}) scale(${scale})`">
            <!-- 彩色平滑贝塞尔连线 -->
            <g fill="none" stroke-linecap="round">
              <path
                v-for="link in layout.links"
                :key="link.id"
                :d="link.d"
                :stroke="link.color"
                :stroke-width="link.strokeWidth"
                class="mm-link"
              />
            </g>

            <!-- 节点文本 + 空心可交互圆圈 -->
            <g class="mm-nodes">
              <g
                v-for="b in layout.nodes"
                :key="b.id"
                class="mm-node"
                :class="{ clickable: b.hasChildren && !b.isRoot }"
                :data-node-toggle="b.hasChildren && !b.isRoot ? 'true' : undefined"
                @click="b.hasChildren && !b.isRoot ? toggleNode(b.id) : null"
              >
                <text
                  v-for="(line, lIdx) in b.lines"
                  :key="lIdx"
                  :x="b.textX"
                  :y="b.y - ((b.lines.length - 1) * layout.lineHeight) / 2 + lIdx * layout.lineHeight"
                  :text-anchor="b.isRoot ? 'end' : 'start'"
                  dominant-baseline="central"
                  :font-size="b.fontSize"
                  :font-weight="b.fontWeight"
                  :fill="b.isRoot ? '#0f172a' : b.depth === 1 ? '#111827' : '#334155'"
                  class="mm-text"
                >
                  <template v-if="lineParts(b, line, lIdx).prefix">
                    <tspan font-weight="600" fill="#111827">{{ lineParts(b, line, lIdx).prefix }}</tspan>
                    <tspan font-weight="400" fill="#334155">{{ lineParts(b, line, lIdx).body }}</tspan>
                  </template>
                  <template v-else>{{ line }}</template>
                </text>

                <!-- 透明扩大点击热区（>= 22px）方便手指与鼠标点击折叠 -->
                <circle
                  v-if="b.hasChildren && !b.isRoot"
                  :cx="b.circleX"
                  :cy="b.y"
                  r="11"
                  fill="transparent"
                />

                <!-- Markmap 标志性空心彩色圆圈（折叠时转为实心 + 计数） -->
                <circle
                  v-if="b.isRoot || b.hasChildren"
                  :cx="b.circleX"
                  :cy="b.y"
                  :r="layout.circleRadius"
                  :fill="b.collapsed ? b.color : '#ffffff'"
                  :stroke="b.color"
                  stroke-width="1.85"
                  class="mm-dot"
                />

                <text
                  v-if="b.collapsed && b.hiddenCount > 0"
                  :x="b.circleX + layout.circleRadius + 6"
                  :y="b.y"
                  dominant-baseline="central"
                  font-size="11"
                  font-weight="600"
                  :fill="b.color"
                >
                  +{{ b.hiddenCount }}
                </text>
              </g>
            </g>
          </g>
        </svg>

        <div class="stage-hint">
          点击分支或圆圈可折叠/展开 · 拖拽平移 · {{ compact ? 'Ctrl+滚轮缩放 · 双击居中' : '滚轮缩放 · 双击居中' }}
        </div>
      </div>
    </div>

    <!-- 代码面板：实时编辑 Markmap Markdown 大纲 -->
    <div
      v-show="activeTab === 'code'"
      role="tabpanel"
      aria-labelledby="mm-tab-code"
      class="mm-code-shell"
    >
      <div class="code-meta">
        <span>使用标准 Markdown 层级语法实时驱动左侧结构图：<code># 根节点</code> · <code>## 一级彩色主干</code> · <code>- 二级要点</code> · <code>  - 三级细项</code></span>
        <div class="code-ops">
          <el-button text size="small" @click="copyCode">复制代码</el-button>
          <el-button v-if="fallbackMarkdown" text size="small" @click="resetFromFallback">按方案正文重新提炼</el-button>
        </div>
      </div>
      <textarea
        v-model="codeDraft"
        class="code-editor mono"
        :rows="compact ? 14 : 22"
        spellcheck="false"
        aria-label="方案结构图 Markdown 大纲代码"
        placeholder="# 方案简称&#10;## 定位&#10;- 核心定位说明&#10;## 核心业务闭环&#10;- 订单：自助下单、一客一价"
      />
    </div>
  </section>
</template>

<style scoped>
.mindmap-surface {
  background: #ffffff;
  border: 1px solid rgba(15, 23, 42, 0.08);
  border-radius: 12px;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.03), 0 6px 20px rgba(15, 23, 42, 0.025);
  overflow: clip;
  display: flex;
  flex-direction: column;
}

.mm-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 11px 16px;
  border-block-end: 1px solid rgba(15, 23, 42, 0.06);
  background: #fbfcfd;
}

.mm-brand {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-inline-size: 0;
}

.mm-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.mm-brand h3 {
  margin: 0;
  font-size: 14.5px;
  font-weight: 600;
  color: var(--ant-text);
}

.mm-source-pill {
  font-size: 11px;
  font-weight: 500;
  padding: 0 7px;
  line-height: 18px;
  border-radius: 10px;
  background: #f3f4f6;
  color: #6b7280;
}

.mm-source-pill.ai {
  background: #e6f4ff;
  color: #0958d9;
}

.mm-stats {
  font-size: 12px;
  color: var(--ant-text-tertiary);
}

/* 居中分段切换：「预览 | 代码」——非纯颜色指示（实体白卡片+边框）满足 WCAG 1.4.1 */
.seg-tabs {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  background: rgba(15, 23, 42, 0.06);
  padding: 3px;
  border-radius: 9px;
}

.seg-btn {
  border: 1px solid transparent;
  background: transparent;
  color: var(--ant-text-secondary);
  font-family: inherit;
  font-size: 13px;
  font-weight: 500;
  min-inline-size: 58px;
  min-block-size: 28px;
  padding: 3px 14px;
  border-radius: 7px;
  cursor: pointer;
}

.seg-btn[aria-selected='true'] {
  background: #ffffff;
  color: var(--ant-text);
  border-color: rgba(15, 23, 42, 0.1);
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.08);
}

.seg-btn:focus-visible,
.icon-btn:focus-visible,
.text-btn:focus-visible {
  outline: 2px solid var(--ant-primary);
  outline-offset: 1px;
}

/* 右侧工具栏 */
.mm-toolbar {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.tool-group {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  flex-wrap: wrap;
}

.tb-sep {
  inline-size: 1px;
  block-size: 18px;
  border-inline-start: 1px solid rgba(15, 23, 42, 0.1);
}

.icon-btn,
.text-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-inline-size: 28px;
  min-block-size: 28px;
  padding: 0 6px;
  border: 1px solid rgba(15, 23, 42, 0.1);
  border-radius: 6px;
  background: #ffffff;
  color: var(--ant-text-secondary);
  font-family: inherit;
  font-size: 12px;
  cursor: pointer;
}

.text-btn {
  min-inline-size: 46px;
}

.icon-btn[aria-pressed='true'] {
  background: var(--ant-primary-bg);
  border-color: var(--ant-primary);
  color: var(--ant-primary-active);
}

@media (hover: hover) {
  .seg-btn:hover:not([aria-selected='true']) {
    color: var(--ant-text);
  }
  .icon-btn:hover,
  .text-btn:hover {
    border-color: rgba(22, 119, 255, 0.45);
    color: var(--ant-primary);
  }
  .mm-node.clickable:hover .mm-dot {
    stroke-width: 2.6;
  }
  .mm-node.clickable:hover .mm-text {
    fill: var(--ant-primary-active);
  }
}

@media (prefers-reduced-motion: no-preference) {
  .seg-btn,
  .icon-btn,
  .text-btn,
  .mm-dot {
    transition: background-color 0.14s ease, border-color 0.14s ease, color 0.14s ease, stroke-width 0.14s ease;
  }
}

@media (pointer: coarse) {
  .icon-btn,
  .text-btn,
  .seg-btn {
    min-block-size: 36px;
    min-inline-size: 36px;
  }
}

/* 画布舞台：纯白纸面 + 极浅微点阵 */
.mm-stage-shell {
  position: relative;
}

.mm-stage {
  position: relative;
  inline-size: 100%;
  block-size: 560px;
  background-color: #ffffff;
  background-image: radial-gradient(rgba(15, 23, 42, 0.065) 1px, transparent 1px);
  background-size: 20px 20px;
  cursor: grab;
  user-select: none;
  touch-action: none;
  overflow: hidden;
}

.mm-stage.compact {
  block-size: 370px;
}

.mm-stage.dragging {
  cursor: grabbing;
}

.mm-svg {
  display: block;
}

.mm-nodes {
  font-family: "PingFang SC", "Hiragino Sans GB", "Microsoft YaHei", -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
}

.mm-node.clickable {
  cursor: pointer;
}

.stage-hint {
  position: absolute;
  inset-inline-start: 14px;
  inset-block-end: 10px;
  font-size: 11.5px;
  color: var(--ant-text-tertiary);
  background: rgba(255, 255, 255, 0.88);
  backdrop-filter: blur(4px);
  border: 1px solid rgba(15, 23, 42, 0.06);
  border-radius: 14px;
  padding: 2px 10px;
  pointer-events: none;
}

/* 代码编辑面板 */
.mm-code-shell {
  padding: 14px 18px 18px;
  background: #ffffff;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.code-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  font-size: 12px;
  color: var(--ant-text-tertiary);
}

.code-meta code {
  background: #f3f4f6;
  color: var(--ant-text);
  border-radius: 4px;
  padding: 1px 5px;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 11.5px;
}

.code-ops {
  display: flex;
  align-items: center;
  gap: 4px;
}

.code-editor {
  inline-size: 100%;
  resize: vertical;
  border: 1px solid rgba(15, 23, 42, 0.1);
  border-radius: 8px;
  background: #f8fafc;
  padding: 14px 16px;
  font-size: 13px;
  line-height: 1.7;
  color: var(--ant-text);
}

.code-editor:focus {
  outline: none;
  background: #ffffff;
  border-color: rgba(22, 119, 255, 0.55);
  box-shadow: 0 0 0 3px rgba(22, 119, 255, 0.1);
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
  .mm-stage {
    block-size: 420px;
  }
  .mm-stage.compact {
    block-size: 320px;
  }
  .stage-hint {
    display: none;
  }
}
</style>
