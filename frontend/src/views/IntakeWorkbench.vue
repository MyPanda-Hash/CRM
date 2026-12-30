<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { clientApi, intakeApi, projectApi, proposalApi, requirementApi } from '@/api'
import IntakeCollectPanel from '@/components/IntakeCollectPanel.vue'
import RequirementRefineDrawer from '@/components/RequirementRefineDrawer.vue'
import ProposalBuilderPanel from '@/components/ProposalBuilderPanel.vue'
import ProposalTemplateManager from '@/components/ProposalTemplateManager.vue'

const route = useRoute()
const router = useRouter()

const clients = ref([])
const loadingClients = ref(false)
const selectedClientId = ref(null)
const projects = ref([])
const selectedProjectId = ref(null)
const capabilities = ref({ aiEnabled: true, aiModel: '', asrEnabled: false, asrModel: '' })

// 三步闭环：collect | open | proposal
const step = ref('collect')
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

const currentClient = computed(() =>
  clients.value.find((c) => c.id === selectedClientId.value) || null
)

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
    if (selectedProjectId.value && r.projectId !== selectedProjectId.value) return false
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

async function init() {
  loadingClients.value = true
  try {
    const [list, caps] = await Promise.all([
      clientApi.list(),
      intakeApi.capabilities().catch(() => ({ aiEnabled: false, aiModel: '', asrEnabled: false }))
    ])
    clients.value = list || []
    capabilities.value = caps
    const qClient = Number(route.query.clientId)
    if (qClient && clients.value.some((c) => c.id === qClient)) {
      selectedClientId.value = qClient
    } else if (clients.value.length) {
      selectedClientId.value = clients.value[0].id
    }
    if (['collect', 'open', 'proposal'].includes(String(route.query.step || ''))) {
      step.value = String(route.query.step)
    }
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loadingClients.value = false
  }
}

watch(selectedClientId, async (cid) => {
  selectedProjectId.value = null
  selectedReqIds.value = []
  reqCategoryFilter.value = ''
  if (!cid) {
    projects.value = []
    requirements.value = []
    proposalCount.value = 0
    return
  }
  await loadClientData(cid)
})

