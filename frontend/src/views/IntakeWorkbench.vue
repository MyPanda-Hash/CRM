<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { clientApi, intakeApi, proposalApi, requirementApi } from '@/api'
import IntakeCollectPanel from '@/components/IntakeCollectPanel.vue'
import RequirementRefineDrawer from '@/components/RequirementRefineDrawer.vue'
import ProposalBuilderPanel from '@/components/ProposalBuilderPanel.vue'
import ProposalTemplateManager from '@/components/ProposalTemplateManager.vue'

const props = defineProps({
  embeddedClientId: { type: Number, default: null },
  embeddedClientName: { type: String, default: '' },
  initialStep: { type: String, default: 'collect' }
})

const emit = defineEmits(['changed', 'view-contracts'])

const route = useRoute()
const router = useRouter()

const isEmbedded = computed(() => Boolean(props.embeddedClientId))
const clients = ref([])
const loadingClients = ref(false)
const selectedClientId = ref(props.embeddedClientId || null)
const capabilities = ref({ aiEnabled: true, aiModel: '', asrEnabled: false, asrModel: '' })

// 三步闭环：collect | open | proposal
const step = ref(['collect', 'open', 'proposal'].includes(props.initialStep) ? props.initialStep : 'collect')
const templateDrawerOpen = ref(false)

// 开放需求池状态
const requirements = ref([])
const loadingReqs = ref(false)
const reqViewMode = ref('group') // group | list
const reqStatusScope = ref('OPEN') // OPEN | ALL | DONE | DROPPED
const reqCategoryFilter = ref('')
const reqKeyword = ref('')
const selectedReqIds = ref([])

// 点击修正与 AI 深化抽屉
const refineOpen = ref(false)
const activeReq = ref(null)

// 手工快速新增开放需求
const createDialog = ref(false)
const creatingReq = ref(false)
const createForm = ref({})

// 方案数量徽标 & 引用
const proposalCount = ref(0)
const proposalRef = ref(null)

const currentClient = computed(() => {
  if (isEmbedded.value) {
    return { id: props.embeddedClientId, name: props.embeddedClientName }
  }
  return clients.value.find((c) => c.id === selectedClientId.value) || null
})

const openRequirements = computed(() =>
  requirements.value.filter((r) => !['DONE', 'DROPPED', 'CLOSED', 'DELIVERED'].includes(r.status))
)

const allCategories = computed(() => {
  const set = new Set()
  for (const r of requirements.value) {
    set.add(r.category || '未分类')
  }
  return Array.from(set)
})

const filteredReqs = computed(() => {
  const kw = reqKeyword.value.trim().toLowerCase()
  return requirements.value.filter((r) => {
    if (reqStatusScope.value === 'OPEN' && ['DONE', 'DROPPED', 'CLOSED', 'DELIVERED'].includes(r.status)) return false
    if (reqStatusScope.value === 'DONE' && r.status !== 'DONE') return false
    if (reqStatusScope.value === 'DROPPED' && r.status !== 'DROPPED') return false
    if (reqCategoryFilter.value && (r.category || '未分类') !== reqCategoryFilter.value) return false
    if (kw) {
      const hay = `${r.title || ''} ${r.painPoint || ''} ${r.detail || ''} ${r.category || ''}`.toLowerCase()
      if (!hay.includes(kw)) return false
    }
    return true
  })
})

const groupedReqs = computed(() => {
  const map = new Map()
  for (const r of filteredReqs.value) {
    const cat = r.category || '未分类'
    if (!map.has(cat)) map.set(cat, [])
    map.get(cat).push(r)
  }
  return Array.from(map.entries()).map(([category, items]) => ({
    category,
    items,
    days: items.reduce((sum, x) => sum + Number(x.workDays || 0), 0)
  }))
})

const totalOpenDays = computed(() =>
  Math.round(openRequirements.value.reduce((acc, r) => acc + Number(r.workDays || 0), 0) * 10) / 10
)

function notifyParentCounts() {
  emit('changed', {
    openCount: openRequirements.value.length,
    proposalCount: proposalCount.value
  })
}

