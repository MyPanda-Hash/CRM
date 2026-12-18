<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { projectApi } from '@/api'
import { useAuthStore } from '@/stores/auth'

const router = useRouter()
const auth = useAuthStore()

const rows = ref([])
const stats = ref({})
const loading = ref(false)
const keyword = ref('')

const dialog = ref(false)
const saving = ref(false)
const form = ref({})

const filtered = computed(() => {
  const k = keyword.value.trim().toLowerCase()
  if (!k) return rows.value
  return rows.value.filter(p =>
    (p.name || '').toLowerCase().includes(k) ||
    (p.phase || '').toLowerCase().includes(k)
  )
})

async function load() {
  loading.value = true
  try {
    // 只取全局项目框架；客户项目在各自客户详情里
    rows.value = await projectApi.globalList().catch(() => [])
    const entries = await Promise.all(
      rows.value.map(p => projectApi.stats(p.id).then(s => [p.id, s]).catch(() => [p.id, {}]))
    )
    const map = {}
    for (const [id, s] of entries) map[id] = s
    stats.value = map
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loading.value = false
  }
}

function openCreate() {
  form.value = {
    scope: 'GLOBAL',
    phase: '', name: '', status: 'ACTIVE',
    progress: 0, goLiveDate: null, remark: ''
  }
  dialog.value = true
}

async function submitCreate() {
  if (!form.value.name?.trim()) { ElMessage.warning('请填写项目名称'); return }
  saving.value = true
  try {
    await projectApi.create({ ...form.value, scope: 'GLOBAL', clientId: null })
    ElMessage.success('全局框架已创建')
    dialog.value = false
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    saving.value = false
  }
}

async function removeProject(p) {
  try {
    await ElMessageBox.confirm(
      `确认删除项目「${p.name}」？\n该项目下的资料与代码关联会解除。`,
      '删除项目',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'error' }
    )
  } catch { return }
  try {
    await projectApi.remove(p.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  }
}

function go(p) { router.push(`/projects/${p.id}`) }
function goClients() { router.push('/clients') }

function statusText(s) {
  return { ACTIVE: '进行中', PAUSED: '暂停', ARCHIVED: '已归档' }[s] || s
}

function fmtDate(v) {
  if (!v) return '—'
  const d = new Date(v)
  if (Number.isNaN(d.getTime())) return '—'
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}

function statOf(id) { return stats.value[id] || {} }

onMounted(load)
</script>

