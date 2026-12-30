<script setup>
import { computed, ref, watch } from 'vue'

const props = defineProps({
  slides: { type: Array, default: () => [] },
  proposalTitle: { type: String, default: '' },
  clientName: { type: String, default: '' },
  totalAmount: { type: Number, default: 0 },
  totalDays: { type: Number, default: 0 },
  version: { type: Number, default: 1 },
  syncing: { type: Boolean, default: false },
  exporting: { type: Boolean, default: false },
  aiEnabled: { type: Boolean, default: true }
})

const emit = defineEmits(['update:slides', 'sync-ai', 'download-pptx', 'save'])

const selectedIdx = ref(0)

watch(
  () => props.slides.length,
  (len) => {
    if (selectedIdx.value >= len) selectedIdx.value = Math.max(0, len - 1)
  }
)

const activeSlide = computed(() => props.slides[selectedIdx.value] || null)

function addSlide() {
  const next = [
    ...props.slides,
    {
      id: `slide-${Date.now()}`,
      pageNo: props.slides.length + 1,
      section: '补充说明',
      layout: 'CONTENT',
      title: '新增汇报页',
      subtitle: '',
      bullets: ['核心观点 1', '核心观点 2'],
      highlightMetric: '',
      speakerNotes: ''
    }
  ]
  emit('update:slides', next)
  selectedIdx.value = next.length - 1
}

function removeSlide(idx) {
  const next = props.slides.filter((_, i) => i !== idx)
  emit('update:slides', next)
  selectedIdx.value = Math.max(0, Math.min(selectedIdx.value, next.length - 1))
}

function moveSlide(idx, delta) {
  const target = idx + delta
  if (target < 0 || target >= props.slides.length) return
  const next = [...props.slides]
  ;[next[idx], next[target]] = [next[target], next[idx]]
  emit('update:slides', next)
  selectedIdx.value = target
}

function addBullet() {
  if (!activeSlide.value) return
  if (!Array.isArray(activeSlide.value.bullets)) activeSlide.value.bullets = []
  activeSlide.value.bullets.push('')
}

function removeBullet(bIdx) {
  if (!activeSlide.value?.bullets) return
  activeSlide.value.bullets.splice(bIdx, 1)
}

