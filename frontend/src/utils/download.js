/** 浏览器侧下载、文件名解析与六大模块双版本 A4 打印/PDF 渲染。 */
import {
  buildMindmapFromProposal,
  buildStandaloneSvg,
  layoutMindmapTree,
  parseMindmapMarkdown
} from '@/utils/mindmap'

export function saveBlob(blob, filename) {
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  document.body.appendChild(a)
  a.click()
  a.remove()
  setTimeout(() => URL.revokeObjectURL(url), 2000)
}

/** 优先用后端 Content-Disposition 里的文件名（兼容 RFC 5987 filename*），取不到再按格式兜底。 */
export function filenameFromResponse(res, format) {
  const headers = (res && res.headers) || {}
  const cd = headers['content-disposition'] || headers['Content-Disposition']
  if (cd) {
    const utf8 = /filename\*\s*=\s*UTF-8''([^;]+)/i.exec(cd)
    if (utf8 && utf8[1]) {
      try { return decodeURIComponent(utf8[1].trim()) } catch { /* ignore */ }
    }
    const m = /filename="?([^";]+)"?/.exec(cd)
    if (m && m[1]) return m[1]
  }
  const ext = format === 'zip' ? 'zip' : format === 'json' ? 'json' : format === 'doc' ? 'doc' : format === 'pptx' ? 'pptx' : 'md'
  return 'crm-export.' + ext
}

export function saveMarkdown(filename, text) {
  saveBlob(new Blob([text], { type: 'text/markdown;charset=utf-8' }), filename)
}

function escHtml(s) {
  return String(s ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;')
}

function escLines(s) {
  return escHtml(s).replace(/\r\n/g, '\n').replace(/\n/g, '<br>')
}

function fmtMoney(v) {
  const n = Number(v || 0)
  return Number.isFinite(n) ? n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 }) : '0.00'
}

function costTypeText(ct) {
  return { SOFTWARE: '软件定制开发', HARDWARE: '硬件设备集成', SERVICE: '实施部署服务' }[ct] || '软件定制开发'
}

function blockIf(title, text) {
  if (!text || !String(text).trim()) return ''
  return `<h3>${escHtml(title)}</h3><p>${escLines(text)}</p>`
}

/**
 * 打开独立 A4 排版打印窗口（可直接「另存为 PDF」），支持 audience = 'client'（客户交流版）| 'internal'（内部交流版）。
 */