async function init() {
  loadingClients.value = true
  try {
    const caps = await intakeApi.capabilities().catch(() => ({ aiEnabled: false, aiModel: '', asrEnabled: false }))
    capabilities.value = caps
    if (isEmbedded.value) {
      selectedClientId.value = props.embeddedClientId
      if (['collect', 'open', 'proposal'].includes(props.initialStep)) {
        step.value = props.initialStep
      }
      await loadClientData(props.embeddedClientId)
    } else {
      const list = await clientApi.list()
      clients.value = list || []
      const qClient = Number(route.query.clientId)
      if (qClient && clients.value.some((c) => c.id === qClient)) {
        selectedClientId.value = qClient
      } else if (clients.value.length) {
        selectedClientId.value = clients.value[0].id
      }
      if (['collect', 'open', 'proposal'].includes(String(route.query.step || ''))) {
        step.value = String(route.query.step)
      }
    }
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loadingClients.value = false
  }
}

watch(
  () => props.embeddedClientId,
  (cid) => {
    if (cid) selectedClientId.value = cid
  }
)

watch(
  () => props.initialStep,
  (s) => {
    if (['collect', 'open', 'proposal'].includes(s)) step.value = s
  }
)

watch(selectedClientId, async (cid) => {
  selectedReqIds.value = []
  reqCategoryFilter.value = ''
  if (!cid) {
    requirements.value = []
    proposalCount.value = 0
    notifyParentCounts()
    return
  }
  await loadClientData(cid)
})

async function loadClientData(cid) {
  loadingReqs.value = true
  try {
    const [reqs, propsList] = await Promise.all([
      requirementApi.list(cid),
      proposalApi.list(cid).catch(() => [])
    ])
    requirements.value = reqs || []
    proposalCount.value = (propsList || []).length
    notifyParentCounts()
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loadingReqs.value = false
  }
}

async function reloadReqs() {
  if (!selectedClientId.value) return
  loadingReqs.value = true
  try {
    requirements.value = await requirementApi.list(selectedClientId.value)
    notifyParentCounts()
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loadingReqs.value = false
  }
}

function onProposalCountChanged(n) {
  proposalCount.value = n
  notifyParentCounts()
}

async function onCommitted(created) {
  await reloadReqs()
  selectedReqIds.value = (created || []).map((r) => r.id)
  step.value = 'open'
}

function openRefine(req) {
  activeReq.value = req
  refineOpen.value = true
}

async function onReqSaved(updated) {
  await reloadReqs()
  if (updated?.id) {
    activeReq.value = requirements.value.find((r) => r.id === updated.id) || updated
  }
}

