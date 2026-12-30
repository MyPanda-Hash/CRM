<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { contractApi } from '@/api'

const props = defineProps({
  clientId: { type: Number, required: true },
  projects: { type: Array, default: () => [] }
})

const STATUS = [
  { value: 'DRAFT', label: '草稿' },
  { value: 'SIGNED', label: '已签订' },
  { value: 'EXECUTING', label: '执行中' },
  { value: 'COMPLETED', label: '已完成' },
  { value: 'TERMINATED', label: '已终止' }
]

const rows = ref([])
const loading = ref(false)
const dialog = ref(false)
const saving = ref(false)
const form = ref({})

const totalAmount = computed(() =>
  rows.value.reduce((acc, r) => acc + Number(r.amount || 0), 0)
)

async function load() {
  loading.value = true
  try {
    rows.value = await contractApi.list(props.clientId)
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loading.value = false
  }
}

function openCreate() {
  form.value = {
    clientId: props.clientId,
    projectId: null,
    code: '',
    title: '',
    amount: null,
    signedDate: null,
    startDate: null,
    endDate: null,
    status: 'DRAFT',
    paymentTerms: '',
    remark: ''
  }
  dialog.value = true
}

function openEdit(row) {
  form.value = { ...row, amount: row.amount != null ? Number(row.amount) : null }
  dialog.value = true
}

async function submit() {
  if (!form.value.title?.trim()) {
    ElMessage.warning('请填写合同标题')
    return
  }
  saving.value = true
  try {
    const payload = { ...form.value, clientId: props.clientId, title: form.value.title.trim() }
    if (payload.id) await contractApi.update(payload.id, payload)
    else await contractApi.create(payload)
    dialog.value = false
    await load()
    ElMessage.success(payload.id ? '合同已更新' : '合同已新建')
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    saving.value = false
  }
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(`确认删除合同「${row.title}」？`, '删除合同', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  try {
    await contractApi.remove(row.id)
    await load()
    ElMessage.success('已删除')
  } catch (e) {
    ElMessage.error(e.message)
  }
}

function statusLabel(s) {
  return STATUS.find((x) => x.value === s)?.label || s || '草稿'
}

function fmtMoney(v) {
  if (v == null) return '—'
  return '¥' + Number(v).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

onMounted(load)
</script>

<template>
  <div class="contract-tab">
    <div class="panel-bar">
      <div class="chips">
        <span class="chip">合同 <b class="num">{{ rows.length }}</b> 份</span>
        <span class="chip">合计金额 <b class="num">{{ fmtMoney(totalAmount) }}</b></span>
        <span class="chip hint">在「需求收集与方案」确认方案后，可一键生成合同草稿到这里</span>
      </div>
      <div class="bar-actions">
        <el-button @click="load">刷新</el-button>
        <el-button type="primary" @click="openCreate">新建合同</el-button>
      </div>
    </div>

    <section class="card">
      <el-table v-if="rows.length" v-loading="loading" :data="rows" :row-style="{ height: '52px' }">
        <el-table-column label="合同编号" width="150">
          <template #default="{ row }"><span class="mono">{{ row.code || '—' }}</span></template>
        </el-table-column>
        <el-table-column label="合同标题" min-width="220">
          <template #default="{ row }">
            <div class="strong">{{ row.title }}</div>
            <div v-if="row.paymentTerms" class="dim">{{ row.paymentTerms }}</div>
          </template>
        </el-table-column>
        <el-table-column label="金额" width="130" align="right">
          <template #default="{ row }"><span class="num strong">{{ fmtMoney(row.amount) }}</span></template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <span class="pill" :class="'st-' + (row.status || 'draft').toLowerCase()">{{ statusLabel(row.status) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="周期" width="185">
          <template #default="{ row }">
            <span class="num dim">{{ row.startDate || '—' }} ~ {{ row.endDate || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="120" align="right">
          <template #default="{ row }">
            <el-button text size="small" @click="openEdit(row)">编辑</el-button>
            <el-button text size="small" type="danger" @click="remove(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-else v-loading="loading" description="暂无合同记录" :image-size="68">
        <el-button type="primary" @click="openCreate">新建合同</el-button>
      </el-empty>
    </section>

    <el-dialog v-model="dialog" :title="form.id ? '编辑合同' : '新建合同'" width="560px">
      <el-form label-position="top">
        <div class="form-grid">
          <el-form-item label="合同编号">
            <el-input v-model="form.code" maxlength="40" placeholder="可留空或手工编号" />
          </el-form-item>
          <el-form-item label="状态">
            <el-select v-model="form.status" style="width: 100%">
              <el-option v-for="s in STATUS" :key="s.value" :label="s.label" :value="s.value" />
            </el-select>
          </el-form-item>
        </div>
        <el-form-item label="合同标题" required>
          <el-input v-model="form.title" maxlength="300" />
        </el-form-item>
        <div class="form-grid">
          <el-form-item label="合同金额（元）">
            <el-input-number v-model="form.amount" :min="0" :precision="2" :step="1000" controls-position="right" style="width: 100%" />
          </el-form-item>
          <el-form-item label="关联项目">
            <el-select v-model="form.projectId" clearable placeholder="不指定" style="width: 100%">
              <el-option v-for="p in projects" :key="p.id" :label="p.name" :value="p.id" />
            </el-select>
          </el-form-item>
        </div>
        <div class="form-grid">
          <el-form-item label="开始日期">
            <el-date-picker v-model="form.startDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
          </el-form-item>
          <el-form-item label="结束日期">
            <el-date-picker v-model="form.endDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
          </el-form-item>
        </div>
        <el-form-item label="付款条款">
          <el-input v-model="form.paymentTerms" maxlength="500" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.remark" type="textarea" :rows="3" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.contract-tab { display: flex; flex-direction: column; gap: 12px; }
.panel-bar { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.chips { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.chip {
  font-size: 12.5px; color: var(--ant-text-secondary);
  border: 1px solid var(--ant-border-secondary); background: var(--ant-bg-container);
  border-radius: 20px; padding: 3px 10px; min-height: 26px; display: inline-flex; align-items: center;
}
.chip b { color: var(--ant-text); font-weight: 600; margin: 0 2px; }
.chip.hint { color: var(--ant-text-tertiary); border-style: dashed; }
.bar-actions { display: flex; gap: 8px; }
.card {
  background: var(--ant-bg-container); border: 1px solid var(--ant-border-secondary);
  border-radius: var(--radius); padding: 14px 16px;
}
.strong { font-weight: 600; color: var(--ant-text); }
.dim { color: var(--ant-text-tertiary); font-size: 12px; }
.pill { display: inline-block; font-size: 12px; line-height: 20px; padding: 0 8px; border-radius: 4px; border: 1px solid transparent; }
.st-draft { background: #fafafa; color: var(--ant-text-secondary); border-color: var(--ant-border); }
.st-signed, .st-executing { background: var(--ant-primary-bg); color: var(--ant-primary-active); border-color: var(--ant-primary-border); }
.st-completed { background: var(--ant-success-bg); color: #237804; border-color: var(--ant-success-border); }
.st-terminated { background: var(--ant-error-bg); color: #a8071a; border-color: var(--ant-error-border); }
.form-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0 14px; }
</style>