export function printProposalDocument(proposal, clientName, audience = 'client') {
  const internal = audience === 'internal'
  const cur = proposal.currency === 'USD' ? '$' : '¥'
  const items = Array.isArray(proposal.pricingItems) ? proposal.pricingItems : []
  const schedule = Array.isArray(proposal.schedule) ? proposal.schedule : []
  const notes = Array.isArray(proposal.notes) ? proposal.notes : []
  const sec = proposal.sections || {}
  const statusMap = { DRAFT: '草稿', QUOTED: '已报价', CONFIRMED: '已确认', ARCHIVED: '已归档' }
  const subtotal = Number(proposal.subtotalAmount || 0)
  const discount = Number(proposal.discountAmount || 0)
  const taxRate = Number(proposal.taxRate || 0)
  const taxable = Math.max(0, subtotal - discount)
  const taxAmt = Math.max(0, Number(proposal.totalAmount || 0) - taxable)
  const today = new Date().toISOString().slice(0, 10)

  const ch1 = sec.ch1_background || {}
  const ch2 = sec.ch2_business_model || {}
  const ch3 = sec.ch3_requirements || {}
  const ch4 = sec.ch4_roadmap || {}
  const ch5c = sec.ch5_solution_client || {}
  const ch5i = sec.ch5_solution_internal || {}

  const painRows = (ch3.keyPainPoints || []).map((kp, i) => `
    <tr>
      <td class="num">${i + 1}</td>
      <td><strong>${escHtml(kp.title)}</strong></td>
      <td>${escLines(kp.problem)}</td>
      <td>${escLines(kp.businessImpact)}</td>
      <td>${escHtml(kp.severity || 'HIGH')}</td>
    </tr>
  `).join('')

  const phaseRows = (ch4.phases || []).map((ph) => `
    <tr>
      <td><strong>${escHtml(ph.phase)}</strong></td>
      <td>${escHtml(ph.name)}</td>
      <td>${escLines(ph.scope)}</td>
      <td>${escHtml(ph.budgetEstimate)}</td>
      <td>${escHtml(ph.durationHint)}</td>
      <td>${escLines(ph.businessOutcome)}${ph.kpiMetrics ? `<div class="sub">指标：${escHtml(ph.kpiMetrics)}</div>` : ''}</td>
    </tr>
  `).join('')

  const swRows = (ch5c.softwareModules || []).map((m) => `
    <tr>
      <td><strong>${escHtml(m.moduleName)}</strong></td>
      <td>${escLines(m.solvedPainPoint)}</td>
      <td>${escLines(m.capabilities)}</td>
      <td>${escLines(m.boundary)}</td>
    </tr>
  `).join('')

  const hwRows = (ch5c.hardwarePlan || []).map((h) => `
    <tr>
      <td><strong>${escHtml(h.deviceType)}</strong></td>
      <td>${escLines(h.purpose)}</td>
      <td>${escLines(h.specHint)}</td>
      <td>${escLines(h.integrationMode)}</td>
    </tr>
  `).join('')

  const itemRows = items.map((it, idx) => `
    <tr>
      <td class="num">${idx + 1}</td>
      <td><span class="badge badge-${escHtml((it.costType || 'SOFTWARE').toLowerCase())}">${escHtml(costTypeText(it.costType))}</span><div class="sub">${escHtml(it.category || '')}</div></td>
      <td>${escLines(it.problemPoint || '')}</td>
      <td>
        <strong>${escHtml(it.itemName || '')}</strong>
        ${it.deliverables ? `<div class="sub">${escLines(it.deliverables)}</div>` : ''}
        ${it.remark ? `<div class="sub">说明：${escHtml(it.remark)}</div>` : ''}
      </td>
      <td class="num">${escHtml(it.quantity ?? 0)} ${escHtml(it.unit || '人日')}</td>
      <td class="num">${fmtMoney(it.unitPrice)}</td>
      <td class="num">
        <strong>${fmtMoney(it.finalAmount)}</strong>
        ${it.manualOverride ? '<div class="sub">已调价</div>' : ''}
      </td>
    </tr>
  `).join('')

  const scheduleRows = schedule.map((s) => `
    <tr>
      <td><strong>${escHtml(s.phase || '')}</strong></td>
      <td>${escHtml(s.name || '')}</td>
      <td>${escHtml(s.period || '')}</td>
      <td class="num">${escHtml(s.durationDays ?? '')}</td>
      <td>${escLines(s.deliverables || '')}</td>
      <td>${escHtml(s.owner || '')}</td>
      <td>${escHtml(s.dependency || '')}</td>
    </tr>
  `).join('')

  const noteCards = notes.map((n) => `
    <div class="note-card">
      <div class="note-head">
        ${n.category ? `<span class="badge">${escHtml(n.category)}</span>` : ''}
        <strong>${escHtml(n.title || '')}</strong>
      </div>
      <div class="note-body">${escLines(n.content || '')}</div>
    </div>
  `).join('')

  const internalSection = internal ? `
    <section class="a4-section page-break">
      <h2 class="internal">五（附篇）、内部交流版技术实现与开发规格</h2>
      ${blockIf('1. 技术架构与选型细则', ch5i.technicalArchitecture)}
      ${blockIf('2. 核心数据模型与库表设计', ch5i.dataModelDesign)}
      ${blockIf('3. 核心算法与业务规则实现', ch5i.coreAlgorithmsAndRules)}
      ${blockIf('4. 接口契约与第三方集成规范', ch5i.apiAndIntegrationSpec)}
      ${blockIf('5. 硬件通信协议与现场异常处理', ch5i.hardwareProtocols)}
      ${blockIf('6. 部署拓扑、备份与运维建议', ch5i.deploymentTopology)}
      ${blockIf('7. PMP WBS 工作包分解与人日拆分', ch5i.wbsWorkPackages)}
      ${blockIf('8. 研发实施技术风险及规避预案', ch5i.devRisksAndMitigations)}
    </section>
  ` : ''

  const mindmapMd =
    (sec.mindmapMarkdown && String(sec.mindmapMarkdown).trim()) ||
    buildMindmapFromProposal(proposal, sec, items, schedule)
  const mindmapSvg = mindmapMd
    ? buildStandaloneSvg(
        layoutMindmapTree(parseMindmapMarkdown(mindmapMd, proposal.title || '方案全景结构图'), new Set(), {
          padX: 26,
          padY: 20,
          rowGap: 8,
          branchGap: 16,
          maxLeafWidth: 410
        }),
        { background: '#ffffff', title: proposal.title || '方案全景结构图' }
      )
    : ''

  const hasContext = Boolean(
    ch1.industryBackground || ch1.clientBackground || proposal.background ||
    ch2.currentModel || ch2.futureStrategy || ch2.targetAlignment || ch2.valueUnderstanding ||
    ch3.summary || painRows
  )
  const hasSolution = Boolean(
    ch4.overallStrategy || phaseRows || ch5c.overview || ch5c.softwareArchitecture ||
    ch5c.businessFlow || swRows || hwRows || ch5c.deliveryBoundary || ch5c.pmpGovernance
  )

  const html = `<!doctype html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8" />
  <title>${escHtml(proposal.title || '方案与报价')}（${internal ? '内部交流版' : '客户交流版'}）</title>
  <style>
    @page { size: A4 portrait; margin: 14mm 14mm 16mm; }
    * { box-sizing: border-box; }
    body {
      margin: 0;
      font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", "Hiragino Sans GB", "Microsoft YaHei", sans-serif;
      color: #1f2937;
      font-size: 12px;
      line-height: 1.65;
      background: #eef1f6;
    }
    .print-bar {
      position: sticky; top: 0; z-index: 20;
      display: flex; align-items: center; justify-content: space-between; gap: 12px;
      padding: 10px 24px; background: #ffffff; border-bottom: 1px solid #d5dce4;
      box-shadow: 0 2px 8px rgba(15, 23, 42, 0.06);
    }
    .print-meta { font-size: 12.5px; color: #475569; }
    .print-meta strong { color: #0f172a; }
    .print-actions { display: flex; gap: 8px; }
    .print-btn {
      background: #1677ff; color: #fff; border: 0; border-radius: 6px;
      padding: 7px 16px; font-size: 13px; font-weight: 500; cursor: pointer;
    }
    .print-btn.ghost { background: #fff; color: #334155; border: 1px solid #cbd5e1; }
    .sheets-wrap {
      padding: 20px 16px 40px;
      display: flex; flex-direction: column; align-items: center; gap: 20px;
    }
    .a4-section {
      width: 210mm;
      min-height: 297mm;
      background: #ffffff;
      padding: 16mm 15mm 18mm;
      border: 1px solid #d5dce4;
      border-radius: 3px;
      box-shadow: 0 6px 24px rgba(15, 23, 42, 0.08);
    }
    .top-stripe {
      height: 5px;
      background: linear-gradient(90deg, #0f2942 0%, #1677ff 100%);
      margin: -16mm -15mm 14px;
    }
    .top-stripe.internal { background: linear-gradient(90deg, #7f1d1d 0%, #cf1322 100%); }
    .eyebrow { display: flex; align-items: center; gap: 8px; margin-bottom: 10px; flex-wrap: wrap; }
    .edition-pill {
      display: inline-block; padding: 2px 10px; border-radius: 999px;
      font-size: 11px; font-weight: 600; background: #e6f4ff; color: #0958d9;
    }
    .edition-pill.internal { background: #fff2f0; color: #a8071a; }
    .pmp-pill {
      display: inline-block; padding: 2px 9px; border-radius: 999px;
      font-size: 10.5px; background: #f1f5f9; color: #475569;
    }
    .secret-banner {
      background: #fff2f0; border: 1px solid #ffccc7; color: #a8071a;
      padding: 8px 12px; border-radius: 6px; margin-bottom: 14px; font-size: 11.5px; font-weight: 500;
    }
    .cover { border-bottom: 2px solid #0f2942; padding-bottom: 12px; margin-bottom: 14px; }
    .cover.internal { border-bottom-color: #991b1b; }
    .cover h1 { margin: 0 0 10px; font-size: 22px; line-height: 1.35; color: #0f172a; }
    .meta {
      color: #475569; font-size: 11.5px; display: grid; grid-template-columns: repeat(4, 1fr); gap: 8px;
      background: #f8fafc; border: 1px solid #e2e8f0; border-radius: 6px; padding: 9px 12px;
    }
    .meta span { display: flex; flex-direction: column; gap: 2px; }
    .meta em { font-style: normal; font-size: 10.5px; color: #64748b; }
    .meta strong { color: #0f172a; font-size: 12px; }
    .kpi { display: grid; grid-template-columns: repeat(5, 1fr); gap: 8px; margin: 14px 0 16px; break-inside: avoid; }
    .kpi-item { border: 1px solid #e2e8f0; border-radius: 6px; padding: 9px 10px; background: #ffffff; }
    .kpi-item.primary-box { background: #eff6ff; border-color: #93c5fd; }
    .kpi-label { font-size: 10.5px; color: #64748b; display: block; }
    .kpi-val { font-size: 14px; font-weight: 700; color: #0f172a; font-variant-numeric: tabular-nums; }
    .kpi-val.primary { color: #1d4ed8; }
    .mindmap-box {
      border: 1px solid #e2e8f0; border-radius: 8px; padding: 10px; margin: 8px 0 14px;
      background: #ffffff; break-inside: avoid;
    }
    .mindmap-box svg { max-width: 100%; height: auto; max-height: 115mm; display: block; margin: 0 auto; }
    .two-col { display: grid; grid-template-columns: repeat(2, 1fr); gap: 10px 14px; margin-bottom: 10px; }
    .prose-card {
      background: #f8fafc; border: 1px solid #e2e8f0; border-radius: 6px; padding: 9px 11px;
      break-inside: avoid;
    }
    h2 {
      font-size: 14.5px; color: #0f2942; border-left: 3.5px solid #1677ff;
      padding-left: 9px; margin: 16px 0 8px; break-after: avoid;
    }
    .a4-section > h2:first-child { margin-top: 0; }
    h2.internal { border-left-color: #cf1322; color: #8c1d18; }
    h3 { font-size: 12.5px; color: #1e293b; margin: 10px 0 4px; break-after: avoid; }
    .prose-card h3 { margin-top: 0; }
    p { margin: 3px 0 7px; color: #334155; }
    table { width: 100%; border-collapse: collapse; margin-bottom: 12px; font-size: 11.5px; }
    thead { display: table-header-group; }
    tr { break-inside: avoid; }
    th {
      background: #0f2942; color: #fff; padding: 6px 7px; text-align: left;
      border: 1px solid #0f2942; font-weight: 600;
    }
    td { padding: 6px 7px; border: 1px solid #e2e8f0; vertical-align: top; word-break: break-word; }
    tbody tr:nth-child(even) td { background: #fafbfc; }
    .num { text-align: right; white-space: nowrap; font-variant-numeric: tabular-nums; }
    .sub { color: #64748b; font-size: 10.5px; margin-top: 3px; }
    .badge {
      display: inline-block; background: #e6f4ff; color: #0958d9;
      border: 1px solid #91caff; border-radius: 4px; padding: 0 5px; font-size: 10px; line-height: 17px;
    }
    .badge-hardware { background: #fff7e6; color: #ad4e00; border-color: #ffd591; }
    .badge-service { background: #f6ffed; color: #237804; border-color: #b7eb8f; }
    .totals { width: 300px; margin-left: auto; margin-top: 8px; break-inside: avoid; }
    .totals td { border: 0; border-bottom: 1px solid #eef2f6; padding: 5px 7px; }
    .totals tr.grand td {
      font-size: 13.5px; font-weight: 700; color: #1d4ed8;
      border-top: 2px solid #0f2942; border-bottom: 0; padding-top: 8px;
    }
    .note-card {
      border: 1px solid #e2e8f0; border-radius: 6px; padding: 8px 10px;
      margin-bottom: 6px; background: #fcfcfd; break-inside: avoid;
    }
    .note-head { display: flex; align-items: center; gap: 6px; margin-bottom: 3px; }
    .sign { display: grid; grid-template-columns: 1fr 1fr; gap: 16px; margin-top: 22px; break-inside: avoid; }
    .sign-box { border: 1px solid #cbd5e1; border-radius: 6px; padding: 14px; min-height: 86px; }
    @media print {
      body { background: #fff; -webkit-print-color-adjust: exact; print-color-adjust: exact; }
      .print-bar { display: none; }
      .sheets-wrap { display: block; padding: 0; }
      .a4-section {
        width: auto; min-height: auto; border: 0; border-radius: 0;
        box-shadow: none; padding: 0; margin: 0;
      }
      .top-stripe { margin: 0 0 12px; }
      .page-break { break-before: page; page-break-before: always; }
    }
  </style>
</head>
<body>
  <div class="print-bar">
    <div class="print-meta">
      <strong>A4 多页排版打印预览</strong> · ${escHtml(proposal.title || '解决方案与报价')}（${internal ? '内部交流版' : '客户交流版'} · V${escHtml(proposal.version || 1)}）
    </div>
    <div class="print-actions">
      <button type="button" class="print-btn ghost" onclick="window.close()">关闭窗口</button>
      <button type="button" class="print-btn" onclick="window.print()">打印 / 另存为 PDF</button>
    </div>
  </div>

  <div class="sheets-wrap">
    <!-- Sheet 1: 封面、摘要与方案全景结构图 -->
    <section class="a4-section">
      <div class="top-stripe ${internal ? 'internal' : ''}"></div>
      <div class="eyebrow">
        <span class="edition-pill ${internal ? 'internal' : ''}">${internal ? '内部交流版 · 技术规格与研发交付' : '客户交流版 · 项目解决方案与报价'}</span>
        <span class="pmp-pill">PMP 项目管理体系规范</span>
      </div>
      <div class="cover ${internal ? 'internal' : ''}">
        <h1>${escHtml(proposal.title || '解决方案与报价')}</h1>
        <div class="meta">
          <span><em>客户名称</em><strong>${escHtml(clientName || '未指定客户')}</strong></span>
          <span><em>文档版本</em><strong>${internal ? '内部交流版' : '客户交流版'} · V${escHtml(proposal.version || 1)}</strong></span>
          <span><em>方案状态</em><strong>${escHtml(statusMap[proposal.status] || '草稿')}</strong></span>
          <span><em>编制日期</em><strong>${today}</strong></span>
        </div>
      </div>
      ${internal ? '<div class="secret-banner">【内部交流版】包含详细技术架构、数据模型、接口契约与 WBS 工作包，供内部研发与实施团队评估交付使用。</div>' : ''}
      <div class="kpi">
        <div class="kpi-item"><span class="kpi-label">软件定制开发</span><span class="kpi-val">${cur}${fmtMoney(proposal.softwareSubtotal)}</span></div>
        <div class="kpi-item"><span class="kpi-label">硬件设备集成</span><span class="kpi-val">${cur}${fmtMoney(proposal.hardwareSubtotal)}</span></div>
        <div class="kpi-item"><span class="kpi-label">实施部署服务</span><span class="kpi-val">${cur}${fmtMoney(proposal.serviceSubtotal)}</span></div>
        <div class="kpi-item"><span class="kpi-label">预估工作量</span><span class="kpi-val">${escHtml(proposal.totalDays || 0)} 人日</span></div>
        <div class="kpi-item primary-box"><span class="kpi-label">最终含税报价</span><span class="kpi-val primary">${cur}${fmtMoney(proposal.totalAmount)}</span></div>
      </div>
      ${mindmapSvg ? `<h2>方案全景结构图</h2><div class="mindmap-box">${mindmapSvg}</div>` : ''}
    </section>

    <!-- Sheet 2: 第一～三章 -->
    ${hasContext ? `
    <section class="a4-section page-break">
      ${(ch1.industryBackground || ch1.clientBackground || proposal.background) ? `
        <h2>一、客户背景与行业背景</h2>
        <div class="two-col">
          ${ch1.industryBackground ? `<div class="prose-card"><h3>1.1 行业背景与趋势</h3><p>${escLines(ch1.industryBackground)}</p></div>` : ''}
          ${(ch1.clientBackground || proposal.background) ? `<div class="prose-card"><h3>1.2 客户背景与现状</h3><p>${escLines(ch1.clientBackground || proposal.background)}</p></div>` : ''}
        </div>
      ` : ''}

      ${(ch2.currentModel || ch2.futureStrategy || ch2.targetAlignment || ch2.valueUnderstanding) ? `
        <h2>二、业务经营管理模型（现状与未来规划战略）</h2>
        <div class="two-col">
          ${ch2.currentModel ? `<div class="prose-card"><h3>2.1 现状业务经营管理模型</h3><p>${escLines(ch2.currentModel)}</p></div>` : ''}
          ${ch2.futureStrategy ? `<div class="prose-card"><h3>2.2 未来规划与经营战略</h3><p>${escLines(ch2.futureStrategy)}</p></div>` : ''}
          ${ch2.targetAlignment ? `<div class="prose-card"><h3>2.3 匹配未来目标</h3><p>${escLines(ch2.targetAlignment)}</p></div>` : ''}
          ${ch2.valueUnderstanding ? `<div class="prose-card"><h3>2.4 经营价值理解</h3><p>${escLines(ch2.valueUnderstanding)}</p></div>` : ''}
        </div>
      ` : ''}

      ${(ch3.summary || painRows) ? `
        <h2>三、详细需求梳理和痛点 ☆（突出关键痛点）</h2>
        ${ch3.summary ? `<p>${escLines(ch3.summary)}</p>` : ''}
        ${painRows ? `<h3>3.1 核心关键痛点</h3><table><thead><tr><th style="width:36px">#</th><th style="width:130px">关键痛点</th><th>现状问题</th><th>经营影响</th><th style="width:58px">级别</th></tr></thead><tbody>${painRows}</tbody></table>` : ''}
      ` : ''}
    </section>
    ` : ''}

    <!-- Sheet 3: 第四～五章 -->
    ${hasSolution ? `
    <section class="a4-section page-break">
      ${(ch4.overallStrategy || phaseRows) ? `
        <h2>四、建设规划（分期建设、预算概算与持续经营产出）</h2>
        ${ch4.overallStrategy ? `<p>${escLines(ch4.overallStrategy)}</p>` : ''}
        ${phaseRows ? `<table><thead><tr><th style="width:72px">期次</th><th style="width:110px">主题</th><th>建设范围</th><th style="width:86px">预算概算</th><th style="width:68px">周期</th><th>持续经营产出 / ROI</th></tr></thead><tbody>${phaseRows}</tbody></table>` : ''}
      ` : ''}

      ${(ch5c.overview || ch5c.softwareArchitecture || ch5c.businessFlow || swRows || hwRows) ? `
        <h2>五、详细方案说明（开发规格说明书框架 · 软件 / 硬件）</h2>
        ${blockIf('5.1 软硬件总体架构思路', ch5c.overview)}
        ${blockIf('5.2 软件架构与核心业务闭环', [ch5c.softwareArchitecture, ch5c.businessFlow].filter(Boolean).join('\n\n'))}
        ${swRows ? `<h3>5.3 软件功能模块规格框架</h3><table><thead><tr><th style="width:124px">模块名称</th><th style="width:136px">解决痛点</th><th>核心能力</th><th style="width:146px">交付边界</th></tr></thead><tbody>${swRows}</tbody></table>` : ''}
        ${hwRows ? `<h3>5.4 硬件设备与外设方案</h3><table><thead><tr><th style="width:118px">硬件类型</th><th>用途与场景</th><th style="width:138px">参考规格</th><th style="width:130px">协同方式</th></tr></thead><tbody>${hwRows}</tbody></table>` : ''}
        ${blockIf('5.5 交付边界与 PMP 项目治理', [ch5c.deliveryBoundary, ch5c.pmpGovernance].filter(Boolean).join('\n\n'))}
      ` : ''}
    </section>
    ` : ''}

    ${internalSection}

    <!-- Final Sheet: 第六章（报价、排期、注意事项与签章） -->
    <section class="a4-section page-break">
      <h2>六、报价与实施时间安排</h2>
      <h3>6.1 收费项与报价明细（软硬件及实施服务分列）</h3>
      <table>
        <thead>
          <tr>
            <th style="width:32px">#</th>
            <th style="width:98px">费用大类</th>
            <th style="width:145px">对应客户问题点</th>
            <th>收费项与交付内容</th>
            <th style="width:66px" class="num">数量</th>
            <th style="width:76px" class="num">单价(${cur})</th>
            <th style="width:90px" class="num">最终报价(${cur})</th>
          </tr>
        </thead>
        <tbody>${itemRows}</tbody>
      </table>
      <table class="totals">
        <tr><td>软件定制开发小计</td><td class="num">${cur}${fmtMoney(proposal.softwareSubtotal)}</td></tr>
        <tr><td>硬件设备集成小计</td><td class="num">${cur}${fmtMoney(proposal.hardwareSubtotal)}</td></tr>
        <tr><td>实施部署与服务小计</td><td class="num">${cur}${fmtMoney(proposal.serviceSubtotal)}</td></tr>
        <tr><td><strong>税前合计</strong></td><td class="num"><strong>${cur}${fmtMoney(subtotal)}</strong></td></tr>
        ${discount > 0 ? `<tr><td>整单优惠</td><td class="num">-${cur}${fmtMoney(discount)}</td></tr>` : ''}
        ${taxRate > 0 ? `<tr><td>税费（${escHtml(taxRate)}%）</td><td class="num">${cur}${fmtMoney(taxAmt)}</td></tr>` : ''}
        <tr class="grand"><td>最终含税总报价</td><td class="num">${cur}${fmtMoney(proposal.totalAmount)}</td></tr>
      </table>
      ${proposal.paymentTerms ? `<p><strong>付款节奏建议：</strong>${escHtml(proposal.paymentTerms)}</p>` : ''}
      ${schedule.length ? `
        <h3>6.2 具体实施时间安排表（PMP 里程碑）</h3>
        <table>
          <thead>
            <tr>
              <th style="width:68px">阶段</th>
              <th style="width:120px">工作内容</th>
              <th style="width:82px">时间周期</th>
              <th style="width:56px" class="num">工期(天)</th>
              <th>核心交付物</th>
              <th style="width:66px">责任方</th>
              <th style="width:104px">前置依赖</th>
            </tr>
          </thead>
          <tbody>${scheduleRows}</tbody>
        </table>
      ` : ''}
      ${notes.length ? `<h3>6.3 补充注意事项</h3>${noteCards}` : ''}
      <div class="sign">
        <div class="sign-box"><strong>客户方确认签字 / 盖章</strong><div class="sub" style="margin-top:38px">日期：____ 年 __ 月 __ 日</div></div>
        <div class="sign-box"><strong>实施方确认签字 / 盖章</strong><div class="sub" style="margin-top:38px">日期：____ 年 __ 月 __ 日</div></div>
      </div>
    </section>
  </div>
</body>
</html>`

  const win = window.open('', '_blank', 'width=1080,height=900')
  if (!win) {
    throw new Error('浏览器拦截了打印窗口，请允许弹窗后重试')
  }
  win.document.open()
  win.document.write(html)
  win.document.close()
  win.focus()
}