async function removeReq(req) {
  try {
    await ElMessageBox.confirm(`确认删除需求「${req.title}」？`, '删除需求', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  try {
    await requirementApi.remove(req.id)
    selectedReqIds.value = selectedReqIds.value.filter((id) => id !== req.id)
    await reloadReqs()
    ElMessage.success('已删除')
  } catch (e) {
    ElMessage.error(e.message)
  }
}

function toggleReqSelect(id) {
  const idx = selectedReqIds.value.indexOf(id)
  if (idx >= 0) selectedReqIds.value.splice(idx, 1)
  else selectedReqIds.value.push(id)
}

function selectAllFiltered() {
  const ids = filteredReqs.value.map((r) => r.id)
  const allSelected = ids.length > 0 && ids.every((id) => selectedReqIds.value.includes(id))
  selectedReqIds.value = allSelected ? [] : ids
}

function jumpToProposalWithSelection() {
  const ids = selectedReqIds.value.length
    ? [...selectedReqIds.value]
    : openRequirements.value.map((r) => r.id)
  selectedReqIds.value = ids
  step.value = 'proposal'
  setTimeout(() => {
    proposalRef.value?.openGenerateDialog(ids)
  }, 60)
}

function openCreateReq() {
  createForm.value = {
    clientId: selectedClientId.value,
    projectId: null,
    category: reqCategoryFilter.value || '通用业务',
    title: '',
    painPoint: '',
    detail: '',
    acceptanceCriteria: '',
    priority: 'MEDIUM',
    reqType: 'NEW',
    status: 'PENDING',
    workDays: 2,
    nextStep: '',
    source: 'MANUAL'
  }
  createDialog.value = true
}

async function submitCreateReq() {
  if (!createForm.value.title?.trim()) {
    ElMessage.warning('请填写需求标题')
    return
  }
  creatingReq.value = true
  try {
    await requirementApi.create({ ...createForm.value, title: createForm.value.title.trim() })
    createDialog.value = false
    await reloadReqs()
    ElMessage.success('已添加到客户开放需求')
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    creatingReq.value = false
  }
}

function qaRounds(r) {
  if (!r?.qaHistoryJson) return 0
  try {
    const a = JSON.parse(r.qaHistoryJson)
    return Array.isArray(a) ? a.length : 0
  } catch {
    return 0
  }
}

function prioLabel(p) {
  return { HIGH: '高', MEDIUM: '中', LOW: '低' }[p] || '中'
}

function statusLabel(s) {
  return { PENDING: '待处理', DOING: '进行中', DONE: '已完成', DROPPED: '已放弃' }[s] || s
}

function onSearchKeydown(e) {
  if (e.isComposing) return
  if (e.key === 'Enter') reloadReqs()
}

onMounted(init)
</script>

<template>
  <div class="workbench" :class="{ embedded: isEmbedded }" v-loading="loadingClients">
    <!-- 独立路由模式才显示顶部客户切换栏；嵌入客户详情页时直接由客户上下文承载 -->
    <header v-if="!isEmbedded" class="wb-header">
      <div class="wb-identity">
        <div class="client-switcher">
          <label for="wb-client" class="visually-hidden">选择当前客户</label>
          <el-select
            id="wb-client"
            v-model="selectedClientId"
            filterable
            placeholder="请选择客户"
            class="client-select"
          >
            <el-option
              v-for="c in clients"
              :key="c.id"
              :label="`${c.name}${c.industry ? ' · ' + c.industry : ''}`"
              :value="c.id"
            />
          </el-select>
        </div>

        <div v-if="currentClient" class="wb-metrics">
          <span>开放需求 <strong class="num">{{ openRequirements.length }}</strong> 条</span>
          <span class="sep" aria-hidden="true">·</span>
          <span>预估 <strong class="num">{{ totalOpenDays }}</strong> 人日</span>
          <template v-if="proposalCount">
            <span class="sep" aria-hidden="true">·</span>
            <span>方案 <strong class="num">{{ proposalCount }}</strong> 版</span>
          </template>
        </div>
      </div>

      <div class="wb-actions">
        <el-button
          v-if="currentClient"
          text
          size="small"
          class="ghost-link"
          @click="router.push(`/clients/${currentClient.id}`)"
        >
          客户详情 <el-icon class="el-icon--right"><ArrowRight /></el-icon>
        </el-button>
        <el-button size="small" plain @click="templateDrawerOpen = true">
          <el-icon><Setting /></el-icon> 方案模板
        </el-button>
      </div>
    </header>

    <el-empty v-if="!selectedClientId && !loadingClients" description="暂无可用客户，请先新建客户或联系管理员授权" />

    <template v-if="selectedClientId">
      <!-- 三步流程切换条 + 嵌入模式下的右侧轻统计与模板入口 -->
      <div class="step-row">
        <nav aria-label="售前需求与方案工作流" class="step-track">
          <button
            type="button"
            class="step-item"
            :class="{ active: step === 'collect' }"
            :aria-current="step === 'collect' ? 'step' : undefined"
            @click="step = 'collect'"
          >
            <span class="step-index num">01</span>
            <span class="step-label">收集与分析</span>
          </button>

          <span class="step-divider" aria-hidden="true" />

          <button
            type="button"
            class="step-item"
            :class="{ active: step === 'open' }"
            :aria-current="step === 'open' ? 'step' : undefined"
            @click="step = 'open'"
          >
            <span class="step-index num">02</span>
            <span class="step-label">开放需求池</span>
            <span v-if="openRequirements.length" class="step-count num">{{ openRequirements.length }}</span>
          </button>

          <span class="step-divider" aria-hidden="true" />

          <button
            type="button"
            class="step-item"
            :class="{ active: step === 'proposal' }"
            :aria-current="step === 'proposal' ? 'step' : undefined"
            @click="step = 'proposal'"
          >
            <span class="step-index num">03</span>
            <span class="step-label">方案与报价</span>
            <span v-if="proposalCount" class="step-count num">{{ proposalCount }}</span>
          </button>
        </nav>

        <div v-if="isEmbedded" class="embedded-meta">
          <div class="wb-metrics">
            <span>开放需求 <strong class="num">{{ openRequirements.length }}</strong> 条</span>
            <span class="sep" aria-hidden="true">·</span>
            <span>预估 <strong class="num">{{ totalOpenDays }}</strong> 人日</span>
          </div>
          <el-button size="small" plain @click="templateDrawerOpen = true">
            <el-icon><Setting /></el-icon> 方案模板
          </el-button>
        </div>
      </div>

      <!-- Step 1：信息收集与 AI 分析 -->
      <IntakeCollectPanel
        v-show="step === 'collect'"
        :client-id="selectedClientId"
        :client-name="currentClient?.name || ''"
        :capabilities="capabilities"
        @committed="onCommitted"
      />

      <!-- Step 2：开放需求池与 AI 深化 -->
      <section v-show="step === 'open'" class="open-section">
        <div class="surface toolbar">
          <!-- 使用 role="search" 容器，避免与全局 Element Plus Search 图标组件重名冲突 -->
          <div role="search" class="filter-group">
            <el-input
              v-model="reqKeyword"
              placeholder="搜索标题、问题点或分类"
              clearable
              class="kw-input"
              @keydown="onSearchKeydown"
            >
              <template #prefix><el-icon><Search /></el-icon></template>
            </el-input>
            <el-select v-model="reqStatusScope" class="sel-sm">
              <el-option value="OPEN" label="仅开放需求" />
              <el-option value="ALL" label="全部状态" />
              <el-option value="DONE" label="已完成" />
              <el-option value="DROPPED" label="已放弃" />
            </el-select>
            <el-select v-model="reqCategoryFilter" clearable placeholder="全部分类" class="sel-sm">
              <el-option v-for="c in allCategories" :key="c" :label="c" :value="c" />
            </el-select>
            <el-radio-group v-model="reqViewMode" size="small">
              <el-radio-button value="group">分组</el-radio-button>
              <el-radio-button value="list">列表</el-radio-button>
            </el-radio-group>
          </div>

          <div class="tool-actions">
            <el-button size="small" text @click="selectAllFiltered">
              {{ filteredReqs.length && filteredReqs.every((r) => selectedReqIds.includes(r.id)) ? '取消全选' : '全选' }}
            </el-button>
            <el-button size="small" @click="openCreateReq">+ 补一条需求</el-button>
            <el-button type="primary" :disabled="!openRequirements.length" @click="jumpToProposalWithSelection">
              <el-icon><MagicStick /></el-icon>
              AI 撰写方案{{ selectedReqIds.length ? `（${selectedReqIds.length}）` : '' }}
            </el-button>
          </div>
        </div>

        <div v-loading="loadingReqs">
          <!-- 分组视图 -->
          <template v-if="reqViewMode === 'group' && groupedReqs.length">
            <section v-for="grp in groupedReqs" :key="grp.category" class="surface group-card">
              <div class="group-head">
                <div class="group-title">
                  <h4>{{ grp.category }}</h4>
                  <span class="dim num">{{ grp.items.length }} 条 · 约 {{ Math.round(grp.days * 10) / 10 }} 人日</span>
                </div>
              </div>
              <div class="req-cards">
                <article
                  v-for="r in grp.items"
                  :key="r.id"
                  class="req-row-card"
                  :class="{ selected: selectedReqIds.includes(r.id) }"
                  @click="openRefine(r)"
                >
                  <div class="rc-check" @click.stop>
                    <el-checkbox
                      :model-value="selectedReqIds.includes(r.id)"
                      :aria-label="`选择需求 ${r.title}`"
                      @change="toggleReqSelect(r.id)"
                    />
                  </div>
                  <div class="rc-body">
                    <div class="rc-top">
                      <strong class="rc-title">{{ r.title }}</strong>
                      <span class="prio-tag" :class="'p-' + (r.priority || 'medium').toLowerCase()">
                        {{ prioLabel(r.priority) }}优
                      </span>
                      <span class="st-pill" :class="'s-' + (r.status || 'pending').toLowerCase()">
                        {{ statusLabel(r.status) }}
                      </span>
                      <span v-if="r.workDays" class="days-pill num">{{ r.workDays }} 人日</span>
                      <span v-if="qaRounds(r)" class="ai-pill">已深化 {{ qaRounds(r) }} 轮</span>
                    </div>
                    <p v-if="r.painPoint" class="rc-pain">
                      <span class="pain-k">问题点</span>{{ r.painPoint }}
                    </p>
                    <p v-if="r.detail" class="rc-detail">{{ r.detail }}</p>
                    <div v-if="r.acceptanceCriteria" class="rc-ac">
                      验收口径：{{ r.acceptanceCriteria }}
                    </div>
                  </div>
                  <div class="rc-ops" @click.stop>
                    <el-button size="small" plain type="primary" @click="openRefine(r)">AI 深化</el-button>
                    <el-button text size="small" type="danger" @click="removeReq(r)">删除</el-button>
                  </div>
                </article>
              </div>
            </section>
          </template>

          <!-- 条目列表视图 -->
          <section v-else-if="reqViewMode === 'list' && filteredReqs.length" class="surface">
            <el-table :data="filteredReqs" @row-click="openRefine">
              <el-table-column width="42">
                <template #default="{ row }">
                  <div @click.stop>
                    <el-checkbox
                      :model-value="selectedReqIds.includes(row.id)"
                      @change="toggleReqSelect(row.id)"
                    />
                  </div>
                </template>
              </el-table-column>
              <el-table-column label="业务分类" width="110">
                <template #default="{ row }">
                  <span class="cat-badge">{{ row.category || '未分类' }}</span>
                </template>
              </el-table-column>
              <el-table-column label="需求与对应问题点" min-width="320">
                <template #default="{ row }">
                  <div class="tbl-title">{{ row.title }}</div>
                  <div v-if="row.painPoint" class="tbl-pain">问题点：{{ row.painPoint }}</div>
                  <div v-else-if="row.detail" class="tbl-detail">{{ row.detail }}</div>
                </template>
              </el-table-column>
              <el-table-column label="人日" width="76" align="right">
                <template #default="{ row }"><span class="num">{{ row.workDays ?? '—' }}</span></template>
              </el-table-column>
              <el-table-column label="深化" width="90">
                <template #default="{ row }">
                  <span v-if="qaRounds(row)" class="ai-pill">{{ qaRounds(row) }} 轮</span>
                  <span v-else class="dim">待深化</span>
                </template>
              </el-table-column>
              <el-table-column label="状态" width="84">
                <template #default="{ row }">
                  <span class="st-pill" :class="'s-' + (row.status || 'pending').toLowerCase()">
                    {{ statusLabel(row.status) }}
                  </span>
                </template>
              </el-table-column>
              <el-table-column label="操作" width="150" align="right">
                <template #default="{ row }">
                  <el-button text size="small" type="primary" @click.stop="openRefine(row)">AI 深化</el-button>
                  <el-button text size="small" type="danger" @click.stop="removeReq(row)">删除</el-button>
                </template>
              </el-table-column>
            </el-table>
          </section>

          <section v-else class="surface">
            <el-empty description="当前筛选条件下还没有开放需求" :image-size="68">
              <div class="tool-actions">
                <el-button type="primary" @click="step = 'collect'">去收集与分析</el-button>
                <el-button @click="openCreateReq">手工添加一条</el-button>
              </div>
            </el-empty>
          </section>
        </div>
      </section>

      <!-- Step 3：AI 方案与报价 -->
      <ProposalBuilderPanel
        v-show="step === 'proposal'"
        ref="proposalRef"
        :client-id="selectedClientId"
        :client-name="currentClient?.name || ''"
        :open-requirements="openRequirements"
        :preselected-req-ids="selectedReqIds"
        :ai-enabled="capabilities.aiEnabled"
        @changed="onProposalCountChanged"
        @open-templates="templateDrawerOpen = true"
        @view-contracts="emit('view-contracts')"
      />
    </template>

    <!-- 方案模板管理抽屉 -->
    <ProposalTemplateManager
      v-model="templateDrawerOpen"
      @changed="() => proposalRef?.loadTemplates()"
    />

    <!-- 需求修正 & AI 提问深化抽屉 -->
    <RequirementRefineDrawer
      v-model="refineOpen"
      :requirement="activeReq"
      :categories="allCategories"
      :ai-enabled="capabilities.aiEnabled"
      @saved="onReqSaved"
    />

    <!-- 手工新建开放需求弹窗 -->
    <el-dialog v-model="createDialog" title="手工新增客户开放需求" width="580px">
      <el-form label-position="top">
        <div class="dlg-grid">
          <el-form-item label="业务归类">
            <el-select v-model="createForm.category" filterable allow-create default-first-option style="width: 100%">
              <el-option v-for="c in allCategories" :key="c" :label="c" :value="c" />
            </el-select>
          </el-form-item>
          <el-form-item label="预估人日">
            <el-input-number v-model="createForm.workDays" :min="0" :max="999" :step="0.5" :precision="1" style="width: 100%" />
          </el-form-item>
        </div>
        <el-form-item label="需求标题" required>
          <el-input v-model="createForm.title" maxlength="300" placeholder="一句话说清要交付的能力" />
        </el-form-item>
        <el-form-item label="对应客户问题点">
          <el-input v-model="createForm.painPoint" type="textarea" :rows="2" placeholder="客户现状遇到了什么问题" />
        </el-form-item>
        <el-form-item label="详细要求">
          <el-input v-model="createForm.detail" type="textarea" :rows="3" />
        </el-form-item>
        <el-form-item label="初步验收口径">
          <el-input v-model="createForm.acceptanceCriteria" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createDialog = false">取消</el-button>
        <el-button type="primary" :loading="creatingReq" @click="submitCreateReq">确定新增</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.workbench {
  inline-size: 100%;
  max-inline-size: 1080px;
  margin-inline: auto;
  display: flex;
  flex-direction: column;
  gap: 18px;
  padding-block: 4px 24px;
}

.workbench.embedded {
  max-inline-size: none;
  padding-block: 0 12px;
  gap: 16px;
}

.step-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  flex-wrap: wrap;
}

.embedded-meta {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
}

/* 顶部客户上下文：无冗余卡片盒，与背景自然融合 */
.wb-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}