<template>
  <section class="page">
    <div class="toolbar">
      <div class="toolbar-left">
        <el-input v-model="keyword" placeholder="搜索全局项目" clearable class="search">
          <template #prefix><el-icon><Search /></el-icon></template>
        </el-input>
      </div>
      <div class="toolbar-right">
        <span class="count" v-if="!loading">{{ filtered.length }} 个全局框架</span>
        <el-button v-if="auth.isAdmin" type="primary" @click="openCreate">
          <el-icon><Plus /></el-icon> 新建全局框架
        </el-button>
      </div>
    </div>

    <header class="section-head">
      <div class="section-title">
        <el-icon class="section-icon"><Cluster /></el-icon>
        <h2>全局项目框架</h2>
      </div>
      <p class="section-desc">不属于任何客户的公共项目，所有成员可见</p>
    </header>

    <div v-if="loading" class="grid">
      <div v-for="i in 2" :key="i" class="card skeleton-card" />
    </div>

    <div v-else-if="filtered.length" class="grid">
      <article
        v-for="p in filtered"
        :key="p.id"
        class="card project-card"
        @click="go(p)"
      >
        <header class="p-head">
          <div class="p-title-wrap">
            <h3 class="p-title">{{ p.name }}</h3>
            <p class="p-meta">
              <span class="scope-badge">全局框架</span>
              <template v-if="p.phase"><span class="dot">·</span><span>{{ p.phase }}</span></template>
            </p>
          </div>
          <span class="status" :class="'status-' + p.status.toLowerCase()">{{ statusText(p.status) }}</span>
        </header>

        <div class="progress-row">
          <div class="progress-bar">
            <div class="progress-fill" :style="{ width: (p.progress || 0) + '%' }" />
          </div>
          <span class="progress-text num">{{ p.progress || 0 }}%</span>
        </div>

        <div class="p-stats">
          <span class="p-stat"><b>{{ statOf(p.id).document_count ?? 0 }}</b> 资料</span>
          <span class="p-stat"><b>{{ statOf(p.id).repo_count ?? 0 }}</b> 代码库</span>
        </div>

        <footer class="p-foot">
          <span class="num">{{ fmtDate(p.goLiveDate) }}</span>
          <div class="foot-acts">
            <el-button
              v-if="auth.isAdmin"
              text size="small" type="danger"
              @click.stop="removeProject(p)"
            >删除</el-button>
            <span class="enter">进入 <el-icon><ArrowRight /></el-icon></span>
          </div>
        </footer>
      </article>

      <article v-if="auth.isAdmin" class="card new-card" @click="openCreate">
        <el-icon class="plus-icon"><Plus /></el-icon>
        <span>新建全局框架</span>
      </article>
    </div>

    <div v-else class="section-empty">
      <span class="empty-text">{{ keyword ? '没有匹配的全局项目' : '还没有全局项目框架' }}</span>
      <el-button v-if="keyword" size="small" @click="keyword = ''">清空搜索</el-button>
      <el-button v-else-if="auth.isAdmin" size="small" @click="openCreate">新建全局框架</el-button>
    </div>

    <!-- 客户项目的入口说明：不在本页创建 -->
    <section class="client-hint">
      <div class="hint-inner">
        <el-icon class="hint-icon"><OfficeBuilding /></el-icon>
        <div class="hint-text">
          <h3>客户项目</h3>
          <p>每个客户的项目归属该客户，只有被授权的成员能看到。<br />进入客户详情后在「项目」页签里查看和新建。</p>
        </div>
        <el-button @click="goClients">去客户列表<el-icon><ArrowRight /></el-icon></el-button>
      </div>
    </section>

    <el-dialog v-model="dialog" title="新建全局项目框架" width="560px" :close-on-click-modal="false">
      <el-form :model="form" label-width="96px">
        <el-form-item label="项目名称" required>
          <el-input v-model="form.name" placeholder="例如：Panda 交付方法论" />
        </el-form-item>
        <el-form-item label="阶段">
          <el-input v-model="form.phase" placeholder="标准建设 / 内部工具" />
        </el-form-item>
        <el-form-item label="计划上线">
          <el-date-picker v-model="form.goLiveDate" type="date" value-format="YYYY-MM-DD" style="width:100%" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.remark" type="textarea" :rows="3" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitCreate">创建</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>
.page { display: flex; flex-direction: column; gap: 16px; }

.toolbar { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.toolbar-left { display: flex; gap: 8px; align-items: center; }
.toolbar-right { display: flex; gap: 12px; align-items: center; }
.search { width: 280px; }
.count { font-size: 13px; color: var(--ant-text-tertiary); font-variant-numeric: tabular-nums; }

.section-head { display: flex; flex-direction: column; gap: 2px; }
.section-title { display: flex; align-items: center; gap: 8px; }
.section-icon { color: var(--ant-primary); font-size: 16px; }
.section-title h2 { margin: 0; font-size: 15px; font-weight: 600; color: var(--ant-text); }
.section-desc { margin: 0; font-size: 12.5px; color: var(--ant-text-tertiary); }

.grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(320px, 1fr)); gap: 16px; }

.card {
  background: var(--ant-bg-container);
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  padding: 16px;
}

.project-card {
  display: flex; flex-direction: column; gap: 12px;
  cursor: pointer; min-height: 168px;
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}
.project-card:hover {
  border-color: var(--ant-primary-border);
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.08);
}

