<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { clientApi, userApi } from '@/api'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const users = ref([])
const clients = ref([])
const loading = ref(false)
const activeTab = ref('members')

// 新建成员
const dialog = ref(false)
const saving = ref(false)
const formRef = ref(null)
const form = ref({ username: '', password: '', displayName: '', role: 'MEMBER', clientIds: [] })
const rules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [
    { required: true, message: '请输入初始密码', trigger: 'blur' },
    { min: 8, message: '密码至少 8 位', trigger: 'blur' }
  ],
  displayName: [{ required: true, message: '请输入姓名', trigger: 'blur' }]
}

// 重置密码
const resetDialog = ref(false)
const resetTarget = ref(null)
const resetPassword = ref('')
const resetting = ref(false)

// 审计
const audit = ref([])
const auditSummary = ref([])
const auditLoading = ref(false)
const selectedAccount = ref('')

/** 点统计行筛选明细；再点一次取消 */
function filterByAccount(row) {
  if (selectedAccount.value === row.username) {
    clearFilter()
    return
  }
  selectedAccount.value = row.username
  loadAudit()
}

function clearFilter() {
  selectedAccount.value = ''
  loadAudit()
}

function summaryRowClass({ row }) {
  return selectedAccount.value === row.username ? 'summary-active' : ''
}

function reasonText(r) {
  return {
    bad_password: '密码错误',
    locked: '账号锁定',
    disabled: '账号停用',
    user_not_found: '账号不存在'
  }[r] || r || '—'
}

const stats = computed(() => ({
  total: users.value.length,
  admins: users.value.filter(u => u.role === 'ADMIN').length,
  disabled: users.value.filter(u => u.enabled === false).length
}))

async function load() {
  loading.value = true
  try {
    const [us, cs] = await Promise.all([userApi.list(), clientApi.list()])
    users.value = us
    clients.value = cs
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loading.value = false
  }
}

async function loadAudit() {
  auditLoading.value = true
  try {
    const [summary, detail] = await Promise.all([
      userApi.auditSummary(),
      userApi.audit(200, selectedAccount.value || undefined)
    ])
    auditSummary.value = summary
    audit.value = detail
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    auditLoading.value = false
  }
}

function openCreate() {
  form.value = { username: '', password: '', displayName: '', role: 'MEMBER', clientIds: [] }
  dialog.value = true
}

async function submitCreate() {
  try {
    await formRef.value.validate()
  } catch { return }
  saving.value = true
  try {
    await userApi.create(form.value)
    ElMessage.success('成员已创建，首次登录需改密码')
    dialog.value = false
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    saving.value = false
  }
}

// ===== 授权编辑弹窗 =====
const grantDialog = ref(false)
const grantTarget = ref(null)
const grantSelection = ref([])
const grantSaving = ref(false)

function openGrants(row) {
  grantTarget.value = row
  grantSelection.value = [...(row.clientIds || [])]
  grantDialog.value = true
}

async function submitGrants() {
  if (!grantTarget.value) return
  grantSaving.value = true
  try {
    await userApi.regrant(grantTarget.value.id, grantSelection.value)
    ElMessage.success('授权已更新')
    grantDialog.value = false
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    grantSaving.value = false
  }
}

async function toggleRole(row) {
  const next = row.role === 'ADMIN' ? 'MEMBER' : 'ADMIN'
  try {
    await ElMessageBox.confirm(
      `确认把「${row.displayName}」改为${next === 'ADMIN' ? '管理员' : '普通成员'}？`,
      '改角色',
      { confirmButtonText: '确认', cancelButtonText: '取消' }
    )
  } catch { return }
  try {
    await userApi.changeRole(row.id, next)
    ElMessage.success('角色已更新')
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  }
}