.wb-identity {
  display: flex;
  align-items: center;
  gap: 16px;
  flex-wrap: wrap;
  min-inline-size: 0;
}

.client-switcher {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.client-select {
  inline-size: 270px;
}

.client-select :deep(.el-select__wrapper) {
  background: #ffffff;
  box-shadow: 0 0 0 1px rgba(15, 23, 42, 0.1) inset, 0 1px 2px rgba(15, 23, 42, 0.04);
  font-weight: 600;
}

.proj-select {
  inline-size: 168px;
}

.wb-metrics {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--ant-text-tertiary);
}

.wb-metrics strong {
  color: var(--ant-text);
  font-weight: 600;
}

.wb-metrics .sep {
  opacity: 0.45;
}

.wb-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.ghost-link {
  color: var(--ant-text-secondary);
}

.ghost-link:hover {
  color: var(--ant-primary);
}

/* 精简三步分段导航：安静清晰，一眼聚焦当前阶段 */
.step-track {
  display: inline-flex;
  align-items: center;
  align-self: flex-start;
  gap: 4px;
  background: rgba(15, 23, 42, 0.045);
  border-radius: 10px;
  padding: 4px;
  max-inline-size: 100%;
  overflow-x: auto;
}

.step-item {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  border: 0;
  background: transparent;
  color: var(--ant-text-secondary);
  font-family: inherit;
  font-size: 13.5px;
  font-weight: 500;
  padding: 7px 16px;
  border-radius: 7px;
  cursor: pointer;
  white-space: nowrap;
  transition: background-color 0.16s ease, color 0.16s ease, box-shadow 0.16s ease;
}

