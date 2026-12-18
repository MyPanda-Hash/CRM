<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { clientApi } from '@/api'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const router = useRouter()

const rows = ref([])
const loading = ref(false)
const keyword = ref('')

const dialog = ref(false)
const saving = ref(false)
const formRef = ref(null)
const form = ref({ name: '', shortName: '', industry: '', status: 'ACTIVE', remark: '' })
const rules = { name: [{ required: true, message: '请输入客户名称', trigger: 'blur' }] }

const filtered = computed(() => rows.value)

async function load() {
  loading.value = true
  try {
    rows.value = await clientApi.list(keyword.value.trim() || undefined)
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loading.value = false
  }
}

function openCreate() {
  form.value = { name: '', shortName: '', industry: '', status: 'ACTIVE', remark: '' }
  dialog.value = true
}

async function submitCreate() {
  try {
    await formRef.value.validate()
  } catch { return }
  saving.value = true
  try {
    const c = await clientApi.create(form.value)
    ElMessage.success(`已创建 ${c.code}`)
    dialog.value = false
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    saving.value = false
  }
}

function go(c) { router.push(`/clients/${c.id}`) }

function handleCommand(c, cmd) {
  if (cmd === 'delete') return removeClient(c)
  if (cmd === 'purge') return purgeClient(c)
}

/** 软删除：只打 deleted_at，可在数据库/接口层恢复 */
async function removeClient(c) {
  try {
    await ElMessageBox.confirm(`删除客户「${c.name}」？这是软删除，之后还能恢复。`, '删除客户', {
      type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消'
    })
  } catch { return }
  try {
    await clientApi.remove(c.id)
    ElMessage.success('已删除（可恢复）')
    await load()
  } catch (e) { ElMessage.error(e.message) }
}

/** 硬删除：连同项目、资料、代码、AI 会话一起物理删除，必须回填客户名称 */
async function purgeClient(c) {
  let value
  try {
    const r = await ElMessageBox.prompt(
      `永久删除会把该客户的项目、资料、代码仓库、AI 会话一起物理删除，磁盘文件也会清理，无法恢复。\n请输入客户名称「${c.name}」确认：`,
      '永久删除（不可恢复）',
      {
        type: 'error',
        confirmButtonText: '永久删除',
        cancelButtonText: '取消',
        inputPlaceholder: c.name,
        inputValidator: (v) => {
          const s = (v || '').trim()
          if (s === c.name || s === c.code) return true
          return '名称或编号不匹配'
        }
      }
    )
    value = r.value
  } catch { return }
  try {
    const res = await clientApi.hardRemove(c.id, value.trim())
    ElMessage.success(
      `已永久删除「${res.clientName}」：文档 ${res.documents} 份、代码 ${res.codeSources} 份、磁盘清理 ${res.storageDeleted} 项`
    )
    await load()
  } catch (e) { ElMessage.error(e.message) }
}

function fmtDate(v) {
  if (!v) return '—'
  const d = new Date(v)
  if (Number.isNaN(d.getTime())) return '—'
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}

function statusText(s) {
  return { ACTIVE: '进行中', PAUSED: '暂停', ARCHIVED: '已归档' }[s] || s
}

onMounted(load)
</script>

<template>
  <section class="page">
    <!-- 工具条：左筛选 右新建 -->
    <div class="toolbar">
      <div class="toolbar-left">
        <el-input
          v-model="keyword"
          placeholder="搜索客户名称 / 简称 / 编号"
          clearable
          class="search"
          @keyup.enter="load"
          @clear="load"
        >
          <template #prefix><el-icon><Search /></el-icon></template>
        </el-input>
        <el-button @click="load">搜索</el-button>
      </div>
      <div class="toolbar-right">
        <span class="count" v-if="!loading">{{ filtered.length }} 个客户</span>
        <el-button v-if="auth.isAdmin" type="primary" @click="openCreate">
          <el-icon><Plus /></el-icon> 新建客户
        </el-button>
      </div>
    </div>

    <!-- 卡片墙 -->
    <div v-if="loading" class="grid">
      <div v-for="i in 6" :key="i" class="card skeleton-card" />
    </div>

    <div v-else-if="filtered.length" class="grid">
      <article
        v-for="c in filtered"
        :key="c.id"
        class="card client-card"
        @click="go(c)"
      >
        <header class="card-head">
          <div class="avatar">{{ (c.shortName || c.name).charAt(0) }}</div>
          <div class="title-wrap">
            <h3 class="title">{{ c.name }}</h3>
            <p class="meta">
              <span class="mono">{{ c.code }}</span>
              <template v-if="c.industry">
                <span class="dot">·</span><span>{{ c.industry }}</span>
              </template>
            </p>
          </div>
          <div class="head-right">
            <span class="status" :class="'status-' + c.status.toLowerCase()">
              {{ statusText(c.status) }}
            </span>
            <el-dropdown
              v-if="auth.isAdmin"
              trigger="click"
              @command="(cmd) => handleCommand(c, cmd)"
            >
              <el-icon class="more-icon" @click.stop><MoreFilled /></el-icon>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="delete">
                    <el-icon><Delete /></el-icon> 删除客户（可恢复）
                  </el-dropdown-item>
                  <el-dropdown-item command="purge" divided>
                    <el-icon><DeleteFilled /></el-icon> 永久删除（不可恢复）
                  </el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </div>
        </header>

        <p class="remark">{{ c.remark || '暂无备注' }}</p>

        <footer class="card-foot">
          <span class="foot-item">
            <el-icon><Calendar /></el-icon>
            <span class="num">{{ fmtDate(c.updatedAt) }}</span>
          </span>
          <span class="enter">
            进入 <el-icon><ArrowRight /></el-icon>
          </span>
        </footer>
      </article>

      <!-- 新建卡：虚线引导 -->
      <article v-if="auth.isAdmin" class="card new-card" @click="openCreate">
        <el-icon class="plus-icon"><Plus /></el-icon>
        <span>新建客户</span>
      </article>
    </div>

    <el-empty
      v-else
      :description="keyword ? '没有匹配的客户' : '还没有客户，先建一个'"
      :image-size="80"
    >
      <el-button v-if="keyword" @click="keyword = ''; load()">清空搜索</el-button>
      <el-button v-else-if="auth.isAdmin" type="primary" @click="openCreate">新建客户</el-button>
    </el-empty>

    <!-- 新建对话框 -->
    <el-dialog v-model="dialog" title="新建客户" width="520px" :close-on-click-modal="false">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="88px">
        <el-form-item label="客户名称" prop="name">
          <el-input v-model="form.name" placeholder="例如：深联五金制品有限公司" />
        </el-form-item>
        <el-form-item label="简称">
          <el-input v-model="form.shortName" placeholder="例如：深联五金" />
        </el-form-item>
        <el-form-item label="行业">
          <el-input v-model="form.industry" placeholder="金属加工 / 电子制造" />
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