async function toggleEnabled(row) {
  const next = row.enabled === false
  try {
    await ElMessageBox.confirm(
      `确认${next ? '启用' : '停用'}「${row.displayName}」？` +
      (next ? '' : '\n停用后该账号将无法登录。'),
      next ? '启用账号' : '停用账号',
      { confirmButtonText: '确认', cancelButtonText: '取消', type: next ? 'info' : 'warning' }
    )
  } catch { return }
  try {
    await userApi.changeEnabled(row.id, next)
    ElMessage.success(next ? '已启用' : '已停用')
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  }
}

function openReset(row) {
  resetTarget.value = row
  resetPassword.value = ''
  resetDialog.value = true
}

async function submitReset() {
  if (!resetPassword.value || resetPassword.value.length < 8) {
    ElMessage.warning('密码至少 8 位')
    return
  }
  resetting.value = true
  try {
    await userApi.resetPassword(resetTarget.value.id, resetPassword.value)
    ElMessage.success('密码已重置，该成员下次登录需重新设置')
    resetDialog.value = false
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    resetting.value = false
  }
}

async function unlockUser(row) {
  try {
    await userApi.unlock(row.id)
    ElMessage.success('已解锁')
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  }
}

async function removeUser(row) {
  try {
    await ElMessageBox.confirm(
      `确认删除「${row.displayName}（${row.username}）」？\n该操作不可撤销，其客户授权也会一并删除。`,
      '删除成员',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'error' }
    )
  } catch { return }
  try {
    await userApi.remove(row.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  }
}

