/**
 * 方案全景结构图（Markmap 风格横向贝塞尔分支树）解析、布局与纯 SVG / 高清 PNG 导出引擎。
 *
 * 特点：
 * - 零外部依赖、纯 SVG `<path>` / `<circle>` / `<text>` 渲染，无 foreignObject 跨域污染问题；
 * - 支持标准 Markdown 大纲（`# / ## / ###` 标题与缩进 `- / * / 1.` 列表混排）；
 * - Canvas 实测中英文混排字宽，节点绝不重叠，超长叶节点自动优雅换行；
 * - 支持任意分支折叠/展开、一键导出 2.5x 高清 PNG 与 standalone `.svg`。
 */

export const BRANCH_PALETTE = [
  '#2563eb', // 蓝：定位
  '#10b981', // 绿：核心业务闭环
  '#f59e0b', // 琥珀：特色能力
  '#ef4444', // 红：核心价值
  '#8b5cf6', // 紫：落地与评估要点
  '#06b6d4', // 青：扩展分支
  '#ec4899'  // 玫红：扩展分支
]

const FONT_FAMILY =
  '"PingFang SC", "Hiragino Sans GB", "Microsoft YaHei", -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif'

let measureCtx = null

function getMeasureCtx() {
  if (measureCtx) return measureCtx
  if (typeof document !== 'undefined') {
    const canvas = document.createElement('canvas')
    measureCtx = canvas.getContext('2d')
  }
  return measureCtx
}

/** 精确测量单行文本视觉宽度（支持中英文混排，带无 DOM 兜底）。 */
export function measureTextWidth(text, fontSize = 13.5, fontWeight = 400) {
  const s = String(text || '')
  if (!s) return 0
  const ctx = getMeasureCtx()
  if (ctx) {
    ctx.font = `${fontWeight} ${fontSize}px ${FONT_FAMILY}`
    return ctx.measureText(s).width
  }
  let w = 0
  for (const ch of s) {
    w += ch.charCodeAt(0) > 127 ? fontSize * 1.02 : fontSize * 0.58
  }
  return w
}

/** 按最大视觉宽度对超长节点文本做温和换行（优先在顿号、逗号、空格处折行）。 */
function wrapTextLines(text, maxWidth, fontSize, fontWeight) {
  const raw = String(text || '').trim()
  if (!raw) return ['']
  if (measureTextWidth(raw, fontSize, fontWeight) <= maxWidth) return [raw]

  const lines = []
  let rest = raw
  while (rest.length > 0 && lines.length < 3) {
    if (measureTextWidth(rest, fontSize, fontWeight) <= maxWidth) {
      lines.push(rest)
      break
    }
    let cutIdx = rest.length
    for (let i = 1; i <= rest.length; i++) {
      if (measureTextWidth(rest.slice(0, i), fontSize, fontWeight) > maxWidth) {
        cutIdx = Math.max(1, i - 1)
        break
      }
    }
    // 尝试回退到更自然的标点/空格断点
    let bestBreak = cutIdx
    const floor = Math.max(4, Math.floor(cutIdx * 0.55))
    for (let i = cutIdx; i >= floor; i--) {
      const c = rest[i - 1]
      if ('、，,；;。 /|'.includes(c)) {
        bestBreak = i
        break
      }
    }
    lines.push(rest.slice(0, bestBreak).trim())
    rest = rest.slice(bestBreak).trim()
  }
  if (rest.length > 0 && lines.length === 3) {
    lines[2] = lines[2].replace(/[….]*$/, '') + '…'
  }
  return lines
}

/** 识别「模块：关键词1、关键词2」结构，便于渲染时对前缀做轻微字重强调。 */
export function splitLabelPrefix(line) {
  const idx = line.search(/[：:]/)
  if (idx > 0 && idx <= 12 && idx < line.length - 1) {
    return {
      prefix: line.slice(0, idx + 1),
      body: line.slice(idx + 1).trimStart()
    }
  }
  return { prefix: '', body: line }
}