.step-item:hover {
  color: var(--ant-text);
}

.step-item:focus-visible {
  outline: 2px solid var(--ant-primary);
  outline-offset: 1px;
}

.step-item.active {
  background: #ffffff;
  color: var(--ant-text);
  font-weight: 600;
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.08), 0 1px 1px rgba(15, 23, 42, 0.04);
}

.step-index {
  font-size: 11.5px;
  font-weight: 700;
  color: var(--ant-text-tertiary);
  letter-spacing: 0.02em;
}

.step-item.active .step-index {
  color: var(--ant-primary);
}

.step-count {
  font-size: 11.5px;
  font-weight: 600;
  color: var(--ant-text-secondary);
  background: rgba(15, 23, 42, 0.07);
  border-radius: 10px;
  padding: 0 7px;
  line-height: 18px;
}

.step-item.active .step-count {
  background: var(--ant-primary-bg);
  color: var(--ant-primary-active);
}

.step-divider {
  inline-size: 1px;
  block-size: 14px;
  background: rgba(15, 23, 42, 0.08);
}

/* 通用表面容器：精致圆角 + 克制微阴影，告别生硬边框堆叠 */
.surface {
  background: #ffffff;
  border: 1px solid rgba(15, 23, 42, 0.07);
  border-radius: 12px;
  padding: 18px 20px;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.03), 0 4px 16px rgba(15, 23, 42, 0.025);
}