function fmtTime(v) {
  if (!v) return '—'
  const d = new Date(v)
  if (Number.isNaN(d.getTime())) return '—'
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

onMounted(load)
</script>

<template>
  <section class="page">
    <div class="toolbar">
      <div class="chips">
        <span class="chip">成员 <b>{{ stats.total }}</b></span>
        <span class="chip">管理员 <b>{{ stats.admins }}</b></span>
        <span class="chip">已停用 <b>{{ stats.disabled }}</b></span>
      </div>
      <el-button type="primary" @click="openCreate">
        <el-icon><Plus /></el-icon> 新建成员
      </el-button>
    </div>

    <el-tabs v-model="activeTab" @tab-change="(n) => n === 'audit' && loadAudit()">
      <el-tab-pane label="成员" name="members">
        <div class="table-wrap">
          <el-table :data="users" v-loading="loading" row-key="id" :row-style="{ height: '60px' }">
            <el-table-column label="姓名" width="140">
              <template #default="{ row }">
                <div class="name-cell">
                  <span class="name">{{ row.displayName }}</span>
                  <span v-if="row.enabled === false" class="badge-off">已停用</span>
                </div>
              </template>
            </el-table-column>

            <el-table-column prop="username" label="用户名" width="150">
              <template #default="{ row }">
                <span class="mono dim">{{ row.username }}</span>
              </template>
            </el-table-column>

            <el-table-column label="角色" width="120">
              <template #default="{ row }">
                <span class="role" :class="row.role === 'ADMIN' ? 'role-admin' : 'role-member'">
                  {{ row.role === 'ADMIN' ? '管理员' : '成员' }}
                </span>
              </template>
            </el-table-column>

            <el-table-column label="可访问客户" min-width="320">
              <template #default="{ row }">
                <span v-if="row.role === 'ADMIN'" class="dim">全部客户</span>
                <div v-else class="grant-cell">
                  <template v-if="row.clientNames && row.clientNames.length">
                    <span v-for="n in row.clientNames" :key="n" class="client-tag">{{ n }}</span>
                  </template>
                  <span v-else class="faint">未授权</span>
                  <el-button text size="small" class="grant-edit" @click="openGrants(row)">编辑</el-button>
                </div>
              </template>
            </el-table-column>

            <el-table-column label="最近登录" width="150">
              <template #default="{ row }">
                <span class="num dim">{{ fmtTime(row.lastLoginAt) }}</span>
              </template>
            </el-table-column>

            <el-table-column label="操作" width="250" align="right">
              <template #default="{ row }">
                <el-button text size="small" @click="toggleRole(row)">
                  {{ row.role === 'ADMIN' ? '降为成员' : '设为管理员' }}
                </el-button>
                <el-button
                  text size="small"
                  :type="row.enabled === false ? 'primary' : 'warning'"
                  :disabled="row.id === auth.userId"
                  @click="toggleEnabled(row)"
                >{{ row.enabled === false ? '启用' : '停用' }}</el-button>
                <el-dropdown trigger="click" @command="(cmd) => {
                  if (cmd === 'reset') openReset(row)
                  else if (cmd === 'unlock') unlockUser(row)
                  else if (cmd === 'remove') removeUser(row)
                }">
                  <el-button text size="small">更多<el-icon><ArrowDown /></el-icon></el-button>
                  <template #dropdown>
                    <el-dropdown-menu>
                      <el-dropdown-item command="reset">重置密码</el-dropdown-item>
                      <el-dropdown-item command="unlock">解除锁定</el-dropdown-item>
                      <el-dropdown-item command="remove" divided :disabled="row.id === auth.userId">删除成员</el-dropdown-item>
                    </el-dropdown-menu>
                  </template>
                </el-dropdown>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </el-tab-pane>

      <el-tab-pane label="登录审计" name="audit">
        <!-- 按账号聚合统计 -->
        <section class="audit-summary">
          <header class="summary-head">
            <h3>账号统计</h3>
            <span class="summary-hint">点击行筛选下方明细</span>
          </header>
          <el-table
            :data="auditSummary"
            v-loading="auditLoading"
            size="small"
            :row-style="{ height: '44px' }"
            :row-class-name="summaryRowClass"
            @row-click="filterByAccount"
          >
            <el-table-column label="账号" width="140">
              <template #default="{ row }">
                <span class="mono">{{ row.username }}</span>
              </template>
            </el-table-column>
            <el-table-column label="总次数" width="80" align="right">
              <template #default="{ row }"><span class="num">{{ row.total }}</span></template>
            </el-table-column>
            <el-table-column label="成功" width="80" align="right">
              <template #default="{ row }"><span class="num ok">{{ row.success_count }}</span></template>
            </el-table-column>
            <el-table-column label="失败" width="80" align="right">
              <template #default="{ row }">
                <span class="num" :class="row.fail_count > 0 ? 'bad' : 'dim'">{{ row.fail_count }}</span>
              </template>
            </el-table-column>
            <el-table-column label="24h 内失败" width="110" align="right">
              <template #default="{ row }">
                <span class="num" :class="row.fail_24h > 0 ? 'bad' : 'dim'">{{ row.fail_24h }}</span>
              </template>
            </el-table-column>
            <el-table-column label="最近失败原因" width="130">
              <template #default="{ row }">
                <span class="dim">{{ reasonText(row.last_fail_reason) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="最近登录" width="150">
              <template #default="{ row }"><span class="num dim">{{ fmtTime(row.last_at) }}</span></template>
            </el-table-column>
            <el-table-column label="最近 IP" min-width="130">
              <template #default="{ row }"><span class="mono dim">{{ row.last_ip || '—' }}</span></template>
            </el-table-column>
          </el-table>
        </section>

        <!-- 明细 -->
        <div class="detail-head">
          <span class="detail-title">
            登录明细
            <span v-if="selectedAccount" class="filter-tag">
              {{ selectedAccount }}
              <el-icon class="tag-close" @click="clearFilter"><Close /></el-icon>
            </span>
          </span>
          <span class="dim">最近 {{ audit.length }} 条</span>
        </div>

        <div class="table-wrap">
          <el-table :data="audit" v-loading="auditLoading" :row-style="{ height: '44px' }">
            <el-table-column label="时间" width="160">
              <template #default="{ row }"><span class="num dim">{{ fmtTime(row.created_at) }}</span></template>
            </el-table-column>
            <el-table-column prop="username" label="账号" width="140">
              <template #default="{ row }"><span class="mono">{{ row.username }}</span></template>
            </el-table-column>
            <el-table-column label="结果" width="90">
              <template #default="{ row }">
                <span class="res" :class="row.success ? 'res-ok' : 'res-fail'">
                  {{ row.success ? '成功' : '失败' }}
                </span>
              </template>
            </el-table-column>
            <el-table-column label="原因" width="140">
              <template #default="{ row }">
                <span class="dim">{{ reasonText(row.reason) }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="ip" label="IP" width="150">
              <template #default="{ row }"><span class="mono dim">{{ row.ip || '—' }}</span></template>
            </el-table-column>
            <el-table-column prop="user_agent" label="User Agent" min-width="200">
              <template #default="{ row }"><span class="dim ellipsis">{{ row.user_agent || '—' }}</span></template>
            </el-table-column>
          </el-table>
          <el-empty v-if="!auditLoading && !audit.length" description="暂无审计记录" :image-size="70" />
        </div>
      </el-tab-pane>
    </el-tabs>

    <!-- 新建成员 -->
    <el-dialog v-model="dialog" title="新建成员" width="540px" :close-on-click-modal="false">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="100px">
        <el-form-item label="姓名" prop="displayName">
          <el-input v-model="form.displayName" placeholder="真实姓名" />
        </el-form-item>
        <el-form-item label="用户名" prop="username">
          <el-input v-model="form.username" placeholder="登录账号" />
        </el-form-item>
        <el-form-item label="初始密码" prop="password">
          <el-input v-model="form.password" type="password" show-password placeholder="至少 8 位，成员首次登录需修改" />
        </el-form-item>
        <el-form-item label="角色">
          <el-radio-group v-model="form.role">
            <el-radio value="MEMBER">成员</el-radio>
            <el-radio value="ADMIN">管理员</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="可访问客户" v-if="form.role !== 'ADMIN'">
          <el-select v-model="form.clientIds" multiple collapse-tags placeholder="选择客户（可多选）" style="width:100%">
            <el-option v-for="c in clients" :key="c.id" :label="c.name" :value="c.id" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitCreate">创建</el-button>
      </template>
    </el-dialog>

    <!-- 授权编辑 -->
    <el-dialog v-model="grantDialog" title="设置可访问客户" width="480px" :close-on-click-modal="false">
      <p class="dialog-hint">
        为「{{ grantTarget?.displayName }}」选择可访问的客户。
        未选中的客户，该成员在列表、详情、项目里都看不到。
      </p>
      <el-checkbox-group v-model="grantSelection" class="grant-list">
        <el-checkbox v-for="c in clients" :key="c.id" :value="c.id" class="grant-item">
          <span class="grant-name">{{ c.name }}</span>
          <span class="grant-code mono">{{ c.code }}</span>
        </el-checkbox>
      </el-checkbox-group>
      <el-empty v-if="!clients.length" description="还没有客户" :image-size="60" />
      <template #footer>
        <el-button @click="grantDialog = false">取消</el-button>
        <el-button type="primary" :loading="grantSaving" @click="submitGrants">保存</el-button>
      </template>
    </el-dialog>

    <!-- 重置密码 -->
    <el-dialog v-model="resetDialog" title="重置密码" width="440px" :close-on-click-modal="false">
      <p class="dialog-hint">
        为「{{ resetTarget?.displayName }}」设置新密码。
        重置后该成员下次登录会被要求重新设置密码。
      </p>
      <el-input v-model="resetPassword" type="password" show-password placeholder="新密码，至少 8 位" />
      <template #footer>
        <el-button @click="resetDialog = false">取消</el-button>
        <el-button type="primary" :loading="resetting" @click="submitReset">重置</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>
.page { display: flex; flex-direction: column; gap: 16px; }

.toolbar { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.chips { display: flex; gap: 8px; flex-wrap: wrap; }
.chip {
  font-size: 12px; line-height: 22px; padding: 0 10px; border-radius: var(--radius-sm);
  background: var(--ant-bg-container); border: 1px solid var(--ant-border-secondary);
  color: var(--ant-text-secondary);
}
.chip b { color: var(--ant-text); font-variant-numeric: tabular-nums; }
.chip.warn { background: var(--ant-warning-bg); border-color: var(--ant-warning-border); color: #ad6800; }

.table-wrap {
  background: var(--ant-bg-container);
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  overflow: hidden;
}

.name-cell { display: flex; align-items: center; gap: 6px; }
.name { font-weight: 550; }
.badge-off {
  font-size: 11px; line-height: 18px; padding: 0 6px; border-radius: 3px;
  background: var(--ant-error-bg); color: #a8071a; border: 1px solid var(--ant-error-border);
}

.role {
  display: inline-block; font-size: 12px; line-height: 20px; padding: 0 8px;
  border-radius: var(--radius-sm); border: 1px solid transparent; font-weight: 500;
}
.role-admin { color: #8a1c1c; background: #fdecec; border-color: #f5c2c2; }
.role-member { color: var(--ant-text-secondary); background: var(--ant-bg-layout); border-color: var(--ant-border-secondary); }

.res {
  display: inline-block; font-size: 12px; line-height: 20px; padding: 0 8px;
  border-radius: var(--radius-sm); border: 1px solid transparent;
}
.res-ok { color: #237804; background: var(--ant-success-bg); border-color: var(--ant-success-border); }
.res-fail { color: #a8071a; background: var(--ant-error-bg); border-color: var(--ant-error-border); }

.dim { color: var(--ant-text-secondary); }
.ellipsis { display: inline-block; max-width: 100%; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.dialog-hint { margin: 0 0 12px; font-size: 13px; color: var(--ant-text-secondary); line-height: 20px; }

/* ===== 账号统计 ===== */
.audit-summary {
  background: var(--ant-bg-container);
  border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius);
  overflow: hidden;
  margin-bottom: 18px;
}

.summary-head {
  display: flex;
  align-items: baseline;
  gap: 10px;
  padding: 12px 16px;
  border-bottom: 1px solid var(--ant-border-secondary);
}

.summary-head h3 { margin: 0; font-size: 13.5px; font-weight: 600; color: var(--ant-text); }
.summary-hint { font-size: 11.5px; color: var(--ant-text-tertiary); }

.audit-summary :deep(tbody tr) { cursor: pointer; }
.audit-summary :deep(.summary-active) { background: var(--ant-primary-bg) !important; }

.num.ok { color: #237804; }
.num.bad { color: var(--ant-error); font-weight: 600; }
.num.dim { color: var(--ant-text-tertiary); }

/* ===== 明细头 ===== */
.detail-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
}

.detail-title {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 13.5px;
  font-weight: 600;
  color: var(--ant-text);
}

.filter-tag {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 12px;
  font-weight: 400;
  line-height: 20px;
  padding: 0 4px 0 8px;
  border-radius: var(--radius-sm);
  background: var(--ant-primary-bg);
  border: 1px solid var(--ant-primary-border);
  color: #0958d9;
}

.tag-close {
  font-size: 12px;
  cursor: pointer;
  opacity: 0.65;
  transition: opacity 0.12s ease;
}
.tag-close:hover { opacity: 1; }

.grant-cell { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.client-tag {
  display: inline-block;
  font-size: 12px; line-height: 20px; padding: 0 8px;
  border-radius: var(--radius-sm);
  background: var(--ant-primary-bg);
  border: 1px solid var(--ant-primary-border);
  color: #0958d9;
  max-width: 140px;
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
.grant-edit { margin-left: 2px; padding: 0 4px; }
.faint { color: rgba(0, 0, 0, 0.25); font-size: 13px; }

.grant-list { display: flex; flex-direction: column; gap: 2px; max-height: 320px; overflow-y: auto; }
.grant-item { height: 34px; margin-right: 0; }
.grant-name { margin-right: 8px; }
.grant-code { color: var(--ant-text-tertiary); font-size: 11.5px; }

.tabs :deep(.el-tabs__header) { margin-bottom: 12px; }
</style>