.p-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 10px; }
.p-title-wrap { min-width: 0; flex: 1; }
.p-title {
  margin: 0; font-size: 15px; font-weight: 600; line-height: 22px;
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
.p-meta {
  margin: 3px 0 0; font-size: 12px; color: var(--ant-text-tertiary);
  display: flex; align-items: center; gap: 5px;
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
.dot { color: var(--ant-border); }

.scope-badge {
  font-size: 11px; line-height: 18px; padding: 0 6px; border-radius: 3px;
  background: #f9f0ff; border: 1px solid #d3adf7; color: #531dab;
}

.status {
  flex: 0 0 auto; font-size: 12px; line-height: 20px; padding: 0 8px;
  border-radius: var(--radius-sm); border: 1px solid transparent; font-weight: 500;
}
.status-active { color: #237804; background: var(--ant-success-bg); border-color: var(--ant-success-border); }
.status-paused { color: #ad6800; background: var(--ant-warning-bg); border-color: var(--ant-warning-border); }
.status-archived { color: var(--ant-text-secondary); background: var(--ant-bg-layout); border-color: var(--ant-border-secondary); }

.progress-row { display: flex; align-items: center; gap: 8px; }
.progress-bar { flex: 1; height: 6px; border-radius: 3px; background: var(--ant-bg-layout); overflow: hidden; }
.progress-fill { height: 100%; background: var(--ant-primary); transition: width 0.2s ease; }
.progress-text { font-size: 12px; color: var(--ant-text-tertiary); min-width: 34px; text-align: right; }

.p-stats { display: flex; gap: 14px; font-size: 12px; color: var(--ant-text-tertiary); }
.p-stat b { color: var(--ant-text); font-variant-numeric: tabular-nums; }

.p-foot {
  margin-top: auto; padding-top: 10px;
  border-top: 1px solid var(--ant-border-secondary);
  display: flex; align-items: center; justify-content: space-between;
  font-size: 12px; color: var(--ant-text-tertiary);
}
.foot-acts { display: flex; align-items: center; gap: 6px; }
.enter { display: inline-flex; align-items: center; gap: 3px; color: var(--ant-primary); }

.new-card {
  display: flex; flex-direction: column; align-items: center; justify-content: center;
  gap: 8px; min-height: 168px; border-style: dashed; border-color: var(--ant-border);
  color: var(--ant-text-tertiary); font-size: 13px; cursor: pointer;
  transition: border-color 0.15s ease, color 0.15s ease;
}
.new-card:hover { border-color: var(--ant-primary); color: var(--ant-primary); }
.plus-icon { font-size: 20px; }

.skeleton-card {
  min-height: 168px;
  background: linear-gradient(90deg, #fafafa 25%, #f0f0f0 37%, #fafafa 63%);
  background-size: 400% 100%;
  animation: shimmer 1.4s ease infinite;
}
@keyframes shimmer {
  0% { background-position: 100% 50%; }
  100% { background-position: 0 50%; }
}

.section-empty {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 18px 16px;
  background: var(--ant-bg-container);
  border: 1px dashed var(--ant-border);
  border-radius: var(--radius);
}
.empty-text { font-size: 13px; color: var(--ant-text-tertiary); flex: 1; }

/* 客户项目入口说明 */
.client-hint {
  margin-top: 8px;
  background: var(--ant-bg-container);
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  padding: 18px 20px;
}
.hint-inner { display: flex; align-items: center; gap: 14px; }
.hint-icon { font-size: 22px; color: var(--ant-primary); flex: 0 0 auto; }
.hint-text { flex: 1; min-width: 0; }
.hint-text h3 { margin: 0 0 3px; font-size: 14px; font-weight: 600; color: var(--ant-text); }
.hint-text p { margin: 0; font-size: 12.5px; line-height: 19px; color: var(--ant-text-tertiary); }

@media (max-width: 768px) {
  .search { width: 100%; }
  .toolbar-left { flex: 1 1 100%; }
  .grid { grid-template-columns: 1fr; }
  .hint-inner { flex-direction: column; align-items: flex-start; }
}
</style>