.open-section {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 14px 18px;
}

.filter-group {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.kw-input {
  inline-size: 220px;
}

.sel-sm {
  inline-size: 120px;
}

.tool-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.group-card {
  margin-block-end: 14px;
}

.group-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-block-end: 12px;
}

.group-title {
  display: flex;
  align-items: baseline;
  gap: 10px;
}

.group-title h4 {
  margin: 0;
  font-size: 14.5px;
  font-weight: 600;
  color: var(--ant-text);
}

.req-cards {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.req-row-card {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  border: 1px solid rgba(15, 23, 42, 0.07);
  border-radius: 8px;
  padding: 12px 14px;
  cursor: pointer;
  background: #ffffff;
  transition: border-color 0.14s ease, background-color 0.14s ease, box-shadow 0.14s ease;
}

.req-row-card:hover {
  border-color: rgba(22, 119, 255, 0.35);
  background: #fafcff;
}

.req-row-card.selected {
  border-color: var(--ant-primary);
  background: #f5f9ff;
}

.rc-check {
  padding-block-start: 2px;
}

.rc-body {
  flex: 1;
  min-inline-size: 0;
}

.rc-top {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.rc-title {
  font-size: 14px;
  color: var(--ant-text);
}

.rc-pain {
  margin: 6px 0 0;
  font-size: 12.5px;
  color: #8c4a00;
  display: flex;
  align-items: baseline;
  gap: 6px;
  line-height: 1.5;
}

.pain-k {
  flex: none;
  font-size: 11px;
  font-weight: 600;
  color: #ad4e00;
  background: #fff7e6;
  border-radius: 4px;
  padding: 0 5px;
  line-height: 18px;
}

.rc-detail {
  margin: 5px 0 0;
  font-size: 13px;
  color: var(--ant-text-secondary);
  line-height: 1.55;
}

.rc-ac {
  margin-block-start: 5px;
  font-size: 12px;
  color: var(--ant-text-tertiary);
}

.rc-ops {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  gap: 4px;
}

.prio-tag,
.st-pill,
.days-pill,
.ai-pill,
.cat-badge {
  display: inline-block;
  font-size: 11.5px;
  line-height: 19px;
  padding: 0 6px;
  border-radius: 4px;
  border: 1px solid transparent;
  white-space: nowrap;
}

.p-high { background: var(--ant-error-bg); color: #a8071a; border-color: var(--ant-error-border); }
.p-medium { background: var(--ant-warning-bg); color: #ad6800; border-color: var(--ant-warning-border); }
.p-low { background: #fafafa; color: var(--ant-text-tertiary); border-color: var(--ant-border-secondary); }

.s-pending { background: #fafafa; color: var(--ant-text-secondary); border-color: var(--ant-border); }
.s-doing { background: var(--ant-primary-bg); color: var(--ant-primary-active); border-color: var(--ant-primary-border); }
.s-done { background: var(--ant-success-bg); color: #237804; border-color: var(--ant-success-border); }
.s-dropped { background: #fafafa; color: var(--ant-text-tertiary); border-color: var(--ant-border-secondary); }

.days-pill { background: #f5f5f5; color: var(--ant-text-secondary); }
.ai-pill { background: var(--ant-primary-bg); color: var(--ant-primary-active); }
.cat-badge { background: #f0f5ff; color: #1d39c4; }

.tbl-title { font-weight: 600; font-size: 13.5px; }
.tbl-pain { font-size: 12px; color: #ad4e00; margin-block-start: 2px; }
.tbl-detail { font-size: 12px; color: var(--ant-text-tertiary); margin-block-start: 2px; }

.dlg-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 12px;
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

@media (max-width: 860px) {
  .wb-header {
    align-items: stretch;
  }
  .client-select,
  .proj-select,
  .kw-input {
    inline-size: 100%;
  }
  .step-track {
    display: flex;
    inline-size: 100%;
  }
  .step-item {
    flex: 1;
    justify-content: center;
    padding: 7px 10px;
  }
  .step-divider {
    display: none;
  }
  .req-row-card {
    flex-direction: column;
  }
}
</style>