async function loadClientData(cid) {
  loadingReqs.value = true
  try {
    const [ps, reqs, propsList] = await Promise.all([
      projectApi.list(cid).catch(() => []),
      requirementApi.list(cid),
      proposalApi.list(cid).catch(() => [])
    ])
    projects.value = ps || []
    requirements.value = reqs || []
    proposalCount.value = (propsList || []).length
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
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loadingReqs.value = false
  }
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
    projectId: selectedProjectId.value || null,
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
  <div class="workbench" v-loading="loadingClients">
    <!-- 顶部客户与流程导航 -->
    <header class="card context-bar">
      <div class="ctx-left">
        <div class="ctx-picker">
          <label for="wb-client" class="ctx-label">当前客户</label>
          <el-select
            id="wb-client"
            v-model="selectedClientId"
            filterable
            placeholder="请选择要收集需求的客户"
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
        <div v-if="selectedClientId" class="ctx-picker">
          <label for="wb-proj" class="ctx-label">所属项目</label>
          <el-select
            id="wb-proj"
            v-model="selectedProjectId"
            clearable
            placeholder="全部项目"
            class="proj-select"
          >
            <el-option v-for="p in projects" :key="p.id" :label="p.name" :value="p.id" />
          </el-select>
        </div>
      </div>

      <div class="ctx-right">
        <template v-if="currentClient">
          <span class="ctx-stat">开放需求 <b class="num">{{ openRequirements.length }}</b> 条</span>
          <span class="ctx-stat">预估 <b class="num">{{ totalOpenDays }}</b> 人日</span>
          <el-button size="small" @click="router.push(`/clients/${currentClient.id}`)">
            查看客户详情 →
          </el-button>
        </template>
        <el-button size="small" type="primary" plain @click="templateDrawerOpen = true">
          <el-icon><Setting /></el-icon> 方案模板管理
        </el-button>
      </div>
    </header>

    <el-empty v-if="!selectedClientId && !loadingClients" description="暂无可用客户，请先新建客户或联系管理员授权" />

    <template v-if="selectedClientId">
      <!-- 三步闭环进度切换条 -->
      <nav aria-label="售前需求与方案工作流" class="step-nav">
        <button
          type="button"
          class="step-tab"
          :class="{ active: step === 'collect' }"
          :aria-current="step === 'collect' ? 'step' : undefined"
          @click="step = 'collect'"
        >
          <span class="step-num">1</span>
          <div class="step-text">
            <strong>问题与需求收集</strong>
            <span>上传沟通记录 · 语音/文字补充 · AI 拆解归类</span>
          </div>
        </button>

        <button
          type="button"
          class="step-tab"
          :class="{ active: step === 'open' }"
          :aria-current="step === 'open' ? 'step' : undefined"
          @click="step = 'open'"
        >
          <span class="step-num">2</span>
          <div class="step-text">
            <strong>开放需求池 & AI 深化 <em class="count-badge num">{{ openRequirements.length }}</em></strong>
            <span>按分类排列 · 点击修正 · AI 提问深化问题点</span>
          </div>
        </button>

        <button
          type="button"
          class="step-tab"
          :class="{ active: step === 'proposal' }"
          :aria-current="step === 'proposal' ? 'step' : undefined"
          @click="step = 'proposal'"
        >
          <span class="step-num">3</span>
          <div class="step-text">
            <strong>AI 方案与报价 <em class="count-badge num">{{ proposalCount }}</em></strong>
            <span>按问题点拆收费项 · 调价 · 排期与注意事项 · 导出/转合同</span>
          </div>
        </button>
      </nav>

      <!-- Step 1：信息收集与 AI 分析 -->
      <IntakeCollectPanel
        v-show="step === 'collect'"
        :client-id="selectedClientId"
        :project-id="selectedProjectId"
        :projects="projects"
        :capabilities="capabilities"
        @committed="onCommitted"
      />

      <!-- Step 2：开放需求池与 AI 深化 -->
      <section v-show="step === 'open'" class="open-section">
        <div class="card toolbar">
          <search class="filter-group">
            <el-input
              v-model="reqKeyword"
              placeholder="搜索标题 / 问题点 / 分类"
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
              <el-radio-button value="group">按分类分组</el-radio-button>
              <el-radio-button value="list">按条目列表</el-radio-button>
            </el-radio-group>
          </search>

          <div class="tool-actions">
            <el-button size="small" @click="selectAllFiltered">
              {{ filteredReqs.length && filteredReqs.every((r) => selectedReqIds.includes(r.id)) ? '取消全选' : '全选当前' }}
            </el-button>
            <el-button size="small" @click="openCreateReq">+ 手工补需求</el-button>
            <el-button type="primary" :disabled="!openRequirements.length" @click="jumpToProposalWithSelection">
              <el-icon><MagicStick /></el-icon>
              AI 撰写方案{{ selectedReqIds.length ? `（已选 ${selectedReqIds.length} 条）` : '' }}
            </el-button>
          </div>
        </div>

        <div v-loading="loadingReqs">
          <!-- 分组视图 -->
          <template v-if="reqViewMode === 'group' && groupedReqs.length">
            <section v-for="grp in groupedReqs" :key="grp.category" class="card group-card">
              <div class="group-head">
                <div class="group-title">
                  <span class="cat-dot" />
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
                      <span v-if="qaRounds(r)" class="ai-pill">AI 深化 {{ qaRounds(r) }} 轮</span>
                    </div>
                    <p v-if="r.painPoint" class="rc-pain">
                      <b>问题点：</b>{{ r.painPoint }}
                    </p>
                    <p v-if="r.detail" class="rc-detail">{{ r.detail }}</p>
                    <div v-if="r.acceptanceCriteria" class="rc-ac">
                      验收口径：{{ r.acceptanceCriteria }}
                    </div>
                  </div>
                  <div class="rc-ops" @click.stop>
                    <el-button size="small" type="primary" plain @click="openRefine(r)">修正 / AI 深化</el-button>
                    <el-button text size="small" type="danger" @click="removeReq(r)">删除</el-button>
                  </div>
                </article>
              </div>
            </section>
          </template>

          <!-- 条目列表视图 -->
          <section v-else-if="reqViewMode === 'list' && filteredReqs.length" class="card">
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
                  <el-button text size="small" type="primary" @click.stop="openRefine(row)">AI 深化修正</el-button>
                  <el-button text size="small" type="danger" @click.stop="removeReq(row)">删除</el-button>
                </template>
              </el-table-column>
            </el-table>
          </section>

          <section v-else class="card">
            <el-empty description="当前筛选条件下还没有开放需求" :image-size="68">
              <div class="tool-actions">
                <el-button type="primary" @click="step = 'collect'">去收集框粘贴/语音录入</el-button>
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
        :project-id="selectedProjectId"
        :projects="projects"
        :open-requirements="openRequirements"
        :preselected-req-ids="selectedReqIds"
        :ai-enabled="capabilities.aiEnabled"
        @changed="(n) => (proposalCount = n)"
        @open-templates="templateDrawerOpen = true"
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
      :projects="projects"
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
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.card {
  background: var(--ant-bg-container);
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  padding: 14px 16px;
}

.context-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.ctx-left {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
}

.ctx-picker {
  display: flex;
  align-items: center;
  gap: 8px;
}

.ctx-label {
  font-size: 13px;
  font-weight: 600;
  color: var(--ant-text-secondary);
  white-space: nowrap;
}

.client-select {
  width: 280px;
}

.proj-select {
  width: 190px;
}

.ctx-right {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.ctx-stat {
  font-size: 12.5px;
  color: var(--ant-text-secondary);
  background: #fafafa;
  border: 1px solid var(--ant-border-secondary);
  border-radius: 16px;
  padding: 3px 10px;
}

.ctx-stat b {
  color: var(--ant-text);
}

.step-nav {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}

.step-tab {
  display: flex;
  align-items: center;
  gap: 12px;
  text-align: left;
  background: var(--ant-bg-container);
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  padding: 12px 14px;
  cursor: pointer;
  transition: border-color 0.14s ease, box-shadow 0.14s ease, background 0.14s ease;
}

.step-tab:hover {
  border-color: var(--ant-primary-border);
}

.step-tab.active {
  border-color: var(--ant-primary);
  background: var(--ant-primary-bg);
  box-shadow: 0 1px 4px rgba(22, 119, 255, 0.12);
}

.step-num {
  width: 28px;
  height: 28px;
  flex: 0 0 28px;
  border-radius: 50%;
  background: #f0f0f0;
  color: var(--ant-text-secondary);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-weight: 700;
  font-size: 13px;
}

.step-tab.active .step-num {
  background: var(--ant-primary);
  color: #fff;
}

.step-text {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.step-text strong {
  font-size: 14px;
  color: var(--ant-text);
  display: flex;
  align-items: center;
  gap: 6px;
}

.step-text span {
  font-size: 12px;
  color: var(--ant-text-tertiary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.count-badge {
  font-style: normal;
  font-size: 11.5px;
  background: rgba(22, 119, 255, 0.14);
  color: var(--ant-primary-active);
  border-radius: 10px;
  padding: 0 7px;
  line-height: 18px;
}

.open-section {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}

.filter-group {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.kw-input {
  width: 230px;
}

.sel-sm {
  width: 126px;
}

.tool-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.group-card {
  margin-bottom: 12px;
}

.group-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
}

.group-title {
  display: flex;
  align-items: center;
  gap: 8px;
}

.cat-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--ant-primary);
}

.group-title h4 {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
}

.req-cards {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.req-row-card {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius-sm);
  padding: 11px 12px;
  cursor: pointer;
  transition: border-color 0.12s ease, background 0.12s ease;
}

.req-row-card:hover {
  border-color: var(--ant-primary-border);
  background: #fafcff;
}

.req-row-card.selected {
  border-color: var(--ant-primary);
  background: #f5f9ff;
}

.rc-check {
  padding-top: 2px;
}

.rc-body {
  flex: 1;
  min-width: 0;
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
  margin: 5px 0 0;
  font-size: 12.5px;
  color: #ad4e00;
  background: #fff7e6;
  border-radius: 4px;
  padding: 3px 8px;
}

.rc-detail {
  margin: 5px 0 0;
  font-size: 12.5px;
  color: var(--ant-text-secondary);
  line-height: 1.5;
}

.rc-ac {
  margin-top: 4px;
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
.ai-pill { background: var(--ant-primary-bg); color: var(--ant-primary-active); border-color: var(--ant-primary-border); }
.cat-badge { background: #f0f5ff; color: #1d39c4; }

.tbl-title { font-weight: 600; font-size: 13.5px; }
.tbl-pain { font-size: 12px; color: #ad4e00; margin-top: 2px; }
.tbl-detail { font-size: 12px; color: var(--ant-text-tertiary); margin-top: 2px; }

.dlg-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 12px;
}

.dim {
  color: var(--ant-text-tertiary);
  font-size: 12px;
}

@media (max-width: 960px) {
  .step-nav {
    grid-template-columns: minmax(0, 1fr);
  }
  .client-select,
  .proj-select,
  .kw-input {
    width: 100%;
  }
  .req-row-card {
    flex-direction: column;
  }
}
</style>