function fmtMoney(v) {
  return Number(v || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}
</script>

<template>
  <div class="ppt-wrap">
    <section class="card ppt-bar">
      <div>
        <h3>同步生成的 PPT 汇报演示稿</h3>
        <p class="sub-hint">
          共 <b>{{ slides.length + 3 }}</b> 页（1 页深蓝封面 + {{ slides.length }} 页核心正文 + 2 页自动同步的软硬件报价/PMP排期表格页）
        </p>
      </div>
      <div class="ppt-actions">
        <el-button size="small" @click="addSlide">+ 新增幻灯片</el-button>
        <el-button size="small" :loading="syncing" :disabled="!aiEnabled" @click="emit('sync-ai')">
          <el-icon><MagicStick /></el-icon> AI 根据最新方案同步刷新 PPT
        </el-button>
        <el-button size="small" type="primary" plain @click="emit('save')">保存大纲</el-button>
        <el-button size="small" type="primary" :loading="exporting" @click="emit('download-pptx')">
          <el-icon><Download /></el-icon> 下载 PowerPoint (.pptx)
        </el-button>
      </div>
    </section>

    <div class="ppt-studio">
      <!-- 左侧幻灯片缩略列表 -->
      <aside class="card thumb-rail">
        <div class="rail-item auto-slide">
          <span class="p-num">P01</span>
          <div class="r-info">
            <strong>封面页（自动生成）</strong>
            <span>{{ proposalTitle || '方案标题' }}</span>
          </div>
        </div>

        <div
          v-for="(s, idx) in slides"
          :key="s.id || idx"
          class="rail-item"
          :class="{ active: selectedIdx === idx }"
          @click="selectedIdx = idx"
        >
          <span class="p-num">P{{ String(idx + 2).padStart(2, '0') }}</span>
          <div class="r-info">
            <strong>{{ s.title || '未命名页面' }}</strong>
            <span>{{ s.section || '内容页' }}</span>
          </div>
          <div class="r-ops" @click.stop>
            <button type="button" :disabled="idx === 0" title="上移" @click="moveSlide(idx, -1)">↑</button>
            <button type="button" :disabled="idx === slides.length - 1" title="下移" @click="moveSlide(idx, 1)">↓</button>
            <button type="button" class="del" title="删除" @click="removeSlide(idx)">×</button>
          </div>
        </div>

        <div class="rail-item auto-slide">
          <span class="p-num">P{{ String(slides.length + 2).padStart(2, '0') }}</span>
          <div class="r-info">
            <strong>软硬件报价明细表（自动同步）</strong>
            <span class="num">含税总价 ¥{{ fmtMoney(totalAmount) }}</span>
          </div>
        </div>
        <div class="rail-item auto-slide">
          <span class="p-num">P{{ String(slides.length + 3).padStart(2, '0') }}</span>
          <div class="r-info">
            <strong>PMP 实施排期表（自动同步）</strong>
            <span class="num">预估 {{ totalDays }} 人日</span>
          </div>
        </div>
      </aside>

      <!-- 右侧：16:9 实时预览 + 精细编辑 -->
      <section class="stage-col">
        <template v-if="activeSlide">
          <!-- 16:9 商务幻灯片实时预览 -->
          <div class="slide-canvas" aria-label="幻灯片实时预览">
            <div class="sc-header">
              <div>
                <div class="sc-section">{{ activeSlide.section || '方案汇报' }}</div>
                <div class="sc-title">{{ activeSlide.title || '请输入本页标题' }}</div>
              </div>
              <div class="sc-page num">
                {{ String(selectedIdx + 2).padStart(2, '0') }} / {{ String(slides.length + 3).padStart(2, '0') }}
              </div>
            </div>
            <div v-if="activeSlide.subtitle" class="sc-sub">{{ activeSlide.subtitle }}</div>
            <div class="sc-body" :class="{ 'has-metric': Boolean(activeSlide.highlightMetric) }">
              <div class="sc-bullets">
                <ul>
                  <li v-for="(b, bi) in activeSlide.bullets || []" :key="bi">{{ b || '（空要点）' }}</li>
                </ul>
              </div>
              <div v-if="activeSlide.highlightMetric" class="sc-metric">
                <span class="sm-lbl">核心亮点 / 经营目标</span>
                <strong class="sm-val">{{ activeSlide.highlightMetric }}</strong>
              </div>
            </div>
            <div class="sc-footer">
              {{ clientName || '客户' }} · {{ proposalTitle }} (V{{ version }}) · PMP 项目管理规范
            </div>
          </div>

          <!-- 编辑表单 -->
          <section class="card edit-box">
            <div class="edit-grid">
              <div>
                <label class="fld-lbl">所属章节标签</label>
                <el-input v-model="activeSlide.section" size="small" placeholder="如：三、关键痛点" />
              </div>
              <div>
                <label class="fld-lbl">右侧高亮大字指标（可选）</label>
                <el-input v-model="activeSlide.highlightMetric" size="small" placeholder="如：核价效率提升 60%" />
              </div>
            </div>
            <div class="mt-8">
              <label class="fld-lbl">单页标题（结论式，建议 22 字内）</label>
              <el-input v-model="activeSlide.title" size="small" />
            </div>
            <div class="mt-8">
              <label class="fld-lbl">副标题 / 核心洞察</label>
              <el-input v-model="activeSlide.subtitle" size="small" />
            </div>

            <div class="mt-10">
              <div class="bullets-head">
                <label class="fld-lbl">页面要点列表</label>
                <el-button size="small" text type="primary" @click="addBullet">+ 添加要点</el-button>
              </div>
              <div v-for="(_, bi) in activeSlide.bullets || []" :key="bi" class="bullet-row">
                <el-input v-model="activeSlide.bullets[bi]" size="small" placeholder="输入简明要点" />
                <button type="button" class="b-del" @click="removeBullet(bi)">删</button>
              </div>
            </div>

            <div class="mt-10">
              <label class="fld-lbl">演讲者备注 / 汇报话术提示（供销售上台讲解参考）</label>
              <el-input
                v-model="activeSlide.speakerNotes"
                type="textarea"
                :rows="3"
                size="small"
                placeholder="给老板讲这一页时的切入话术、案例引导与注意节奏"
              />
            </div>
          </section>
        </template>

        <section v-else class="card empty-ppt">
          <el-empty description="尚未生成正文 PPT 大纲（仍可直接下载由六大模块自动生成的 .pptx）" :image-size="64">
            <el-button type="primary" :loading="syncing" :disabled="!aiEnabled" @click="emit('sync-ai')">
              立即让 AI 生成同步 PPT 大纲
            </el-button>
          </el-empty>
        </section>
      </section>
    </div>
  </div>
</template>

<style scoped>
.ppt-wrap { display: flex; flex-direction: column; gap: 14px; }
.card {
  background: var(--ant-bg-container);
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  padding: 14px 16px;
}
.ppt-bar { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.ppt-bar h3 { margin: 0; font-size: 14.5px; font-weight: 600; }
.sub-hint { margin: 3px 0 0; font-size: 12px; color: var(--ant-text-tertiary); }
.ppt-actions { display: flex; gap: 8px; flex-wrap: wrap; }

.ppt-studio {
  display: grid;
  grid-template-columns: 270px minmax(0, 1fr);
  gap: 14px;
  align-items: start;
}

.thumb-rail {
  display: flex;
  flex-direction: column;
  gap: 6px;
  max-height: 760px;
  overflow-y: auto;
  padding: 10px;
}

.rail-item {
  display: flex;
  align-items: center;
  gap: 8px;
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius-sm);
  padding: 8px 9px;
  cursor: pointer;
  background: #fff;
}
.rail-item:hover:not(.auto-slide) { border-color: var(--ant-primary-border); }
.rail-item.active { border-color: var(--ant-primary); background: var(--ant-primary-bg); }
.rail-item.auto-slide { background: #fafafa; cursor: default; border-style: dashed; }

.p-num {
  font-size: 11px; font-weight: 700; color: #fff; background: #001529;
  border-radius: 4px; padding: 1px 5px; flex: 0 0 auto;
}
.rail-item.active .p-num { background: var(--ant-primary); }

.r-info { flex: 1; min-width: 0; display: flex; flex-direction: column; }
.r-info strong { font-size: 12.5px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.r-info span { font-size: 11px; color: var(--ant-text-tertiary); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }

.r-ops { display: flex; gap: 2px; }
.r-ops button {
  border: 1px solid var(--ant-border); background: #fff; color: var(--ant-text-secondary);
  border-radius: 3px; width: 20px; height: 20px; font-size: 11px; cursor: pointer; padding: 0;
}
.r-ops button:disabled { opacity: 0.35; cursor: not-allowed; }
.r-ops button.del:hover { color: var(--ant-error); border-color: var(--ant-error); }

.stage-col { display: flex; flex-direction: column; gap: 12px; }

/* 16:9 实时预览画布 */
.slide-canvas {
  aspect-ratio: 16 / 9;
  background: #f5f7fa;
  border: 1px solid #d9d9d9;
  border-radius: var(--radius);
  overflow: hidden;
  display: flex;
  flex-direction: column;
  box-shadow: 0 4px 14px rgba(0, 21, 41, 0.08);
}
.sc-header {
  background: #001529;
  border-bottom: 3px solid #1677ff;
  color: #fff;
  padding: 14px 20px;
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.sc-section { font-size: 11px; color: #69b1ff; font-weight: 600; }
.sc-title { font-size: 18px; font-weight: 700; margin-top: 2px; }
.sc-page { font-size: 12px; color: #91caff; font-weight: 600; }
.sc-sub {
  margin: 12px 20px 0;
  background: #e6f4ff;
  border: 1px solid #91caff;
  color: #0958d9;
  padding: 6px 12px;
  border-radius: 4px;
  font-size: 12.5px;
  font-weight: 600;
}
.sc-body {
  flex: 1;
  padding: 12px 20px;
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 14px;
  overflow: hidden;
}
.sc-body.has-metric {
  grid-template-columns: minmax(0, 1.8fr) minmax(0, 0.85fr);
}
.sc-bullets {
  background: #fff;
  border: 1px solid #e5e7eb;
  border-radius: 6px;
  padding: 12px 16px;
  overflow-y: auto;
}
.sc-bullets ul { margin: 0; padding-left: 16px; display: flex; flex-direction: column; gap: 7px; font-size: 13px; color: #1f2329; }
.sc-metric {
  background: #001529;
  border-top: 4px solid #1677ff;
  border-radius: 6px;
  padding: 16px;
  color: #fff;
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 8px;
}
.sm-lbl { font-size: 11px; color: #91caff; }
.sm-val { font-size: 20px; line-height: 1.3; }
.sc-footer {
  padding: 6px 20px;
  font-size: 11px;
  color: #8c8c8c;
  border-top: 1px solid #e5e7eb;
  background: #fff;
}

.edit-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
.fld-lbl { display: block; font-size: 12px; color: var(--ant-text-secondary); margin-bottom: 4px; font-weight: 500; }
.mt-8 { margin-top: 8px; }
.mt-10 { margin-top: 10px; }
.bullets-head { display: flex; align-items: center; justify-content: space-between; }
.bullet-row { display: flex; gap: 6px; margin-bottom: 6px; }
.b-del {
  border: 1px solid var(--ant-border); background: #fff; color: var(--ant-text-tertiary);
  border-radius: 4px; padding: 0 8px; font-size: 12px; cursor: pointer;
}
.b-del:hover { color: var(--ant-error); border-color: var(--ant-error); }

@media (max-width: 960px) {
  .ppt-studio, .edit-grid { grid-template-columns: minmax(0, 1fr); }
}
</style>
