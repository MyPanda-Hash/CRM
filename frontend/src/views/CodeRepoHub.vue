<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { clientApi, repoApi } from '@/api'
import CodeTab from '@/components/CodeTab.vue'

const route = useRoute()
const router = useRouter()

const clients = ref([])
const loadingClients = ref(false)
const selectedClientId = ref(null)
const repos = ref([])
const loadingRepos = ref(false)

const rpDialog = ref(false)
const rpForm = ref({})

const currentClient = computed(() =>
  clients.value.find((c) => c.id === selectedClientId.value) || null
)

async function init() {
  loadingClients.value = true
  try {
    clients.value = (await clientApi.list()) || []
    const qClient = Number(route.query.clientId)
    if (qClient && clients.value.some((c) => c.id === qClient)) {
      selectedClientId.value = qClient
    } else if (clients.value.length) {
      selectedClientId.value = clients.value[0].id
    }
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loadingClients.value = false
  }
}

async function loadRepos() {
  if (!selectedClientId.value) {
    repos.value = []
    return
  }
  loadingRepos.value = true
  try {
    repos.value = (await repoApi.list(selectedClientId.value)) || []
  } catch (e) {
    ElMessage.error(e.message)
    repos.value = []
  } finally {
    loadingRepos.value = false
  }
}

watch(selectedClientId, loadRepos)

function openRepo(row) {
  rpForm.value = row
    ? { ...row }
    : {
        clientId: selectedClientId.value,
        name: '',
        repoUrl: '',
        provider: 'GITEA',
        techStack: '',
        defaultBranch: 'main',
        shallowClone: false
      }
  rpDialog.value = true
}

async function saveRepo() {
  if (!rpForm.value.name?.trim()) {
    ElMessage.warning('请填写仓库名称')
    return
  }
  try {
    if (rpForm.value.id) await repoApi.update(rpForm.value.id, rpForm.value)
    else await repoApi.create(rpForm.value)
    ElMessage.success('已保存')
    rpDialog.value = false
    await loadRepos()
  } catch (e) {
    ElMessage.error(e.message)
  }
}

onMounted(init)
</script>

<template>
  <div class="code-hub" v-loading="loadingClients">
    <header class="hub-head">
      <div class="hub-left">
        <label for="hub-client" class="visually-hidden">选择所属客户</label>
        <el-select
          id="hub-client"
          v-model="selectedClientId"
          filterable
          placeholder="选择客户查看代码仓库"
          class="client-select"
        >
          <el-option
            v-for="c in clients"
            :key="c.id"
            :label="`${c.name}${c.industry ? ' · ' + c.industry : ''}`"
            :value="c.id"
          />
        </el-select>
        <span v-if="currentClient" class="hub-meta num">
          代码仓库 <strong>{{ repos.length }}</strong> 个
        </span>
      </div>

      <div class="hub-right">
        <el-button
          v-if="currentClient"
          text
          size="small"
          @click="router.push(`/clients/${currentClient.id}`)"
        >
          进入客户详情 <el-icon class="el-icon--right"><ArrowRight /></el-icon>
        </el-button>
        <el-button size="small" plain @click="router.push('/highlights')">
          <el-icon><Collection /></el-icon> 公共代码库
        </el-button>
      </div>
    </header>

    <el-empty v-if="!selectedClientId && !loadingClients" description="暂无可用客户，请先在「客户管理」中创建客户" />

    <div v-if="selectedClientId" v-loading="loadingRepos">
      <CodeTab
        :key="selectedClientId"
        :client-id="selectedClientId"
        :repos="repos"
        @add="openRepo(null)"
        @edit="openRepo"
        @changed="loadRepos"
      />
    </div>

    <el-dialog v-model="rpDialog" :title="rpForm.id ? '编辑仓库' : '添加仓库'" width="520px" :close-on-click-modal="false">
      <el-form :model="rpForm" label-width="90px">
        <el-form-item label="仓库名称" required><el-input v-model="rpForm.name" placeholder="mes-core" /></el-form-item>
        <el-form-item label="仓库地址"><el-input v-model="rpForm.repoUrl" placeholder="https://git.example.com/team/mes-core" /></el-form-item>
        <el-form-item label="技术栈"><el-input v-model="rpForm.techStack" placeholder="Vue3 + Spring Boot + PostgreSQL" /></el-form-item>
        <el-form-item label="默认分支"><el-input v-model="rpForm.defaultBranch" placeholder="main" /></el-form-item>
        <el-form-item label="拉取方式">
          <el-checkbox v-model="rpForm.shallowClone">
            浅克隆（只拉最新一版源码，不保留历史）
          </el-checkbox>
          <div class="hint-line">大仓库或网速慢时勾上，体积小一个数量级；不勾则镜像完整历史。</div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="rpDialog = false">取消</el-button>
        <el-button type="primary" @click="saveRepo">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.code-hub {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.hub-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.hub-left {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
}

.hub-right {
  display: flex;
  align-items: center;
  gap: 8px;
}

.client-select {
  inline-size: 280px;
}

.client-select :deep(.el-select__wrapper) {
  background: #ffffff;
  font-weight: 600;
}

.hub-meta {
  font-size: 13px;
  color: var(--ant-text-tertiary);
}

.hub-meta strong {
  color: var(--ant-text);
  font-weight: 600;
}

.hint-line {
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--ant-text-tertiary);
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
  .client-select {
    inline-size: 100%;
  }
}
</style>