/**
 * 将 Markmap 风格 Markdown 文本解析为层级树：
 * - `# 标题` -> depth 0（根节点）
 * - `## 主干` -> depth 1（一级彩色主干）
 * - `### / ####` 或 `- ` / `* ` / `1. ` -> 自动挂载到当前最近父级下
 */
export function parseMindmapMarkdown(markdown, fallbackTitle = '方案全景结构图') {
  const cleaned = String(markdown || '')
    .replace(/\r\n/g, '\n')
    .replace(/\r/g, '\n')
    .replace(/^```[a-zA-Z0-9_-]*\n/, '')
    .replace(/\n```\s*$/, '')
    .trim()

  const root = {
    id: 'n-0',
    text: '',
    depth: 0,
    branchIndex: 0,
    children: []
  }

  if (!cleaned) {
    root.text = fallbackTitle
    return root
  }

  const lines = cleaned.split('\n')
  let seq = 1
  // stack 元素：{ node, level }，level: heading 为 1..6，list 为 currentHeadingLevel + 1 + indentDepth
  const stack = [{ node: root, level: 0 }]
  let lastHeadingLevel = 1

  for (const rawLine of lines) {
    const trimmed = rawLine.trim()
    if (!trimmed || /^```/.test(trimmed)) continue

    const headingMatch = /^(#{1,6})\s+(.+)$/.exec(trimmed)
    if (headingMatch) {
      const hLevel = headingMatch[1].length
      const text = stripInlineMd(headingMatch[2])
      if (!text) continue

      if (hLevel === 1 && !root.text && root.children.length === 0) {
        root.text = text
        lastHeadingLevel = 1
        stack.length = 1
        continue
      }

      const effectiveLevel = hLevel === 1 ? 2 : hLevel
      lastHeadingLevel = effectiveLevel
      while (stack.length > 1 && stack[stack.length - 1].level >= effectiveLevel) {
        stack.pop()
      }
      const parent = stack[stack.length - 1].node
      const node = {
        id: `n-${seq++}`,
        text,
        depth: parent.depth + 1,
        branchIndex: 0,
        children: []
      }
      parent.children.push(node)
      stack.push({ node, level: effectiveLevel })
      continue
    }

    const listMatch = /^(\s*)(?:[-*+]|\d+[.)])\s+(.+)$/.exec(rawLine)
    if (listMatch) {
      const spaces = listMatch[1].replace(/\t/g, '  ').length
      const indentDepth = Math.floor(spaces / 2)
      const text = stripInlineMd(listMatch[2])
      if (!text) continue

      // 确保列表项至少挂在当前 heading 之下
      const listLevel = lastHeadingLevel + 1 + indentDepth
      while (stack.length > 1 && stack[stack.length - 1].level >= listLevel) {
        stack.pop()
      }
      const parent = stack[stack.length - 1].node
      const node = {
        id: `n-${seq++}`,
        text,
        depth: parent.depth + 1,
        branchIndex: 0,
        children: []
      }
      parent.children.push(node)
      stack.push({ node, level: listLevel })
      continue
    }

    // 兜底：普通非空文本行作为当前栈顶子节点
    const plain = stripInlineMd(trimmed)
    if (plain) {
      const parent = stack[stack.length - 1].node
      parent.children.push({
        id: `n-${seq++}`,
        text: plain,
        depth: parent.depth + 1,
        branchIndex: 0,
        children: []
      })
    }
  }

  if (!root.text) root.text = fallbackTitle

  // 递归标记每个节点所属的一级分支索引与颜色
  root.children.forEach((child, idx) => {
    assignBranchIndex(child, idx)
  })
  return root
}

function stripInlineMd(s) {
  return String(s || '')
    .replace(/\*\*(.+?)\*\*/g, '$1')
    .replace(/__(.+?)__/g, '$1')
    .replace(/`([^`]+)`/g, '$1')
    .trim()
}

function assignBranchIndex(node, idx) {
  node.branchIndex = idx
  for (const c of node.children) {
    assignBranchIndex(c, idx)
  }
}

/** 统计总节点数与一级主干数，供标题栏展示。 */
export function countTreeNodes(root) {
  let total = 0
  function walk(n) {
    if (!n) return
    total++
    for (const c of n.children || []) walk(c)
  }
  walk(root)
  return {
    total,
    branches: root?.children?.length || 0
  }
}

/** 收集所有有子节点的非根节点 ID（供「仅看主干」一键折叠使用）。 */
export function collectBranchIds(root, minDepth = 1) {
  const ids = []
  function walk(n) {
    if (!n) return
    if (n.depth >= minDepth && n.children && n.children.length > 0) {
      ids.push(n.id)
    }
    for (const c of n.children || []) walk(c)
  }
  walk(root)
  return ids
}

/**
 * 确定性前端兜底：当历史方案尚未生成 mindmapMarkdown 时，直接从方案六大模块提炼五主干结构图大纲。
 */
export function buildMindmapFromProposal(form, sections, pricingItems = [], schedule = []) {
  const lines = []
  const shortTitle = shorten(form?.title || '项目解决方案全景', 18)
  lines.push(`# ${shortTitle}`)

  const ch1 = sections?.ch1_background || {}
  const ch2 = sections?.ch2_business_model || {}
  const ch3 = sections?.ch3_requirements || {}
  const ch4 = sections?.ch4_roadmap || {}
  const ch5 = sections?.ch5_solution_client || {}

  // 1. 定位
  lines.push('## 定位')
  const pos = []
  if (ch5.overview?.trim()) pos.push(shorten(ch5.overview, 26))
  if (ch1.clientBackground?.trim()) pos.push(`现状契机：${shorten(ch1.clientBackground, 22)}`)
  if (ch2.targetAlignment?.trim()) pos.push(`战略匹配：${shorten(ch2.targetAlignment, 22)}`)
  if (!pos.length) {
    pos.push('面向客户核心业务场景的定制数字化方案', '遵循 PMP 项目管理体系规范落地')
  }
  pos.forEach((x) => lines.push(`- ${x}`))

  // 2. 核心业务闭环
  lines.push('## 核心业务闭环')
  const flows = []
  for (const m of ch5.softwareModules || []) {
    if (flows.length >= 6) break
    if (!m.moduleName?.trim()) continue
    const cap = m.capabilities?.trim() ? `：${shorten(m.capabilities, 22)}` : ''
    flows.push(`${shorten(m.moduleName, 10)}${cap}`)
  }
  if (!flows.length) {
    for (const it of pricingItems || []) {
      if (flows.length >= 6) break
      if (it.costType && it.costType !== 'SOFTWARE') continue
      if (!it.itemName?.trim()) continue
      const d = it.deliverables?.trim() ? `：${shorten(it.deliverables, 20)}` : ''
      flows.push(`${shorten(it.itemName, 10)}${d}`)
    }
  }
  if (!flows.length) flows.push('端到端核心业务链路在线化与流程闭环')
  flows.forEach((x) => lines.push(`- ${x}`))

  // 3. 特色能力
  lines.push('## 特色能力')
  const feats = []
  for (const h of ch5.hardwarePlan || []) {
    if (feats.length >= 3) break
    if (!h.deviceType?.trim()) continue
    feats.push(`软硬协同（${shorten(h.deviceType, 8)}）：${shorten(h.purpose || '现场采集与实时协同', 18)}`)
  }
  for (const kp of ch3.keyPainPoints || []) {
    if (feats.length >= 5) break
    if (!kp.title?.trim()) continue
    feats.push(`痛点攻坚：${shorten(kp.title, 20)}`)
  }
  if (!feats.length) {
    feats.push('模块化可扩展架构与精细化权限管控', 'PMP 范围/进度/质量全周期治理')
  }
  feats.forEach((x) => lines.push(`- ${x}`))

  // 4. 核心价值
  lines.push('## 核心价值')
  const vals = []
  if (ch2.valueUnderstanding?.trim()) vals.push(shorten(ch2.valueUnderstanding, 26))
  for (const ph of ch4.phases || []) {
    if (vals.length >= 4) break
    const kpi = (ph.kpiMetrics || ph.businessOutcome || '').trim()
    if (!kpi) continue
    vals.push(`${shorten(ph.phase || '阶段产出', 8)}：${shorten(kpi, 22)}`)
  }
  if (!vals.length) {
    vals.push('提效率、降错误、减损耗', '业财数据贯通，实时掌握经营指标')
  }
  vals.forEach((x) => lines.push(`- ${x}`))

  // 5. 落地与评估要点
  lines.push('## 落地与评估要点')
  const evals = []
  if (Array.isArray(schedule) && schedule.length) {
    const days = schedule.reduce((s, r) => s + Math.max(0, Number(r.durationDays || 0)), 0)
    evals.push(`实施节奏：${schedule.length} 个里程碑阶段${days > 0 ? `（约 ${days} 天）` : ''}`)
  }
  if (ch5.deliveryBoundary?.trim()) evals.push(`交付边界：${shorten(ch5.deliveryBoundary, 22)}`)
  if (ch5.pmpGovernance?.trim()) evals.push(`项目治理：${shorten(ch5.pmpGovernance, 22)}`)
  if (!evals.length) evals.push('重点关注主数据整理、系统对接与分期验收')
  evals.forEach((x) => lines.push(`- ${x}`))

  return lines.join('\n')
}

function shorten(text, maxChars) {
  const s = String(text || '').replace(/[\r\n]+/g, ' ').replace(/\s+/g, ' ').trim()
  if (s.length <= maxChars) return s
  const floor = Math.max(6, Math.floor(maxChars / 2))
  for (let i = maxChars - 1; i >= floor; i--) {
    if ('。；;，,'.includes(s[i])) return s.slice(0, i).trim()
  }
  return s.slice(0, maxChars).trim() + '…'
}

/**
 * 计算 Markmap 风格水平树形布局坐标。
 * 返回：{ width, height, nodes, links }
 */
export function layoutMindmapTree(root, collapsedSet = new Set(), options = {}) {
  const padX = options.padX ?? 40
  const padY = options.padY ?? 34
  const rowGap = options.rowGap ?? 10
  const branchGap = options.branchGap ?? 20
  const lineHeight = 20
  const circleRadius = 4.6
  const rootCurveDx = 70
  const childCurveDx = 54
  const maxLeafWidth = options.maxLeafWidth ?? 430

  function getColor(node) {
    if (node.depth === 0) return BRANCH_PALETTE[0]
    return BRANCH_PALETTE[node.branchIndex % BRANCH_PALETTE.length]
  }

  function prepare(node) {
    const isRoot = node.depth === 0
    const isBranch = node.children.length > 0
    const collapsed = !isRoot && isBranch && collapsedSet.has(node.id)
    const fontSize = isRoot ? 14.5 : node.depth === 1 ? 14 : 13.5
    const fontWeight = isRoot ? 600 : node.depth === 1 ? 500 : 400
    const wrapLimit = isRoot ? 210 : isBranch ? 210 : maxLeafWidth
    const lines = wrapTextLines(node.text, wrapLimit, fontSize, fontWeight)
    const textW = Math.max(...lines.map((l) => measureTextWidth(l, fontSize, fontWeight)), 16)
    const textH = lines.length * lineHeight

    const visibleChildren = collapsed ? [] : node.children.map(prepare)
    let subtreeHeight = textH
    if (visibleChildren.length > 0) {
      let sum = 0
      for (let i = 0; i < visibleChildren.length; i++) {
        sum += visibleChildren[i].subtreeHeight
        if (i > 0) {
          sum += isRoot ? branchGap : rowGap
        }
      }
      subtreeHeight = Math.max(textH, sum)
    }

    return {
      node,
      id: node.id,
      depth: node.depth,
      color: getColor(node),
      isRoot,
      hasChildren: isBranch,
      collapsed,
      hiddenCount: isBranch ? countDescendantLeaves(node) : 0,
      fontSize,
      fontWeight,
      lines,
      textW,
      textH,
      subtreeHeight,
      visibleChildren,
      // 坐标在 place() 阶段填充
      y: 0,
      curveEndX: 0,
      textX: 0,
      circleX: 0,
      rightEdgeX: 0
    }
  }

  function countDescendantLeaves(n) {
    if (!n.children || !n.children.length) return 1
    return n.children.reduce((acc, c) => acc + countDescendantLeaves(c), 0)
  }

  const rootBox = prepare(root)

  const nodes = []
  const links = []

  // 根节点放置在左侧：如果有标题，则标题在空心圆圈左侧右对齐（严格对应 Markmap 视觉）
  const rootLeftMargin = rootBox.textW > 0 ? padX + rootBox.textW + 14 : padX + circleRadius

  function place(box, anchorX, topY) {
    const centerY = topY + box.subtreeHeight / 2
    box.y = centerY

    if (box.isRoot) {
      box.circleX = anchorX
      box.textX = anchorX - 11
      box.curveEndX = anchorX
      box.rightEdgeX = anchorX + circleRadius
    } else {
      box.curveEndX = anchorX
      box.textX = anchorX + 8
      if (box.hasChildren) {
        box.circleX = box.textX + box.textW + 10
        box.rightEdgeX = box.circleX + circleRadius + (box.collapsed ? 32 : 0)
      } else {
        box.circleX = box.textX + box.textW
        box.rightEdgeX = box.circleX
      }
    }

    nodes.push(box)

    if (box.visibleChildren.length > 0) {
      const gap = box.isRoot ? branchGap : rowGap
      const totalChildrenH =
        box.visibleChildren.reduce((acc, c) => acc + c.subtreeHeight, 0) +
        gap * (box.visibleChildren.length - 1)
      let cursorY = centerY - totalChildrenH / 2
      const curveDx = box.isRoot ? rootCurveDx : childCurveDx
      const nextAnchorX = box.circleX + circleRadius + curveDx

      for (const child of box.visibleChildren) {
        place(child, nextAnchorX, cursorY)
        const x0 = box.circleX + circleRadius
        const y0 = box.y
        const x1 = child.curveEndX
        const y1 = child.y
        const dx = x1 - x0
        const c1x = x0 + dx * 0.48
        const c2x = x0 + dx * 0.42
        links.push({
          id: `${box.id}->${child.id}`,
          color: child.color,
          strokeWidth: box.isRoot ? 1.85 : 1.5,
          d: `M ${r(x0)} ${r(y0)} C ${r(c1x)} ${r(y0)}, ${r(c2x)} ${r(y1)}, ${r(x1)} ${r(y1)}`
        })
        cursorY += child.subtreeHeight + gap
      }
    }
  }

  place(rootBox, rootLeftMargin, padY)

  let maxRight = 320
  let maxBottom = 220
  for (const b of nodes) {
    if (b.rightEdgeX > maxRight) maxRight = b.rightEdgeX
    if (b.y + b.textH / 2 > maxBottom) maxBottom = b.y + b.textH / 2
  }

  return {
    width: Math.ceil(maxRight + padX),
    height: Math.ceil(Math.max(rootBox.subtreeHeight + padY * 2, maxBottom + padY)),
    lineHeight,
    circleRadius,
    nodes,
    links
  }
}

function r(n) {
  return Math.round(n * 10) / 10
}

function escXml(s) {
  return String(s ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;')
}

/** 生成独立可保存、可嵌入打印文档或离屏转高清 PNG 的纯矢量 SVG 字符串。 */
export function buildStandaloneSvg(layout, { background = '#ffffff', title = '方案全景结构图' } = {}) {
  const { width, height, lineHeight, circleRadius, nodes, links } = layout
  const parts = []
  parts.push(
    `<svg xmlns="http://www.w3.org/2000/svg" width="${width}" height="${height}" viewBox="0 0 ${width} ${height}" role="img" aria-label="${escXml(title)}">`
  )
  if (background) {
    parts.push(`<rect x="0" y="0" width="${width}" height="${height}" fill="${escXml(background)}"/>`)
  }

  // 1) 贝塞尔曲线连线层
  parts.push('<g fill="none" stroke-linecap="round">')
  for (const link of links) {
    parts.push(
      `<path d="${link.d}" stroke="${link.color}" stroke-width="${link.strokeWidth}"/>`
    )
  }
  parts.push('</g>')

  // 2) 文字与空心圆点层
  parts.push(`<g font-family='${FONT_FAMILY}'>`)
  for (const b of nodes) {
    const startY = b.y - ((b.lines.length - 1) * lineHeight) / 2
    const anchor = b.isRoot ? 'end' : 'start'
    const fillColor = b.isRoot ? '#0f172a' : b.depth === 1 ? '#111827' : '#334155'

    b.lines.forEach((line, idx) => {
      const ly = r(startY + idx * lineHeight)
      if (!b.isRoot && !b.hasChildren && idx === 0) {
        const { prefix, body } = splitLabelPrefix(line)
        if (prefix) {
          parts.push(
            `<text x="${r(b.textX)}" y="${ly}" text-anchor="${anchor}" dominant-baseline="central" font-size="${b.fontSize}" fill="${fillColor}">` +
              `<tspan font-weight="600" fill="#111827">${escXml(prefix)}</tspan>` +
              `<tspan font-weight="400" fill="#334155">${escXml(body)}</tspan>` +
            `</text>`
          )
          return
        }
      }
      parts.push(
        `<text x="${r(b.textX)}" y="${ly}" text-anchor="${anchor}" dominant-baseline="central" font-size="${b.fontSize}" font-weight="${b.fontWeight}" fill="${fillColor}">${escXml(line)}</text>`
      )
    })

    if (b.isRoot || b.hasChildren) {
      const fill = b.collapsed ? b.color : '#ffffff'
      parts.push(
        `<circle cx="${r(b.circleX)}" cy="${r(b.y)}" r="${circleRadius}" fill="${fill}" stroke="${b.color}" stroke-width="1.8"/>`
      )
      if (b.collapsed && b.hiddenCount > 0) {
        parts.push(
          `<text x="${r(b.circleX + circleRadius + 6)}" y="${r(b.y)}" dominant-baseline="central" font-size="11" font-weight="600" fill="${b.color}">+${b.hiddenCount}</text>`
        )
      }
    }
  }
  parts.push('</g>')
  parts.push('</svg>')
  return parts.join('\n')
}

/** 将纯矢量结构图渲染为 2.5× 高清白底 PNG Blob（兼容 Chrome/Safari/Edge，无跨域污染）。 */
export function renderMindmapPngBlob(layout, scale = 2.5) {
  return new Promise((resolve, reject) => {
    const svgText = buildStandaloneSvg(layout, { background: '#ffffff' })
    const svgBlob = new Blob([svgText], { type: 'image/svg+xml;charset=utf-8' })
    const url = URL.createObjectURL(svgBlob)
    const img = new Image()
    img.onload = () => {
      try {
        const canvas = document.createElement('canvas')
        canvas.width = Math.max(1, Math.round(layout.width * scale))
        canvas.height = Math.max(1, Math.round(layout.height * scale))
        const ctx = canvas.getContext('2d')
        ctx.fillStyle = '#ffffff'
        ctx.fillRect(0, 0, canvas.width, canvas.height)
        ctx.scale(scale, scale)
        ctx.drawImage(img, 0, 0, layout.width, layout.height)
        URL.revokeObjectURL(url)
        canvas.toBlob((blob) => {
          if (blob) resolve(blob)
          else reject(new Error('PNG 图片生成失败'))
        }, 'image/png')
      } catch (err) {
        URL.revokeObjectURL(url)
        reject(err)
      }
    }
    img.onerror = () => {
      URL.revokeObjectURL(url)
      reject(new Error('SVG 渲染为图片失败'))
    }
    img.src = url
  })
}