/* 卡片墙：自适应列，最小 320，保证 1440/768/375 都不横向滚动 */
.grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(320px, 1fr));
  gap: 16px;
}

/* 卡片 0 层：白底 + 1px 边框，不加阴影；hover 才抬升 */
.card {
  background: var(--ant-bg-container);
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  padding: 16px;
}

.client-card {
  display: flex;
  flex-direction: column;
  gap: 12px;
  cursor: pointer;
  min-height: 148px;
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}

.client-card:hover {
  border-color: var(--ant-primary-border);
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.08);
}

.card-head { display: flex; align-items: flex-start; gap: 10px; }

.avatar {
  width: 36px;
  height: 36px;
  flex: 0 0 36px;
  border-radius: var(--radius);
  background: var(--ant-primary-bg);
  color: var(--ant-primary);
  font-weight: 600;
  font-size: 15px;
  display: grid;
  place-items: center;
}

.title-wrap { flex: 1; min-width: 0; }

.title {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  color: var(--ant-text);
  line-height: 22px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.meta {
  margin: 2px 0 0;
  font-size: 12px;
  color: var(--ant-text-tertiary);
  display: flex;
  align-items: center;
  gap: 5px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.dot { color: var(--ant-border); }

.head-right { display: flex; align-items: center; gap: 6px; flex: 0 0 auto; }

.more-icon {
  font-size: 15px;
  color: var(--ant-text-tertiary);
  padding: 2px;
  border-radius: 3px;
  cursor: pointer;
  transition: background-color 0.12s ease, color 0.12s ease;
}
.more-icon:hover { background: rgba(0, 0, 0, 0.06); color: var(--ant-text); }

.status {
  flex: 0 0 auto;
  font-size: 12px;
  line-height: 20px;
  padding: 0 8px;
  border-radius: var(--radius-sm);
  border: 1px solid transparent;
  font-weight: 500;
}
.status-active { color: #237804; background: var(--ant-success-bg); border-color: var(--ant-success-border); }
.status-paused { color: #ad6800; background: var(--ant-warning-bg); border-color: var(--ant-warning-border); }
.status-archived { color: var(--ant-text-secondary); background: var(--ant-bg-layout); border-color: var(--ant-border-secondary); }

.remark {
  margin: 0;
  font-size: 13px;
  color: var(--ant-text-secondary);
  line-height: 20px;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  min-height: 40px;
}

.card-foot {
  margin-top: auto;
  padding-top: 10px;
  border-top: 1px solid var(--ant-border-secondary);
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
  color: var(--ant-text-tertiary);
}

.foot-item { display: inline-flex; align-items: center; gap: 5px; }
.enter { display: inline-flex; align-items: center; gap: 3px; color: var(--ant-primary); }

/* 新建卡：虚线引导，不加填充 */
.new-card {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  min-height: 148px;
  border-style: dashed;
  border-color: var(--ant-border);
  color: var(--ant-text-tertiary);
  font-size: 13px;
  cursor: pointer;
  transition: border-color 0.15s ease, color 0.15s ease;
}

.new-card:hover { border-color: var(--ant-primary); color: var(--ant-primary); }
.plus-icon { font-size: 20px; }

/* 骨架 */
.skeleton-card {
  min-height: 148px;
  background: linear-gradient(90deg, #fafafa 25%, #f0f0f0 37%, #fafafa 63%);
  background-size: 400% 100%;
  animation: shimmer 1.4s ease infinite;
}

@keyframes shimmer {
  0% { background-position: 100% 50%; }
  100% { background-position: 0 50%; }
}

@media (max-width: 768px) {
  .search { width: 100%; }
  .toolbar-left { flex: 1 1 100%; }
  .grid { grid-template-columns: 1fr; }
}

@media (max-width: 375px) {
  .card { padding: 12px; }
}
</style>